package thaumaturgic_legacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reflection facade over the real, Legacy-Connector-translated Thaumcraft 4.
 * The bridge jar contains no thaumcraft.* classes; every TC4 access goes
 * through {@link LegacyApi#classOf} + {@link LegacyAccess} and lands in the
 * bridge-owned DTO records below. Legacy ItemStacks are LC shim objects and
 * may be held directly.
 */
final class Tc4 {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private Tc4() {}

    // ---------------------------------------------------------------- DTOs

    record AspectDto(String tag, int color, List<String> components, String texture, int blend, String chatColor) {}

    record PageDto(String type, String text, String image, Object recipe) {}

    record ResearchDto(
            String key, String category, Map<String, Integer> tags,
            String[] parents, String[] parentsHidden, String[] siblings,
            int column, int row, int complexity,
            boolean special, boolean secondary, boolean round, boolean stub, boolean virtual,
            boolean concealed, boolean hidden, boolean lost, boolean autoUnlock,
            ItemStack iconItem, String iconResource,
            List<PageDto> pages,
            List<ItemStack> itemTriggers, String[] entityTriggers, List<String> aspectTriggers,
            String primaryTag) {}

    record CategoryDto(String tab, String icon, String background, List<ResearchDto> research) {}

    sealed interface RecipeDto {
        String research();
    }

    record ShapedDto(ItemStack output, Object[] input, int width, int height,
            Map<String, Integer> aspects, String research) implements RecipeDto {}

    record ShapelessDto(ItemStack output, List<Object> input,
            Map<String, Integer> aspects, String research) implements RecipeDto {}

    record CrucibleDto(ItemStack output, Object catalyst,
            Map<String, Integer> aspects, String research) implements RecipeDto {}

    record InfusionDto(Object output, ItemStack input, List<ItemStack> components,
            Map<String, Integer> aspects, String research, int instability) implements RecipeDto {}

    record InfusionEnchDto(String enchantment, int xp, List<ItemStack> components,
            Map<String, Integer> aspects, String research, int instability) implements RecipeDto {}

    record ObjectTagDto(Object item, int meta, Map<String, Integer> aspects) {}

    record EntityTagDto(String entityName, Map<String, Integer> aspects) {}

    record WandCapDto(String tag, float baseCostModifier, List<String> specialTags, float specialCostModifier,
            ItemStack item, int craftCost, String texture, String research) {}

    record WandRodDto(String tag, int capacity, ItemStack item, int craftCost, String texture,
            boolean glowing, boolean staff, boolean runes, Object onUpdate, String research) {}

    record ScanResultDto(String phenomena, Object entity, int id, int meta) {}

    // ---------------------------------------------------------------- class access

    /**
     * The 1.7.10 Thaumcraft legacy mod, resolved by Minecraft version: with TC6 also installed
     * two legacy mods share the {@code thaumcraft} id and registry namespace, and
     * {@code LegacyApi.classOf("thaumcraft", ...)} would be ambiguous.
     */
    static org.kylepitcock.legacyconnector.api.LegacyMod mod() {
        for (var mod : LegacyApi.mods(org.kylepitcock.legacyconnector.api.LegacyVersion.V1_7_10)) {
            if (mod.legacyId().equalsIgnoreCase("thaumcraft") || mod.id().equals("thaumcraft")) return mod;
        }
        return null;
    }

    static boolean present() {
        var mod = mod();
        return mod != null && !mod.failed() && mod.classOf("thaumcraft.api.ThaumcraftApi").isPresent();
    }

    static Class<?> cls(String name) {
        var mod = mod();
        if (mod == null) return null;
        // TC4 keeps its original binary names under LC (the 1.12.2 copy is relocated);
        // accept the name-based result only from the TC4 module (thaumcraft_l1710).
        Object instance = mod.instance().orElse(null);
        if (instance != null) {
            String moduleName = instance.getClass().getModule().getName();
            try {
                Class<?> resolved = Class.forName(name, false, instance.getClass().getClassLoader());
                if (moduleName.equals(resolved.getModule().getName())) return resolved;
            } catch (ClassNotFoundException | LinkageError ignored) {
            }
        }
        return mod.classOf(name).orElse(null);
    }

    /**
     * Reflective access that never throws: addon code reached through
     * LegacyAccess can fail at load time (e.g. Automagy's
     * ModResearchItem.isConcealed dereferences Minecraft.thePlayer, null
     * during loading). A failure yields null (callers use defaults) and is
     * logged once per class+member, so one addon entry cannot abort the
     * whole harvest.
     */
    private static Object get(Object target, String field) {
        if (target == null) return null;
        try {
            return LegacyAccess.getField(target, field);
        } catch (Throwable t) {
            logAccessFailure(target, field, t);
            return null;
        }
    }

    private static void logAccessFailure(Object target, String member, Throwable t) {
        String cls = target.getClass().getName();
        Mappings.logOnce("tc4access:" + cls + ":" + member,
                "TC4 reflective access {}.{} failed ({}); using default value",
                cls, member, t.toString());
    }

    private static Object getStatic(String cls, String field) {
        Class<?> c = cls(cls);
        return c == null ? null : LegacyAccess.getStatic(c, field);
    }

    private static Object call(Object target, String method, Object... args) {
        if (target == null) return null;
        try {
            return LegacyAccess.invoke(target, method, args);
        } catch (Throwable t) {
            logAccessFailure(target, method, t);
            return null;
        }
    }

    private static Object callStatic(String cls, String method, Object... args) {
        Class<?> c = cls(cls);
        return c == null ? null : LegacyAccess.invokeStatic(c, method, args);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static int integer(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static boolean bool(Object value) {
        return value instanceof Boolean b && b;
    }

    private static float floating(Object value, float fallback) {
        return value instanceof Number n ? n.floatValue() : fallback;
    }

    private static String[] stringArray(Object value) {
        if (value instanceof String[] arr) return arr;
        if (value instanceof Object[] arr) {
            String[] out = new String[arr.length];
            for (int i = 0; i < arr.length; i++) out[i] = str(arr[i]);
            return out;
        }
        return null;
    }

    /** AspectList (legacy) -> tag -> amount. */
    static Map<String, Integer> aspectMap(Object aspectList) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (aspectList == null) return out;
        Object map = get(aspectList, "aspects");
        if (map instanceof Map<?, ?> entries) {
            for (Map.Entry<?, ?> e : entries.entrySet()) {
                String tag = aspectTag(e.getKey());
                if (tag != null) out.put(tag, integer(e.getValue(), 0));
            }
        }
        return out;
    }

    static String aspectTag(Object aspect) {
        return aspect == null ? null : str(get(aspect, "tag"));
    }

    /** Legacy Aspect object for a tag, or null. */
    static Object aspect(String tag) {
        return callStatic("thaumcraft.api.aspects.Aspect", "getAspect", tag);
    }

    /**
     * Legacy Aspect for a Thaumaturge aspect, creating a mirror aspect (registered
     * into TC4's aspect map by its constructor) for Thaumaturge-only tags.
     */
    static Object mirrorAspect(com.leclowndu93150.thaumaturge.api.aspect.IAspect value) {
        if (value == null) return null;
        String tag = value.tag().equals("praemunio") ? "tutamen" : value.tag();
        Object existing = aspect(tag);
        if (existing != null) return existing;
        Class<?> aspectClass = cls("thaumcraft.api.aspects.Aspect");
        if (aspectClass == null) return null;
        Object[] components = value.components().stream()
                .map(h -> mirrorAspect(h.value())).toArray();
        Object texture = null;
        try {
            Class<?> rl = Class.forName("legacyconnector.v1_7_10.net.minecraft.util.ResourceLocation");
            texture = LegacyAccess.newInstance(rl, value.texture().toString());
        } catch (Throwable t) {
            LOG.warn("Could not build aspect texture location", t);
        }
        return LegacyAccess.newInstance(aspectClass, tag, value.color(),
                components.length == 0 ? null : components, texture, value.blend());
    }

    /** New legacy AspectList from a tag->amount map. */
    static Object aspectList(Map<String, Integer> aspects) {
        Class<?> listClass = cls("thaumcraft.api.aspects.AspectList");
        if (listClass == null) return null;
        Object list = LegacyAccess.newInstance(listClass);
        for (Map.Entry<String, Integer> e : aspects.entrySet()) {
            Object aspect = aspect(e.getKey());
            if (aspect != null) LegacyAccess.invoke(list, "add", aspect, e.getValue());
        }
        return list;
    }

    // ---------------------------------------------------------------- harvest reads

    static Map<String, AspectDto> aspects() {
        Map<String, AspectDto> out = new LinkedHashMap<>();
        Object map = getStatic("thaumcraft.api.aspects.Aspect", "aspects");
        if (!(map instanceof Map<?, ?> entries)) return out;
        for (Map.Entry<?, ?> e : entries.entrySet()) {
          try {
            Object aspect = e.getValue();
            String tag = aspectTag(aspect);
            if (tag == null) continue;
            List<String> components = new ArrayList<>();
            Object comps = get(aspect, "components");
            if (comps instanceof Object[] arr) {
                for (Object c : arr) {
                    String t = aspectTag(c);
                    if (t != null) components.add(t);
                }
            }
            out.put(tag, new AspectDto(tag, integer(get(aspect, "color"), 0), components,
                    str(get(aspect, "image")), integer(get(aspect, "blend"), 771), str(get(aspect, "chatcolor"))));
          } catch (Throwable t) {
            LOG.warn("TC4 aspect {} could not be harvested; skipping it", e.getKey(), t);
          }
        }
        return out;
    }

    static List<CategoryDto> categories() {
        List<CategoryDto> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.research.ResearchCategories", "researchCategories");
        if (!(map instanceof Map<?, ?> entries)) return out;
        for (Map.Entry<?, ?> e : entries.entrySet()) {
            String tab = str(e.getKey());
            Object list = e.getValue();
            List<ResearchDto> research = new ArrayList<>();
            Object researchMap = get(list, "research");
            if (researchMap instanceof Map<?, ?> researchEntries) {
                for (Object item : researchEntries.values()) {
                    try {
                        ResearchDto dto = research(item);
                        if (dto != null) research.add(dto);
                    } catch (Throwable t) {
                        LOG.warn("TC4 research entry {} in tab {} could not be harvested; skipping it",
                                item == null ? "null" : item.getClass().getName(), tab, t);
                    }
                }
            }
            out.add(new CategoryDto(tab, str(get(list, "icon")), str(get(list, "background")), research));
        }
        return out;
    }

    private static ResearchDto research(Object item) {
        if (item == null) return null;
        List<PageDto> pages = new ArrayList<>();
        Object pageArray = call(item, "getPages");
        if (pageArray instanceof Object[] arr) {
            for (Object page : arr) {
                if (page == null) continue;
                Object type = get(page, "type");
                pages.add(new PageDto(type == null ? "TEXT" : type.toString(),
                        str(get(page, "text")), str(get(page, "image")), get(page, "recipe")));
            }
        }
        List<ItemStack> itemTriggers = new ArrayList<>();
        Object triggers = call(item, "getItemTriggers");
        if (triggers instanceof Object[] arr) {
            for (Object t : arr) if (t instanceof ItemStack stack) itemTriggers.add(stack);
        }
        List<String> aspectTriggers = new ArrayList<>();
        Object aTriggers = call(item, "getAspectTriggers");
        if (aTriggers instanceof Object[] arr) {
            for (Object t : arr) {
                String tag = aspectTag(t);
                if (tag != null) aspectTriggers.add(tag);
            }
        }
        Object iconItem = get(item, "icon_item");
        return new ResearchDto(
                str(get(item, "key")), str(get(item, "category")), aspectMap(get(item, "tags")),
                stringArray(get(item, "parents")), stringArray(get(item, "parentsHidden")),
                stringArray(get(item, "siblings")),
                integer(get(item, "displayColumn"), 0), integer(get(item, "displayRow"), 0),
                integer(call(item, "getComplexity"), 1),
                bool(call(item, "isSpecial")), bool(call(item, "isSecondary")), bool(call(item, "isRound")),
                bool(call(item, "isStub")), bool(call(item, "isVirtual")), bool(call(item, "isConcealed")),
                bool(call(item, "isHidden")), bool(call(item, "isLost")), bool(call(item, "isAutoUnlock")),
                iconItem instanceof ItemStack stack ? stack : null,
                str(get(item, "icon_resource")),
                pages, itemTriggers, stringArray(call(item, "getEntityTriggers")), aspectTriggers,
                aspectTag(call(item, "getResearchPrimaryTag")));
    }

    /** Legacy furnace recipes as [input, output] pairs, in FurnaceRecipes map order. */
    static List<ItemStack[]> smeltingPairs() {
        List<ItemStack[]> out = new ArrayList<>();
        try {
            Object map = legacyconnector.v1_7_10.net.minecraft.item.crafting.FurnaceRecipes.smelting().getSmeltingList();
            if (map instanceof Map<?, ?> entries) {
                for (Map.Entry<?, ?> e : entries.entrySet()) {
                    if (e.getKey() instanceof ItemStack input && e.getValue() instanceof ItemStack output) {
                        out.add(new ItemStack[] {input, output});
                    }
                }
            }
        } catch (Throwable t) {
            LOG.warn("Could not read legacy smelting recipes", t);
        }
        return out;
    }

    static List<Object> craftingRecipesRaw() {
        Object list = callStatic("thaumcraft.api.ThaumcraftApi", "getCraftingRecipes");
        return list instanceof List<?> l ? new ArrayList<>(l) : List.of();
    }

    static RecipeDto recipe(Object recipe) {
        if (recipe == null) return null;
        try {
            return recipeUnchecked(recipe);
        } catch (Throwable t) {
            LOG.warn("Skipping unharvestable recipe {}: {}", recipe.getClass().getName(), t.toString());
            return null;
        }
    }

    private static RecipeDto recipeUnchecked(Object recipe) {
        if (LegacyAccess.isInstance(recipe, "thaumcraft.api.crafting.ShapedArcaneRecipe")) {
            Object input = call(recipe, "getInput");
            Object[] arr = input instanceof Object[] a ? a : new Object[0];
            return new ShapedDto(stack(get(recipe, "output")), arr,
                    integer(get(recipe, "width"), 1), integer(get(recipe, "height"), 1),
                    aspectMap(call(recipe, "getAspects")), str(call(recipe, "getResearch")));
        }
        if (LegacyAccess.isInstance(recipe, "thaumcraft.api.crafting.ShapelessArcaneRecipe")) {
            Object input = call(recipe, "getInput");
            List<Object> list = input instanceof List<?> l ? new ArrayList<>(l) : List.of();
            return new ShapelessDto(stack(call(recipe, "getRecipeOutput")), list,
                    aspectMap(call(recipe, "getAspects")), str(call(recipe, "getResearch")));
        }
        if (LegacyAccess.isInstance(recipe, "thaumcraft.api.crafting.CrucibleRecipe")) {
            return new CrucibleDto(stack(call(recipe, "getRecipeOutput")), get(recipe, "catalyst"),
                    aspectMap(get(recipe, "aspects")), str(get(recipe, "key")));
        }
        if (LegacyAccess.isInstance(recipe, "thaumcraft.api.crafting.InfusionEnchantmentRecipe")) {
            Object ench = call(recipe, "getEnchantment");
            return new InfusionEnchDto(ench == null ? null : str(call(ench, "getName")),
                    integer(get(recipe, "recipeXP"), 0), stacks(get(recipe, "components")),
                    aspectMap(get(recipe, "aspects")), str(get(recipe, "research")),
                    integer(get(recipe, "instability"), 0));
        }
        if (LegacyAccess.isInstance(recipe, "thaumcraft.api.crafting.InfusionRecipe")) {
            // Field reads, not getters: InfusionRunicAugmentRecipe.getAspects()
            // computes from the (unset) input stack and NPEs at harvest time.
            Object output = get(recipe, "recipeOutput");
            if (!(output instanceof ItemStack) && !(output instanceof Object[])) {
                try {
                    Object computed = call(recipe, "getRecipeOutput");
                    if (computed instanceof ItemStack || computed instanceof Object[]) output = computed;
                } catch (Throwable ignored) {
                    // augment-style recipes compute output from the input; leave as-is
                }
            }
            return new InfusionDto(output, stack(get(recipe, "recipeInput")),
                    stacks(get(recipe, "components")), aspectMap(get(recipe, "aspects")),
                    str(get(recipe, "research")), integer(get(recipe, "instability"), 0));
        }
        return null;
    }

    private static ItemStack stack(Object value) {
        return value instanceof ItemStack stack ? stack : null;
    }

    private static List<ItemStack> stacks(Object value) {
        List<ItemStack> out = new ArrayList<>();
        if (value instanceof Object[] arr) {
            for (Object o : arr) if (o instanceof ItemStack stack) out.add(stack);
        }
        return out;
    }

    static List<ObjectTagDto> objectTags() {
        List<ObjectTagDto> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.ThaumcraftApi", "objectTags");
        Map<List<?>, Map<String, Integer>> byKey = new LinkedHashMap<>();
        if (map instanceof Map<?, ?> entries) {
            for (Map.Entry<?, ?> e : entries.entrySet()) {
                if (e.getKey() instanceof List<?> key && key.size() >= 2) {
                    byKey.put(key, aspectMap(e.getValue()));
                    out.add(new ObjectTagDto(key.get(0), integer(key.get(1), 0), aspectMap(e.getValue())));
                }
            }
        }
        Object grouped = getStatic("thaumcraft.api.ThaumcraftApi", "groupedObjectTags");
        if (grouped instanceof Map<?, ?> entries) {
            for (Map.Entry<?, ?> e : entries.entrySet()) {
                if (e.getKey() instanceof List<?> key && key.size() >= 2
                        && e.getValue() instanceof int[] metas && metas.length > 0) {
                    Map<String, Integer> aspects = byKey.get(List.of(key.get(0), metas[0]));
                    if (aspects != null) out.add(new ObjectTagDto(key.get(0), integer(key.get(1), 0), aspects));
                }
            }
        }
        return out;
    }

    static List<EntityTagDto> entityTags() {
        List<EntityTagDto> out = new ArrayList<>();
        Object list = getStatic("thaumcraft.api.ThaumcraftApi", "scanEntities");
        if (list instanceof List<?> entries) {
            for (Object tags : entries) {
                out.add(new EntityTagDto(str(get(tags, "entityName")), aspectMap(get(tags, "aspects"))));
            }
        }
        return out;
    }

    static int warp(String researchKey) {
        return integer(callStatic("thaumcraft.api.ThaumcraftApi", "getWarp", researchKey), 0);
    }

    static List<WandCapDto> wandCaps() {
        List<WandCapDto> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.wands.WandCap", "caps");
        if (map instanceof Map<?, ?> entries) {
            for (Object cap : entries.values()) {
                List<String> special = new ArrayList<>();
                Object specialList = call(cap, "getSpecialCostModifierAspects");
                if (specialList instanceof List<?> list) {
                    for (Object a : list) {
                        String tag = aspectTag(a);
                        if (tag != null) special.add(tag);
                    }
                }
                out.add(new WandCapDto(str(call(cap, "getTag")), floating(call(cap, "getBaseCostModifier"), 1.0f),
                        special, floating(call(cap, "getSpecialCostModifier"), 1.0f),
                        stack(call(cap, "getItem")), integer(call(cap, "getCraftCost"), 1),
                        str(call(cap, "getTexture")), str(call(cap, "getResearch"))));
            }
        }
        return out;
    }

    static List<WandRodDto> wandRods() {
        List<WandRodDto> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.wands.WandRod", "rods");
        if (map instanceof Map<?, ?> entries) {
            for (Object rod : entries.values()) {
                boolean staff = LegacyAccess.isInstance(rod, "thaumcraft.api.wands.StaffRod");
                out.add(new WandRodDto(str(call(rod, "getTag")), integer(call(rod, "getCapacity"), 25),
                        stack(call(rod, "getItem")), integer(call(rod, "getCraftCost"), 1),
                        str(call(rod, "getTexture")), bool(call(rod, "isGlowing")), staff,
                        staff && bool(call(rod, "hasRunes")), call(rod, "getOnUpdate"),
                        str(call(rod, "getResearch"))));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- runtime services

    static List<Object> scanHandlers() {
        Object list = getStatic("thaumcraft.api.ThaumcraftApi", "scanEventhandlers");
        return list instanceof List<?> l ? new ArrayList<>(l) : List.of();
    }

    static ScanResultDto scanPhenomena(Object handler, ItemStack stack,
            legacyconnector.v1_7_10.net.minecraft.world.World world,
            legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player) {
        Object result = LegacyAccess.invoke(handler, "scanPhenomena", stack, world, player);
        if (result == null) return null;
        return new ScanResultDto(str(get(result, "phenomena")), get(result, "entity"),
                integer(get(result, "id"), 0), integer(get(result, "meta"), 0));
    }

    static boolean isResearchComplete(String username, String key) {
        return bool(callStatic("thaumcraft.api.ThaumcraftApiHelper", "isResearchComplete", username, key));
    }

    static void completeResearch(String username, String key) {
        callStatic("thaumcraft.common.lib.research.ResearchManager", "completeResearchUnsaved", username, key);
    }

    /** Marks a scanned phenomena complete on the legacy side (ResearchManager). */
    static void completeScannedPhenomena(String username, String phenomena) {
        callStatic("thaumcraft.common.lib.research.ResearchManager", "completeScannedPhenomenaUnsaved", username, phenomena);
    }

    static List<String> researchForPlayer(String username) {
        Object list = callStatic("thaumcraft.common.lib.research.ResearchManager", "getResearchForPlayerSafe", username);
        List<String> out = new ArrayList<>();
        if (list instanceof List<?> entries) for (Object e : entries) out.add(str(e));
        return out;
    }

    static Map<String, Integer> objectAspects(ItemStack stack) {
        return aspectMap(callStatic("thaumcraft.api.ThaumcraftApiHelper", "getObjectAspects", stack));
    }

    static boolean consumeVisFromWand(ItemStack wand,
            legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer player,
            Map<String, Integer> cost, boolean doit, boolean crafting) {
        Object result = callStatic("thaumcraft.api.ThaumcraftApiHelper", "consumeVisFromWand",
                wand, player, aspectList(cost), doit, crafting);
        return bool(result);
    }

    static Object internalMethods() {
        return getStatic("thaumcraft.api.ThaumcraftApi", "internalMethods");
    }

    static void setInternalMethods(Object handler) {
        Class<?> api = cls("thaumcraft.api.ThaumcraftApi");
        if (api != null) LegacyAccess.setStatic(api, "internalMethods", handler);
    }

    static Class<?> internalHandlerInterface() {
        return cls("thaumcraft.api.internal.IInternalMethodHandler");
    }
}
