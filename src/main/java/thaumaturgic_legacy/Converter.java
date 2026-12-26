package thaumaturgic_legacy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import legacyconnector.v1_7_10.net.minecraft.block.Block;
import legacyconnector.v1_7_10.net.minecraft.item.Item;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import legacyconnector.v1_7_10.net.minecraft.item.crafting.IRecipe;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.SpawnEggItem;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts harvested Thaumcraft 4 registrations (real TC4 + addons, read
 * reflectively into DTOs) into Thaumaturge content: research categories and
 * entries, aspects, scans, arcane/crucible/infusion recipes, aspect data
 * maps, language files and compat models. TC4 core items are remapped to
 * their Thaumaturge equivalents everywhere (recipe inputs/results, aspect
 * data maps, scan targets); unmapped TC4 items stay real translated items.
 * Legacy vanilla recipes producing mapped TC4 items are overridden at their
 * Legacy Connector ids so they produce the Thaumaturge equivalents instead.
 * Everything lands in the in-memory generated pack ({@link GeneratedPack}).
 */
final class Converter {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    // B5: CAP_iron / ROD_wood are defined in TC4 ConfigResearch and have no
    // tc.research_name.* lang entry, so the generic fallback in
    // ensureTitleLang() would emit the raw key ("CAP_iron" / "ROD_wood")
    // as the generated entry title. Give them explicit display names.
    // Do not collapse the generated entries into thaumaturge:base_auromancy:
    // resolveResearch() checks GENERATED_IDS before RESEARCH_MAP, and
    // collapsing would change parents/siblings resolution.
    private static final Map<String, String> SPECIAL_TITLE_NAMES = Map.of(
            "CAP_iron", "Iron Wand Cap",
            "ROD_wood", "Wooden Wand Rod");

    /**
     * Lang key for the infusion-enchantment bridge note (ordinary
     * enchantments grantable via infusion; Repair/Haste have no
     * equivalent and are skipped). The entry text references this key.
     */
    private static final String INFUSION_ENCHANTMENT_ADDENDUM_KEY =
            "research." + Mappings.NS + ".infusion_enchantment.addendum_0";

    /** Lang key for the TC4 golem coexistence addendum on base_golemancy. */
    private static final String GOLEM_COEXIST_ADDENDUM_KEY =
            "research." + Mappings.NS + ".base_golemancy.addendum_0";

    /** Lang key for the TC4 hover girdle addendum on thaumostatic_harness. */
    private static final String HOVER_GIRDLE_ADDENDUM_KEY =
            "research." + Mappings.NS + ".thaumostatic_harness.addendum_0";

    record Stats(Map<String, Integer> legacyByTab, Map<String, Integer> generatedByCategory,
                 List<String> uncategorizedKeys, int scannedKeys, List<String> scannedKeyList) {}

    record Result(Map<String, byte[]> serverFiles, Map<String, byte[]> clientFiles, String summary,
                  Stats stats) {}

    private final Harvester.Model model;
    private final Map<String, byte[]> server = new TreeMap<>();
    private final Map<String, byte[]> client = new TreeMap<>();
    private int serverOverwrites;
    private int clientOverwrites;
    private final Map<String, Map<String, String>> lang = new TreeMap<>();
    private final Map<Tc4.RecipeDto, ResourceLocation> recipeIds = new IdentityHashMap<>();
    private final Map<String, List<ResourceLocation>> recipesByResearch = new HashMap<>();
    private final Map<String, ScannedEntry> scannedEntries = new LinkedHashMap<>();
    private final Set<String> occupiedCells = new HashSet<>(Mappings.NATIVE_CELLS);
    private final Map<String, Integer> recipeCounters = new HashMap<>();
    private final IdentityHashMap<IRecipe, ResourceLocation> vanillaIds = new IdentityHashMap<>();
    private int skippedRecipes;
    private int skippedEnchantments;
    private int vanillaOverrides;
    private final Map<String, Integer> legacyByTab = new TreeMap<>();
    private final Map<String, Integer> generatedByCategory = new TreeMap<>();
    private final List<String> uncategorizedKeys = new ArrayList<>();
    /** Parent edges dropped to break research parent cycles: "entryKey|parentId". */
    private final Set<String> droppedParentEdges = new HashSet<>();

    private record ScannedEntry(String icon, String titleKey) {}

    private Converter(Harvester.Model model) {
        this.model = model;
    }

    static Result convert(Harvester.Model model) {
        Converter converter = new Converter(model);
        converter.assignEntryIds();
        // Phases are isolated: a failure in one phase degrades that part
        // only and never aborts the whole conversion (a total abort once
        // left bridge aspects unregistered while other data referenced
        // them, crashing world creation).
        converter.runPhase("aspects", converter::convertAspects);
        converter.runPhase("vanillaOverrides", converter::convertVanillaOverrides);
        converter.runPhase("recipes", converter::convertRecipes);
        converter.runPhase("categories", converter::convertCategories);
        converter.runPhase("entries", converter::convertEntries);
        converter.runPhase("infusionEnchantmentNote", converter::emitInfusionEnchantmentNote);
        converter.runPhase("golemCoexistNote", converter::emitGolemCoexistNote);
        converter.runPhase("hoverGirdleNote", converter::emitHoverGirdleNote);
        converter.runPhase("dataMaps", converter::convertDataMaps);
        converter.runPhase("infusionStabilisers", converter::convertInfusionStabilisers);
        converter.runPhase("scans", converter::convertScans);
        converter.runPhase("wandPartAssets", converter::convertWandPartAssets);
        converter.runPhase("legacyNames", converter::convertLegacyNames);
        converter.runPhase("compatModels", converter::convertCompatModels);
        converter.runPhase("aspectGuarantee", converter::ensureAspectDefinitions);
        converter.runPhase("titleLang", converter::ensureTitleLang);
        converter.runPhase("lang", converter::writeLang);
        AutoUnlockGates.registerConditions();
        String summary = converter.server.size() + " data files, " + converter.client.size() + " asset files, "
                + converter.recipeIds.size() + " recipes converted, " + converter.skippedRecipes + " recipes skipped, "
                + converter.skippedEnchantments + " infusion enchantments skipped, "
                + converter.vanillaOverrides + " vanilla recipe overrides, "
                + converter.uncategorizedKeys.size() + " uncategorized entries"
                + (converter.serverOverwrites + converter.clientOverwrites > 0
                        ? ", " + converter.serverOverwrites + " server + "
                                + converter.clientOverwrites + " client generated-file overwrites"
                        : "");
        Stats stats = new Stats(Map.copyOf(converter.legacyByTab), Map.copyOf(converter.generatedByCategory),
                List.copyOf(converter.uncategorizedKeys), converter.scannedEntries.size(),
                List.copyOf(converter.scannedEntries.keySet()));
        return new Result(converter.server, converter.client, summary, stats);
    }

    // ---------------------------------------------------------------- helpers

    private void runPhase(String name, Runnable phase) {
        try {
            phase.run();
        } catch (Throwable t) {
            LOG.error("TC4 conversion phase {} failed; continuing with partial output", name, t);
        }
    }

    /**
     * Guarantees every bridge aspect referenced by generated data has a
     * definition: an unbound aspect crashes world creation
     * (RegistryDataLoader "Unbound values in registry thaumaturge:aspect").
     * Missing definitions are emitted from the harvested aspect when
     * available, else as a minimal placeholder, and the emission is logged.
     */
    private void ensureAspectDefinitions() {
        java.util.regex.Pattern ref = java.util.regex.Pattern.compile(
                "\"aspect\"\\s*:\\s*\"(" + Mappings.NS + "|" + Mappings6.NS6 + "):([a-z0-9_]+)\"");
        java.util.regex.Pattern componentRef = java.util.regex.Pattern.compile(
                "\"(" + Mappings.NS + "|" + Mappings6.NS6 + "):([a-z0-9_]+)\"");
        for (int round = 0; round < 4; round++) {
            java.util.Set<String> defined = new java.util.HashSet<>();
            for (String path : server.keySet()) {
                if (path.contains("/thaumaturge/aspect/")) {
                    defined.add(path.substring("data/".length(), path.length() - ".json".length())
                            .replace("/thaumaturge/aspect/", ":"));
                }
            }
            defined.addAll(GeneratedPack.definedAspectIds());
            java.util.Set<String> missing = new java.util.TreeSet<>();
            for (Map.Entry<String, byte[]> e : server.entrySet()) {
                String text = new String(e.getValue(), StandardCharsets.UTF_8);
                java.util.regex.Matcher matcher = e.getKey().contains("/thaumaturge/aspect/")
                        ? componentRef.matcher(text) : ref.matcher(text);
                while (matcher.find()) {
                    String id = matcher.group(1) + ":" + matcher.group(2);
                    if (!defined.contains(id)) missing.add(id);
                }
            }
            if (missing.isEmpty()) return;
            for (String id : missing) {
                String ns = id.substring(0, id.indexOf(':'));
                String tag = id.substring(id.indexOf(':') + 1);
                Map<String, Object> json = new LinkedHashMap<>();
                json.put("tag", tag);
                Tc4.AspectDto harvested = model.aspects.get(tag);
                json.put("color", harvested == null ? 16777215 : harvested.color());
                if (harvested != null && harvested.components().size() == 2) {
                    List<String> ids = new ArrayList<>();
                    for (String component : harvested.components()) {
                        ResourceLocation componentId = Mappings.aspectId(component);
                        if (componentId != null) ids.add(componentId.toString());
                    }
                    if (ids.size() == 2) json.put("components", ids);
                }
                putServer("data/" + ns + "/thaumaturge/aspect/" + tag + ".json", json);
                LOG.warn("Emitted safety definition for referenced but undefined aspect {}", id);
            }
        }
    }

    /**
     * Guarantees every generated entry's title key resolves in en_us
     * (toasts and Thaumonomicon search display translated titles; a
     * missing key shows raw and breaks search matching).
     */
    private void ensureTitleLang() {
        java.util.regex.Pattern nameRef = java.util.regex.Pattern.compile(
                "\"name\"\\s*:\\s*\"(research\\." + Mappings.NS + "\\.[^\"]+)\"");
        java.util.Set<String> missing = new java.util.TreeSet<>();
        for (Map.Entry<String, byte[]> e : server.entrySet()) {
            if (!e.getKey().contains("/research_entry/")) continue;
            java.util.regex.Matcher matcher = nameRef.matcher(
                    new String(e.getValue(), StandardCharsets.UTF_8));
            if (matcher.find()) {
                String key = matcher.group(1);
                Map<String, String> enUs = lang.get("en_us");
                if (enUs == null || !enUs.containsKey(key)) missing.add(key);
            }
        }
        for (String key : missing) {
            String path = key.substring(("research." + Mappings.NS + ".").length(),
                    key.length() - ".title".length());
            String fallback = null;
            for (Map.Entry<String, ResourceLocation> e : Mappings.GENERATED_IDS.entrySet()) {
                if (e.getValue().getPath().equals(path)) {
                    fallback = SPECIAL_TITLE_NAMES.get(e.getKey());
                    if (fallback == null) {
                        fallback = LangHarvest.get("en_us", "tc.research_name." + e.getKey());
                    }
                    if (fallback == null) fallback = e.getKey();
                    break;
                }
            }
            for (String locale : locales()) {
                langPut(locale, key, fallback == null ? path : fallback);
            }
            LOG.warn("Emitted fallback title lang for {}", key);
        }
    }

    private void putServer(String path, Object json) {
        putGenerated(server, path, Json.write(json).getBytes(StandardCharsets.UTF_8), true);
    }

    private void putClient(String path, Object json) {
        putGenerated(client, path, Json.write(json).getBytes(StandardCharsets.UTF_8), false);
    }

    /**
     * Last write still wins (behaviour unchanged), but overwriting an
     * existing generated file with different content is now counted and
     * logged once per path, so silent collisions between generators are
     * visible. Re-putting identical content stays silent.
     */
    private void putGenerated(Map<String, byte[]> files, String path, byte[] bytes,
                              boolean serverSide) {
        byte[] previous = files.put(path, bytes);
        if (previous != null && !java.util.Arrays.equals(previous, bytes)) {
            int total = serverSide ? ++serverOverwrites : ++clientOverwrites;
            Mappings.logOnce("putOverwrite:" + (serverSide ? "server:" : "client:") + path,
                    "Generated {} file {} overwritten with different content (overwrite #{})",
                    serverSide ? "server" : "client", path, total);
        }
    }

    private void langPut(String locale, String key, String value) {
        if (value != null) lang.computeIfAbsent(locale, k -> new TreeMap<>()).put(key, value);
    }

    private List<String> locales() {
        Set<String> locales = new HashSet<>(LangHarvest.LANG.keySet());
        locales.add("en_us");
        locales.add("ja_jp");
        return new ArrayList<>(locales);
    }

    private static String entryPath(Tc4.ResearchDto item) {
        return Mappings.snake(item.key());
    }

    private void assignEntryIds() {
        Set<String> used = new HashSet<>();
        for (Tc4.ResearchDto item : model.entries) {
            if (Mappings.GENERATED_IDS.containsKey(item.key())) {
                // Same research key harvested in multiple categories: the
                // later entry overwrites the id mapping (behaviour
                // unchanged), but make the collision visible.
                Mappings.logOnce("dupEntryKey:" + item.key(),
                        "TC4 research key {} harvested more than once; generated id mapping overwritten",
                        item.key());
            }
            String path = entryPath(item);
            String unique = path;
            int n = 2;
            while (!used.add(unique)) unique = path + "_" + (n++);
            Mappings.GENERATED_IDS.put(item.key(), ResourceLocation.fromNamespaceAndPath(Mappings.NS, unique));
        }
    }

    private final Map<String, String> categoryTabById = new HashMap<>();

    private ResourceLocation categoryId(String tab) {
        if (tab == null || tab.isBlank()) {
            return ResourceLocation.fromNamespaceAndPath(Mappings.NS, "uncategorized");
        }
        ResourceLocation core = Mappings.coreCategory(tab);
        if (core != null) return core;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Mappings.NS, Mappings.snake(tab));
        String previous = categoryTabById.putIfAbsent(id.toString(), tab);
        if (previous != null && !previous.equals(tab)) {
            // Distinct tabs collapsing onto one category id (behaviour
            // unchanged); warn so the fusion is not silent.
            Mappings.logOnce("categoryCollision:" + id,
                    "TC4 tabs {} and {} both map to category {}; categories are fused",
                    previous, tab, id);
        }
        return id;
    }

    /** Canonical tab for an entry: the tab whose research list contains it. */
    private String canonicalTab(Tc4.ResearchDto item) {
        String tab = model.canonicalCategory.get(item.key());
        return tab != null ? tab : item.category();
    }

    private ResourceLocation categoryIdForEntry(Tc4.ResearchDto item) {
        String tab = canonicalTab(item);
        legacyByTab.merge(tab == null || tab.isBlank() ? "(none)" : tab, 1, Integer::sum);
        if (tab == null || tab.isBlank()) {
            uncategorizedKeys.add(item.key());
            LOG.warn("TC4 entry {} has no resolvable category; assigned to {}:uncategorized",
                    item.key(), Mappings.NS);
        }
        ResourceLocation id = categoryId(tab);
        generatedByCategory.merge(id.toString(), 1, Integer::sum);
        return id;
    }

    // ---------------------------------------------------------------- aspects

    private void convertAspects() {
        for (Tc4.AspectDto aspect : model.aspects.values()) {
            ResourceLocation id = Mappings.aspectId(aspect.tag());
            if (id == null || id.getNamespace().equals("thaumaturge")) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("tag", aspect.tag().toLowerCase(Locale.ROOT));
            json.put("color", aspect.color());
            if (aspect.components().size() == 2) {
                List<String> ids = new ArrayList<>();
                for (String component : aspect.components()) {
                    ResourceLocation componentId = Mappings.aspectId(component);
                    if (componentId != null) ids.add(componentId.toString());
                }
                if (ids.size() == 2) json.put("components", ids);
            }
            String chat = aspect.chatColor();
            if (chat != null && !chat.isEmpty()) {
                char c = chat.charAt(chat.length() - 1);
                if ("0123456789abcdefklmnor".indexOf(c) >= 0) json.put("chat_color", String.valueOf(c));
            }
            if (aspect.blend() != 771) json.put("blend", aspect.blend());
            String texture = aspectTexture(aspect);
            if (texture != null) json.put("texture", texture);
            putServer("data/" + Mappings.NS + "/thaumaturge/aspect/" + id.getPath() + ".json", json);
            for (String locale : locales()) {
                String name = LangHarvest.get(locale, "tc.aspect." + aspect.tag());
                if (name != null) langPut(locale, "aspect." + Mappings.NS + "." + id.getPath(), name);
                String desc = LangHarvest.get(locale, "tc.aspect." + aspect.tag() + ".desc");
                if (desc != null) langPut(locale, "aspect." + Mappings.NS + "." + id.getPath() + ".desc", desc);
            }
        }
    }

    private String aspectTexture(Tc4.AspectDto aspect) {
        String tag = aspect.tag().toLowerCase(Locale.ROOT);
        if (Mappings.TC4_CORE_TAGS.contains(tag)) {
            return "thaumcraft:textures/aspects/" + tag + ".png";
        }
        String image = aspect.texture();
        if (image != null && image.endsWith(".png")) return image.toLowerCase(Locale.ROOT);
        return null;
    }

    private List<Object> aspectJsonList(Map<String, Integer> aspects) {
        List<Object> out = new ArrayList<>();
        if (aspects == null) return out;
        // Merge by resolved id (case/whitespace variants and tutamen/praemunio
        // can collide) so the emitted list never carries duplicate aspect ids.
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : aspects.entrySet()) {
            ResourceLocation id = Mappings.aspectId(e.getKey());
            if (id == null || e.getValue() == null || e.getValue() <= 0) continue;
            merged.merge(id.toString(), e.getValue(), Integer::sum);
        }
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            out.add(Json.obj("aspect", e.getKey(), "amount", e.getValue()));
        }
        return out;
    }

    // ---------------------------------------------------------------- vanilla recipe overrides

    /**
     * Legacy Connector generates vanilla recipes at ids {@code <mod>:<kind>/<output>}
     * (with {@code _2}... suffixes for duplicates, in legacy recipe-list order).
     * Replicate that numbering, and for standard shaped/shapeless recipes whose
     * output is a core-mapped TC4 item, emit a same-id override producing the
     * Thaumaturge equivalent with remapped ingredients.
     */
    private void convertVanillaOverrides() {
        Map<String, Integer> counters = new HashMap<>();
        for (IRecipe recipe : model.vanillaRecipes) {
            ItemStack output = recipe.getRecipeOutput();
            if (output == null) continue;
            net.minecraft.world.item.ItemStack modern = ItemStack.mcc$toModern(output);
            if (modern == null || modern.isEmpty()) continue;
            ResourceLocation outputId = BuiltInRegistries.ITEM.getKey(modern.getItem());
            if (outputId == null) continue;
            String kind = vanillaKind(recipe);
            if (kind == null) continue;
            String base = outputId.getNamespace() + ":" + kind + "/" + outputId.getPath();
            int n = counters.merge(base, 1, Integer::sum);
            ResourceLocation id = ResourceLocation.parse(n == 1 ? base : base + "_" + n);
            vanillaIds.put(recipe, id);
            ResourceLocation mapped = Mappings.coreMapped(outputId);
            if (mapped == null || !Mappings.itemExists(mapped)) continue;
            Map<String, Object> json = kind.equals("shaped") ? vanillaShaped(recipe) : vanillaShapeless(recipe);
            if (json == null) continue;
            json.put("result", Json.obj("id", mapped.toString(), "count", Math.max(1, modern.getCount())));
            putServer("data/" + id.getNamespace() + "/recipe/" + id.getPath() + ".json", json);
            vanillaOverrides++;
        }
        int smelting = 0;
        Map<String, Integer> smeltCounters = new HashMap<>();
        for (ItemStack[] pair : model.smeltingPairs) {
            net.minecraft.world.item.ItemStack modernOut = ItemStack.mcc$toModern(pair[1]);
            if (modernOut == null || modernOut.isEmpty()) continue;
            ResourceLocation outputId = BuiltInRegistries.ITEM.getKey(modernOut.getItem());
            if (outputId == null) continue;
            String base = outputId.getNamespace() + ":smelting/" + outputId.getPath();
            int n = smeltCounters.merge(base, 1, Integer::sum);
            ResourceLocation mapped = Mappings.coreMapped(outputId);
            if (mapped == null || !Mappings.itemExists(mapped)) continue;
            Object ingredient = ingredient(pair[0]);
            if (ingredient == null) continue;
            ResourceLocation id = ResourceLocation.parse(n == 1 ? base : base + "_" + n);
            Map<String, Object> json = Json.obj(
                    "type", "minecraft:smelting",
                    "ingredient", ingredient,
                    "result", Json.obj("id", mapped.toString(), "count", Math.max(1, modernOut.getCount())),
                    "experience", 0.1,
                    "cookingtime", 200);
            putServer("data/" + id.getNamespace() + "/recipe/" + id.getPath() + ".json", json);
            smelting++;
        }
        vanillaOverrides += smelting;
        LOG.info("Vanilla recipe overrides: {} ({} legacy recipes indexed, {} smelting)",
                vanillaOverrides, vanillaIds.size(), smelting);
    }

    private String vanillaKind(IRecipe recipe) {
        String name = recipe.getClass().getName();
        if (name.endsWith("ShapedRecipes") || name.endsWith("ShapedOreRecipe")) return "shaped";
        if (name.endsWith("ShapelessRecipes") || name.endsWith("ShapelessOreRecipe")) return "shapeless";
        return null;
    }

    private Map<String, Object> vanillaShaped(IRecipe recipe) {
        Object inputObj;
        int width;
        int height;
        try {
            inputObj = LegacyAccess.invoke(recipe, "getInput");
        } catch (Throwable t) {
            inputObj = null;
        }
        if (inputObj == null) {
            try {
                inputObj = LegacyAccess.getField(recipe, "recipeItems");
            } catch (Throwable t) {
                return null;
            }
        }
        Object[] input = inputObj instanceof Object[] arr ? arr
                : inputObj instanceof List<?> list ? list.toArray() : null;
        if (input == null) return null;
        width = fieldInt(recipe, "recipeWidth", fieldInt(recipe, "width", 0));
        height = fieldInt(recipe, "recipeHeight", fieldInt(recipe, "height", 0));
        if (width <= 0 || height <= 0) {
            int size = (int) Math.ceil(Math.sqrt(input.length));
            width = size;
            height = size;
        }
        Map<String, String> charByIngredient = new LinkedHashMap<>();
        Map<String, Object> key = new LinkedHashMap<>();
        List<String> pattern = new ArrayList<>();
        String symbols = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        for (int y = 0; y < height; y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                Object cell = index < input.length ? input[index] : null;
                Object ingredient = ingredient(cell);
                if (ingredient == null) {
                    // A non-empty cell that fails to resolve must not become
                    // an empty slot: that would emit a cheaper recipe than
                    // the original. Skip the override instead (mirrors the
                    // shapeless/crucible/infusion all-or-nothing handling).
                    if (cell != null) {
                        Mappings.logOnce("vanillaShapedUnresolved:" + cell,
                                "Vanilla shaped recipe ingredient {} did not resolve; override skipped", cell);
                        return null;
                    }
                    row.append(' ');
                    continue;
                }
                String signature = ingredient.toString();
                String symbol = charByIngredient.get(signature);
                if (symbol == null) {
                    if (charByIngredient.size() >= symbols.length()) return null;
                    symbol = String.valueOf(symbols.charAt(charByIngredient.size()));
                    charByIngredient.put(signature, symbol);
                    key.put(symbol, ingredient);
                }
                row.append(symbol);
            }
            pattern.add(row.toString());
        }
        if (key.isEmpty()) return null;
        return Json.obj("type", "minecraft:crafting_shaped", "pattern", pattern, "key", key);
    }

    private Map<String, Object> vanillaShapeless(IRecipe recipe) {
        Object inputObj;
        try {
            inputObj = LegacyAccess.invoke(recipe, "getInput");
        } catch (Throwable t) {
            inputObj = null;
        }
        if (inputObj == null) {
            try {
                inputObj = LegacyAccess.getField(recipe, "recipeItems");
            } catch (Throwable t) {
                return null;
            }
        }
        List<Object> ingredients = new ArrayList<>();
        List<Object> raw = new ArrayList<>();
        if (inputObj instanceof List<?> list) raw.addAll(list);
        else if (inputObj instanceof Object[] arr) raw.addAll(List.of(arr));
        for (Object cell : raw) {
            Object converted = ingredient(cell);
            if (converted == null) return null;
            ingredients.add(converted);
        }
        if (ingredients.isEmpty()) return null;
        return Json.obj("type", "minecraft:crafting_shapeless", "ingredients", ingredients);
    }

    private int fieldInt(Object target, String field, int fallback) {
        try {
            Object value = LegacyAccess.getField(target, field);
            return value instanceof Number n ? n.intValue() : fallback;
        } catch (Throwable t) {
            return fallback;
        }
    }

    // ---------------------------------------------------------------- recipes

    private void convertRecipes() {
        for (Tc4.RecipeDto recipe : model.recipes) convertRecipe(recipe);
    }

    private ResourceLocation convertRecipe(Tc4.RecipeDto recipe) {
        if (recipe == null) return null;
        ResourceLocation existing = recipeIds.get(recipe);
        if (existing != null) return existing;
        ResourceLocation id = null;
        if (recipe instanceof Tc4.ShapedDto shaped) id = convertShaped(shaped);
        else if (recipe instanceof Tc4.ShapelessDto shapeless) id = convertShapeless(shapeless);
        else if (recipe instanceof Tc4.CrucibleDto crucible) id = convertCrucible(crucible);
        else if (recipe instanceof Tc4.InfusionDto infusion) id = convertInfusion(infusion);
        else if (recipe instanceof Tc4.InfusionEnchDto enchantment) id = convertInfusionEnchantment(enchantment);
        if (id != null) {
            recipeIds.put(recipe, id);
            if (recipe.research() != null) {
                recipesByResearch.computeIfAbsent(recipe.research(), k -> new ArrayList<>()).add(id);
            }
        } else {
            skippedRecipes++;
            LOG.info("Recipe conversion skipped: {} (research {})", recipe.getClass().getSimpleName(), recipe.research());
        }
        return id;
    }

    private ResourceLocation nextRecipeId(String kind, String research) {
        String base = research == null || research.isBlank() ? "legacy" : Mappings.snake(research);
        String key = kind + "/" + base;
        int n = recipeCounters.merge(key, 1, Integer::sum);
        return ResourceLocation.fromNamespaceAndPath(Mappings.NS, key + "_" + n);
    }

    private Map<String, Object> gate(String research) {
        ResourceLocation id = Mappings.resolveResearch(research);
        if (id == null) {
            if (research != null && !research.isBlank()) {
                Mappings.logOnce("gate:" + research, "Recipe research {} could not be resolved; recipe left ungated", research);
            }
            return null;
        }
        return Json.obj("entry", id.toString());
    }

    private Map<String, Object> resultJson(ItemStack legacy) {
        net.minecraft.world.item.ItemStack modern = Mappings.modernStack(legacy);
        if (modern.isEmpty()) return null;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(modern.getItem());
        Map<String, Object> json = Json.obj("id", id.toString(), "count", modern.getCount());
        Map<String, Object> components = EssentiaItems.tc4ResultComponents(legacy, id);
        if (components == null) {
            Map<String, Object> customData = legacyCustomData(legacy, id);
            if (customData != null) components = Json.obj("minecraft:custom_data", customData);
        }
        if (components != null) json.put("components", components);
        return json;
    }

    /** Legacy stack NBT as a custom_data JSON object, or null when absent/oversized (logged, never silent). */
    private Map<String, Object> legacyCustomData(ItemStack legacy, ResourceLocation id) {
        try {
            Object tag = legacy.getTagCompound();
            if (tag == null) return null;
            String snbt = String.valueOf(tag);
            if (snbt.length() > 6000) {
                Mappings.logOnce("nbtOversized:" + id,
                        "Legacy NBT for {} is {} chars (>6000 limit); custom_data dropped from converted result",
                        id, snbt.length());
                return null;
            }
            return NbtJson.snbtToJsonMap(snbt, id.toString());
        } catch (Throwable t) {
            Mappings.logOnce("nbtError:" + id,
                    "Legacy NBT for {} could not be read ({}); custom_data dropped", id, t.toString());
            return null;
        }
    }

    /** Ingredient JSON for a legacy recipe ingredient (stack, item, block or ore-dictionary name). */
    private Object ingredient(Object ingredient) {
        if (ingredient == null) return null;
        if (ingredient instanceof String ore) {
            var ores = legacyconnector.v1_7_10.net.minecraftforge.oredict.OreDictionary.getOres(ore);
            ResourceLocation tag = org.kylepitcock.legacyconnector.v1_7_10.bridge.OreDictBridge.tagFor(ore);
            if ((ores == null || ores.isEmpty()) && tag.getNamespace().equals("legacyconnector")) {
                Mappings.logOnce("ore:" + ore, "Ore dictionary name {} has no items; ingredient skipped", ore);
                return null;
            }
            return Json.obj("tag", tag.toString());
        }
        if (ingredient instanceof List<?> list) {
            List<Object> alternatives = new ArrayList<>();
            Set<ResourceLocation> seen = new java.util.LinkedHashSet<>();
            for (Object element : list) {
                Object converted = ingredient(element);
                if (converted instanceof Map<?, ?> map && map.get("item") instanceof String itemId) {
                    if (seen.add(ResourceLocation.parse(itemId))) alternatives.add(converted);
                } else if (converted != null && !alternatives.contains(converted)) {
                    alternatives.add(converted);
                }
            }
            if (alternatives.isEmpty()) return null;
            return alternatives.size() == 1 ? alternatives.get(0) : alternatives;
        }
        ItemStack stack = null;
        if (ingredient instanceof ItemStack s) stack = s;
        else if (ingredient instanceof Item item) stack = new ItemStack(item, 1, 0);
        else if (ingredient instanceof Block block) stack = new ItemStack(block, 1, 0);
        if (stack == null) return null;
        ResourceLocation id = Mappings.modernItemId(stack);
        if (id == null && stack.getItemDamage() == 32767) {
            // Wildcard-meta catalyst (e.g. any wool): fall back to meta 0.
            id = Mappings.modernItemId(new ItemStack(stack.getItem(), 1, 0));
        }
        return id == null ? null : Json.obj("item", id.toString());
    }

    /** True when the harvested aspect cost has at least one positive amount. */
    private static boolean hasAspectCost(Map<String, Integer> cost) {
        if (cost == null) return false;
        for (Integer amount : cost.values()) {
            if (amount != null && amount > 0) return true;
        }
        return false;
    }

    /**
     * Splits an aspect amount into primal components using the harvested
     * TC4 aspect definitions (mirrors Converter6.primalSplit). A tag with
     * no harvested two-component definition is kept as-is; the caller
     * drops non-primal leftovers because the arcane workbench parser
     * rejects compound crystal aspects.
     */
    private void primalSplit(String tag, int amount, Map<String, Integer> out, int depth) {
        if (amount <= 0 || depth > 8) return;
        Tc4.AspectDto def = model.aspects.get(tag);
        if (def == null) def = model.aspects.get(tag.toLowerCase(Locale.ROOT));
        if (def == null || def.components().size() != 2) {
            out.merge(tag, amount, Integer::sum);
            return;
        }
        for (String component : def.components()) primalSplit(component, amount, out, depth + 1);
    }

    private void visAndCrystals(Map<String, Object> json, Map<String, Integer> cost) {
        int total = 0;
        Map<String, Integer> primals = new LinkedHashMap<>();
        if (cost != null) {
            for (Map.Entry<String, Integer> e : cost.entrySet()) {
                int amount = e.getValue();
                if (amount <= 0) continue;
                total += amount;
                primalSplit(e.getKey(), amount, primals, 0);
            }
        }
        List<Object> crystals = new ArrayList<>();
        for (Map.Entry<String, Integer> e : primals.entrySet()) {
            if (!Mappings.isPrimal(e.getKey())) {
                // No harvested decomposition for this compound aspect; a
                // compound crystal would fail arcane recipe parsing, so it
                // is omitted explicitly rather than silently.
                Mappings.logOnce("crystalCompound:" + e.getKey(),
                        "Arcane crystal aspect {} has no primal decomposition; omitted from crystals",
                        e.getKey());
                continue;
            }
            ResourceLocation id = Mappings.aspectId(e.getKey());
            if (id == null) continue;
            Map<String, Object> crystal = Json.obj("aspect", id.toString());
            int amount = e.getValue();
            int clamped = Math.min(64, amount);
            if (clamped != amount) {
                Mappings.logOnce("crystalClamp:" + e.getKey() + ":" + amount,
                        "Arcane crystal amount {} for {} exceeds 64; clamped to 64", amount, e.getKey());
            }
            if (clamped != 1) crystal.put("amount", clamped);
            crystals.add(crystal);
        }
        json.put("vis", Math.max(1, total));
        json.put("crystals", crystals);
    }

    private ResourceLocation convertShaped(Tc4.ShapedDto recipe) {
        Map<String, Object> result = resultJson(recipe.output());
        if (result == null) {
            LOG.info("Shaped arcane recipe {} skipped: output did not resolve", recipe.research());
            return null;
        }
        Object[] input = recipe.input();
        int width = Math.max(1, recipe.width());
        int height = Math.max(1, recipe.height());
        Map<String, String> charByIngredient = new LinkedHashMap<>();
        Map<String, Object> key = new LinkedHashMap<>();
        List<String> pattern = new ArrayList<>();
        String symbols = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        for (int y = 0; y < height; y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                Object cell = input != null && index < input.length ? input[index] : null;
                Object ingredient = ingredient(cell);
                if (ingredient == null) {
                    // Distinguish a genuinely empty slot from an ingredient
                    // that failed to resolve (TC6 convertArcaneShaped does
                    // the same); the latter skips the whole recipe instead
                    // of emitting it with a missing material.
                    if (cell != null) {
                        LOG.info("Shaped arcane recipe {} skipped: ingredient {} did not resolve",
                                recipe.research(), cell);
                        return null;
                    }
                    row.append(' ');
                    continue;
                }
                String signature = ingredient.toString();
                String symbol = charByIngredient.get(signature);
                if (symbol == null) {
                    if (charByIngredient.size() >= symbols.length()) return null;
                    symbol = String.valueOf(symbols.charAt(charByIngredient.size()));
                    charByIngredient.put(signature, symbol);
                    key.put(symbol, ingredient);
                }
                row.append(symbol);
            }
            pattern.add(row.toString());
        }
        if (key.isEmpty()) {
            LOG.info("Shaped arcane recipe {} skipped: no ingredients resolved", recipe.research());
            return null;
        }
        if (!hasAspectCost(recipe.aspects())) {
            LOG.info("Shaped arcane recipe {} skipped: aspect cost is empty (harvest failure?)",
                    recipe.research());
            return null;
        }
        ResourceLocation id = nextRecipeId("arcane", recipe.research());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:arcane_workbench_shaped",
                "pattern", pattern,
                "key", key,
                "result", result);
        visAndCrystals(json, recipe.aspects());
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings.NS + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private ResourceLocation convertShapeless(Tc4.ShapelessDto recipe) {
        Map<String, Object> result = resultJson(recipe.output());
        if (result == null) {
            LOG.info("Shapeless arcane recipe {} skipped: output did not resolve", recipe.research());
            return null;
        }
        List<Object> ingredients = new ArrayList<>();
        for (Object ingredient : recipe.input()) {
            Object converted = ingredient(ingredient);
            if (converted == null) {
                LOG.info("Shapeless arcane recipe {} skipped: ingredient {} did not resolve",
                        recipe.research(), ingredient);
                return null;
            }
            ingredients.add(converted);
        }
        if (ingredients.isEmpty()) return null;
        if (!hasAspectCost(recipe.aspects())) {
            LOG.info("Shapeless arcane recipe {} skipped: aspect cost is empty (harvest failure?)",
                    recipe.research());
            return null;
        }
        ResourceLocation id = nextRecipeId("arcane", recipe.research());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:arcane_workbench_shapeless",
                "ingredients", ingredients,
                "result", result);
        visAndCrystals(json, recipe.aspects());
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings.NS + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private ResourceLocation convertCrucible(Tc4.CrucibleDto recipe) {
        Map<String, Object> result = resultJson(recipe.output());
        Object catalyst = ingredient(recipe.catalyst());
        if (result == null || catalyst == null) {
            LOG.info("Crucible recipe for {} skipped: result={} catalyst={} (catalyst type {}, stack={})",
                    recipe.research(), result != null, catalyst != null,
                    recipe.catalyst() == null ? "null" : recipe.catalyst().getClass().getName(),
                    recipe.catalyst() instanceof ItemStack cs
                            ? cs.getItem() + " meta=" + cs.getItemDamage() : recipe.catalyst());
            return null;
        }
        if (!hasAspectCost(recipe.aspects())) {
            LOG.info("Crucible recipe for {} skipped: aspect cost is empty (harvest failure?)",
                    recipe.research());
            return null;
        }
        ResourceLocation id = nextRecipeId("crucible", recipe.research());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:crucible",
                "catalyst", catalyst,
                "aspects", aspectJsonList(recipe.aspects()),
                "result", result);
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings.NS + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private static String describeOutput(Object output) {
        if (output == null) return "null";
        if (output instanceof Object[] array) {
            StringBuilder sb = new StringBuilder("Object[]{");
            for (Object element : array) {
                sb.append(element == null ? "null" : element.getClass().getSimpleName() + ":" + element).append(", ");
            }
            return sb.append('}').toString();
        }
        return output.getClass().getName() + ":" + output;
    }

    private ResourceLocation convertInfusion(Tc4.InfusionDto recipe) {
        // TC4 infusion outputs: an ItemStack, or an Object[] mixing an optional
        // ItemStack with (String, value) NBT-flag pairs applied to the output
        // (or to the catalyst when no stack is present, e.g. goggles/masks).
        ItemStack outputStack = null;
        Map<String, Object> nbtPairs = new LinkedHashMap<>();
        Object output = recipe.output();
        if (output instanceof ItemStack stack) {
            outputStack = stack;
        } else if (output instanceof Object[] array) {
            for (int i = 0; i < array.length; i++) {
                Object element = array[i];
                if (element instanceof ItemStack stack && outputStack == null) {
                    outputStack = stack;
                } else if (element instanceof String key && i + 1 < array.length) {
                    nbtPairs.put(key, NbtJson.legacyValueToJson(array[++i]));
                }
            }
        }
        if (nbtPairs.containsKey("runic")
                || (output == null && "RUNICAUGMENTATION".equals(recipe.research()))) {
            // InfusionRunicAugmentRecipe computes its output from the input armor at
            // craft time (null at harvest); Thaumaturge's native runic_augment covers it.
            Mappings.logOnce("runicAugment:" + recipe.research(),
                    "Runic augment infusion for {} is covered by Thaumaturge's native runic_augment recipe; bridge conversion skipped",
                    recipe.research());
            return null;
        }
        Object catalyst = ingredient(recipe.input());
        if (catalyst == null || (outputStack == null && nbtPairs.isEmpty())) {
            Mappings.logOnce("infusionOutput:" + recipe.research(),
                    "Infusion recipe for {} has a non-item output ({}) and was skipped",
                    recipe.research(), describeOutput(output));
            return null;
        }
        List<Object> components = new ArrayList<>();
        for (ItemStack stack : recipe.components()) {
            if (stack == null) continue;
            Object converted = ingredient(stack);
            if (converted == null) return null;
            int count = Math.max(1, stack.stackSize);
            for (int i = 0; i < count; i++) components.add(converted);
        }
        if (components.isEmpty() || components.size() > 64 || recipe.aspects() == null || recipe.aspects().isEmpty()) {
            Mappings.logOnce("infusionShape:" + recipe.research(),
                    "Infusion recipe for {} has {} components and {} aspects; Thaumaturge requires 1-64 components and non-empty aspects",
                    recipe.research(), components.size(), recipe.aspects() == null ? 0 : recipe.aspects().size());
            return null;
        }
        ResourceLocation id = nextRecipeId("infusion", recipe.research());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:infusion",
                "catalyst", catalyst,
                "components", components,
                "aspects", aspectJsonList(recipe.aspects()),
                "instability", Math.max(0, recipe.instability()));
        if (outputStack != null) {
            Map<String, Object> result = resultJson(outputStack);
            if (result == null) return null;
            if (!nbtPairs.isEmpty()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> componentsJson = (Map<String, Object>) result.computeIfAbsent(
                        "components", k -> new LinkedHashMap<>());
                @SuppressWarnings("unchecked")
                Map<String, Object> customData = (Map<String, Object>) componentsJson.computeIfAbsent(
                        "minecraft:custom_data", k -> new LinkedHashMap<>());
                customData.putAll(nbtPairs);
            }
            json.put("result", result);
        } else {
            json.put("catalyst_patch", Json.obj("minecraft:custom_data", nbtPairs));
        }
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings.NS + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    /** Thaumaturge's infusion enchantment enum names (InfusionEnchantment). */
    private static final java.util.Set<String> INFUSION_ENCHANTMENTS = java.util.Set.of(
            "collector", "destructive", "burrowing", "sounding", "refining", "arcing",
            "essence", "visbattery", "vischarge", "swift", "agile", "infested", "lamplight");


    // TC4 vanilla enchantment keys -> modern enchantment ids (22).
    // enchantment.repair / enchantment.haste are TC4-specific with no
    // modern equivalent: deliberately absent, explicit skip is kept.
    private static final Map<String, String> VANILLA_ENCHANTMENTS = Map.ofEntries(
            Map.entry("enchantment.protect.all", "minecraft:protection"),
            Map.entry("enchantment.protect.fire", "minecraft:fire_protection"),
            Map.entry("enchantment.protect.explosion", "minecraft:blast_protection"),
            Map.entry("enchantment.protect.fall", "minecraft:feather_falling"),
            Map.entry("enchantment.protect.projectile", "minecraft:projectile_protection"),
            Map.entry("enchantment.oxygen", "minecraft:respiration"),
            Map.entry("enchantment.waterWorker", "minecraft:aqua_affinity"),
            Map.entry("enchantment.thorns", "minecraft:thorns"),
            Map.entry("enchantment.damage.all", "minecraft:sharpness"),
            Map.entry("enchantment.damage.undead", "minecraft:smite"),
            Map.entry("enchantment.damage.arthropods", "minecraft:bane_of_arthropods"),
            Map.entry("enchantment.knockback", "minecraft:knockback"),
            Map.entry("enchantment.fire", "minecraft:fire_aspect"),
            Map.entry("enchantment.lootBonus", "minecraft:looting"),
            Map.entry("enchantment.digging", "minecraft:efficiency"),
            Map.entry("enchantment.untouching", "minecraft:silk_touch"),
            Map.entry("enchantment.durability", "minecraft:unbreaking"),
            Map.entry("enchantment.lootBonusDigger", "minecraft:fortune"),
            Map.entry("enchantment.arrowDamage", "minecraft:power"),
            Map.entry("enchantment.arrowKnockback", "minecraft:punch"),
            Map.entry("enchantment.arrowFire", "minecraft:flame"),
            Map.entry("enchantment.arrowInfinite", "minecraft:infinity"));

    static String vanillaDisplayCatalystFor(String enchantmentId) {
        return switch (enchantmentId) {
            case "minecraft:protection", "minecraft:fire_protection", "minecraft:blast_protection",
                 "minecraft:projectile_protection", "minecraft:thorns" -> "minecraft:iron_chestplate";
            case "minecraft:feather_falling" -> "minecraft:iron_boots";
            case "minecraft:respiration", "minecraft:aqua_affinity" -> "minecraft:iron_helmet";
            case "minecraft:sharpness", "minecraft:smite", "minecraft:bane_of_arthropods",
                 "minecraft:knockback", "minecraft:fire_aspect", "minecraft:looting" -> "minecraft:iron_sword";
            case "minecraft:power", "minecraft:punch", "minecraft:flame",
                 "minecraft:infinity" -> "minecraft:bow";
            default -> "minecraft:iron_pickaxe";
        };
    }

    static String matchInfusionEnchantment(String legacyName) {
        if (legacyName == null) return null;
        String normalized = legacyName.toLowerCase(Locale.ROOT);
        int dot = normalized.lastIndexOf('.');
        if (dot >= 0) normalized = normalized.substring(dot + 1);
        int colon = normalized.lastIndexOf(':');
        if (colon >= 0) normalized = normalized.substring(colon + 1);
        return INFUSION_ENCHANTMENTS.contains(normalized) ? normalized : null;
    }

    static String displayCatalystFor(String enchantment) {
        return switch (enchantment) {
            case "arcing", "essence" -> "minecraft:iron_sword";
            case "swift" -> "minecraft:iron_boots";
            case "agile" -> "minecraft:iron_leggings";
            case "infested" -> "minecraft:iron_chestplate";
            default -> "minecraft:iron_pickaxe";
        };
    }

    private ResourceLocation convertInfusionEnchantment(Tc4.InfusionEnchDto recipe) {
        String enchantment = matchInfusionEnchantment(recipe.enchantment());
        String vanillaEnchantment = enchantment == null && recipe.enchantment() != null
                ? VANILLA_ENCHANTMENTS.get(recipe.enchantment()) : null;
        if (enchantment == null && vanillaEnchantment == null) {
            skippedEnchantments++;
            Mappings.logOnce("infusionEnchantment:" + recipe.research() + ":" + recipe.enchantment(),
                    "Infusion enchantment {} (research {}) has no Thaumaturge InfusionEnchantment equivalent and was skipped",
                    recipe.enchantment(), recipe.research());
            return null;
        }
        List<Object> components = new ArrayList<>();
        for (ItemStack stack : recipe.components()) {
            if (stack == null) continue;
            Object converted = ingredient(stack);
            if (converted == null) return null;
            int count = Math.max(1, stack.stackSize);
            for (int i = 0; i < count; i++) components.add(converted);
        }
        if (components.isEmpty() || components.size() > 64 || recipe.aspects() == null || recipe.aspects().isEmpty()) {
            skippedEnchantments++;
            return null;
        }
        ResourceLocation id = nextRecipeId("infusion_enchantment", recipe.research());
        Map<String, Object> json = vanillaEnchantment != null
                ? Json.obj(
                        "type", "thaumaturgic_legacy:vanilla_infusion_enchantment",
                        "enchantment", vanillaEnchantment,
                        "components", components,
                        "aspects", aspectJsonList(recipe.aspects()),
                        "instability", recipe.instability(),
                        "xp", recipe.xp(),
                        "display_catalyst",
                        Json.obj("item", vanillaDisplayCatalystFor(vanillaEnchantment)))
                : Json.obj(
                        "type", "thaumaturge:infusion_enchantment",
                        "enchantment", enchantment,
                        "components", components,
                        "aspects", aspectJsonList(recipe.aspects()),
                        "display_catalyst", Json.obj("item", displayCatalystFor(enchantment)));
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings.NS + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    // ---------------------------------------------------------------- categories

    private void convertCategories() {
        // Canonical tabs: every harvested tab, plus tabs referenced only by
        // entries (their entries would otherwise point at a missing category).
        Map<String, Tc4.CategoryDto> tabs = new LinkedHashMap<>();
        for (Tc4.CategoryDto category : model.categories) tabs.put(category.tab(), category);
        for (Tc4.ResearchDto item : model.entries) {
            String tab = canonicalTab(item);
            if (tab != null && !tabs.containsKey(tab)) tabs.put(tab, null);
        }
        // Entries whose category value cannot resolve get their own category;
        // they must never silently fall into a native category.
        List<Tc4.ResearchDto> uncategorized = new ArrayList<>();
        for (Tc4.ResearchDto item : model.entries) {
            String tab = canonicalTab(item);
            if (tab == null || tab.isBlank()) uncategorized.add(item);
        }
        if (!uncategorized.isEmpty()) {
            LOG.warn("TC4 {} entries have no resolvable category: {}", uncategorized.size(),
                    uncategorized.stream().map(Tc4.ResearchDto::key).toList());
            Map<String, Object> json = Json.obj(
                    "formula", List.of(Json.obj("aspect", "thaumaturge:praecantatio", "amount", 10)),
                    "icon", "thaumaturge:textures/research/cat_auromancy.png",
                    "background", "thaumaturge:textures/gui/gui_research_back_3_smooth.png",
                    "overlay_background", "thaumaturge:textures/gui/gui_research_back_over.png",
                    "index", 950);
            putServer("data/" + Mappings.NS + "/thaumaturge/research_category/uncategorized.json", json);
            for (String locale : locales()) {
                langPut(locale, "research_category." + Mappings.NS + ".uncategorized",
                        "ja_jp".equals(locale) ? "未分類" : "Uncategorized");
            }
        }
        int index = 100;
        for (Map.Entry<String, Tc4.CategoryDto> e : tabs.entrySet()) {
            String tab = e.getKey();
            Tc4.CategoryDto category = e.getValue();
            if (Mappings.coreCategory(tab) != null) continue;
            List<Tc4.ResearchDto> tabEntries = new ArrayList<>();
            for (Tc4.ResearchDto item : model.entries) {
                if (tab.equals(canonicalTab(item))) tabEntries.add(item);
            }
            if (tabEntries.isEmpty()) {
                LOG.warn("TC4 tab {} has no convertible entries; no empty category was generated", tab);
                continue;
            }
            ResourceLocation id = categoryId(tab);
            Map<String, Integer> formula = new HashMap<>();
            for (Tc4.ResearchDto item : tabEntries) {
                for (Map.Entry<String, Integer> tag : item.tags().entrySet()) {
                    ResourceLocation aspectId = Mappings.aspectId(tag.getKey());
                    if (aspectId != null) formula.merge(aspectId.toString(), tag.getValue(), Integer::sum);
                }
            }
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(formula.entrySet());
            // Tie-break by aspect id so equal totals are deterministic
            // (formula is a HashMap; without this, tie order is unspecified).
            sorted.sort(Map.Entry.<String, Integer>comparingByValue().reversed()
                    .thenComparing(entry -> entry.getKey()));
            List<Object> formulaJson = new ArrayList<>();
            int max = sorted.isEmpty() ? 1 : sorted.get(0).getValue();
            for (int i = 0; i < Math.min(6, sorted.size()); i++) {
                int amount = i == 0 ? 30 : Math.max(5, Math.min(20, Math.round(30.0F * sorted.get(i).getValue() / max)));
                formulaJson.add(Json.obj("aspect", sorted.get(i).getKey(), "amount", amount));
            }
            if (formulaJson.isEmpty()) formulaJson.add(Json.obj("aspect", "thaumaturge:praecantatio", "amount", 10));
            String icon = validatedCategoryIcon(category, tab);
            String background = originalTabBackground(category, tab);
            if (background == null) background = "thaumaturge:textures/gui/gui_research_back_3_smooth.png";
            Map<String, Object> json = Json.obj(
                    "formula", formulaJson,
                    "icon", icon,
                    "background", background,
                    "overlay_background", "thaumaturge:textures/gui/gui_research_back_over.png",
                    "index", index++);
            putServer("data/" + Mappings.NS + "/thaumaturge/research_category/" + id.getPath() + ".json", json);
            for (String locale : locales()) {
                String name = LangHarvest.get(locale, "tc.research_category." + tab);
                if (name == null) name = LangHarvest.get(locale, "tc.research_category." + tab.toLowerCase(Locale.ROOT));
                if (name == null) name = LangHarvest.get(locale, "tc.research_category." + tab.toUpperCase(Locale.ROOT));
                if (name == null) name = researchLang(locale, "research_category.", tab);
                if (name == null) name = researchLang(locale, "category.", tab);
                if (name == null) name = tab;
                langPut(locale, "research_category." + Mappings.NS + "." + id.getPath(), name);
            }
        }
    }

    /** Jars searched for TC4 tab textures: 1.7.10 legacy mods + FML mod files. */
    private List<java.nio.file.Path> legacyJars() {
        List<java.nio.file.Path> jars = new ArrayList<>();
        for (org.kylepitcock.legacyconnector.api.LegacyMod mod
                : org.kylepitcock.legacyconnector.api.LegacyApi.mods(
                        org.kylepitcock.legacyconnector.api.LegacyVersion.V1_7_10)) {
            jars.add(mod.file());
        }
        try {
            net.neoforged.fml.ModList.get().getModFiles().forEach(file -> jars.add(file.getFile().getFilePath()));
        } catch (RuntimeException e) {
            LOG.debug("Could not list FML mod files for TC4 tab textures", e);
        }
        return jars;
    }

    private String validatedCategoryIcon(Tc4.CategoryDto category, String tab) {
        String fallback = "thaumaturge:textures/research/cat_auromancy.png";
        if (category == null || category.icon() == null || !category.icon().endsWith(".png")) return fallback;
        String icon = category.icon().toLowerCase(Locale.ROOT);
        String asset = CategoryBackgrounds.assetPath(icon);
        if (asset != null && CategoryBackgrounds.findJarWith(legacyJars(), asset) != null) return icon;
        Mappings.logOnce("tabicon:" + icon,
                "TC4 tab {} icon {} was not found in any legacy jar; using the native fallback icon", tab, icon);
        return fallback;
    }

    /**
     * Original-image version of the tab's legacy background (TC4 tab
     * backgrounds are single images; the client mixin renders bridge
     * categories as one cover image instead of Thaumaturge's tiling).
     * Null when no background texture is found.
     */
    private String originalTabBackground(Tc4.CategoryDto category, String tab) {
        if (category == null || category.background() == null) return null;
        String texture = category.background().toLowerCase(Locale.ROOT);
        if (!texture.endsWith(".png") && !texture.endsWith(".jpg")) texture += ".png";
        String asset = CategoryBackgrounds.assetPath(texture);
        if (asset == null) return null;
        java.nio.file.Path jar = CategoryBackgrounds.findJarWith(legacyJars(), asset);
        java.awt.image.BufferedImage image = CategoryBackgrounds.readJarImage(jar, asset);
        if (image == null) {
            Mappings.logOnce("tabbg:" + texture,
                    "TC4 tab {} background {} could not be read; using the native background", tab, texture);
            return null;
        }
        String path = "textures/gui/cat_" + Mappings.snake(tab) + "_back.png";
        String generatedId = Mappings.NS + ":" + path;
        byte[] png = CategoryBackgrounds.originalPng(generatedId, image);
        if (png == null) return null;
        client.put("assets/" + Mappings.NS + "/" + path, png);
        return generatedId;
    }

    // ---------------------------------------------------------------- entries

    /**
     * Per-category coordinate shifts centering each generated category's
     * entry bounding box on the origin (relative layout preserved), so
     * the Thaumonomicon's initial camera — centered on the visible
     * bounding box — opens on the tree instead of empty space. Native
     * categories keep legacy coordinates (designed against the core tabs
     * their native counterparts mirror).
     */
    private Map<String, int[]> categoryShifts() {
        Map<String, int[]> bounds = new HashMap<>();
        for (Tc4.ResearchDto item : model.entries) {
            ResourceLocation category = categoryId(canonicalTab(item));
            if (!category.getNamespace().equals(Mappings.NS)) continue;
            int[] b = bounds.computeIfAbsent(category.toString(),
                    k -> new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE});
            b[0] = Math.min(b[0], item.column());
            b[1] = Math.min(b[1], item.row());
            b[2] = Math.max(b[2], item.column());
            b[3] = Math.max(b[3], item.row());
        }
        Map<String, int[]> shifts = new HashMap<>();
        bounds.forEach((category, b) -> shifts.put(category,
                new int[] {-(b[0] + b[2]) / 2, -(b[1] + b[3]) / 2}));
        return shifts;
    }

    private Map<String, int[]> categoryShifts;

    private void convertEntries() {
        categoryShifts = categoryShifts();
        detectParentCycles();
        for (Tc4.ResearchDto item : model.entries) {
            try {
                convertEntry(item);
            } catch (Throwable t) {
                // One broken entry degrades to a placeholder (so parents and
                // counts stay consistent), never to a failed conversion.
                LOG.warn("TC4 entry {} could not be converted; emitting placeholder", item.key(), t);
                try {
                    ResourceLocation id = Mappings.GENERATED_IDS.get(item.key());
                    String path = id == null ? null : "data/" + Mappings.NS
                            + "/thaumaturge/research_entry/" + id.getPath() + ".json";
                    // categoryIdForEntry already counted this entry at the
                    // start of convertEntry; resolve without recounting.
                    if (path != null && !server.containsKey(path)) {
                        Map<String, Object> json = Json.obj(
                                "category", categoryId(canonicalTab(item)).toString(),
                                "name", "research." + Mappings.NS + "." + id.getPath() + ".title",
                                "column", item.column(),
                                "row", item.row(),
                                "icons", List.of("thaumaturge:thaumonomicon"),
                                "stages", List.of(Json.obj("text",
                                        "research." + Mappings.NS + ".placeholder.stage_0",
                                        "required_knowledge", List.of(Json.obj(
                                                "type", "theory",
                                                "category", categoryId(canonicalTab(item)).toString(),
                                                "amount", 1)))));
                        putServer(path, json);
                    }
                } catch (Throwable inner) {
                    LOG.warn("TC4 entry {} placeholder also failed; entry omitted", item.key(), inner);
                }
            }
        }
    }

    /**
     * Detects cycles in the generated-entry parent graph (A parent B,
     * B parent A) and records the back edges in {@link #droppedParentEdges}
     * so convertEntry can drop exactly those edges with a warning instead
     * of emitting a cyclic parent graph. Self-parents are handled in
     * convertEntry; stub-expansion cycles in resolveParents.
     */
    private void detectParentCycles() {
        Map<String, String> keyById = new HashMap<>();
        for (Map.Entry<String, ResourceLocation> e : Mappings.GENERATED_IDS.entrySet()) {
            keyById.putIfAbsent(e.getValue().toString(), e.getKey());
        }
        Map<String, List<String>> edges = new LinkedHashMap<>();
        for (Tc4.ResearchDto item : model.entries) {
            List<String> targets = new ArrayList<>();
            List<String> raw = new ArrayList<>();
            if (item.parents() != null) raw.addAll(List.of(item.parents()));
            if (item.parentsHidden() != null) raw.addAll(List.of(item.parentsHidden()));
            for (String parent : raw) {
                for (String resolved : resolveParents(parent, false, new HashSet<>(), 0)) {
                    String id = resolved.startsWith("~") ? resolved.substring(1) : resolved;
                    String targetKey = keyById.get(id);
                    if (targetKey != null && !targetKey.equals(item.key()) && !targets.contains(targetKey)) {
                        targets.add(targetKey);
                    }
                }
            }
            edges.put(item.key(), targets);
        }
        Map<String, Integer> state = new HashMap<>(); // 1 = on stack, 2 = done
        for (String key : edges.keySet()) {
            if (!state.containsKey(key)) visitParentGraph(key, edges, state, keyById);
        }
    }

    private void visitParentGraph(String key, Map<String, List<String>> edges,
                                  Map<String, Integer> state, Map<String, String> keyById) {
        state.put(key, 1);
        for (String target : edges.getOrDefault(key, List.of())) {
            Integer targetState = state.get(target);
            if (targetState != null && targetState == 1) {
                ResourceLocation targetId = Mappings.GENERATED_IDS.get(target);
                if (targetId != null && droppedParentEdges.add(key + "|" + targetId)) {
                    LOG.warn("TC4 research parent cycle: edge {} -> {} dropped", key, target);
                }
            } else if (targetState == null) {
                visitParentGraph(target, edges, state, keyById);
            }
        }
        state.put(key, 2);
    }

    /**
     * Rewrites one parent reference to generated parent ids. TC4 stub/virtual
     * parents (compat shims such as WGFAKE*) are replaced by their real
     * equivalent (fake prefix stripped) or by their own parents expanded
     * transitively — TC4 treats stubs as always-known, so no stub entry is
     * generated. Unresolvable parents are dropped with a log line.
     */
    private List<String> resolveParents(String key, boolean hidden, Set<String> seen, int depth) {
        List<String> out = new ArrayList<>();
        if (key == null || depth > 8) return out;
        if (!seen.add(key)) {
            Mappings.logOnce("stubCycle:" + key,
                    "TC4 stub parent expansion revisits {}; cyclic stub edge dropped", key);
            return out;
        }
        ResourceLocation id = Mappings.resolveResearch(key);
        if (id != null) {
            out.add((hidden ? "~" : "") + id);
            return out;
        }
        for (String prefix : List.of("WGFAKE", "FAKE")) {
            if (key.startsWith(prefix) && key.length() > prefix.length()) {
                ResourceLocation stripped = Mappings.resolveResearch(key.substring(prefix.length()));
                if (stripped != null) {
                    Mappings.logOnce("fakeparent:" + key,
                            "TC4 fake research key {} resolved via its real equivalent {}", key, stripped);
                    out.add((hidden ? "~" : "") + stripped);
                    return out;
                }
            }
        }
        Tc4.ResearchDto stub = null;
        for (Tc4.ResearchDto candidate : model.stubEntries) {
            if (candidate.key().equals(key)) stub = candidate;
        }
        if (stub != null) {
            if (stub.parents() != null) {
                for (String parent : stub.parents()) out.addAll(resolveParents(parent, hidden, seen, depth + 1));
            }
            if (stub.parentsHidden() != null) {
                for (String parent : stub.parentsHidden()) out.addAll(resolveParents(parent, true, seen, depth + 1));
            }
            if (!out.isEmpty()) {
                Mappings.logOnce("stubparent:" + key,
                        "TC4 stub parent {} rewritten to its own parents {}", key, out);
            }
            return out;
        }
        Mappings.logOnce("parent:" + key,
                "Research parent {} could not be resolved; the parent reference was dropped", key);
        return out;
    }


    private ResourceLocation resolveSibling(String sibling, String entryKey) {
        if (sibling != null) {
            ResourceLocation resolved = Mappings.resolveResearch(sibling);
            if (resolved != null) return resolved;
            for (String prefix : List.of("WGFAKE", "FAKE")) {
                if (sibling.startsWith(prefix) && sibling.length() > prefix.length()) {
                    ResourceLocation real = Mappings.resolveResearch(sibling.substring(prefix.length()));
                    if (real != null) {
                        Mappings.logOnce("fakesibling:" + sibling,
                                "TC4 fake research key {} resolved via its real equivalent {}",
                                sibling, real);
                        return real;
                    }
                }
            }
        }
        Mappings.logOnce("sibling-drop:" + entryKey + ":" + sibling,
                "Research sibling {} of entry {} could not be resolved; the sibling reference was dropped",
                sibling, entryKey);
        return null;
    }

    private void convertEntry(Tc4.ResearchDto item) {
        ResourceLocation id = Mappings.GENERATED_IDS.get(item.key());
        ResourceLocation category = categoryIdForEntry(item);
        String path = id.getPath();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("category", category.toString());
        json.put("name", "research." + Mappings.NS + "." + path + ".title");

        List<String> rawParents = new ArrayList<>();
        if (item.parents() != null) {
            for (String parent : item.parents()) rawParents.addAll(resolveParents(parent, false, new HashSet<>(), 0));
        }
        if (item.parentsHidden() != null) {
            for (String parent : item.parentsHidden()) rawParents.addAll(resolveParents(parent, true, new HashSet<>(), 0));
        }
        // Drop self-parents and cycle back-edges; dedupe by id, preferring
        // the non-hidden form when both are present.
        Map<String, String> parentById = new LinkedHashMap<>();
        for (String parent : rawParents) {
            String parentId = parent.startsWith("~") ? parent.substring(1) : parent;
            if (parentId.equals(id.toString())) {
                Mappings.logOnce("selfParent:" + item.key(),
                        "TC4 entry {} lists itself as a parent; self edge dropped", item.key());
                continue;
            }
            if (droppedParentEdges.contains(item.key() + "|" + parentId)) continue;
            String existing = parentById.get(parentId);
            if (existing == null || (existing.startsWith("~") && !parent.startsWith("~"))) {
                parentById.put(parentId, parent);
            }
        }
        List<String> parents = new ArrayList<>(parentById.values());
        if (!parents.isEmpty()) json.put("parents", parents);
        List<String> siblings = new ArrayList<>();
        if (item.siblings() != null) {
            for (String sibling : item.siblings()) {
                ResourceLocation resolved = resolveSibling(sibling, item.key());
                if (resolved == null) continue;
                if (resolved.equals(id)) {
                    Mappings.logOnce("selfSibling:" + item.key(),
                            "TC4 entry {} lists itself as a sibling; self edge dropped", item.key());
                    continue;
                }
                if (!siblings.contains(resolved.toString())) siblings.add(resolved.toString());
            }
        }
        if (!siblings.isEmpty()) json.put("siblings", siblings);

        int[] shift = categoryShifts == null ? new int[] {0, 0}
                : categoryShifts.getOrDefault(category.toString(), new int[] {0, 0});
        int[] override = golemancyLayoutCell(category, path);
        int[] cell = override != null
                ? placeCell(category, override[0], override[1])
                : placeCell(category, item.column() + shift[0], item.row() + shift[1]);
        json.put("column", cell[0]);
        json.put("row", cell[1]);

        List<String> meta = new ArrayList<>();
        if (item.round()) meta.add("round");
        if (item.hidden() || item.concealed() || item.lost()) meta.add("hidden");
        if (item.autoUnlock()) meta.add("autounlock");
        if (item.secondary()) meta.add("hex");
        if (item.special() && category.getPath().equals("eldritch")) meta.add("spiky");
        if (!meta.isEmpty()) json.put("meta", meta);

        String icon = entryIcon(item);
        if (icon != null) json.put("icons", List.of(icon));

        List<String> texts = new ArrayList<>();
        List<String> concealed = new ArrayList<>();
        List<ResourceLocation> recipeList = new ArrayList<>();
        for (Tc4.PageDto page : item.pages()) {
            switch (page.type()) {
                case "TEXT" -> {
                    if (page.text() != null) texts.add(page.text());
                }
                case "TEXT_CONCEALED" -> {
                    if (page.text() != null) concealed.add(page.text());
                }
                case "IMAGE" -> {
                    StringBuilder imageText = new StringBuilder();
                    if (page.image() != null) {
                        imageText.append("<IMG>").append(page.image().toLowerCase(Locale.ROOT)).append(":0:0:255:208:0.5</IMG>");
                    }
                    if (page.text() != null) imageText.append(page.text());
                    if (!imageText.isEmpty()) texts.add(imageText.toString());
                }
                case "ASPECTS" -> Mappings.logOnce("aspectPage:" + item.key(),
                        "Aspect list page of {} is represented by the entry's note aspects", item.key());
                case "COMPOUND_CRAFTING" -> Mappings.logOnce("constructPage:" + item.key(),
                        "Construct page of {} was not converted", item.key());
                default -> {
                    for (Object raw : pageRecipeObjects(page)) {
                        Tc4.RecipeDto dto = model.pageRecipes.get(raw);
                        ResourceLocation recipeId = dto == null ? null : convertRecipe(dto);
                        if (recipeId != null && !recipeList.contains(recipeId)) recipeList.add(recipeId);
                        else if (raw instanceof IRecipe vanilla) {
                            ResourceLocation vanillaId = vanillaIds.get(vanilla);
                            if (vanillaId != null && !recipeList.contains(vanillaId)) recipeList.add(vanillaId);
                        }
                    }
                }
            }
        }
        for (ResourceLocation recipeId : recipesByResearch.getOrDefault(item.key(), List.of())) {
            if (!recipeList.contains(recipeId)) recipeList.add(recipeId);
        }

        List<String> requirements = new ArrayList<>();
        collectTriggers(item, requirements);

        if (meta.contains("hidden") && parents.isEmpty()) {
            // Thaumaturge never shows a hidden entry with no parents. Trigger-
            // gated entries get the native first-steps parent (the native
            // scanned-entry pattern); ungated ones are unhidden.
            if (!requirements.isEmpty()) {
                json.put("parents", List.of("thaumaturge:first_steps"));
            } else {
                meta.remove("hidden");
                if (meta.isEmpty()) json.remove("meta");
                else json.put("meta", meta);
                Mappings.logOnce("unhide:" + item.key(),
                        "TC4 entry {} was hidden with no parents or triggers; hidden meta removed", item.key());
            }
        }

        Map<String, Object> stage0 = Json.obj("text", "research." + Mappings.NS + "." + path + ".stage_0");
        if (!requirements.isEmpty()) stage0.put("required_research", requirements);
        if (meta.contains("autounlock")) {
            // Autounlock means "no research puzzle", not "unlocked at
            // login": gate it behind its parents (see AutoUnlockGates).
            Object effectiveParents = json.get("parents");
            List<String> gateParents = new ArrayList<>();
            if (effectiveParents instanceof List<?> list) {
                for (Object parent : list) gateParents.add(String.valueOf(parent));
            }
            if (gateParents.isEmpty()) {
                if ((item.parents() == null || item.parents().length == 0)
                        && (item.parentsHidden() == null || item.parentsHidden().length == 0)) {
                    Mappings.logOnce("autounlock-no-parents:" + item.key(),
                            "Generated autounlock entry {} has no parents; it will unlock immediately",
                            item.key());
                } else {
                    Mappings.logOnce("autounlock-no-parents:" + item.key(),
                            "Generated autounlock entry {} has parents but none resolved; it will unlock immediately",
                            item.key());
                }
            }
            AutoUnlockGates.recordGenerated(id, gateParents);
        } else {
            // A TC4 entry is earned through its research note; the
            // Thaumaturge equivalent is a theory note anchored on the
            // entry's converted tags. Without a required_knowledge row the
            // note_aspects/complexity conversion is inert and the entry
            // completes by merely reading it.
            stage0.put("required_knowledge", List.of(Json.obj(
                    "type", "theory", "category", category.toString(), "amount", 1)));
        }
        Map<String, Object> stage1 = Json.obj("text", "research." + Mappings.NS + "." + path + ".stage_1");
        if (!recipeList.isEmpty()) {
            stage1.put("recipes", recipeList.stream().map(ResourceLocation::toString).toList());
        }
        int warp = Tc4.warp(item.key());
        if (warp > 0) stage1.put("warp", warp);
        json.put("stages", List.of(stage0, stage1));

        List<Object> noteAspects = aspectJsonList(item.tags());
        if (!noteAspects.isEmpty()) json.put("note_aspects", noteAspects);
        json.put("complexity", Math.max(1, Math.min(3, item.complexity())));

        putServer("data/" + Mappings.NS + "/thaumaturge/research_entry/" + path + ".json", json);

        for (String locale : locales()) {
            String title = researchLang(locale, ".name.", item.key());
            if (title == null) title = LangHarvest.get(locale, "tc.research_name." + item.key());
            langPut(locale, "research." + Mappings.NS + "." + path + ".title", title == null ? item.key() : title);
            String stage0Text = joinTexts(texts, locale);
            if (stage0Text == null) {
                String subtitle = LangHarvest.get(locale, "tc.research_text." + item.key());
                if (subtitle == null) subtitle = researchLang(locale, ".lore.", item.key());
                if (subtitle == null) subtitle = researchLang(locale, ".text.", item.key());
                stage0Text = subtitle == null ? (title == null ? item.key() : title) : convertText(subtitle, locale);
            }
            langPut(locale, "research." + Mappings.NS + "." + path + ".stage_0", stage0Text);
            String stage1Text = joinTexts(concealed, locale);
            if (stage1Text == null) stage1Text = texts.isEmpty() ? stage0Text : convertText(texts.get(texts.size() - 1), locale);
            langPut(locale, "research." + Mappings.NS + "." + path + ".stage_1", stage1Text);
        }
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
     * Addon research lang uses addon prefixes (ttresearch.name.KEY,
     * ttresearch.lore.KEY); find a key ending with the given infix + research key.
     */
    private String researchLang(String locale, String infix, String researchKey) {
        Map<String, String> map = LangHarvest.LANG.getOrDefault(locale, Map.of());
        String suffix = infix + researchKey;
        String best = null;
        for (String key : map.keySet()) {
            if (key.endsWith(suffix) && (best == null || key.length() < best.length())) best = key;
        }
        return best == null ? null : map.get(best);
    }

    private String joinTexts(List<String> texts, String locale) {
        if (texts.isEmpty()) return null;
        List<String> converted = new ArrayList<>();
        for (String text : texts) converted.add(convertText(text, locale));
        return String.join("<PAGE>", converted);
    }

    private String entryIcon(Tc4.ResearchDto item) {
        if (item.iconItem() != null) {
            ResourceLocation id = Mappings.modernItemId(item.iconItem());
            if (id != null) return safeEntryIcon(id);
            // Model-less legacy blocks (fire, liquids, portals) convert to
            // an empty modern stack; resolve them by legacy registry name
            // so they still get their cropped texture icon.
            String legacyName = Mappings.legacyRegistryName(item.iconItem());
            if (legacyName != null) {
                String normalized = switch (legacyName) {
                    case "minecraft:portal" -> "minecraft:nether_portal";
                    case "minecraft:lit_redstone_ore" -> "minecraft:redstone_ore";
                    case "minecraft:lit_furnace" -> "minecraft:furnace";
                    default -> legacyName;
                };
                ResourceLocation parsed = ResourceLocation.tryParse(normalized);
                if (parsed != null && MODELESS_BLOCK_ICONS.containsKey(normalized)) {
                    return safeEntryIcon(parsed);
                }
                if (parsed != null && Mappings.itemExists(parsed)) return normalized;
                Mappings.logOnce("iconEmpty:" + item.key(),
                        "Icon stack of {} ({}) converts to an empty modern stack; using the fallback icon",
                        item.key(), legacyName);
            }
        }
        if (item.iconResource() != null) {
            String value = item.iconResource().toLowerCase(Locale.ROOT);
            if (value.endsWith(".png")) {
                // Validate existence like validatedCategoryIcon does for
                // tab icons; an unverified .png reference renders as a
                // missing texture in the Thaumonomicon.
                String asset = CategoryBackgrounds.assetPath(value);
                if (asset != null && CategoryBackgrounds.findJarWith(legacyJars(), asset) != null) {
                    return value;
                }
                Mappings.logOnce("entryIcon:" + value,
                        "TC4 entry {} icon {} was not found in any legacy jar; using the fallback icon",
                        item.key(), value);
                return "thaumaturge:textures/research/cat_auromancy.png";
            }
            ResourceLocation parsed = ResourceLocation.tryParse(value);
            if (parsed != null && Mappings.itemExists(parsed)) return value;
        }
        return "thaumaturge:textures/research/cat_auromancy.png";
    }


    /**
     * Vanilla blocks with no item model in 1.21.1 (fire, liquids, portals):
     * using them as item icons renders the missing-texture checker (FM's
     * HELLFIRE entry uses a fire-block icon). They get a cropped texture
     * icon from the block texture instead, or a renderable substitute item
     * when the texture cannot be read.
     */
    private static final Map<String, String[]> MODELESS_BLOCK_ICONS = Map.of(
            "minecraft:fire", new String[] {"block/fire_0", "minecraft:fire_charge"},
            "minecraft:lava", new String[] {"block/lava_still", "minecraft:lava_bucket"},
            "minecraft:water", new String[] {"block/water_still", "minecraft:water_bucket"},
            "minecraft:nether_portal", new String[] {"block/nether_portal", "minecraft:obsidian"},
            "minecraft:end_portal", new String[] {"block/end_portal", "minecraft:ender_eye"},
            "minecraft:frosted_ice", new String[] {"block/frosted_ice_0", "minecraft:ice"});

    private final Map<String, String> modelessIcons = new HashMap<>();

    private String safeEntryIcon(ResourceLocation id) {
        String[] spec = MODELESS_BLOCK_ICONS.get(id.toString());
        if (spec == null) return id.toString();
        return modelessIcons.computeIfAbsent(id.toString(), key -> {
            String cropped = croppedVanillaTextureIcon(spec[0]);
            if (cropped != null) return cropped;
            Mappings.logOnce("modelessicon:" + key,
                    "Icon item {} has no item model and its texture could not be read; using {} as its icon",
                    key, spec[1]);
            return spec[1];
        });
    }

    /** Crops the first frame of a vanilla block texture into a generated icon, or null. */
    private String croppedVanillaTextureIcon(String texturePath) {
        String resource = "assets/minecraft/textures/" + texturePath + ".png";
        byte[] bytes = null;
        try {
            var module = ModuleLayer.boot().findModule("minecraft");
            if (module.isPresent()) {
                try (var in = module.get().getResourceAsStream(resource)) {
                    if (in != null) bytes = in.readAllBytes();
                }
            }
        } catch (Exception ignored) {
            // fall through to classloader lookup
        }
        if (bytes == null) {
            try (var in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
                if (in != null) bytes = in.readAllBytes();
            } catch (Exception ignored) {
                // fall through
            }
        }
        if (bytes == null) {
            try (var in = Converter.class.getResourceAsStream("/" + resource)) {
                if (in != null) bytes = in.readAllBytes();
            } catch (Exception ignored) {
                // fall through
            }
        }
        if (bytes == null) return null;
        try {
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (image == null) return null;
            int w = image.getWidth();
            int h = image.getHeight();
            if (h > w) image = image.getSubimage(0, 0, w, w);
            String name = texturePath.substring(texturePath.lastIndexOf('/') + 1);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", out);
            client.put("assets/" + Mappings.NS + "/textures/icons/" + name + ".png", out.toByteArray());
            LOG.info("Cropped model-less block icon {} from vanilla texture {}", name, texturePath);
            return Mappings.NS + ":textures/icons/" + name + ".png";
        } catch (Exception e) {
            LOG.warn("Could not crop vanilla texture {} for an icon", texturePath, e);
            return null;
        }
    }

    /**
     * Display layout for the TC4 entries merged into the native
     * thaumaturge:golemancy tab. Their raw TC4 coordinates were designed
     * for the TC4-only tab, so in the merged tab they landed scattered
     * between the native seal/material entries (and the tiny golem
     * accessories far south-east at row 11), making the wiring hard to
     * read. The research tree (parents/siblings) is unchanged; only the
     * display cell moves. The TC4 additions form a band south of the
     * native tree (native rows end at 8): animation cores under their
     * seal parents in the west (corealchemy below its parent coreliquid),
     * golem materials in a row in the east, and the tiny accessories in
     * a row below the materials. Returns null for every other entry.
     */
    private static int[] golemancyLayoutCell(ResourceLocation category, String path) {
        if (!category.toString().equals("thaumaturge:golemancy")) return null;
        return switch (path) {
            case "coreliquid" -> new int[] {-7, 10};
            case "corealchemy" -> new int[] {-7, 12};
            case "corefishing" -> new int[] {-4, 10};
            case "golemstraw" -> new int[] {0, 10};
            case "golemflesh" -> new int[] {2, 10};
            case "golemtallow" -> new int[] {4, 10};
            case "golemstone" -> new int[] {6, 10};
            case "tinydart" -> new int[] {0, 12};
            case "tinyarmor" -> new int[] {2, 12};
            case "tinyhammer" -> new int[] {4, 12};
            default -> null;
        };
    }

    private int[] placeCell(ResourceLocation category, int column, int row) {
        String prefix = category + "|";
        if (occupiedCells.add(prefix + column + "," + row)) return new int[] {column, row};
        for (int radius = 1; radius < 40; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != radius) continue;
                    if (occupiedCells.add(prefix + (column + dx) + "," + (row + dy))) {
                        return new int[] {column + dx, row + dy};
                    }
                }
            }
        }
        return new int[] {column, row};
    }

    private void collectTriggers(Tc4.ResearchDto item, List<String> requirements) {
        for (ItemStack stack : item.itemTriggers()) {
            if (stack == null) continue;
            ResourceLocation itemId = Mappings.modernItemId(stack);
            if (itemId == null) {
                Mappings.logOnce("itemTrigger:" + item.key(), "Item trigger of {} could not be resolved", item.key());
                continue;
            }
            String key = "thaumaturge:scanned/item/" + itemId.getNamespace() + "/" + itemId.getPath();
            requirements.add(key);
            scannedEntries.putIfAbsent(key, new ScannedEntry(safeEntryIcon(itemId),
                    BuiltInRegistries.ITEM.get(itemId).getDescriptionId()));
        }
        if (item.entityTriggers() != null) {
            for (String entityName : item.entityTriggers()) {
                ResourceLocation entityId = resolveEntity(entityName);
                if (entityId == null) {
                    Mappings.logOnce("entityTrigger:" + entityName, "Entity trigger {} could not be resolved", entityName);
                    continue;
                }
                String key = "thaumaturge:scanned/entity/" + entityId.getNamespace() + "/" + entityId.getPath();
                requirements.add(key);
                scannedEntries.putIfAbsent(key, new ScannedEntry(entityIcon(entityId),
                        BuiltInRegistries.ENTITY_TYPE.get(entityId).getDescriptionId()));
            }
        }
        for (String tag : item.aspectTriggers()) {
            ResourceLocation aspectId = Mappings.aspectId(tag);
            if (aspectId != null) {
                requirements.add("thaumaturge:scanned/aspect/" + aspectId.getNamespace() + "/" + aspectId.getPath());
            }
        }
        if (item.lost() && !item.tags().isEmpty() && item.primaryTag() != null) {
            ResourceLocation aspectId = Mappings.aspectId(item.primaryTag());
            if (aspectId != null) {
                requirements.add("thaumaturge:scanned/aspect/" + aspectId.getNamespace() + "/" + aspectId.getPath());
            }
        }
    }

    private final Map<String, String> entityIcons = new HashMap<>();
    private List<java.nio.file.Path> entityIconJars;

    /**
     * Icon for a scanned-entity entry. Thaumaturge's ResearchIcon is only a
     * ResourceLocation plus a kind (texture when the path ends in .png, item
     * otherwise), so it cannot carry the meta/component that distinguishes
     * variants of TC4/TH's single custom spawn-egg item
     * (thaumcraft_l1710:itemspawneregg metas 0-28, thaumichorizons:spawneregg);
     * SpawnEggItem.byId therefore never resolves those entities and the bare
     * custom-egg item id would render the same default variant for all of
     * them. Resolution order: a real per-type spawn egg, then the original
     * research texture r_&lt;entity&gt;.png (Thaumaturge native scanned
     * entries use these; TC4 names squash underscores, e.g.
     * r_taintcrawler.png, so both spellings are tried, in the thaumaturge
     * namespace first and then the TC4 namespace, verified against the
     * actual jars), then a Thaumaturge-equivalent spawn egg item, and only
     * then the wisp fallback, logged once per entity so an E2 run can count
     * the unresolved remainder.
     */
    private String entityIcon(ResourceLocation entityId) {
        return entityIcons.computeIfAbsent(entityId.toString(), key -> resolveEntityIcon(entityId));
    }

    private String resolveEntityIcon(ResourceLocation entityId) {
        var type = BuiltInRegistries.ENTITY_TYPE.get(entityId);
        SpawnEggItem egg = type == null ? null : SpawnEggItem.byId(type);
        if (egg != null) {
            ResourceLocation eggId = BuiltInRegistries.ITEM.getKey(egg);
            if (eggId != null) return eggId.toString();
        }
        String path = entityId.getPath();
        // Native scanned entries rename three icons outright
        // (brainy_zombie -> r_angryzombie, eldritch_crab -> r_crab,
        // thaumic_slime -> r_thaumslime in Thaumaturge 1.1.1).
        String alias = switch (path) {
            case "brainy_zombie" -> "angryzombie";
            case "eldritch_crab" -> "crab";
            case "thaumic_slime" -> "thaumslime";
            default -> null;
        };
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        if (alias != null) names.add(alias);
        names.add(path.replace("_", ""));
        names.add(path);
        if (entityIconJars == null) entityIconJars = legacyJars();
        for (String ns : List.of("thaumaturge", Mappings.tc4Namespace(), "thaumcraft")) {
            for (String name : names) {
                String texture = ns + ":textures/research/r_" + name + ".png";
                String asset = CategoryBackgrounds.assetPath(texture);
                if (asset != null && CategoryBackgrounds.findJarWith(entityIconJars, asset) != null) {
                    return texture;
                }
            }
        }
        ResourceLocation nativeEgg = ResourceLocation.fromNamespaceAndPath(
                "thaumaturge", path + "_spawn_egg");
        if (Mappings.itemExists(nativeEgg)) return nativeEgg.toString();
        Mappings.logOnce("entityicon:" + entityId,
                "Scanned entity {} has no spawn egg, r_ research texture or Thaumaturge-equivalent "
                        + "spawn egg; using the wisp fallback icon", entityId);
        return "thaumaturge:textures/research/r_wisp.png";
    }

    /** Resolves a TC4 entity name ("Skeleton", "Thaumcraft.Wisp") to a modern entity type id. */
    static ResourceLocation resolveEntity(String name) {
        if (name == null || name.isBlank()) return null;
        String entityPart = name;
        String modPart = null;
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            modPart = name.substring(0, dot).toLowerCase(Locale.ROOT);
            entityPart = name.substring(dot + 1);
        }
        String snake = Mappings.snake(entityPart);
        String lower = entityPart.toLowerCase(Locale.ROOT);
        boolean tc4 = "thaumcraft".equals(modPart);
        String preferred = modPart == null ? "minecraft"
                : tc4 ? Mappings.tc4Namespace() : modPart;
        String secondary = tc4 ? "thaumaturge"
                : modPart != null && Mappings.tc4Namespace().endsWith("_l1710")
                        ? modPart + "_l1710" : null;
        ResourceLocation secondaryMatch = null;
        ResourceLocation fallback = null;
        for (Map.Entry<net.minecraft.resources.ResourceKey<net.minecraft.world.entity.EntityType<?>>, net.minecraft.world.entity.EntityType<?>> e
                : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
            ResourceLocation id = e.getKey().location();
            if (!id.getPath().equals(snake) && !id.getPath().equals(lower)) continue;
            if (id.getNamespace().equals(preferred)) return id;
            if (secondaryMatch == null && id.getNamespace().equals(secondary)) {
                secondaryMatch = id;
            }
            // With TC6 installed the plain "thaumcraft" namespace is TC6's;
            // never bind a TC4 name to it via the order-dependent fallback.
            if (fallback == null && !(tc4 && id.getNamespace().equals("thaumcraft"))) {
                fallback = id;
            }
        }
        return secondaryMatch != null ? secondaryMatch : fallback;
    }

    // ---------------------------------------------------------------- data maps / scans

    /**
     * TC4 BlockCrystal was an infusion stabiliser (canStabaliseInfusion always
     * true), but Thaumaturge's crystal clusters neither implement
     * AltarStabiliser nor sit in its infusion_stabilisers block tag, so a
     * TC4-style altar loses that stabilisation after conversion. Append the
     * seven Thaumaturge crystal clusters to the tag through the generated
     * pack (tag files merge across packs, so the upstream skull entries stay).
     * Tag-path pairs score the standard 0.1 with identity = the block itself
     * (InfusionStabilitySurvey normalises only skulls), so same-aspect pairs
     * stabilise while different-aspect pairs do not; TC4 ignored meta, and
     * closing that gap would need countsAs normalisation upstream.
     */
    private void convertInfusionStabilisers() {
        List<Object> values = new ArrayList<>();
        for (String aspect : List.of("aer", "ignis", "aqua", "terra", "ordo", "perditio", "vitium")) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("thaumaturge", "crystal_" + aspect);
            if (BuiltInRegistries.BLOCK.containsKey(id)) values.add(id.toString());
        }
        if (!values.isEmpty()) {
            putServer("data/thaumaturge/tags/block/infusion_stabilisers.json",
                    Json.obj("replace", false, "values", values));
        }
    }

    /**
     * Every registered entity type that is the same creature as {@code entityId}
     * under another namespace: the thaumaturge same-path equivalent, the
     * thaumcraft (TC4) id, and the resolved id itself, deduplicated. Same
     * candidate set as Converter6.registerScannedEntity.
     */
    private static List<ResourceLocation> entityEquivalents(ResourceLocation entityId) {
        List<ResourceLocation> equivalents = new ArrayList<>();
        for (ResourceLocation candidate : List.of(
                ResourceLocation.fromNamespaceAndPath("thaumaturge", entityId.getPath()),
                ResourceLocation.fromNamespaceAndPath("thaumcraft", entityId.getPath()),
                entityId)) {
            if (BuiltInRegistries.ENTITY_TYPE.containsKey(candidate) && !equivalents.contains(candidate)) {
                equivalents.add(candidate);
            }
        }
        if (equivalents.isEmpty()) equivalents.add(entityId);
        return equivalents;
    }

    private void convertDataMaps() {
        Map<String, Object> itemValues = new TreeMap<>();
        Map<String, Object> entityValues = new TreeMap<>();
        for (Tc4.ObjectTagDto tag : model.objectTags) {
            if (tag.item() instanceof Item item) addObjectTag(itemValues, item, tag.meta(), tag.aspects());
        }
        if (!itemValues.isEmpty()) {
            putServer("data/thaumaturge/data_maps/item/base_aspects.json", Json.obj("values", itemValues));
        }
        for (Tc4.EntityTagDto tags : model.entityTags) {
            ResourceLocation entityId = resolveEntity(tags.entityName());
            if (entityId == null) {
                Mappings.logOnce("entityTag:" + tags.entityName(), "Entity tag {} could not be resolved", tags.entityName());
                continue;
            }
            List<Object> aspects = aspectJsonList(tags.aspects());
            if (!aspects.isEmpty()) {
                // Mirror onto every equivalent entity (thaumaturge same-path
                // included), like the TC6 half: the Thaumaturge-native
                // equivalent is the one players actually meet, and it must
                // carry the TC4 aspects too.
                for (ResourceLocation equivalent : entityEquivalents(entityId)) {
                    entityValues.put(equivalent.toString(), aspects);
                }
            }
            String key = "thaumaturge:scanned/entity/" + entityId.getNamespace() + "/" + entityId.getPath();
            scannedEntries.putIfAbsent(key, new ScannedEntry(entityIcon(entityId),
                    BuiltInRegistries.ENTITY_TYPE.get(entityId).getDescriptionId()));
        }
        if (!entityValues.isEmpty()) {
            putServer("data/thaumaturge/data_maps/entity_type/entity_aspects.json", Json.obj("values", entityValues));
        }
    }

    private void addObjectTag(Map<String, Object> values, Item item, int meta, Map<String, Integer> aspects) {
        List<Object> json = aspectJsonList(aspects);
        if (json.isEmpty()) return;
        if (meta == 32767 || meta < 0) {
            // Wildcard tag: resolve every meta through the core remap so mapped
            // variants (e.g. itemresource_2 -> thaumaturge:thaumium_ingot) land.
            for (int variant = 0; variant <= 31; variant++) putObjectTag(values, item, variant, json);
            return;
        }
        putObjectTag(values, item, meta, json);
    }

    /** Puts aspects under both the core-mapped id and the raw legacy id. */
    private void putObjectTag(Map<String, Object> values, Item item, int meta, List<Object> json) {
        ItemStack legacy = new ItemStack(item, 1, meta);
        ResourceLocation mapped = Mappings.modernItemId(legacy);
        if (mapped != null) values.put(mapped.toString(), json);
        net.minecraft.world.item.ItemStack raw = ItemStack.mcc$toModern(legacy);
        if (raw != null && !raw.isEmpty()) {
            ResourceLocation rawId = BuiltInRegistries.ITEM.getKey(raw.getItem());
            if (rawId != null) values.put(rawId.toString(), json);
        }
    }

    private void convertScans() {
        // No scanned category and no generated scanned research entries:
        // TC4 had no scanned-entry grid in the Thaumonomicon, and most
        // Thaumaturge native scan keys (26 of 38 in 1.1.1) likewise have no
        // research_entry. ScanBindings.progressResearch learns and marks
        // such entry-less keys complete, and parents/required_research can
        // reference them (native flux_cleanup -> f_toomuchflux). Emitting a
        // hidden hex entry per scanned key instead stacks a grid of
        // isolated entries above/below thaumaturge:basics once known.
        // Only the scan definitions are emitted here.
        for (Map.Entry<String, ScannedEntry> e : scannedEntries.entrySet()) {
            String key = e.getKey();
            String path = key.substring("thaumaturge:".length());

            Map<String, Object> scan = Json.obj("key", key);
            String[] parts = path.split("/");
            if (parts.length == 4 && parts[1].equals("item")) {
                ResourceLocation itemId = ResourceLocation.fromNamespaceAndPath(parts[2], parts[3]);
                scan.put("items", List.of(itemId.toString()));
                net.minecraft.world.item.Item item = Mappings.itemById(itemId);
                if (item instanceof BlockItem blockItem) {
                    ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(blockItem.getBlock());
                    if (blockId != null) scan.put("blocks", List.of(blockId.toString()));
                }
                putServer("data/" + Mappings.NS + "/thaumaturge/scan/item/" + parts[2] + "/" + parts[3] + ".json", scan);
            } else if (parts.length == 4 && parts[1].equals("entity")) {
                ResourceLocation entityId = ResourceLocation.fromNamespaceAndPath(parts[2], parts[3]);
                // The scanned key stays on the resolved (TC4-namespace) id so
                // existing progress and required_research references keep
                // working, but the scan definition lists every equivalent
                // entity: scanning the thaumaturge same-path equivalent
                // completes the TC4 key as well (TC6 registerScannedEntity
                // lists the same equivalents under its thaumaturge key).
                List<Object> entities = new ArrayList<>();
                for (ResourceLocation equivalent : entityEquivalents(entityId)) {
                    entities.add(equivalent.toString());
                }
                scan.put("entities", entities);
                putServer("data/" + Mappings.NS + "/thaumaturge/scan/entity/" + parts[2] + "/" + parts[3] + ".json", scan);
            }
        }
    }

    /**
     * Emits the research-note addendum for the native infusion-enchantment
     * entry (fix2 condition 2, choice (a); eldest R1 hold
     * 0mxplojly163d5l4t2e634n36334z). INFUSIONENCHANTMENT maps to the native
     * entry thaumaturge:infusion_enchantment (research_map.tsv), so the
     * note must ride on a GeneratedPack TOP override of the native entry,
     * not on a generated thaumaturgic_legacy entry. All fields except
     * addenda are a copy of Thaumaturge 1.1.1's native entry; re-diff
     * against the native file on every Thaumaturge version bump, or the
     * copy goes stale and shadows the update. Uses only the existing
     * putServer/langPut mechanisms; no static resources are placed.
     */
    private void emitInfusionEnchantmentNote() {
        Map<String, Object> entry = Json.obj(
                "category", "thaumaturge:infusion",
                "name", "research.thaumaturge.infusion_enchantment.title",
                "parents", List.of("thaumaturge:elemental_tools"),
                "column", -6,
                "row", 4,
                "icons", List.of("thaumaturge:textures/research/r_inf_enchant.png"),
                "stages", List.of(
                        Json.obj("text", "research.thaumaturge.infusion_enchantment.stage_0",
                                "obtain", List.of(Json.obj("items", List.of("minecraft:enchanted_book"),
                                        "amount", 1,
                                        "components", Json.obj("minecraft:stored_enchantments",
                                                Json.obj("levels", Json.obj("minecraft:sharpness", 1))))),
                                "required_knowledge", List.of(Json.obj("type", "theory",
                                        "category", "thaumaturge:infusion", "amount", 2))),
                        Json.obj("text", "research.thaumaturge.infusion_enchantment.stage_1",
                                "recipes", List.of(
                                        "thaumaturge:infusion_enchantment/burrowing",
                                        "thaumaturge:infusion_enchantment/collector",
                                        "thaumaturge:infusion_enchantment/destructive",
                                        "thaumaturge:infusion_enchantment/refining",
                                        "thaumaturge:infusion_enchantment/sounding",
                                        "thaumaturge:infusion_enchantment/arcing",
                                        "thaumaturge:infusion_enchantment/essence",
                                        "thaumaturge:infusion_enchantment/lamplight",
                                        "thaumaturge:arcane_workbench/arcane_grindstone"))),
                "note_aspects", List.of(
                        Json.obj("aspect", "thaumaturge:praecantatio", "amount", 6),
                        Json.obj("aspect", "thaumaturge:cognitio", "amount", 3),
                        Json.obj("aspect", "thaumaturge:aversio", "amount", 3),
                        Json.obj("aspect", "thaumaturge:praemunio", "amount", 3),
                        Json.obj("aspect", "thaumaturge:instrumentum", "amount", 3)),
                "complexity", 3,
                "addenda", List.of(Json.obj("text", INFUSION_ENCHANTMENT_ADDENDUM_KEY)));
        putServer("data/thaumaturge/thaumaturge/research_entry/infusion_enchantment.json", entry);
        langPut("en_us", INFUSION_ENCHANTMENT_ADDENDUM_KEY,
                "§oLegacy bridge note§r<DIV>Through the legacy bridge, ordinary enchantments can also be applied by infusion, at an essentia and experience cost. Two old enchantments cannot be granted this way: Repair and Haste have no equivalent in this age and are skipped by the bridge.");
        langPut("ja_jp", INFUSION_ENCHANTMENT_ADDENDUM_KEY,
                "§o旧き橋渡しの注記§r<DIV>旧き橋渡しを通じ、通常のエンチャントもエッセンスと経験値を費やして注入で付与できる。ただし旧いエンチャントのうち「修復（Repair）」と「加速（Haste）」はこの時代に対応物がなく、橋渡しでは付与できない。");
    }

    /**
     * Emits the TC4 golem coexistence addendum for the native
     * base_golemancy entry (golem coexistence card 0mxwxxp5s4t57222r1j5d1u3f6t1p,
     * eldest decision 0mxwzaipr464p2k6o0p2q6e703e5s). GOLEMBELL maps to the
     * native entry thaumaturge:base_golemancy (research_map.tsv), so the
     * note rides on a GeneratedPack TOP override of the native entry, same
     * mechanism as emitInfusionEnchantmentNote. All fields except addenda
     * are a copy of Thaumaturge 1.1.1's native entry; re-diff against the
     * native file on every Thaumaturge version bump. The addendum text
     * harvests the TC4 Thaumonomicon pages GOLEMBELL.1/.2 and
     * COREGATHER.1/.2 via LangHarvest; on harvest failure only the
     * coexistence note is emitted, so the research entry itself never
     * breaks. TC4 golems coexist with Thaumaturge golems (placer items
     * stay independent; core/seal commonality is probe-gated).
     */
    private void emitGolemCoexistNote() {
        Map<String, Object> entry = Json.obj(
                "category", "thaumaturge:golemancy",
                "name", "research.thaumaturge.base_golemancy.title",
                "parents", List.of("thaumaturge:unlock_golemancy"),
                "column", 0,
                "row", -1,
                "meta", List.of("round", "hidden"),
                "icons", List.of("thaumaturge:textures/research/cat_golemancy.png"),
                "stages", List.of(
                        Json.obj("text", "research.thaumaturge.base_golemancy.stage_0")),
                "note_aspects", List.of(
                        Json.obj("aspect", "thaumaturge:machina", "amount", 4),
                        Json.obj("aspect", "thaumaturge:motus", "amount", 3),
                        Json.obj("aspect", "thaumaturge:spiritus", "amount", 3)),
                "complexity", 2,
                "addenda", List.of(Json.obj("text", GOLEM_COEXIST_ADDENDUM_KEY)));
        putServer("data/thaumaturge/thaumaturge/research_entry/base_golemancy.json", entry);
        for (String locale : locales()) {
            StringBuilder text = new StringBuilder();
            boolean ja = locale.equals("ja_jp");
            text.append(ja
                    ? "§o旧きゴーレムとの共存§r<DIV>この研究の解放により、Thaumaturgeのゴーレムに加えて旧き時代のゴーレムも作れるようになる。両者は並行して存在し、対応するシール／コア研究は一緒に解放される。<DIV>対応するThaumaturgeのシールを旧きゴーレムへ右クリックすると、対応するアニメーションコアとして装着できる。ただしDecanting／Alchemy／Fishingのコアに対応するシールはなく、それらは旧きアニメーションコアで装着すること。breaker／provider／advanced／blankのシールは旧きゴーレムには装着できない。"
                    : "§oCoexistence with the old golems§r<DIV>Unlocking this research also makes the golems of the old age craftable alongside Thaumaturge golems. The two kinds coexist, and corresponding seal/core research unlocks together.<DIV>Right-clicking an old golem with the corresponding Thaumaturge seal fits it as the corresponding animation core. The Decanting, Alchemy and Fishing cores have no corresponding seal; fit those with the old animation cores. Breaker, provider, advanced and blank seals cannot be fitted to the old golems.");
            for (String pageKey : List.of(
                    "tc.research_page.GOLEMBELL.1", "tc.research_page.GOLEMBELL.2",
                    "tc.research_page.COREGATHER.1", "tc.research_page.COREGATHER.2")) {
                String page = LangHarvest.get(locale, pageKey);
                if (page != null && !page.isBlank()) {
                    text.append("<DIV>").append(convertText(page, locale));
                }
            }
            langPut(locale, GOLEM_COEXIST_ADDENDUM_KEY, text.toString());
        }
    }

    /**
     * addendum text harvests the TC4 page HOVERGIRDLE.1 via LangHarvest; on
     * harvest failure only the bridge note is emitted, so the research
     * entry itself never breaks.
     */
    private void emitHoverGirdleNote() {
        Map<String, Object> entry = Json.obj(
                "category", "thaumaturge:infusion",
                "name", "research.thaumaturge.thaumostatic_harness.title",
                "parents", List.of("thaumaturge:boots_traveller"),
                "column", -2,
                "row", 0,
                "icons", List.of("thaumaturge:thaumostatic_harness"),
                "stages", List.of(
                        Json.obj("text", "research.thaumaturge.thaumostatic_harness.stage_0",
                                "required_knowledge", List.of(
                                        Json.obj("type", "theory",
                                                "category", "thaumaturge:infusion", "amount", 1),
                                        Json.obj("type", "theory",
                                                "category", "thaumaturge:artifice", "amount", 1)),
                                "required_research", List.of(
                                        "thaumaturge:scanned/aspect/thaumaturge/volatus",
                                        "thaumaturge:scanned/aspect/thaumaturge/machina")),
                        Json.obj("text", "research.thaumaturge.thaumostatic_harness.stage_1",
                                "recipes", List.of("thaumaturge:infusion/thaumostatic_harness"))),
                "note_aspects", List.of(
                        Json.obj("aspect", "thaumaturge:volatus", "amount", 4),
                        Json.obj("aspect", "thaumaturge:motus", "amount", 4),
                        Json.obj("aspect", "thaumaturge:aer", "amount", 4),
                        Json.obj("aspect", "thaumaturge:machina", "amount", 2)),
                "complexity", 3,
                "addenda", List.of(Json.obj("text", HOVER_GIRDLE_ADDENDUM_KEY,
                        "recipes", List.of("thaumaturgic_legacy6:thaumostatic_girdle"))));
        putServer("data/thaumaturge/thaumaturge/research_entry/thaumostatic_harness.json", entry);
        for (String locale : locales()) {
            StringBuilder text = new StringBuilder();
            boolean ja = locale.equals("ja_jp");
            text.append(ja
                    ? "§o滞空の帯（Thaumostatic Girdle）§r<DIV>旧き時代の滞空の帯も、この研究の解放により注入で作れるようになる。ハーネスと併せて装備すると滞空速度が上がり、燃料消費もわずかに増える。"
                    : "§oThaumostatic Girdle§r<DIV>Unlocking this research also makes the hover girdle of the old age craftable by infusion. Worn together with the harness it raises hover speed at a slightly higher fuel cost.");
            String page = LangHarvest.get(locale, "tc.research_page.HOVERGIRDLE.1");
            if (page != null && !page.isBlank()) {
                text.append("<DIV>").append(convertText(page, locale));
            }
            langPut(locale, HOVER_GIRDLE_ADDENDUM_KEY, text.toString());
        }
    }

    // ---------------------------------------------------------------- wand part assets

    private void convertWandPartAssets() {
        Map<String, Tc4.WandCapDto> caps = new HashMap<>();
        for (Tc4.WandCapDto cap : Tc4.wandCaps()) caps.put(cap.tag(), cap);
        Map<String, Tc4.WandRodDto> rods = new HashMap<>();
        for (Tc4.WandRodDto rod : Tc4.wandRods()) rods.put(rod.tag(), rod);
        for (Map.Entry<String, ResourceLocation> e : model.capItemIds.entrySet()) {
            ResourceLocation itemId = e.getValue();
            if (!itemId.getNamespace().equals(Mappings.NS)) continue;
            Tc4.WandCapDto cap = caps.get(e.getKey());
            putClient("assets/" + Mappings.NS + "/models/item/" + itemId.getPath() + ".json",
                    itemModel(cap == null ? null : cap.item(), cap == null ? null : cap.texture()));
            for (String locale : locales()) {
                langPut(locale, "item." + Mappings.NS + "." + itemId.getPath(),
                        legacyItemName(cap == null ? null : cap.item(), locale, humanize(e.getKey()) + " Cap"));
            }
        }
        for (Map.Entry<String, ResourceLocation> e : model.rodItemIds.entrySet()) {
            ResourceLocation itemId = e.getValue();
            if (!itemId.getNamespace().equals(Mappings.NS)) continue;
            Tc4.WandRodDto rod = rods.get(e.getKey());
            putClient("assets/" + Mappings.NS + "/models/item/" + itemId.getPath() + ".json",
                    itemModel(rod == null ? null : rod.item(), rod == null ? null : rod.texture()));
            for (String locale : locales()) {
                langPut(locale, "item." + Mappings.NS + "." + itemId.getPath(),
                        legacyItemName(rod == null ? null : rod.item(), locale, humanize(e.getKey()) + " Rod"));
            }
        }
    }

    private Map<String, Object> itemModel(ItemStack legacyItem, String texture) {
        ResourceLocation legacyId = legacyItem == null ? null : Mappings.modernItemId(legacyItem);
        if (legacyId != null && !legacyId.getNamespace().equals("thaumaturge") && !legacyId.getNamespace().equals("minecraft")) {
            return Json.obj("parent", legacyId.getNamespace() + ":item/" + legacyId.getPath());
        }
        String layer = "thaumaturge:item/wand_cap_iron";
        if (texture != null) {
            int colon = texture.indexOf(':');
            if (colon > 0) {
                String path = texture.substring(colon + 1);
                if (path.startsWith("textures/")) path = path.substring("textures/".length());
                if (path.endsWith(".png")) path = path.substring(0, path.length() - 4);
                layer = texture.substring(0, colon) + ":" + path.toLowerCase(java.util.Locale.ROOT);
                // Modernize legacy plural texture dirs, as in
                // Converter6.modernizeModelJson; the plural form is not
                // stitched into the block atlas.
                layer = layer.replace(":items/", ":item/").replace(":blocks/", ":block/");
            }
        }
        return Json.obj("parent", "minecraft:item/generated", "textures", Json.obj("layer0", layer));
    }

    private String legacyItemName(ItemStack stack, String locale, String fallback) {
        if (stack == null) return fallback;
        String unlocalized = stack.getUnlocalizedName();
        if (unlocalized == null) return fallback;
        String name = LangHarvest.get(locale, unlocalized + "." + stack.getItemDamage() + ".name");
        if (name == null) name = LangHarvest.get(locale, unlocalized + ".name");
        return name == null ? fallback : name;
    }

    private static String humanize(String tag) {
        StringBuilder sb = new StringBuilder();
        for (String part : tag.split("_")) {
            if (part.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- legacy names

    /** namespace -> locale -> key -> value, for per-mod lang files in the generated pack. */
    private final Map<String, Map<String, Map<String, String>>> modLang = new TreeMap<>();

    /** Legacy-key lang entry shared by meta variants: meta 0 wins. */
    private void modLangPutLegacyKey(String ns, String locale, String key, String value, int meta) {
        if (value == null) return;
        Map<String, String> map = modLang.computeIfAbsent(ns, k -> new TreeMap<>())
                .computeIfAbsent(locale, k -> new TreeMap<>());
        if (meta == 0) map.put(key, value);
        else map.putIfAbsent(key, value);
    }

    private void modLangPut(String ns, String locale, String key, String value) {
        if (value != null) {
            modLang.computeIfAbsent(ns, k -> new TreeMap<>())
                    .computeIfAbsent(locale, k -> new TreeMap<>()).put(key, value);
        }
    }

    /**
     * Modern descriptionId lang keys (item.&lt;ns&gt;.&lt;path&gt; / block.&lt;ns&gt;.&lt;path&gt;)
     * for every legacy item/block, derived from the legacy lang entries
     * (item.&lt;unloc&gt;.name, tile.&lt;unloc&gt;.name, meta variants). Legacy Connector's
     * name path resolves most names itself, but blocks whose item name comes from a
     * tile.* key (and search/tab fallbacks) need the modern keys present.
     */
    /**
     * Legacy display name for an unlocalized name + meta: exact meta key, bare
     * key, named meta suffixes (tile.blockCosmeticSlabStone.arcane.name, picked
     * by meta order), item-form keys (item.gaseousLightItem.name for
     * tile.gaseousLight), then a synthesized humanized name when the legacy
     * mod ships no lang entry at all (e.g. TC4's blockWarded).
     */
    private String legacyName(String unloc, int meta, String locale) {
        String name = LangHarvest.get(locale, unloc + "." + meta + ".name");
        if (name != null) return name;
        name = LangHarvest.get(locale, unloc + ".name");
        if (name != null) return name;
        Map<String, String> map = LangHarvest.LANG.getOrDefault(locale, Map.of());
        List<String> suffixes = new ArrayList<>();
        String prefix = unloc + ".";
        for (String key : map.keySet()) {
            if (key.startsWith(prefix) && key.endsWith(".name")) {
                String suffix = key.substring(prefix.length(), key.length() - ".name".length());
                if (!suffix.isEmpty() && !suffix.chars().allMatch(Character::isDigit)) suffixes.add(suffix);
            }
        }
        if (!suffixes.isEmpty()) {
            suffixes.sort(String::compareTo);
            return map.get(prefix + suffixes.get(Math.min(Math.max(meta, 0), suffixes.size() - 1)) + ".name");
        }
        if (unloc.startsWith("tile.")) {
            String base = unloc.substring("tile.".length());
            name = LangHarvest.get(locale, "item." + base + "Item.name");
            if (name != null) return name;
            name = LangHarvest.get(locale, "item." + base + ".name");
            if (name != null) return name;
        }
        if (!locale.equals("en_us")) return null;
        String base = unloc;
        int dot = base.lastIndexOf('.');
        if (dot >= 0) base = base.substring(dot + 1);
        if (base.startsWith("block") && base.length() > 5 && Character.isUpperCase(base.charAt(5))) {
            base = base.substring(5);
        }
        return humanize(base);
    }

    /**
     * Namespaces whose display names are not legacy-derived: vanilla and
     * Thaumaturge ship their own lang, and bridge items/entities under
     * {@code thaumaturgic_legacy} / {@code thaumaturgic_legacy6} are named by
     * the jar lang, {@code PrimalArrows.contributePackTc4()},
     * {@code Foci.contributeParts()} and {@code convertWandPartAssets()}.
     * Feeding bridge items through here synthesized a fallback from the
     * Legacy Connector view's unlocalized name
     * ({@code "thaumaturgic_legacy:bow_of_bone"} humanizes to
     * {@code "Thaumaturgic Legacy:bow Of Bone"}), which entered the
     * generated lang first and, under the generated pack's first-wins lang
     * merge, shadowed both the jar lang and the later correct contribution
     * (card 0my3zbo3f025v2e674f0k4v1l6j0q). The {@code ':'} unloc guard in
     * the loops below covers the same synthesized-view shape for modern
     * items in any other namespace; real legacy unlocalized names
     * ({@code item.*} / {@code tile.*}) never contain a colon, so the
     * lang-absent humanize fallback for real legacy content is unchanged.
     */
    private static boolean isBridgeNamespace(String namespace) {
        return namespace.equals("minecraft") || namespace.equals("thaumaturge")
                || namespace.equals(Mappings.NS) || namespace.equals(Mappings6.NS6);
    }

    private void convertLegacyNames() {
        int emitted = 0;
        for (var entry : BuiltInRegistries.ITEM.entrySet()) {
            ResourceLocation id = entry.getKey().location();
            if (isBridgeNamespace(id.getNamespace())) continue;
            var legacy = Mappings.legacyStack(new net.minecraft.world.item.ItemStack(entry.getValue()));
            if (legacy == null) continue;
            String unloc = legacy.getUnlocalizedName();
            if (unloc == null || unloc.contains(":")) continue;
            int meta = legacy.getItemDamage();
            for (String locale : locales()) {
                String name = legacyName(unloc, meta, locale);
                if (name != null) {
                    modLangPut(id.getNamespace(), locale, "item." + id.getNamespace() + "." + id.getPath(), name);
                    // LC items resolve names through the legacy key itself.
                    modLangPutLegacyKey(id.getNamespace(), locale, unloc + ".name", name, meta);
                    emitted++;
                }
            }
        }
        for (var entry : BuiltInRegistries.BLOCK.entrySet()) {
            ResourceLocation id = entry.getKey().location();
            if (isBridgeNamespace(id.getNamespace())) continue;
            var legacy = Mappings.legacyStack(new net.minecraft.world.item.ItemStack(entry.getValue()));
            if (legacy == null) continue;
            String unloc = legacy.getUnlocalizedName();
            if (unloc == null || unloc.contains(":")) continue;
            int meta = legacy.getItemDamage();
            for (String locale : locales()) {
                String name = legacyName(unloc, meta, locale);
                if (name != null) {
                    modLangPut(id.getNamespace(), locale, "block." + id.getNamespace() + "." + id.getPath(), name);
                    modLangPut(id.getNamespace(), locale, "item." + id.getNamespace() + "." + id.getPath(), name);
                    modLangPutLegacyKey(id.getNamespace(), locale, unloc + ".name", name, meta);
                    emitted++;
                }
            }
        }
        for (var entry : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
            ResourceLocation id = entry.getKey().location();
            if (isBridgeNamespace(id.getNamespace())) continue;
            String descriptionId = entry.getValue().getDescriptionId();
            for (String locale : locales()) {
                String name = LangHarvest.legacyEntityName(LangHarvest.LANG, locale, id.getNamespace(), id.getPath());
                if (name != null) modLangPut(id.getNamespace(), locale, descriptionId, name);
            }
        }
        LOG.info("Emitted {} modern lang keys for legacy items/blocks", emitted);
    }

    // ---------------------------------------------------------------- compat models

    /**
     * Model overrides for legacy items/blocks whose synthesized models reference
     * missing textures or have no geometry (Legacy Connector report problems on
     * the user's machine). Each entry points at a texture that exists in the
     * owning addon's jar; the generated pack sits above Legacy Connector's, so
     * these win over the synthesized models at the same paths.
     */
    private void convertCompatModels() {
        // Legacy wand-part render textures live under textures/models/ and
        // textures/model/, which the vanilla block atlas does not stitch by
        // default; add directory sources so generated wand-part models resolve.
        putClient("assets/minecraft/atlases/blocks.json", Json.obj("sources", List.of(
                Json.obj("type", "directory", "source", "models", "prefix", "models/"),
                Json.obj("type", "directory", "source", "model", "prefix", "model/"))));
        String[][] itemOverrides = {
                {"thaumictinkerer", "focusdeflect", "ttinkerer:item/focusdeflect"},
                {"thaumictinkerer", "focusdislocation", "ttinkerer:item/focusdislocation"},
                {"thaumictinkerer", "focusenderchest", "ttinkerer:item/focusenderchest"},
                {"thaumictinkerer", "focusflight", "ttinkerer:item/focusflight"},
                {"thaumictinkerer", "focusheal", "ttinkerer:item/focusheal"},
                {"thaumictinkerer", "focusrecall", "ttinkerer:item/focusrecall"},
                {"thaumictinkerer", "focusshadowbeam", "ttinkerer:item/focusshadowbeam"},
                {"thaumictinkerer", "focussmelt", "ttinkerer:item/focussmelt"},
                {"thaumictinkerer", "focustelekinesis", "ttinkerer:item/focustelekinesis"},
                {"thaumictinkerer", "focusxpdrain", "ttinkerer:item/focusxpdrain"},
                {"thaumictinkerer", "infusedinkwell", "ttinkerer:item/infusedinkwell"},
                {"forbiddenmagic", "mobcrystal", "forbidden:item/mobcrystal"},
        };
        for (String[] o : itemOverrides) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(o[0], o[1]);
            if (!Mappings.itemExists(id)) continue;
            putClient("assets/" + o[0] + "/models/item/" + o[1] + ".json",
                    Json.obj("parent", "minecraft:item/generated", "textures", Json.obj("layer0", o[2])));
        }
        String[][] blockOverrides = {
                {"thaumictinkerer", "repairer", "ttinkerer:model/repairer"},
                {"thaumictinkerer", "forcefield", "minecraft:block/glass"},
        };
        // Thaumic Horizons gateway/portal blocks render through a TESR in
        // 1.7.10 and LC's getIcon returns null for them (missing-texture
        // cube in tabs and as research icons). Give them cube models with
        // TH's own gateway textures.
        net.minecraft.core.registries.BuiltInRegistries.BLOCK.keySet().stream()
                .filter(id -> id.getNamespace().equals("thaumichorizons")
                        && (id.getPath().contains("gateway") || id.getPath().contains("portal")))
                .forEach(id -> {
                    for (int meta = 0; meta < 16; meta++) {
                        putClient("assets/thaumichorizons/models/block/" + id.getPath() + "_m" + meta + ".json",
                                Json.obj("parent", "minecraft:block/cube_all",
                                        "textures", Json.obj("all", "thaumichorizons:block/gateway_left")));
                    }
                    putClient("assets/thaumichorizons/models/item/" + id.getPath() + ".json",
                            Json.obj("parent", "thaumichorizons:block/" + id.getPath() + "_m0"));
                    LOG.info("TC4 compat model for TESR block {} (LC getIcon null)", id);
                });
        // The compat models reference thaumichorizons:block/gateway_left,
        // but TH ships the texture at the legacy textures/blocks/ path and
        // LC does not stitch it under the modern name (missing-texture
        // cube). Copy TH's own texture bytes to the modern path.
        if (net.minecraft.core.registries.BuiltInRegistries.BLOCK.keySet().stream()
                .anyMatch(id -> id.getNamespace().equals("thaumichorizons"))) {
            String asset = "assets/thaumichorizons/textures/blocks/gateway_left.png";
            java.nio.file.Path jar = CategoryBackgrounds.findJarWith(legacyJars(), asset);
            byte[] bytes = CategoryBackgrounds.readJarBytes(jar, asset);
            if (bytes != null) {
                client.put("assets/thaumichorizons/textures/block/gateway_left.png", bytes);
                LOG.info("Copied TH gateway texture to the modern atlas path");
            } else {
                LOG.warn("TH gateway texture {} not found in any legacy jar; gateway compat models will show the missing texture", asset);
            }
        }
        for (String[] o : blockOverrides) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(o[0], o[1]);
            if (!Mappings.blockExists(id)) continue;
            for (int meta = 0; meta < 16; meta++) {
                putClient("assets/" + o[0] + "/models/block/" + o[1] + "_m" + meta + ".json",
                        Json.obj("parent", "minecraft:block/cube_all", "textures", Json.obj("all", o[2])));
            }
            putClient("assets/" + o[0] + "/models/item/" + o[1] + ".json",
                    Json.obj("parent", o[0] + ":block/" + o[1] + "_m0"));
        }
    }

    // ---------------------------------------------------------------- text conversion

    private String convertText(String raw, String locale) {
        if (raw == null) return "";
        String value = LangHarvest.get(locale, raw);
        if (value == null) value = raw;
        return convertMarkup(value);
    }

    static String convertMarkup(String value) {
        String out = value;
        while (out.contains("<BR><BR>")) out = out.replace("<BR><BR>", "<BR>");
        out = convertImages(out);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            if (c == '§' && i + 1 < out.length()) {
                char code = Character.toLowerCase(out.charAt(i + 1));
                switch (code) {
                    case '5' -> sb.append("§d");
                    case '0' -> sb.append("§r");
                    case 'l', 'n', 'r', 'o' -> sb.append('§').append(code);
                    default -> {
                        // other color codes are dropped
                    }
                }
                i++;
            } else if (c == '~' && i + 1 < out.length() && Character.isUpperCase(out.charAt(i + 1))
                    && (i == 0 || Character.isWhitespace(out.charAt(i - 1)))) {
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String convertImages(String value) {
        StringBuilder sb = new StringBuilder();
        int index = 0;
        while (true) {
            int start = value.indexOf("<IMG>", index);
            if (start < 0) {
                sb.append(value.substring(index));
                break;
            }
            int end = value.indexOf("</IMG>", start);
            if (end < 0) {
                sb.append(value.substring(index));
                break;
            }
            sb.append(value, index, start);
            String body = value.substring(start + 5, end);
            String[] parts = body.split(":");
            if (parts.length == 7) {
                parts[0] = parts[0].toLowerCase(Locale.ROOT);
                parts[1] = parts[1].toLowerCase(Locale.ROOT);
                try {
                    double w = Double.parseDouble(parts[4]);
                    double scale = Double.parseDouble(parts[6]);
                    if (w > 0 && w * scale > 132) scale = 132.0 / w;
                    parts[6] = formatScale(scale);
                    body = String.join(":", parts);
                } catch (NumberFormatException ignored) {
                    // keep original markup
                }
            }
            sb.append("<IMG>").append(body).append("</IMG>");
            index = end + 6;
        }
        return sb.toString();
    }

    private static String formatScale(double scale) {
        if (scale == Math.rint(scale)) return String.valueOf((int) scale);
        String formatted = String.format(Locale.ROOT, "%.3f", scale);
        while (formatted.endsWith("0")) formatted = formatted.substring(0, formatted.length() - 1);
        return formatted.endsWith(".") ? formatted + "0" : formatted;
    }

    private void writeLang() {
        // Merge per (namespace, locale): the bridge namespace receives both
        // research lang and legacy item names, and neither may clobber the other.
        Map<String, Map<String, Map<String, String>>> merged = new TreeMap<>();
        for (var nsEntry : modLang.entrySet()) {
            for (var localeEntry : nsEntry.getValue().entrySet()) {
                merged.computeIfAbsent(nsEntry.getKey(), k -> new TreeMap<>())
                        .computeIfAbsent(localeEntry.getKey(), k -> new TreeMap<>())
                        .putAll(localeEntry.getValue());
            }
        }
        for (Map.Entry<String, Map<String, String>> e : lang.entrySet()) {
            merged.computeIfAbsent(Mappings.NS, k -> new TreeMap<>())
                    .computeIfAbsent(e.getKey(), k -> new TreeMap<>())
                    .putAll(e.getValue());
        }
        for (var nsEntry : merged.entrySet()) {
            for (var localeEntry : nsEntry.getValue().entrySet()) {
                Map<String, Object> json = new LinkedHashMap<>(localeEntry.getValue());
                putClient("assets/" + nsEntry.getKey() + "/lang/" + localeEntry.getKey() + ".json", json);
            }
        }
    }
}
