package thaumaturgic_legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.kylepitcock.legacyconnector.api.LegacyAddon;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Legacy Connector harvester for the Thaumcraft 6 (1.12.2) side. Runs after the TC4
 * harvester so TC6 core research can reuse TC4-generated entries. Harvest and conversion
 * happen at load-complete: the modern item registry (including LC subtype variants that
 * register after postInit) and the TC6 research/recipe registries are final there, which
 * the icon resolution depends on.
 */
public final class Harvester6 implements LegacyAddon {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    static boolean thaumcraftPresent;
    static Converter6.Model model;
    static Converter6.Stats stats;
    static Map<ResourceLocation, List<ItemStack>> rewards = Map.of();
    static Map<String, String> scanKeyByResearchKey = Map.of();
    private static boolean converted;

    public Harvester6() {}

    @Override
    public int priority() {
        return 10;
    }

    @Override
    public List<String> requiredLegacyMods() {
        return List.of("thaumcraft");
    }

    @Override
    public void onLegacyModsDiscovered() {
        if (!BridgeConfig.tc6Enabled()) {
            LOG.info("TC6 support is disabled (config tc6Enabled=false); "
                    + "skipping all TC6 harvest/conversion/sync. TC6 code is preserved; "
                    + "set tc6Enabled=true in config/thaumaturgic_legacy.properties to re-enable.");
            return;
        }
        thaumcraftPresent = Tc6.present();
        if (thaumcraftPresent) {
            LangHarvest.load6();
            LOG.info("Thaumcraft 6 detected; TC6 bridge harvest scheduled for load-complete");
        }
    }

    @Override
    public void onLegacyRegistered() {
        if (!BridgeConfig.tc6Enabled()) return;
        thaumcraftPresent = Tc6.present();
        if (thaumcraftPresent) {
            LOG.info("TC6 bridge waiting for load-complete before harvest (final registry)");
            // Focus items must register while the item registry is still open;
            // the research/recipe harvest below waits for load-complete.
            try {
                Foci.registerTc6();
            } catch (Throwable t) {
                LOG.error("TC6 focus registration failed", t);
            }
        }
    }

    @Override
    public void registerCapabilities(org.kylepitcock.legacyconnector.api.LegacyCapabilities caps) {
        if (BridgeConfig.tc6Enabled()) LegacyEssentia6.register(caps);
    }

    @Override
    public void onLegacyLoadComplete() {
        if (!BridgeConfig.tc6Enabled()) {
            // TC6 research conversion stays off, but 1.12.2 addon items
            // (TA impulse_cannon/morphic_tool, bars/strange_crystal) are
            // still registered by LC and need the model repairs.
            try {
                Map<String, byte[]> client = Converter6.modelFixesOnly();
                if (!client.isEmpty()) {
                    GeneratedPack.contribute("tc6-model-fixes", Map.of(), client);
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        ClientReload.scheduleReload();
                    }
                    LOG.info("TC6 disabled: emitted {} model-fix asset file(s) "
                            + "for co-installed 1.12.2 addons", client.size());
                }
            } catch (RuntimeException e) {
                LOG.error("Model-fix emission (TC6 disabled) failed", e);
            }
            return;
        }
        thaumcraftPresent = Tc6.present();
        if (!thaumcraftPresent || converted) return;
        converted = true;
        if (!Tc6.surfaceOk()) {
            LOG.error("Thaumcraft 6 is present but its research surface could not be verified; "
                    + "skipping TC6 conversion (no TC6 categories or entries will be generated)");
            return;
        }
        try {
            Converter6.Model harvested = new Converter6.Model(
                    Tc6.aspects(), Tc6.categories(), Tc6.entries(), Tc6.recipes(),
                    Tc6.vanillaRecipes(), Tc6.smelting(), Tc6.objectTags(),
                    Tc6.entityTags(), Tc6.scans());
            model = harvested;
            LOG.info("TC6 harvest: {} aspects, {} categories, {} entries, {} recipes, {} vanilla recipes, "
                            + "{} smelting, {} object tags, {} entity tags, {} scans",
                    harvested.aspects().size(), harvested.categories().size(), harvested.entries().size(),
                    harvested.recipes().size(), harvested.vanillaRecipes().size(), harvested.smelting().size(),
                    harvested.objectTags().size(), harvested.entityTags().size(), harvested.scans().size());
            if (!harvested.categories().isEmpty() && harvested.entries().isEmpty()) {
                LOG.error("TC6 harvest produced {} categories but 0 entries; this indicates the wrong "
                        + "research surface was read. Skipping TC6 conversion instead of generating "
                        + "empty categories", harvested.categories().size());
                return;
            }
            Converter6.Result result = Converter6.convert(harvested);
            stats = result.stats();
            rewards = result.rewards();
            scanKeyByResearchKey = result.scanKeyByResearchKey();
            GeneratedPack.contribute("tc6", result.serverFiles(), result.clientFiles());
            Foci.contributePackTc6();
            if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT) {
                ClientReload.scheduleReload();
            }
            LOG.info("TC6 conversion: {}", result.summary());
            for (String reason : stats.droppedReasons()) LOG.warn("TC6 dropped entry: {}", reason);
            for (String reason : stats.recipeSkipReasons()) LOG.info("TC6 skipped recipe: {}", reason);
            for (String reason : stats.scanSkipReasons()) LOG.info("TC6 scan note: {}", reason);
            Tc6Handler.install();
            Tc6ScanBridge.register();
            addAliases();
        } catch (RuntimeException e) {
            LOG.error("TC6 harvest/conversion failed", e);
        }
    }

    private static int metaVariantRank(String id) {
        int underscore = id.lastIndexOf('_');
        boolean variant = underscore > 0
                && id.substring(underscore + 1).chars().allMatch(Character::isDigit);
        return variant ? 0 : 1;
    }

    private static void addAliases() {
        // Meta-variant ids (focus_1, focus_2) must be aliased before their
        // base id (focus): LC registers meta variants as aliases of the base
        // item, so aliasing the base first makes the variant resolve through
        // it and the specific alias then conflicts (focus tier off-by-one).
        List<Map.Entry<String, ResourceLocation>> ordered = new ArrayList<>(Mappings6.CORE_MAP6.entrySet());
        ordered.sort(java.util.Comparator
                .comparingInt((Map.Entry<String, ResourceLocation> e) -> metaVariantRank(e.getKey()))
                .thenComparing(Map.Entry::getKey));
        for (Map.Entry<String, ResourceLocation> alias : ordered) {
            ResourceLocation legacyId = ResourceLocation.tryParse(alias.getKey());
            ResourceLocation target = alias.getValue();
            if (legacyId == null) continue;
            try {
                if (Mappings.itemExists(legacyId) && Mappings.itemExists(target)) {
                    BuiltInRegistries.ITEM.addAlias(legacyId, target);
                }
                if (Mappings.blockExists(legacyId) && Mappings.blockExists(target)) {
                    BuiltInRegistries.BLOCK.addAlias(legacyId, target);
                }
            } catch (RuntimeException e) {
                // Precedence: Thaumaturge registers blanket same-path aliases
                // (thaumcraft:<path> -> thaumaturge:<path>) at RegisterEvent
                // time, before the bridge harvests. Where that blanket alias
                // already covers an id (focus_1/focus_2), it stands for
                // registry lookups; bridge conversions use CORE_MAP6 directly
                // and are unaffected.
                Mappings.logOnce("tc6alias:" + legacyId,
                        "TC6 alias {} -> {} skipped (Thaumaturge's blanket same-path alias for this id "
                                + "takes precedence for registry lookups; conversions use the bridge map): {}",
                        legacyId, target, e.getMessage());
            }
        }
    }
}
