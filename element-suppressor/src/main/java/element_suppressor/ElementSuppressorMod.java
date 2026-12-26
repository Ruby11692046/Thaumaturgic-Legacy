package element_suppressor;

import element_suppressor.api.SuppressionRegistry;
import element_suppressor.api.TargetRule;
import element_suppressor.core.ConfigParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Library mod: makes already-registered elements of other mods behave as if
 * they were not there, within the scopes each rule names (display / acquire /
 * use / GUI / convert). Registration is never undone — registries are frozen
 * after loading and there is no registration-refusal hook — so the surface
 * is suppressed instead. See README.md for the API, config format, and the
 * explicit list of what this cannot do.
 */
@Mod(ElementSuppressorMod.MOD_ID)
public final class ElementSuppressorMod {
    public static final String MOD_ID = "element_suppressor";
    private static final Logger LOGGER = LoggerFactory.getLogger("ElementSuppressor");
    /** Rules loaded from config/element_suppressor.json (0 if absent/empty/broken). */
    private static int configRuleCount;

    public ElementSuppressorMod(IEventBus modBus) {
        loadConfigRules();

        // LOWEST: display suppression must run after other mods have added
        // their entries to vanilla tabs (e.g. TC6 buckets into
        // tools_and_utilities), otherwise late additions escape removal.
        modBus.addListener(EventPriority.LOWEST, SuppressEvents::onBuildTabContents);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onRightClickItem);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onEntityPlace);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onPickupPre);
        NeoForge.EVENT_BUS.addListener(SuppressEvents::onPlayerTick);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            // Referenced by name only through this branch; the client class
            // (and Screen) is never loaded on a dedicated server.
            element_suppressor.client.ClientSuppress.register();
        }
        // The ready/INACTIVE verdict is deferred to common setup: other
        // mods register their rules from their own constructors (ordering
        // AFTER this mod), so a verdict in this constructor would falsely
        // report INACTIVE whenever rules come from another mod instead of
        // the config file.
        modBus.addListener(ElementSuppressorMod::onCommonSetup);
    }

    private static void onCommonSetup(net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) {
        // One greppable summary line so a user's latest.log alone shows
        // whether suppression can possibly be active: 0 rules here means
        // nothing is suppressed anywhere (tabs, JEI, use, GUI, convert),
        // which is indistinguishable in-game from the mod being absent.
        // Common setup runs after every mod constructor, so the count
        // includes rules other mods registered programmatically; the
        // config/programmatic breakdown shows which source supplied them.
        int total = SuppressionRegistry.size();
        if (total == 0) {
            LOGGER.warn("ElementSuppressor ready with 0 rule(s): suppression is INACTIVE. "
                    + "No config file is created automatically; the external config is "
                    + "optional override only. If you meant to override, place it at the "
                    + "path logged above (a config in a different profile/instance "
                    + "directory is never read), or check that a mod registering default "
                    + "rules is present and not opted out. Config changes take "
                    + "effect only after a full process restart; rejoining a "
                    + "world or restarting the integrated server does not "
                    + "reload the config.");
        } else {
            LOGGER.info("ElementSuppressor ready: {} rule(s) total "
                    + "({} from config, {} registered by other mods). Config "
                    + "changes take effect only after a full process restart; "
                    + "rejoining a world or restarting the integrated server "
                    + "does not reload the config.",
                    total, configRuleCount, total - configRuleCount);
        }
        warnUnknownIds();
    }

    /**
     * Ready-time registry cross-check (card 0my2npypc063y4j0k290e4x220m3h):
     * a literal target or replacement id that exists in neither the item
     * nor the block registry can never match/resolve, which previously
     * failed silently (a target typo just left the element visible).
     * Common setup runs after registration, so the registries are complete
     * here; config load in the constructor is too early for this check.
     * {@code @modid}, glob and {@code class:} targets are skipped — they
     * name sets, not single ids. Menu-only GUI ids are not checked (a
     * literal target naming only a menu would WARN here; rules in practice
     * name items/blocks, and the WARN says which registries were checked).
     */
    private static void warnUnknownIds() {
        for (TargetRule rule : SuppressionRegistry.rules()) {
            String source = rule.matcher().source();
            if (!rule.matcher().isClassTarget() && !source.startsWith("@")
                    && !source.contains("*") && !source.contains("?")) {
                warnIfUnknown(source, "target");
            }
            if (rule.replacement() != null) {
                warnIfUnknown(rule.replacement(), "replacement");
            }
        }
    }

    private static void warnIfUnknown(String elementId, String role) {
        net.minecraft.resources.ResourceLocation id =
                net.minecraft.resources.ResourceLocation.tryParse(elementId);
        if (id == null
                || (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(id)
                        && !net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(id))) {
            LOGGER.warn("ElementSuppressor {} id {} is in neither the item nor the block "
                    + "registry; that rule can never match/resolve (typo, or the owning "
                    + "mod is absent)", role, elementId);
        }
    }

    private static void loadConfigRules() {
        Path config = FMLPaths.CONFIGDIR.get().resolve(MOD_ID + ".json");
        // Log the resolved absolute path unconditionally: "config placed but
        // suppression does nothing" is usually a profile/instance mismatch,
        // and the path is the one fact that proves which file was read.
        LOGGER.info("ElementSuppressor config path: {}", config.toAbsolutePath());
        try {
            if (!Files.exists(config)) {
                // Do not create the file: default rules are registered
                // programmatically by the bridging mod, and the external
                // config is only an optional override placed by the user.
                // (Carried over from the 0.1.6 tree; the 0.1.7 base this
                // patch was built on still auto-created an empty config.)
                LOGGER.info("No suppression config at {}; not creating one "
                        + "(external config is optional override only) — no config "
                        + "rules; other mods may still register default rules "
                        + "programmatically (see the ElementSuppressor ready line)", config);
                return;
            }
            String json = Files.readString(config, StandardCharsets.UTF_8);
            List<TargetRule> rules = ConfigParser.parse(json);
            int before = SuppressionRegistry.size();
            SuppressionRegistry.registerAll(rules);
            // Actual added count (registerAll dedupes exact duplicates), so
            // the ready-line config/programmatic breakdown sums to the total.
            configRuleCount = SuppressionRegistry.size() - before;
            // Report the registered count, not the parsed count, so this
            // line and the ready-line breakdown agree even when exact
            // duplicates were deduped (each skip is WARNed by the registry).
            LOGGER.info("Loaded {} suppression rule(s) from {} ({} parsed, {} duplicate(s) skipped). "
                    + "Config is read once at startup; edits take effect only after a full "
                    + "process restart (world rejoin / integrated-server restart does not reload it).",
                    configRuleCount, config, rules.size(), rules.size() - configRuleCount);
            for (TargetRule rule : rules) {
                LOGGER.info("Suppression rule: {}", rule);
            }
        } catch (Exception e) {
            // Fail loud in the log but do not crash the game for a config typo;
            // no config rules are applied in that case.
            LOGGER.error("Failed to load {} — no config suppression rules applied", config, e);
        }
    }
}
