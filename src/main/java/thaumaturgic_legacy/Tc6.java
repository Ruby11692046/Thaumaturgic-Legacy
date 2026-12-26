package thaumaturgic_legacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyApi;
import org.kylepitcock.legacyconnector.api.LegacyMod;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reflection facade over the real Thaumcraft 6 (1.12.2) running through Legacy Connector.
 * All TC6 access goes through the version-scoped legacy mod handle: with TC4 also installed,
 * two legacy mods share the {@code thaumcraft} id and registry namespace.
 */
final class Tc6 {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private Tc6() {}

    // ---------------------------------------------------------------- DTOs

    record AspectAmount(String tag, int amount) {}

    record AspectDef(String tag, List<String> components, int color, String image) {}

    record Category6(String key, String researchKey, String icon, String background,
                     String background2, List<AspectAmount> formula) {}

    record Knowledge6(String type, String category, int amount) {}

    /** A TC6 item reference: legacy stack, ore-dictionary name, or raw id string. */
    record ItemRef(Object legacyStack, String oreName, String rawId, int data, int count, String nbt) {
        static ItemRef ofStack(Object stack, int count) {
            return new ItemRef(stack, null, null, stackMeta(stack), count, stackNbt(stack));
        }

        static ItemRef ofOre(String ore, int count) {
            return new ItemRef(null, ore, null, 0, count, null);
        }

        static ItemRef ofRaw(String id, int data, int count) {
            return new ItemRef(null, null, id, data, count, null);
        }
    }

    /** A TC6 research icon: legacy item stack (subtype/NBT preserved) or a raw string. */
    record Icon6(Object legacyStack, String raw, int data, String nbt) {
        static Icon6 ofStack(Object stack) {
            return new Icon6(stack, null, stackMeta(stack), stackNbt(stack));
        }

        static Icon6 ofRaw(String raw) {
            return new Icon6(null, raw, 0, null);
        }

        String describe() {
            if (raw != null) return raw;
            ResourceLocation id = Mappings6.modernItemId6(legacyStack);
            return "item:" + id + ";meta=" + data + (nbt == null ? "" : ";nbt=" + nbt);
        }
    }

    record Stage6(String text, List<String> recipes, List<ItemRef> obtain, List<ItemRef> craft,
                  List<Knowledge6> know, List<String> research, int warp) {}

    record Addendum6(String text, List<String> recipes, List<String> research) {}

    record Entry6(String key, String name, String category, List<Icon6> icons, List<String> parents,
                  List<String> siblings, int column, int row, List<String> meta, List<Stage6> stages,
                  List<Addendum6> addenda, List<ItemRef> rewardItems, List<Knowledge6> rewardKnow,
                  String ownerNamespace) {}

    record Ingredient6(List<ItemRef> alternatives) {}

    /**
     * {@code forgeRegistry} marks arcane recipes harvested from the Forge recipe
     * registry: ThaumcraftApi.addArcaneCraftingRecipe registers there only, never
     * in the getCraftingRecipes map (infusion/crucible), so JSON-factory arcane
     * recipes exist solely in the registry. Their converted form replaces Legacy
     * Connector's {@code _code} plain-crafting emission at the same id.
     */
    record Recipe6(String id, String kind, String research, ItemRef output, int vis,
                   List<AspectAmount> crystals, List<AspectAmount> aspects, int instability,
                   List<Ingredient6> ingredients, int width, int height, Ingredient6 catalyst,
                   Ingredient6 sourceInput, List<Ingredient6> components, String skipReason,
                   boolean forgeRegistry, String enchantment) {
        static Recipe6 skipped(String id, String kind, String research, String reason) {
            return new Recipe6(id, kind, research, null, 0, List.of(), List.of(), 0,
                    List.of(), 0, 0, null, null, List.of(), reason, false, null);
        }
    }

    /**
     * A non-arcane Forge-registry recipe. {@code lcDisplayable} marks the exact
     * vanilla classes Legacy Connector re-emits as modern Shaped/ShapelessRecipe
     * subclasses at {@code <mod>:<name>_code}; {@code familyDisplayable} also
     * covers the ore-dictionary subclasses, which LC wraps as custom recipes, so
     * the bridge re-emits those itself for Thaumonomicon stage display.
     */
    record VanillaRecipe6(String id, ItemRef output, List<Ingredient6> ingredients, int width,
                          int height, boolean shaped, boolean lcDisplayable, boolean familyDisplayable) {}

    record Smelting6(ItemRef input, ItemRef output, float xp) {}

    record Scan6(String researchKey, String kind, Object legacyStack, String entityClass,
                 List<String> blockIds, String aspectTag, List<String> oreNames, boolean inherited) {}

    record EntityTag6(String entityName, List<AspectAmount> aspects) {}

    // ---------------------------------------------------------------- class access

    static LegacyMod mod() {
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_12_2)) {
            if (mod.legacyId().equalsIgnoreCase("thaumcraft") || mod.id().equals("thaumcraft")) return mod;
        }
        return null;
    }

    static boolean present() {
        LegacyMod mod = mod();
        return mod != null && !mod.failed() && mod.classOf("thaumcraft.api.ThaumcraftApi").isPresent();
    }

    private static Class<?> researchEntryClass;
    private static boolean surfaceProbed;

    /**
     * True when the TC6 (1.12.2) research surface resolved verifiably: the
     * {@code ResearchEntry} class (which exists only in TC6; TC4 has
     * {@code ResearchItem}) loaded with its TC6 method surface. Under
     * side-by-side loading, LC relocates colliding 1.12.2 packages and may
     * merge shared API packages into a shared-apis gamelibrary, so a bare
     * name/module check can silently yield TC4's {@code ResearchCategories}
     * (whose map holds {@code ResearchItem}s and harvests as 0 entries).
     * Every TC6 class resolution is anchored to this probe instead.
     */
    static boolean surfaceOk() {
        return researchEntryClass() != null;
    }

    private static Class<?> researchEntryClass() {
        if (surfaceProbed) return researchEntryClass;
        surfaceProbed = true;
        Class<?> resolved = resolveRaw("thaumcraft.api.research.ResearchEntry");
        if (resolved != null && hasMethod(resolved, "getStages") && hasMethod(resolved, "getKey")
                && hasMethod(resolved, "getCategory")) {
            researchEntryClass = resolved;
            LOG.info("TC6 research surface verified: {} (loader {}, module {})",
                    resolved.getName(), resolved.getClassLoader(), resolved.getModule().getName());
        } else {
            LOG.error("TC6 research surface could not be verified (ResearchEntry unresolved or wrong "
                    + "surface); TC6 harvest/conversion will be skipped rather than reading TC4 classes");
        }
        return researchEntryClass;
    }

    private static boolean hasMethod(Class<?> cls, String method) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                c.getDeclaredMethod(method);
                return true;
            } catch (NoSuchMethodException ignored) {
                // keep walking
            }
        }
        return false;
    }

    /**
     * TC4's (1.7.10) class of the same original name, or null. LC's class map
     * can return the shared TC6 class for a TC4 lookup when TC4 has no such
     * class (e.g. capabilities), so a candidate only counts as TC4's when it
     * actually lives in TC4's module/classloader.
     */
    private static Class<?> tc4Class(String name) {
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_7_10)) {
            if (mod.legacyId().equalsIgnoreCase("thaumcraft") || mod.id().equals("thaumcraft")
                    || mod.id().startsWith("thaumcraft_")) {
                Class<?> candidate = mod.classOf(name).orElse(null);
                if (candidate == null) return null;
                Object instance = mod.instance().orElse(null);
                if (instance == null) return candidate;
                Class<?> instanceClass = instance.getClass();
                // Note: all legacy mods share one TransformingClassLoader, so
                // only the module (or a 1.7.10 relocation prefix) identifies
                // TC4-owned classes.
                boolean tc4Owned = candidate.getModule() == instanceClass.getModule()
                        || candidate.getName().startsWith("legacyconnector.v1_7_10.")
                        || candidate.getName().startsWith("legacyconnector_relocated.v1_7_10.");
                return tc4Owned ? candidate : null;
            }
        }
        return null;
    }

    private static Class<?> resolveRaw(String name) {
        LegacyMod mod = mod();
        if (mod == null) return null;
        Class<?> tc4 = tc4Class(name);
        Object instance = mod.instance().orElse(null);
        List<ClassLoader> loaders = new ArrayList<>();
        if (instance != null) loaders.add(instance.getClass().getClassLoader());
        loaders.add(Tc6.class.getClassLoader());
        loaders.add(Thread.currentThread().getContextClassLoader());
        // Legacy Connector relocates 1.12.2 classes whose packages collide with
        // the 1.7.10 copy to legacyconnector_relocated.v1_12_2.*; Minecraft/Forge
        // classes live under legacyconnector.v1_12_2.*. The relocated names are
        // version-definitive. The original name is tried last and rejected when
        // it resolves to TC4's class object.
        for (String candidate : List.of(
                "legacyconnector_relocated.v1_12_2." + name,
                "legacyconnector.v1_12_2." + name,
                name)) {
            for (ClassLoader loader : loaders) {
                Class<?> resolved = loadClass(loader, candidate);
                if (resolved != null && resolved != tc4) return resolved;
            }
            Class<?> viaApi = mod.classOf(candidate).orElse(null);
            if (viaApi != null && viaApi != tc4) return viaApi;
        }
        return null;
    }

    private static final Map<String, Class<?>> classCache = new java.util.HashMap<>();

    static Class<?> cls(String name) {
        if (classCache.containsKey(name)) return classCache.get(name);
        Class<?> probe = researchEntryClass();
        if (probe == null) return null;
        Class<?> resolved = resolveRaw(name);
        if (resolved == null) {
            classCache.put(name, null);
            LOG.warn("TC6 class {} could not be resolved on the verified TC6 surface", name);
            return null;
        }
        boolean sameSurface = resolved.getClassLoader() == probe.getClassLoader()
                || resolved.getModule() == probe.getModule()
                || resolved.getName().startsWith("legacyconnector_relocated.v1_12_2.")
                || resolved.getName().startsWith("legacyconnector.v1_12_2.");
        if (!sameSurface) {
            LOG.error("TC6 class {} resolved to {} outside the verified TC6 surface (loader {}, module {}); "
                    + "refusing to use it", name, resolved.getName(),
                    resolved.getClassLoader(), resolved.getModule().getName());
            classCache.put(name, null);
            return null;
        }
        classCache.put(name, resolved);
        return resolved;
    }

    /** TC6 research category object by key, via the researchCategories map. */
    static Object researchCategory(String categoryKey) {
        Object map = getStatic("thaumcraft.api.research.ResearchCategories", "researchCategories");
        return map instanceof Map<?, ?> categories ? categories.get(categoryKey) : null;
    }

    /** TC6 research entry object by key, via the researchCategories map. */
    static Object researchEntry(String key) {
        Object map = getStatic("thaumcraft.api.research.ResearchCategories", "researchCategories");
        if (!(map instanceof Map<?, ?> categories)) return null;
        for (Object category : categories.values()) {
            Object research = get(category, "research");
            if (!(research instanceof Map<?, ?> entries)) continue;
            Object direct = entries.get(key);
            if (direct != null) return direct;
            for (Object entry : entries.values()) {
                if (key.equals(str(call(entry, "getKey")))) return entry;
            }
        }
        return null;
    }

    private static Class<?> loadClass(ClassLoader loader, String name) {
        if (loader == null) return null;
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            Mappings.logOnce("tc6load:" + name + ":" + loader,
                    "TC6 class candidate {} via {} failed: {}", name, loader, e.toString());
            return null;
        }
    }

    /** Strips LC relocation prefixes so binary-name comparisons match original names. */
    static String normalizeClassName(String name) {
        if (name.startsWith("legacyconnector_relocated.v1_12_2.")) {
            return name.substring("legacyconnector_relocated.v1_12_2.".length());
        }
        if (name.startsWith("legacyconnector.v1_12_2.")) {
            return name.substring("legacyconnector.v1_12_2.".length());
        }
        return name;
    }

    /** Namespaces of all 1.12.2 legacy mods (modern registry namespaces). */
    static List<String> legacyNamespaces() {
        List<String> out = new ArrayList<>();
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_12_2)) {
            if (!mod.failed()) out.add(mod.id());
        }
        return out;
    }

    // ---------------------------------------------------------------- small helpers

    static Object call(Object target, String method, Object... args) {
        if (target == null) return null;
        try {
            return LegacyAccess.invoke(target, method, args);
        } catch (Throwable e) {
            LOG.warn("TC6 call {} failed on {}", method, target.getClass().getName(), e);
            return null;
        }
    }

    private static Object callStatic(String cls, String method, Object... args) {
        Class<?> c = cls(cls);
        if (c == null) return null;
        try {
            return LegacyAccess.invokeStatic(c, method, args);
        } catch (Throwable e) {
            LOG.warn("TC6 static call {}.{} failed", cls, method, e);
            return null;
        }
    }

    private static Object get(Object target, String field) {
        if (target == null) return null;
        try {
            return LegacyAccess.getField(target, field);
        } catch (Throwable e) {
            Mappings.logOnce("tc6get:" + target.getClass().getName() + ":" + field,
                    "TC6 field access {}.{} failed ({}); using default value",
                    target.getClass().getName(), field, e.toString());
            return null;
        }
    }

    private static Object getStatic(String cls, String field) {
        Class<?> c = cls(cls);
        if (c == null) return null;
        try {
            return LegacyAccess.getStatic(c, field);
        } catch (Throwable e) {
            return null;
        }
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static int integer(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static List<String> stringList(Object value) {
        List<String> out = new ArrayList<>();
        if (value instanceof Object[] array) {
            for (Object o : array) if (o != null) out.add(o.toString());
        } else if (value instanceof Iterable<?> iterable) {
            for (Object o : iterable) if (o != null) out.add(o.toString());
        } else if (value != null) {
            out.add(value.toString());
        }
        return out;
    }

    private static String aspectTag(Object aspect) {
        if (aspect == null) return null;
        Object tag = call(aspect, "getTag");
        return tag == null ? null : tag.toString().toLowerCase(java.util.Locale.ROOT);
    }

    static List<AspectAmount> aspectAmounts(Object aspectList) {
        List<AspectAmount> out = new ArrayList<>();
        if (aspectList == null) return out;
        Object aspects = call(aspectList, "getAspects");
        if (aspects instanceof Object[] array) {
            for (Object aspect : array) {
                String tag = aspectTag(aspect);
                if (tag != null) out.add(new AspectAmount(tag, Math.max(1, integer(call(aspectList, "getAmount", aspect), 1))));
            }
        }
        return out;
    }

    static Object aspectList(List<AspectAmount> amounts) {
        Class<?> listCls = cls("thaumcraft.api.aspects.AspectList");
        Class<?> aspectCls = cls("thaumcraft.api.aspects.Aspect");
        if (listCls == null || aspectCls == null) return null;
        Object list = LegacyAccess.newInstance(listCls);
        for (AspectAmount amount : amounts) {
            Object aspect = LegacyAccess.invokeStatic(aspectCls, "getAspect", amount.tag());
            if (aspect != null) LegacyAccess.invoke(list, "add", aspect, amount.amount());
        }
        return list;
    }

    private static int stackCount(Object legacyStack) {
        Object count = call(legacyStack, "getCount");
        if (count == null) count = get(legacyStack, "stackSize");
        return Math.max(1, integer(count, 1));
    }

    static int stackMeta(Object legacyStack) {
        Object meta = call(legacyStack, "getMetadata");
        if (meta == null) meta = call(legacyStack, "getItemDamage");
        return integer(meta, 0);
    }

    static String stackNbt(Object legacyStack) {
        Object tag = call(legacyStack, "getTagCompound");
        return tag == null ? null : tag.toString();
    }

    static String stackRegistryName(Object legacyStack) {
        Object item = call(legacyStack, "getItem");
        Object name = call(item, "getRegistryName");
        return name == null ? null : name.toString();
    }

    static String stackUnlocalizedName(Object legacyStack) {
        Object name = call(legacyStack, "getUnlocalizedName");
        return name == null ? null : name.toString();
    }

    private static boolean isLegacyStack(Object value) {
        return value != null && LegacyAccess.isInstance(value, "legacyconnector.v1_12_2.net.minecraft.item.ItemStack");
    }

    private static ItemRef itemRef(Object value) {
        if (value == null) return null;
        if (isLegacyStack(value)) return ItemRef.ofStack(value, stackCount(value));
        if (value instanceof String s) {
            String trimmed = s.trim();
            if (trimmed.startsWith("oredict:")) return ItemRef.ofOre(trimmed.substring("oredict:".length()), 1);
            String[] parts = trimmed.split(";");
            int data = parts.length > 1 ? parseInt(parts[1], 0) : 0;
            int count = parts.length > 2 ? parseInt(parts[2], 1) : 1;
            if (parts[0].contains(":")) return ItemRef.ofRaw(parts[0], data, count);
            return ItemRef.ofOre(parts[0], count);
        }
        if (value instanceof Object[] array && array.length > 0) {
            ItemRef base = itemRef(array[0]);
            if (base != null && array.length > 1 && array[1] instanceof Number n) {
                return new ItemRef(base.legacyStack(), base.oreName(), base.rawId(), base.data(), n.intValue(), base.nbt());
            }
            return base;
        }
        return ItemRef.ofRaw(value.toString(), 0, 1);
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static List<ItemRef> itemRefs(Object value) {
        List<ItemRef> out = new ArrayList<>();
        if (value instanceof Object[] array) {
            for (Object o : array) {
                ItemRef ref = itemRef(o);
                if (ref != null) out.add(ref);
            }
        } else if (value instanceof Iterable<?> iterable) {
            for (Object o : iterable) {
                ItemRef ref = itemRef(o);
                if (ref != null) out.add(ref);
            }
        } else if (value != null) {
            ItemRef ref = itemRef(value);
            if (ref != null) out.add(ref);
        }
        return out;
    }

    private static List<Knowledge6> knowledgeList(Object value) {
        List<Knowledge6> out = new ArrayList<>();
        if (value instanceof Object[] array) {
            for (Object o : array) {
                if (o == null) continue;
                Object type = get(o, "type");
                Object category = get(o, "category");
                String categoryKey = category == null ? null : str(get(category, "key"));
                out.add(new Knowledge6(type == null ? "OBSERVATION" : type.toString(), categoryKey,
                        Math.max(1, integer(get(o, "amount"), 1))));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- aspects

    static List<AspectDef> aspects() {
        List<AspectDef> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.aspects.Aspect", "aspects");
        if (map instanceof Map<?, ?> aspects) {
            for (Object aspect : aspects.values()) {
                String tag = aspectTag(aspect);
                if (tag == null) continue;
                List<String> components = new ArrayList<>();
                Object comps = get(aspect, "components");
                if (comps instanceof Object[] array) {
                    for (Object c : array) {
                        String ct = aspectTag(c);
                        if (ct != null) components.add(ct);
                    }
                }
                String image = str(get(aspect, "image"));
                if (image == null) image = str(call(aspect, "getImage"));
                out.add(new AspectDef(tag, components, integer(call(aspect, "getColor"), 0xFFFFFF), image));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- research

    static List<Category6> categories() {
        List<Category6> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.research.ResearchCategories", "researchCategories");
        if (map instanceof Map<?, ?> categories) {
            for (Map.Entry<?, ?> e : categories.entrySet()) {
                Object category = e.getValue();
                out.add(new Category6(str(e.getKey()), str(get(category, "researchKey")),
                        str(get(category, "icon")), str(get(category, "background")),
                        str(get(category, "background2")), aspectAmounts(get(category, "formula"))));
            }
        }
        return out;
    }

    static List<Entry6> entries() {
        List<Entry6> out = new ArrayList<>();
        Object map = getStatic("thaumcraft.api.research.ResearchCategories", "researchCategories");
        if (!(map instanceof Map<?, ?> categories)) return out;
        for (Object categoryObj : categories.values()) {
            Object research = get(categoryObj, "research");
            if (!(research instanceof Map<?, ?> researchMap)) continue;
            for (Object entryObj : researchMap.values()) {
                if (entryObj != null && !hasMethod(entryObj.getClass(), "getStages")) {
                    LOG.error("TC6 research map holds {} instead of TC6 ResearchEntry objects; "
                            + "refusing to harvest the wrong version's research surface",
                            entryObj.getClass().getName());
                    return List.of();
                }
                Entry6 entry;
                try {
                    entry = convertEntry(entryObj);
                } catch (Throwable t) {
                    LOG.warn("TC6 research entry {} could not be harvested; skipping it",
                            entryObj == null ? "null" : entryObj.getClass().getName(), t);
                    continue;
                }
                if (entry != null) out.add(entry);
            }
        }
        return out;
    }

    private static Entry6 convertEntry(Object entry) {
        String key = str(call(entry, "getKey"));
        if (key == null) return null;
        List<Icon6> icons = new ArrayList<>();
        Object iconArray = call(entry, "getIcons");
        if (iconArray instanceof Object[] array) {
            for (Object icon : array) {
                if (icon == null) continue;
                if (isLegacyStack(icon)) icons.add(Icon6.ofStack(icon));
                else icons.add(Icon6.ofRaw(icon.toString()));
            }
        }
        List<String> meta = new ArrayList<>();
        Object metaArray = call(entry, "getMeta");
        if (metaArray instanceof Object[] array) {
            for (Object m : array) if (m != null) meta.add(m.toString());
        }
        List<Stage6> stages = new ArrayList<>();
        Object stageArray = call(entry, "getStages");
        if (stageArray instanceof Object[] array) {
            for (Object stage : array) {
                if (stage == null) continue;
                stages.add(new Stage6(str(call(stage, "getText")), stringList(call(stage, "getRecipes")),
                        itemRefs(call(stage, "getObtain")), itemRefs(call(stage, "getCraft")),
                        knowledgeList(call(stage, "getKnow")), stringList(call(stage, "getResearch")),
                        integer(call(stage, "getWarp"), 0)));
            }
        }
        List<Addendum6> addenda = new ArrayList<>();
        Object addendaArray = call(entry, "getAddenda");
        if (addendaArray instanceof Object[] array) {
            for (Object addendum : array) {
                if (addendum == null) continue;
                addenda.add(new Addendum6(str(call(addendum, "getText")),
                        stringList(call(addendum, "getRecipes")), stringList(call(addendum, "getResearch"))));
            }
        }
        String category = str(call(entry, "getCategory"));
        String owner = "thaumcraft";
        String name = str(call(entry, "getName"));
        if (name != null && name.startsWith("research.") && category != null
                && Mappings6.coreCategory6(category) == null) {
            // Addon categories share the research.* lang space; owner namespace is resolved
            // by the converter from category ownership. Default stays thaumcraft here.
            owner = "thaumcraft";
        }
        return new Entry6(key, name, category, icons, stringList(call(entry, "getParents")),
                stringList(call(entry, "getSiblings")), integer(call(entry, "getDisplayColumn"), 0),
                integer(call(entry, "getDisplayRow"), 0), meta, stages, addenda,
                itemRefs(call(entry, "getRewardItem")), knowledgeList(call(entry, "getRewardKnow")), owner);
    }

    // ---------------------------------------------------------------- recipes

    private static Ingredient6 ingredient(Object ingredient) {
        if (ingredient == null) return new Ingredient6(List.of());
        List<ItemRef> alternatives = new ArrayList<>();
        Object stacks = call(ingredient, "getMatchingStacks");
        if (stacks instanceof Object[] array) {
            for (Object stack : array) {
                if (isLegacyStack(stack)) alternatives.add(ItemRef.ofStack(stack, 1));
            }
        }
        if (alternatives.isEmpty() && isLegacyStack(ingredient)) {
            alternatives.add(ItemRef.ofStack(ingredient, 1));
        }
        return new Ingredient6(alternatives);
    }

    private static List<Ingredient6> ingredients(Object value) {
        List<Ingredient6> out = new ArrayList<>();
        if (value instanceof Iterable<?> iterable) {
            for (Object o : iterable) out.add(ingredient(o));
        } else if (value instanceof Object[] array) {
            for (Object o : array) out.add(ingredient(o));
        }
        return out;
    }

    private static boolean isInstance(Object value, String className) {
        if (value == null) return false;
        String wanted = normalizeClassName(className);
        for (Class<?> c = value.getClass(); c != null; c = c.getSuperclass()) {
            if (normalizeClassName(c.getName()).equals(wanted) || implementsInterface(c, wanted)) return true;
        }
        return false;
    }

    private static boolean implementsInterface(Class<?> c, String wanted) {
        for (Class<?> i : c.getInterfaces()) {
            if (normalizeClassName(i.getName()).equals(wanted) || implementsInterface(i, wanted)) return true;
        }
        return false;
    }

    private static int recipeWidth(Object recipe) {
        int width = integer(call(recipe, "getWidth"), 0);
        return width > 0 ? width : integer(call(recipe, "getRecipeWidth"), 0);
    }

    private static int recipeHeight(Object recipe) {
        int height = integer(call(recipe, "getHeight"), 0);
        return height > 0 ? height : integer(call(recipe, "getRecipeHeight"), 0);
    }

    private static Recipe6 arcaneRecipe(String id, Object recipe, boolean forgeRegistry) {
        String research = str(call(recipe, "getResearch"));
        Object output = call(recipe, "getRecipeOutput");
        if (isInstance(recipe, "thaumcraft.api.crafting.ShapedArcaneRecipe")) {
            return new Recipe6(id, "arcane_shaped", research,
                    ItemRef.ofStack(output, stackCount(output)),
                    integer(call(recipe, "getVis"), 0), aspectAmounts(call(recipe, "getCrystals")),
                    List.of(), 0, ingredients(call(recipe, "getIngredients")),
                    recipeWidth(recipe), recipeHeight(recipe),
                    null, null, List.of(), null, forgeRegistry, null);
        }
        if (isInstance(recipe, "thaumcraft.api.crafting.ShapelessArcaneRecipe")) {
            return new Recipe6(id, "arcane_shapeless", research,
                    ItemRef.ofStack(output, stackCount(output)),
                    integer(call(recipe, "getVis"), 0), aspectAmounts(call(recipe, "getCrystals")),
                    List.of(), 0, ingredients(call(recipe, "getIngredients")), 0, 0,
                    null, null, List.of(), null, forgeRegistry, null);
        }
        return null;
    }

    /**
     * TC6 infusion outputs: an ItemStack; an Object[] of {ItemStack, NBTTagCompound}
     * (extra NBT merged into the output) or {NBTTagCompound} (NBT applied to the
     * catalyst, encoded as an ItemRef with only nbt set); or null for infusion
     * enchantment recipes, which carry an enchantment instead.
     */
    private static Recipe6 infusionRecipe(String id, String research, Object recipe) {
        Object output = call(recipe, "getRecipeOutput");
        List<AspectAmount> aspects = aspectAmounts(call(recipe, "getAspects"));
        int instability = integer(get(recipe, "instability"), 0);
        Ingredient6 input = ingredient(call(recipe, "getRecipeInput"));
        List<Ingredient6> components = ingredients(call(recipe, "getComponents"));
        if (output == null) {
            Object enchantment = call(recipe, "getEnchantment");
            if (enchantment != null) {
                String name = str(call(enchantment, "getRegistryName"));
                if (name == null || name.isBlank()) name = str(call(enchantment, "getName"));
                return new Recipe6(id, "infusion_enchantment", research, null,
                        0, List.of(), aspects, instability, List.of(), 0, 0, null,
                        input, components, null, false, name);
            }
            return Recipe6.skipped(id, "infusion", research, "infusion output is null and no enchantment is present");
        }
        if (isLegacyStack(output)) {
            return new Recipe6(id, "infusion", research, ItemRef.ofStack(output, stackCount(output)),
                    0, List.of(), aspects, instability, List.of(), 0, 0, null,
                    input, components, null, false, null);
        }
        if (output instanceof Object[] array) {
            Object stack = null;
            String compoundSnbt = null;
            for (Object element : array) {
                if (element == null) continue;
                if (stack == null && isLegacyStack(element)) stack = element;
                else if (compoundSnbt == null && element.getClass().getSimpleName().equals("NBTTagCompound")) {
                    compoundSnbt = String.valueOf(element);
                }
            }
            if (stack != null) {
                ItemRef ref = ItemRef.ofStack(stack, stackCount(stack));
                if (compoundSnbt != null) {
                    ref = new ItemRef(ref.legacyStack(), null, null, ref.data(), ref.count(),
                            NbtJson.mergeSnbt(ref.nbt(), compoundSnbt));
                }
                return new Recipe6(id, "infusion", research, ref,
                        0, List.of(), aspects, instability, List.of(), 0, 0, null,
                        input, components, null, false, null);
            }
            if (compoundSnbt != null) {
                ItemRef patch = new ItemRef(null, null, null, 0, 1, compoundSnbt);
                return new Recipe6(id, "infusion", research, patch,
                        0, List.of(), aspects, instability, List.of(), 0, 0, null,
                        input, components, null, false, null);
            }
        }
        return Recipe6.skipped(id, "infusion", research,
                "non-item infusion output: " + output.getClass().getName());
    }

    static List<Recipe6> recipes() {
        List<Recipe6> out = new ArrayList<>();
        java.util.Set<String> harvestedIds = new java.util.HashSet<>();
        Object map = callStatic("thaumcraft.api.ThaumcraftApi", "getCraftingRecipes");
        if (map instanceof Map<?, ?> recipes) {
            for (Map.Entry<?, ?> e : recipes.entrySet()) {
                String id = str(e.getKey());
                Object recipe = e.getValue();
                if (recipe == null) continue;
                harvestedIds.add(id);
                String research = str(call(recipe, "getResearch"));
                try {
                    Recipe6 arcane = arcaneRecipe(id, recipe, false);
                    if (arcane != null) {
                        out.add(arcane);
                    } else if (isInstance(recipe, "thaumcraft.api.crafting.CrucibleRecipe")) {
                        Object output = call(recipe, "getRecipeOutput");
                        out.add(new Recipe6(id, "crucible", research, ItemRef.ofStack(output, stackCount(output)),
                                0, List.of(), aspectAmounts(call(recipe, "getAspects")), 0,
                                List.of(), 0, 0, ingredient(call(recipe, "getCatalyst")), null, List.of(), null, false, null));
                    } else if (isInstance(recipe, "thaumcraft.api.crafting.InfusionRecipe")) {
                        out.add(infusionRecipe(id, research, recipe));
                    } else {
                        out.add(Recipe6.skipped(id, "other", research,
                                "unsupported recipe class " + recipe.getClass().getName()));
                    }
                } catch (RuntimeException ex) {
                    out.add(Recipe6.skipped(id, "other", research, "harvest failed: " + ex.getMessage()));
                }
            }
        }
        // Arcane recipes register only in the Forge recipe registry
        // (addArcaneCraftingRecipe never touches the map above), so harvest
        // IArcaneRecipe entries from there too, deduped by registry id.
        Class<?> registries = cls("net.minecraftforge.fml.common.registry.ForgeRegistries");
        Object recipesRegistry = registries == null ? null : LegacyAccess.getStatic(registries, "RECIPES");
        Object entries = recipesRegistry == null ? null : call(recipesRegistry, "getEntries");
        if (entries instanceof Iterable<?> iterable) {
            for (Object entry : iterable) {
                if (!(entry instanceof Map.Entry<?, ?> mapEntry)) continue;
                Object key = mapEntry.getKey();
                Object recipe = mapEntry.getValue();
                if (key == null || recipe == null) continue;
                if (!isInstance(recipe, "thaumcraft.api.crafting.IArcaneRecipe")) continue;
                String id = key.toString();
                if (!harvestedIds.add(id)) continue;
                String research = str(call(recipe, "getResearch"));
                try {
                    Recipe6 arcane = arcaneRecipe(id, recipe, true);
                    if (arcane != null) {
                        out.add(arcane);
                    } else {
                        out.add(Recipe6.skipped(id, "arcane", research,
                                "unsupported arcane recipe class " + recipe.getClass().getName()));
                    }
                } catch (RuntimeException ex) {
                    out.add(Recipe6.skipped(id, "arcane", research, "harvest failed: " + ex.getMessage()));
                }
            }
        }
        return out;
    }

    static List<VanillaRecipe6> vanillaRecipes() {
        List<VanillaRecipe6> out = new ArrayList<>();
        Class<?> registries = cls("net.minecraftforge.fml.common.registry.ForgeRegistries");
        if (registries == null) return out;
        Object recipesRegistry = LegacyAccess.getStatic(registries, "RECIPES");
        if (recipesRegistry == null) return out;
        Object entries = call(recipesRegistry, "getEntries");
        if (!(entries instanceof Iterable<?> iterable)) return out;
        for (Object entry : iterable) {
            if (!(entry instanceof Map.Entry<?, ?> mapEntry)) continue;
            Object key = mapEntry.getKey();
            Object recipe = mapEntry.getValue();
            if (key == null || recipe == null) continue;
            if (isInstance(recipe, "thaumcraft.api.crafting.IArcaneRecipe")) continue; // handled as arcane
            Object output = call(recipe, "getRecipeOutput");
            if (!isLegacyStack(output)) continue;
            boolean exactShaped = isInstance(recipe, "net.minecraft.item.crafting.ShapedRecipes");
            boolean exactShapeless = isInstance(recipe, "net.minecraft.item.crafting.ShapelessRecipes");
            boolean oreShaped = isInstance(recipe, "net.minecraftforge.oredict.ShapedOreRecipe");
            boolean oreShapeless = isInstance(recipe, "net.minecraftforge.oredict.ShapelessOreRecipe");
            boolean shaped = exactShaped || oreShaped;
            out.add(new VanillaRecipe6(key.toString(), ItemRef.ofStack(output, stackCount(output)),
                    ingredients(call(recipe, "getIngredients")),
                    shaped ? integer(call(recipe, "getRecipeWidth"), 0) : 0,
                    shaped ? integer(call(recipe, "getRecipeHeight"), 0) : 0, shaped,
                    exactShaped || exactShapeless,
                    shaped || exactShapeless || oreShapeless));
        }
        return out;
    }

    static List<Smelting6> smelting() {
        List<Smelting6> out = new ArrayList<>();
        Object furnace = callStatic("net.minecraft.item.crafting.FurnaceRecipes", "instance");
        Object list = call(furnace, "getSmeltingList");
        if (list instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (isLegacyStack(e.getKey()) && isLegacyStack(e.getValue())) {
                    Object xp = call(furnace, "getSmeltingExperience", e.getValue());
                    out.add(new Smelting6(ItemRef.ofStack(e.getKey(), 1),
                            ItemRef.ofStack(e.getValue(), stackCount(e.getValue())),
                            xp instanceof Number n ? n.floatValue() : 0.0F));
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- tags and scans

    static Map<ResourceLocation, List<AspectAmount>> objectTags() {
        Map<ResourceLocation, List<AspectAmount>> out = new LinkedHashMap<>();
        List<String> namespaces = legacyNamespaces();
        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
            if (!namespaces.contains(id.getNamespace())) continue;
            net.minecraft.world.item.ItemStack modern = new net.minecraft.world.item.ItemStack(
                    BuiltInRegistries.ITEM.get(id));
            Object legacy = org.kylepitcock.legacyconnector.api.LegacyItems.toLegacy(modern, LegacyVersion.V1_12_2);
            if (legacy == null) continue;
            List<AspectAmount> amounts = aspectAmounts(
                    callStatic("thaumcraft.api.aspects.AspectHelper", "getObjectAspects", legacy));
            if (!amounts.isEmpty()) out.put(id, amounts);
        }
        return out;
    }

    static List<EntityTag6> entityTags() {
        List<EntityTag6> out = new ArrayList<>();
        Object list = getStatic("thaumcraft.api.internal.CommonInternals", "scanEntities");
        if (list instanceof Iterable<?> iterable) {
            for (Object tag : iterable) {
                String name = str(get(tag, "entityName"));
                List<AspectAmount> amounts = aspectAmounts(get(tag, "aspects"));
                if (name != null && !amounts.isEmpty()) out.add(new EntityTag6(name, amounts));
            }
        }
        return out;
    }

    static List<Scan6> scans() {
        List<Scan6> out = new ArrayList<>();
        Object things = getStatic("thaumcraft.api.research.ScanningManager", "things");
        if (!(things instanceof Iterable<?> iterable)) return out;
        for (Object thing : iterable) {
            if (thing == null) continue;
            String research = str(get(thing, "research"));
            if (isInstance(thing, "thaumcraft.api.research.ScanItem")) {
                out.add(new Scan6(research, "item", get(thing, "stack"), null, List.of(), null, List.of(), false));
            } else if (isInstance(thing, "thaumcraft.api.research.ScanEntity")) {
                Object entityClass = get(thing, "entityClass");
                out.add(new Scan6(research, "entity", null,
                        entityClass instanceof Class<?> c ? c.getName() : str(entityClass),
                        List.of(), null, List.of(), Boolean.TRUE.equals(get(thing, "inheritedClasses"))));
            } else if (isInstance(thing, "thaumcraft.api.research.ScanBlock")) {
                List<String> blocks = new ArrayList<>();
                Object blockArray = get(thing, "blocks");
                if (blockArray instanceof Object[] array) {
                    for (Object block : array) {
                        ResourceLocation id = blockId(block);
                        if (id != null) blocks.add(id.toString());
                    }
                }
                out.add(new Scan6(research, "block", null, null, blocks, null, List.of(), false));
            } else if (isInstance(thing, "thaumcraft.api.research.ScanBlockState")) {
                Object state = get(thing, "blockState");
                ResourceLocation id = blockId(call(state, "getBlock"));
                out.add(new Scan6(research, "block", null, null,
                        id == null ? List.of() : List.of(id.toString()), null, List.of(), false));
            } else if (isInstance(thing, "thaumcraft.api.research.ScanAspect")) {
                out.add(new Scan6(research, "aspect", null, null, List.of(),
                        aspectTag(get(thing, "aspect")), List.of(), false));
            } else if (isInstance(thing, "thaumcraft.api.research.ScanOreDictionary")) {
                out.add(new Scan6(research, "oredict", null, null, List.of(), null,
                        stringList(get(thing, "entries")), false));
            } else if (isInstance(thing, "thaumcraft.api.research.ScanMaterial")) {
                out.add(new Scan6(research, "material", null, null, List.of(), null, List.of(), false));
            } else {
                out.add(new Scan6(research, "other:" + thing.getClass().getSimpleName(), null, null,
                        List.of(), null, List.of(), false));
            }
        }
        return out;
    }

    private static ResourceLocation blockId(Object legacyBlock) {
        if (legacyBlock == null) return null;
        Object registryName = call(legacyBlock, "getRegistryName");
        return registryName == null ? null : ResourceLocation.tryParse(registryName.toString());
    }

    // ---------------------------------------------------------------- internal handler

    static Class<?> internalHandlerInterface() {
        return cls("thaumcraft.api.internal.IInternalMethodHandler");
    }

    static Object internalMethods() {
        return getStatic("thaumcraft.api.ThaumcraftApi", "internalMethods");
    }

    static void setInternalMethods(Object handler) {
        Class<?> api = cls("thaumcraft.api.ThaumcraftApi");
        if (api != null) LegacyAccess.setStatic(api, "internalMethods", handler);
    }

    /** Thaumaturge seal item id for a TC6 seal stack meta, via the live seal registry order. */
    static ResourceLocation sealItemForMeta(int meta) {
        if (meta <= 0) return ResourceLocation.fromNamespaceAndPath("thaumaturge", "seal_blank");
        Object seals = callStatic("thaumcraft.common.golems.seals.SealHandler", "getRegisteredSeals");
        if (seals instanceof Object[] array && meta - 1 < array.length && array[meta - 1] != null) {
            String key = array[meta - 1].toString();
            String tail = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
            ResourceLocation candidate = ResourceLocation.fromNamespaceAndPath("thaumaturge", "seal_" + tail);
            if (Mappings.itemExists(candidate)) return candidate;
        }
        return null;
    }

    /** Legacy stacks registered under an ore-dictionary name. */
    static List<Object> oreStacks(String oreName) {
        List<Object> out = new ArrayList<>();
        Object ores = callStatic("net.minecraftforge.oredict.OreDictionary", "getOres", oreName);
        if (ores instanceof Iterable<?> iterable) {
            for (Object stack : iterable) if (isLegacyStack(stack)) out.add(stack);
        }
        return out;
    }

    /** Runs a TC6 IScanThing reflectively (for scan kinds the DTO harvest cannot express). */
    static String scanThingResearch(Object thing, Object legacyPlayer, Object legacyTarget) {
        Object check = call(thing, "checkThing", legacyPlayer, legacyTarget);
        if (!Boolean.TRUE.equals(check)) return null;
        Object key = call(thing, "getResearchKey", legacyPlayer, legacyTarget);
        return key == null ? null : key.toString();
    }

    /** Runs a TC6 IScanThing's onSuccess (e.g. ScanGeneric OBSERVATION knowledge). */
    static void scanThingOnSuccess(Object thing, Object legacyPlayer, Object legacyTarget) {
        call(thing, "onSuccess", legacyPlayer, legacyTarget);
    }

    static List<Object> scanThings() {
        List<Object> out = new ArrayList<>();
        Object things = getStatic("thaumcraft.api.research.ScanningManager", "things");
        if (things instanceof Iterable<?> iterable) {
            for (Object thing : iterable) if (thing != null) out.add(thing);
        }
        return out;
    }

    static Object legacyEntity(net.minecraft.world.entity.Entity entity) {
        if (entity == null) return null;
        try {
            return org.kylepitcock.legacyconnector.v1_12_2.bridge.EntityBridge1122.wrap(entity);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    static Object legacyBlockPos(net.minecraft.core.BlockPos pos) {
        if (pos == null) return null;
        try {
            Class<?> blockPos = cls("net.minecraft.util.math.BlockPos");
            return blockPos == null ? null : LegacyAccess.newInstance(blockPos, pos.getX(), pos.getY(), pos.getZ());
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- player knowledge

    private static final java.util.Map<java.util.UUID, Object> LEGACY_PLAYERS = new java.util.concurrent.ConcurrentHashMap<>();

    static Object legacyPlayer(ServerPlayer player) {
        if (player == null) return null;
        try {
            // Cache LC's wrapper per player: TC6 knowledge capabilities live on the
            // wrapped legacy entity, so every call must see the same wrapper instance.
            return LEGACY_PLAYERS.computeIfAbsent(player.getUUID(), uuid -> {
                Object wrapped = org.kylepitcock.legacyconnector.v1_12_2.bridge.EntityBridge1122.wrap(player);
                return wrapped != null ? wrapped
                        : new legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayerMP(player);
            });
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Could not wrap player for TC6 knowledge access", e);
            return null;
        }
    }

    static ServerPlayer modernPlayer(Object legacyPlayer) {
        if (legacyPlayer instanceof legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player
                && player.mcc$player() instanceof ServerPlayer server) {
            return server;
        }
        return null;
    }

    /** TC6 knowledge points held for a category/type (raw), or -1 when unavailable. */
    static int knowledgePoints(ServerPlayer player, String type, String categoryKey) {
        Object knowledge = knowledge(player);
        Object category = researchCategory(categoryKey);
        Class<?> typeCls = cls("thaumcraft.api.capabilities.IPlayerKnowledge$EnumKnowledgeType");
        if (knowledge == null || category == null || typeCls == null) return -1;
        Object enumType = LegacyAccess.invokeStatic(typeCls, "valueOf", type.toUpperCase(java.util.Locale.ROOT));
        return integer(call(knowledge, "getKnowledgeRaw", enumType, category), -1);
    }

    private static final Map<java.util.UUID, Object> KNOWLEDGE_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    static Object knowledge(ServerPlayer player) {
        if (player == null) return null;
        // Cache the capability instance per player: LC capability lookup on a
        // wrapped entity that is not ticking in a world (e.g. fake players)
        // can hand out a fresh instance per call, which would make sync
        // writes invisible to later reads. For real players LC returns the
        // same persistent instance, so caching is a no-op there.
        return KNOWLEDGE_CACHE.computeIfAbsent(player.getUUID(), uuid -> {
            Object legacy = legacyPlayer(player);
            if (legacy == null) return null;
            return callStatic("thaumcraft.api.capabilities.ThaumcraftCapabilities", "getKnowledge", legacy);
        });
    }

    static List<String> researchForPlayer(ServerPlayer player) {
        Object knowledge = knowledge(player);
        Object list = call(knowledge, "getResearchList");
        return stringList(list);
    }

    static boolean isResearchComplete(ServerPlayer player, String key) {
        Object knowledge = knowledge(player);
        Object result = call(knowledge, "isResearchComplete", key);
        return Boolean.TRUE.equals(result);
    }

    static void completeResearch(ServerPlayer player, String key) {
        // Bridge-initiated completion bypasses TC6 requisites (Thaumaturge progression
        // already validated the unlock): mark known and set the stage past the end,
        // which is TC6's COMPLETE condition (stage > stages.length).
        Object knowledge = knowledge(player);
        if (knowledge == null) {
            Mappings.logOnce("tc6knowledge:null", "TC6 knowledge capability unavailable for {}; "
                    + "research sync cannot write TC6 knowledge", player.getGameProfile().getName());
            return;
        }
        call(knowledge, "addResearch", key);
        Object entry = researchEntry(key);
        Object stages = call(entry, "getStages");
        int stageCount = stages instanceof Object[] array ? array.length : 0;
        if (entry == null) {
            Mappings.logOnce("tc6entry:" + key, "TC6 research entry {} not found in the research map; "
                    + "stage completion may not register", key);
        }
        call(knowledge, "setResearchStage", key, stageCount + 1);
    }

    static boolean isResearchKnown(ServerPlayer player, String key) {
        Object knowledge = knowledge(player);
        return Boolean.TRUE.equals(call(knowledge, "isResearchKnown", key));
    }

    /** Enum constant name of a legacy enum value, or "" when not an enum. */
    static String enumName(Object value) {
        return value instanceof Enum<?> e ? e.name() : value == null ? "" : value.toString();
    }

    /** Research category key of a legacy ResearchCategory object (or the string itself). */
    static String categoryKey(Object category) {
        if (category == null) return null;
        if (category instanceof String s) return s;
        String key = str(get(category, "key"));
        return key == null ? category.toString() : key;
    }

    /** True when a legacy AspectList holds no aspects (or is not an AspectList). */
    static boolean aspectListEmpty(Object aspectList) {
        if (aspectList == null) return true;
        Object aspects = call(aspectList, "getAspects");
        if (aspects instanceof Map<?, ?> map) return map.isEmpty();
        Object field = get(aspectList, "aspects");
        return !(field instanceof Map<?, ?> map) || map.isEmpty();
    }

    /** Builds a legacy AspectList from bridge aspect amounts (by tag). */
    static Object aspectListOf(List<AspectAmount> amounts) {
        Class<?> listCls = cls("thaumcraft.api.aspects.AspectList");
        if (listCls == null) return null;
        Object list = LegacyAccess.newInstance(listCls);
        if (list == null) return null;
        Object aspectMap = getStatic("thaumcraft.api.aspects.Aspect", "aspects");
        for (AspectAmount amount : amounts) {
            Object aspect = aspectMap instanceof Map<?, ?> map ? map.get(amount.tag()) : null;
            if (aspect != null && amount.amount() > 0) call(list, "add", aspect, amount.amount());
        }
        return list;
    }

    /** Adds TC6 knowledge points through the delegate handler (bypasses the wrapper). */
    static void addKnowledge(ServerPlayer player, String type, String categoryKey, int amount) {
        Object legacy = legacyPlayer(player);
        if (legacy == null || amount == 0) return;
        Object category = researchCategory(categoryKey);
        Class<?> typeCls = cls("thaumcraft.api.capabilities.IPlayerKnowledge$EnumKnowledgeType");
        if (category == null || typeCls == null) return;
        Object enumType = LegacyAccess.invokeStatic(typeCls, "valueOf", type.toUpperCase(java.util.Locale.ROOT));
        Object handler = internalMethods();
        Object delegate = Tc6Handler.delegateOf(handler);
        if (delegate != null) call(delegate, "addKnowledge", legacy, enumType, category, amount);
    }
}
