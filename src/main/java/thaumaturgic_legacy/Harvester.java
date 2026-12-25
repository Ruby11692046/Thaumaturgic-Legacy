package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.wands.WandCap;
import com.leclowndu93150.thaumaturge.api.wands.WandRod;
import com.leclowndu93150.thaumaturge.content.wands.ItemWandCap;
import com.leclowndu93150.thaumaturge.content.wands.ItemWandRod;
import com.leclowndu93150.thaumaturge.registry.TTWandParts;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.crafting.CraftingManager;
import legacyconnector.v1_7_10.net.minecraft.item.crafting.IRecipe;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyAddon;
import org.kylepitcock.legacyconnector.api.LegacyCapabilities;
import org.kylepitcock.legacyconnector.v1_7_10.bridge.EntityBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Legacy Connector addon hook (architecture C): the real Thaumcraft 4 jar runs
 * translated by Legacy Connector; at the REGISTERED phase the bridge harvests
 * what TC4 and its addons registered (research, recipes, aspects, object/entity
 * tags, wand parts) through the {@link Tc4} reflection facade and converts it
 * into Thaumaturge content.
 */
public final class Harvester implements LegacyAddon {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    static boolean thaumcraftPresent;
    static Converter.Stats stats;

    /** Harvested model, kept for diagnostics and scan-trigger indexing. */
    static Model model;

    /** Raw harvested state handed to the converter. */
    static final class Model {
        final List<Tc4.CategoryDto> categories = new ArrayList<>();
        final List<Tc4.ResearchDto> entries = new ArrayList<>();
        /** Stub/virtual entries, kept so parent references to them can be rewritten. */
        final List<Tc4.ResearchDto> stubEntries = new ArrayList<>();
        /** Entry key -> canonical tab (the tab whose research list contains the entry). */
        final Map<String, String> canonicalCategory = new HashMap<>();
        final List<Tc4.ResearchDto> coreEntries = new ArrayList<>();
        final List<Tc4.RecipeDto> recipes = new ArrayList<>();
        final IdentityHashMap<Object, Tc4.RecipeDto> pageRecipes = new IdentityHashMap<>();
        final List<IRecipe> vanillaRecipes = new ArrayList<>();
        final List<legacyconnector.v1_7_10.net.minecraft.item.ItemStack[]> smeltingPairs = new ArrayList<>();
        final Map<String, Tc4.AspectDto> aspects = new LinkedHashMap<>();
        final List<Tc4.ObjectTagDto> objectTags = new ArrayList<>();
        final List<Tc4.EntityTagDto> entityTags = new ArrayList<>();
        final Map<String, ResourceLocation> capIds = new HashMap<>();
        final Map<String, ResourceLocation> capItemIds = new HashMap<>();
        final Map<String, ResourceLocation> rodIds = new HashMap<>();
        final Map<String, ResourceLocation> rodItemIds = new HashMap<>();
    }

    /** Runs before the TC6 harvester so TC6 core keys can reuse TC4-generated core entries. */
    @Override
    public int priority() {
        return 0;
    }

    @Override
    public void onLegacyModsDiscovered() {
        thaumcraftPresent = Tc4.present();
        if (thaumcraftPresent) {
            LOG.info("Real Thaumcraft 4 detected; bridge harvests its translated registrations");
        } else {
            LOG.warn("Thaumcraft 4 jar not found in mods/1.7.10; Thaumaturgic Legacy stays inactive");
        }
    }

    @Override
    public void onLegacyRegistered() {
        if (!thaumcraftPresent) return;
        try {
            LangHarvest.load();
            model = new Model();
            // Each step is isolated: a failure degrades that step only.
            try {
                harvestInto(model);
                AutoUnlockGates.recordKeys(model.entries);
                AutoUnlockGates.recordKeys(model.coreEntries);
                AutoUnlockGates.recordKeys(model.stubEntries);
            } catch (Throwable t) {
                LOG.error("TC4 harvest failed; continuing with partial harvest", t);
            }
            try {
                registerWandParts(model);
            } catch (Throwable t) {
                LOG.error("TC4 wand part registration failed; continuing", t);
            }
            try {
                Foci.registerTc4();
            } catch (Throwable t) {
                LOG.error("TC4 focus registration failed; conversion continues without bridge foci", t);
            }
            try {
                PrimalArrows.registerTc4();
            } catch (Throwable t) {
                LOG.error("TC4 primal arrow registration failed; conversion continues without bow/arrows", t);
            }
            Converter.Result result = Converter.convert(model);
            stats = result.stats();
            GeneratedPack.contribute("tc4", result.serverFiles(), result.clientFiles());
            try {
                Foci.contributePackTc4();
            } catch (Throwable t) {
                LOG.error("TC4 focus pack contribution failed", t);
            }
            try {
                PrimalArrows.contributePackTc4();
            } catch (Throwable t) {
                LOG.error("TC4 primal arrow pack contribution failed", t);
            }
            try {
                addAliases();
            } catch (Throwable t) {
                LOG.error("TC4 alias registration failed; continuing", t);
            }
            try {
                Tc4Handler.install();
            } catch (Throwable t) {
                LOG.error("TC4 handler install failed; continuing", t);
            }
            try {
                Tc4StateOverride.install();
            } catch (Throwable t) {
                LOG.error("TC4 layer A state override install failed; continuing", t);
            }
            LOG.info("Thaumcraft 4 conversion complete: {}", result.summary());
        } catch (Throwable t) {
            LOG.error("Thaumcraft 4 conversion failed", t);
        }
    }

    @Override
    public void registerCapabilities(LegacyCapabilities caps) {
        LegacyEssentia.register(caps);
    }

    private void harvestInto(Model model) {
        try {
            model.aspects.putAll(Tc4.aspects());
        } catch (Throwable t) {
            LOG.error("TC4 aspect harvest failed; aspect safety definitions will cover references", t);
        }
        try {
            model.categories.addAll(Tc4.categories());
        } catch (Throwable t) {
            LOG.error("TC4 category harvest failed; continuing with partial harvest", t);
        }
        int stubVirtual = 0;
        for (Tc4.CategoryDto category : model.categories) {
            for (Tc4.ResearchDto item : category.research()) {
                // The containing tab is canonical: an entry's own category
                // field can disagree with its tab (case or alias), which
                // previously split one addon tab into two generated
                // categories (e.g. Tainted Magic's Obscura vs TAINTEDMAGIC).
                model.canonicalCategory.put(item.key(), category.tab());
                if (item.category() != null && !item.category().equalsIgnoreCase(category.tab())) {
                    Mappings.logOnce("catmismatch:" + item.category() + ":" + category.tab(),
                            "TC4 entry {} declares category {} but lives in tab {}; using the tab",
                            item.key(), item.category(), category.tab());
                }
                if (item.stub() || item.virtual()) { model.stubEntries.add(item); stubVirtual++; continue; }
                if (Mappings.isCoreResearch(item.key())) model.coreEntries.add(item);
                else model.entries.add(item);
            }
        }
        LOG.info("Kept {} stub/virtual research entries for parent rewriting", stubVirtual);
        IdentityHashMap<Object, Tc4.RecipeDto> seen = new IdentityHashMap<>();
        for (Object raw : Tc4.craftingRecipesRaw()) {
            Tc4.RecipeDto dto = Tc4.recipe(raw);
            if (dto != null && seen.put(raw, dto) == null) model.recipes.add(dto);
        }
        for (Tc4.ResearchDto item : model.entries) {
            for (Tc4.PageDto page : item.pages()) {
                for (Object raw : pageRecipeObjects(page)) {
                    Tc4.RecipeDto dto = seen.get(raw);
                    if (dto == null) {
                        dto = Tc4.recipe(raw);
                        if (dto != null) {
                            seen.put(raw, dto);
                            model.recipes.add(dto);
                        }
                    }
                    if (dto != null) model.pageRecipes.put(raw, dto);
                }
            }
        }
        try {
            for (Object recipe : CraftingManager.getInstance().getRecipeList()) {
                if (recipe instanceof IRecipe legacyRecipe) model.vanillaRecipes.add(legacyRecipe);
            }
        } catch (Throwable t) {
            LOG.warn("Could not read the legacy crafting recipe list", t);
        }
        model.smeltingPairs.addAll(Tc4.smeltingPairs());
        model.objectTags.addAll(Tc4.objectTags());
        model.entityTags.addAll(Tc4.entityTags());
        LOG.info("Harvested {} addon research entries ({} TC4 core), {} recipes, {} vanilla recipes, "
                        + "{} object tags, {} entity tags, {} aspects",
                model.entries.size(), model.coreEntries.size(), model.recipes.size(), model.vanillaRecipes.size(),
                model.objectTags.size(), model.entityTags.size(), model.aspects.size());
    }

    private static List<Object> pageRecipeObjects(Tc4.PageDto page) {
        List<Object> out = new ArrayList<>();
        Object recipe = page.recipe();
        if (recipe == null) return out;
        if (recipe instanceof Object[] array) {
            for (Object o : array) out.add(o);
        } else if (recipe instanceof List<?> list) {
            out.addAll(list);
        } else {
            out.add(recipe);
        }
        return out;
    }

    /**
     * Registry aliases for TC4 core items -> Thaumaturge equivalents, registered
     * under TC4's actual modern namespace. In side-by-side runs that namespace
     * is {@code thaumcraft_l1710}; aliasing the plain {@code thaumcraft:}
     * namespace would attach TC4 mappings to TC6's items (the focus_1/focus_2
     * collision) and block the TC6 aliases.
     */
    static void addAliases() {
        int added = 0;
        for (Map.Entry<String, ResourceLocation> e : Mappings.CORE_MAP.entrySet()) {
            ResourceLocation legacyId = Mappings.tc4Id(ResourceLocation.parse(e.getKey()));
            ResourceLocation target = e.getValue();
            if (Mappings.itemExists(target) && BuiltInRegistries.ITEM.containsKey(legacyId)) {
                BuiltInRegistries.ITEM.addAlias(legacyId, target);
                added++;
            }
            if (Mappings.blockExists(target) && BuiltInRegistries.BLOCK.containsKey(legacyId)) {
                BuiltInRegistries.BLOCK.addAlias(legacyId, target);
                added++;
            }
        }
        LOG.info("Added {} TC4 core registry aliases under namespace {}", added, Mappings.tc4Namespace());
    }

    /** Legacy texture locations may carry uppercase path characters; modern ids cannot. */
    private static ResourceLocation textureId(String legacy) {
        return ResourceLocation.parse(legacy.toLowerCase(java.util.Locale.ROOT));
    }

    // ---------------------------------------------------------------- wand caps / rods

    private void registerWandParts(Model model) {
        Registry<WandCap> capRegistry = TTWandParts.caps();
        Registry<WandRod> rodRegistry = TTWandParts.rods();
        for (Tc4.WandCapDto tc4 : Tc4.wandCaps()) {
            String tag = tc4.tag();
            ResourceLocation nativeId = ResourceLocation.fromNamespaceAndPath("thaumaturge", Mappings.snake(tag));
            if (capRegistry.containsKey(nativeId)) {
                model.capIds.put(tag, nativeId);
                ResourceLocation itemId = findCapItem(capRegistry.get(nativeId));
                if (itemId != null) model.capItemIds.put(tag, itemId);
                continue;
            }
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Mappings.NS, Mappings.snake(tag));
            List<net.minecraft.resources.ResourceKey<com.leclowndu93150.thaumaturge.api.aspect.IAspect>> special =
                    new ArrayList<>();
            for (String aspectTag : tc4.specialTags()) {
                if (Mappings.isPrimal(aspectTag)) {
                    ResourceLocation aspectId = Mappings.aspectId(aspectTag);
                    if (aspectId != null) {
                        special.add(net.minecraft.resources.ResourceKey.create(
                                com.leclowndu93150.thaumaturge.api.aspect.IAspect.REGISTRY_KEY, aspectId));
                    }
                }
            }
            ResourceLocation texture = tc4.texture() == null
                    ? ResourceLocation.fromNamespaceAndPath("thaumaturge", "textures/models/wand_cap_iron.png")
                    : textureId(tc4.texture());
            WandCap cap = new WandCap(tc4.baseCostModifier(), special, tc4.specialCostModifier(),
                    Math.max(1, tc4.craftCost()), texture);
            Registry.register(capRegistry, id, cap);
            ItemWandCap item = new ItemWandCap(new Item.Properties(), () -> cap);
            ResourceLocation itemId = ResourceLocation.fromNamespaceAndPath(Mappings.NS, "wand_cap_" + Mappings.snake(tag));
            Registry.register(BuiltInRegistries.ITEM, itemId, item);
            model.capIds.put(tag, id);
            model.capItemIds.put(tag, itemId);
        }
        for (Tc4.WandRodDto tc4 : Tc4.wandRods()) {
            String tag = tc4.tag();
            ResourceLocation nativeId = ResourceLocation.fromNamespaceAndPath("thaumaturge", Mappings.snake(tag));
            if (rodRegistry.containsKey(nativeId)) {
                model.rodIds.put(tag, nativeId);
                ResourceLocation itemId = findRodItem(rodRegistry.get(nativeId));
                if (itemId != null) model.rodItemIds.put(tag, itemId);
                continue;
            }
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Mappings.NS, Mappings.snake(tag));
            ResourceLocation texture = tc4.texture() == null
                    ? ResourceLocation.fromNamespaceAndPath("thaumaturge", "textures/models/wand_rod_greatwood.png")
                    : textureId(tc4.texture());
            com.leclowndu93150.thaumaturge.api.wands.IWandRodOnUpdate onUpdate = null;
            Object legacyUpdate = tc4.onUpdate();
            if (legacyUpdate != null) {
                onUpdate = (wand, player) -> {
                    try {
                        var legacyStack = Mappings.legacyStack(wand);
                        var legacyEntity = EntityBridge.wrap(player);
                        if (legacyStack != null && legacyEntity instanceof EntityPlayer legacyPlayer) {
                            LegacyAccess.invoke(legacyUpdate, "onUpdate", legacyStack, legacyPlayer);
                        }
                    } catch (Throwable t) {
                        Mappings.logOnce("rodUpdate:" + tag, "Legacy wand rod update for {} failed: {}", tag, t.toString());
                    }
                };
            }
            ResourceLocation gate = Mappings.resolveResearch(tc4.research());
            WandRod rod = new WandRod(Math.max(1, tc4.capacity()), Math.max(1, tc4.craftCost()), texture,
                    onUpdate, tc4.glowing(), tc4.staff(), tc4.staff() && tc4.runes(), gate);
            Registry.register(rodRegistry, id, rod);
            ItemWandRod item = new ItemWandRod(new Item.Properties(), () -> rod);
            ResourceLocation itemId = ResourceLocation.fromNamespaceAndPath(
                    Mappings.NS, (tc4.staff() ? "staff_rod_" : "wand_rod_") + Mappings.snake(tag));
            Registry.register(BuiltInRegistries.ITEM, itemId, item);
            model.rodIds.put(tag, id);
            model.rodItemIds.put(tag, itemId);
        }
        LOG.info("Wand parts: {} caps, {} rods mapped/registered", model.capIds.size(), model.rodIds.size());
    }

    private ResourceLocation findCapItem(WandCap cap) {
        for (Map.Entry<net.minecraft.resources.ResourceKey<Item>, Item> e : BuiltInRegistries.ITEM.entrySet()) {
            if (e.getValue() instanceof ItemWandCap capItem && capItem.cap() == cap) return e.getKey().location();
        }
        return null;
    }

    private ResourceLocation findRodItem(WandRod rod) {
        for (Map.Entry<net.minecraft.resources.ResourceKey<Item>, Item> e : BuiltInRegistries.ITEM.entrySet()) {
            if (e.getValue() instanceof ItemWandRod rodItem && rodItem.rod() == rod) return e.getKey().location();
        }
        return null;
    }
}
