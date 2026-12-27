package thaumaturgic_legacy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.neoforged.fml.ModList;
import org.kylepitcock.legacyconnector.api.LegacyApi;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyMod;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts harvested Thaumcraft 6 registrations (real TC6 + addons, read reflectively at
 * load-complete so the item registry and LC subtype variants are final) into Thaumaturge
 * form. Generated content lives under {@code thaumaturgic_legacy6}; TC6 core research and
 * items resolve to the same Thaumaturge entries/items as their TC4 counterparts.
 *
 * <p>Icon policy (the sister bridge's uniform-icon bug): icons resolve against the final
 * registry with subtype/NBT preserved (seals map through the live seal registry), texture
 * icons and category backgrounds are validated against the textures the legacy jars and
 * Thaumaturge actually serve, and the fallback chain is per-entry (recipe result, reward
 * item, category icon, aspect texture, generated per-entry texture) — never one uniform
 * icon. Every fallback and unresolved texture is logged with the entry key.
 */
final class Converter6 {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    record Model(List<Tc6.AspectDef> aspects, List<Tc6.Category6> categories, List<Tc6.Entry6> entries,
                 List<Tc6.Recipe6> recipes, List<Tc6.VanillaRecipe6> vanillaRecipes,
                 List<Tc6.Smelting6> smelting, Map<ResourceLocation, List<Tc6.AspectAmount>> objectTags,
                 List<Tc6.EntityTag6> entityTags, List<Tc6.Scan6> scans) {}

    record Stats(int entriesConverted, int entriesCoreMapped, int entriesDropped, List<String> droppedReasons,
                 int recipesConverted, int recipesSkipped, List<String> recipeSkipReasons, int vanillaOverrides,
                 int smeltingOverrides, int iconFallbacks, List<String> iconFallbackLog, int unresolvedTextures,
                 List<String> unresolvedTextureLog, int scannedKeys, int categoriesGenerated, int aspectsGenerated,
                 int scanSkipped, List<String> scanSkipReasons, java.util.Set<String> validatedTextures,
                 int stageVanillaRecipes, List<String> stageRecipeOmissions,
                 List<String> arcaneRecipeIds, int objTextureIcons, List<String> objTextureIconLog,
                 Map<String, Integer> legacyByCategory, Map<String, Integer> generatedByCategory,
                 Map<String, Integer> coreMappedByCategory, Map<String, Integer> droppedByCategory,
                 List<String> uncategorizedKeys, List<String> objAliases, Map<String, String> croppedIcons,
                 List<String> modelFixes, List<String> scannedKeyList) {}

    record Result(Map<String, byte[]> serverFiles, Map<String, byte[]> clientFiles, String summary, Stats stats,
                  Map<ResourceLocation, List<net.minecraft.world.item.ItemStack>> rewards,
                  Map<String, String> scanKeyByResearchKey) {}

    private record ScannedInfo(String icon, String titleKey) {}

    private final Model model;
    private final Map<String, byte[]> server = new TreeMap<>();
    private final Map<String, byte[]> client = new TreeMap<>();
    private int serverOverwrites;
    private int clientOverwrites;
    private final Map<String, Map<String, String>> lang = new TreeMap<>();
    private final Map<String, Map<String, Map<String, String>>> modLang = new TreeMap<>();
    private final Map<String, Tc6.AspectDef> aspectDefs = new LinkedHashMap<>();
    private final Map<String, ResourceLocation> recipeIdsByOriginal = new LinkedHashMap<>();
    private final Map<String, List<ResourceLocation>> recipesByResearch = new HashMap<>();
    private final Map<String, ResourceLocation> categoryIds = new HashMap<>();
    private final Map<String, ScannedInfo> scannedEntries = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> scanFiles = new LinkedHashMap<>();
    private final Map<String, String> scanKeyByResearchKey = new LinkedHashMap<>();
    private final Map<String, List<String>> entryScanRequirements = new HashMap<>();
    private final Set<String> occupiedCells = new HashSet<>(Mappings.NATIVE_CELLS);
    private final Map<String, Integer> convertibleByCategory = new HashMap<>();
    private final Set<String> textureIndex = new HashSet<>();
    private final Set<String> literalTextures = new HashSet<>();
    private final Map<String, Path> pngTextures = new HashMap<>();
    private final Set<String> unsafeIconItems = new HashSet<>();
    private final Set<String> validatedTextures = new HashSet<>();
    private final Map<String, Path> jpgTextures = new HashMap<>();
    private final Map<String, Path> objFiles = new TreeMap<>();
    private final Map<String, Path> mtlFiles = new TreeMap<>();
    private final Map<String, String> legacyBlockstates = new TreeMap<>();
    private final Map<String, String> legacyItemModels = new TreeMap<>();
    private final Map<String, String> legacyBlockModels = new TreeMap<>();
    private final Map<String, String> croppedIcons = new TreeMap<>();
    private final List<String> objAliases = new ArrayList<>();
    private final List<String> modelFixes = new ArrayList<>();
    private final Map<String, Integer> legacyByCategory = new TreeMap<>();
    private final Map<String, Integer> generatedByCategory = new TreeMap<>();
    private final Map<String, Integer> coreMappedByCategory = new TreeMap<>();
    private final Map<String, Integer> droppedByCategory = new TreeMap<>();
    private final List<String> uncategorizedKeys = new ArrayList<>();
    private final Map<ResourceLocation, List<net.minecraft.world.item.ItemStack>> rewards = new LinkedHashMap<>();
    private final Map<String, Integer> recipeCounters = new HashMap<>();
    private final Map<String, Tc6.VanillaRecipe6> vanillaById = new LinkedHashMap<>();
    private final Map<String, ResourceLocation> vanillaOverrideIds = new HashMap<>();
    private final Map<String, ResourceLocation> vanillaStageIds = new HashMap<>();

    private int entriesConverted;
    private int entriesCoreMapped;
    private int recipesConverted;
    private int recipesSkipped;
    private int vanillaOverrides;
    private int smeltingOverrides;
    private int iconFallbacks;
    private int objTextureIcons;
    private final List<String> objTextureIconLog = new ArrayList<>();
    private int categoriesGenerated;
    private int aspectsGenerated;
    private int scanSkipped;
    private int stageVanillaRecipes;
    private final List<String> arcaneRecipeIds = new ArrayList<>();
    private final List<String> stageRecipeOmissions = new ArrayList<>();
    private final List<String> droppedReasons = new ArrayList<>();
    private final List<String> recipeSkipReasons = new ArrayList<>();
    private final List<String> iconFallbackLog = new ArrayList<>();
    private final List<String> unresolvedTextureLog = new ArrayList<>();
    private final List<String> scanSkipReasons = new ArrayList<>();

    private Converter6(Model model) {
        this.model = model;
        for (Tc6.AspectDef def : model.aspects) aspectDefs.put(def.tag(), def);
        for (Tc6.VanillaRecipe6 recipe : model.vanillaRecipes) {
            vanillaById.put(recipe.id(), recipe);
            vanillaById.putIfAbsent(recipe.id().toLowerCase(Locale.ROOT), recipe);
        }
    }

    /**
     * Model fixes only, without the TC6 research/recipe conversion. TA and
     * other 1.12.2 addons register their items through LC even when the
     * bridge's TC6 half is disabled (tc6Enabled=false, the default), so
     * their OBJ-variant / custom-loader models still need these repairs;
     * gating them on the TC6 conversion left impulse_cannon variants and
     * morphic_tool Unable and bars/strange_crystal on fallback models in
     * the default configuration. Returns the generated client files.
     */
    static Map<String, byte[]> modelFixesOnly() {
        Converter6 converter = new Converter6(new Model(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                Map.of(), List.of(), List.of()));
        converter.buildTextureIndex();
        converter.emitModelFixes();
        return converter.client;
    }

    static Result convert(Model model) {
        Converter6 converter = new Converter6(model);
        converter.buildTextureIndex();
        converter.emitModelFixes();
        converter.prepareScans();
        converter.assignIds();
        // Phases are isolated: a failure in one phase degrades that part
        // only and never aborts the whole conversion.
        converter.runPhase("aspects", converter::convertAspects);
        converter.runPhase("recipes", converter::convertRecipes);
        converter.runPhase("vanillaOverrides", converter::convertVanillaOverrides);
        converter.runPhase("categories", converter::convertCategories);
        converter.runPhase("entries", converter::convertEntries);
        converter.runPhase("dataMaps", converter::convertDataMaps);
        converter.runPhase("scans", converter::convertScans);
        converter.runPhase("legacyNames", converter::convertLegacyNames);
        converter.runPhase("aspectGuarantee", converter::ensureAspectDefinitions);
        converter.runPhase("titleLang", converter::ensureTitleLang);
        converter.runPhase("soundSubtitles", converter::convertSoundSubtitles);
        converter.runPhase("lang", converter::writeLang);
        Stats stats = new Stats(converter.entriesConverted, converter.entriesCoreMapped,
                converter.droppedReasons.size(), List.copyOf(converter.droppedReasons),
                converter.recipesConverted, converter.recipesSkipped, List.copyOf(converter.recipeSkipReasons),
                converter.vanillaOverrides, converter.smeltingOverrides, converter.iconFallbacks,
                List.copyOf(converter.iconFallbackLog), converter.unresolvedTextureLog.size(),
                List.copyOf(converter.unresolvedTextureLog), converter.scannedEntries.size(),
                converter.categoriesGenerated, converter.aspectsGenerated, converter.scanSkipped,
                List.copyOf(converter.scanSkipReasons), Set.copyOf(converter.validatedTextures),
                converter.stageVanillaRecipes, List.copyOf(converter.stageRecipeOmissions),
                List.copyOf(converter.arcaneRecipeIds), converter.objTextureIcons,
                List.copyOf(converter.objTextureIconLog), Map.copyOf(converter.legacyByCategory),
                Map.copyOf(converter.generatedByCategory), Map.copyOf(converter.coreMappedByCategory),
                Map.copyOf(converter.droppedByCategory), List.copyOf(converter.uncategorizedKeys),
                List.copyOf(converter.objAliases), Map.copyOf(converter.croppedIcons),
                List.copyOf(converter.modelFixes), List.copyOf(converter.scannedEntries.keySet()));
        String summary = converter.server.size() + " data files, " + converter.client.size() + " asset files, "
                + stats.entriesConverted + " entries converted (" + stats.entriesCoreMapped + " core-mapped), "
                + stats.recipesConverted + " recipes converted, " + stats.recipesSkipped + " skipped, "
                + stats.vanillaOverrides + " vanilla overrides, " + stats.stageVanillaRecipes
                + " stage vanilla recipes, " + stats.stageRecipeOmissions.size() + " stage recipes omitted, "
                + stats.scannedKeys + " scanned keys, "
                + stats.iconFallbacks + " icon fallbacks, " + stats.objTextureIcons + " OBJ texture icons, "
                + stats.unresolvedTextures + " unresolved textures, "
                + stats.objAliases.size() + " OBJ aliases, " + stats.modelFixes.size() + " model fixes, "
                + stats.croppedIcons.size() + " cropped strip icons, "
                + stats.uncategorizedKeys.size() + " uncategorized entries"
                + (converter.serverOverwrites + converter.clientOverwrites > 0
                        ? ", " + converter.serverOverwrites + " server + "
                                + converter.clientOverwrites + " client generated-file overwrites"
                        : "");
        return new Result(converter.server, converter.client, summary, stats, converter.rewards,
                converter.scanKeyByResearchKey);
    }

    // ---------------------------------------------------------------- helpers

    private void runPhase(String name, Runnable phase) {
        try {
            phase.run();
        } catch (Throwable t) {
            LOG.error("TC6 conversion phase {} failed; continuing with partial output", name, t);
        }
    }

    /**
     * Guarantees every bridge aspect referenced by generated data has a
     * definition (an unbound aspect crashes world creation). Covers
     * cross-half references too: TC6 data may reference TC4-generated
     * aspects (corpus/fames/...), whose definitions normally come from
     * the TC4 half; if that half failed, a safety definition is emitted
     * here from the TC6 harvest.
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
                Tc6.AspectDef harvested = aspectDefs.get(tag);
                json.put("color", harvested == null ? 16777215 : harvested.color());
                if (harvested != null && harvested.components().size() == 2) {
                    List<String> ids = new ArrayList<>();
                    for (String component : harvested.components()) {
                        ResourceLocation componentId = Mappings6.aspectId6(component);
                        if (componentId != null) ids.add(componentId.toString());
                    }
                    if (ids.size() == 2) json.put("components", ids);
                }
                String texture = fallbackTexture("aspect/" + tag, tag);
                json.put("texture", texture);
                putServer("data/" + ns + "/thaumaturge/aspect/" + tag + ".json", json);
                aspectsGenerated++;
                LOG.warn("Emitted safety definition for referenced but undefined aspect {}", id);
            }
        }
    }

    /**
     * Guarantees every generated entry's title key resolves in en_us:
     * completion toasts and Thaumonomicon search display the translated
     * title, and a missing key shows raw (and breaks search matching).
     */
    private void ensureTitleLang() {
        java.util.regex.Pattern nameRef = java.util.regex.Pattern.compile(
                "\"name\"\\s*:\\s*\"(research\\." + Mappings6.NS6 + "\\.[^\"]+)\"");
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
            String fallback = key.substring(key.lastIndexOf('.', key.length() - 7) + 1,
                    key.length() - ".title".length());
            for (String locale : locales()) langPut(locale, key, prettify(fallback));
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

    private void modLangPut(String ns, String locale, String key, String value) {
        if (value != null) {
            modLang.computeIfAbsent(ns, k -> new TreeMap<>())
                    .computeIfAbsent(locale, k -> new TreeMap<>()).put(key, value);
        }
    }

    private List<String> locales() {
        Set<String> locales = new LinkedHashSet<>(LangHarvest.LANG6.keySet());
        locales.add("en_us");
        locales.add("ja_jp");
        return new ArrayList<>(locales);
    }

    private String text6(String locale, String key) {
        if (key == null) return null;
        String value = LangHarvest.get6(locale, key);
        return value == null ? null : convertMarkup(value);
    }

    private static boolean isScannedKey(ResourceLocation id) {
        return id != null && id.getPath().startsWith("scanned/");
    }

    /**
     * Resolves a TC6 parent/sibling key, or null to drop it. Unresolvable keys
     * (fake/virtual compat entries such as WGFAKE*, or parents from absent
     * addons) are first retried with fake prefixes stripped; anything still
     * unresolved is dropped with a log line instead of generating a stub
     * entry, mirroring TC6's treatment of missing parents as satisfied.
     */
    private ResourceLocation resolveParentKey(String key) {
        ResourceLocation id = Mappings6.resolveResearch6(key);
        if (id != null) return id;
        for (String prefix : List.of("WGFAKE", "FAKE")) {
            if (key.startsWith(prefix) && key.length() > prefix.length()) {
                ResourceLocation stripped = Mappings6.resolveResearch6(key.substring(prefix.length()));
                if (stripped != null) {
                    Mappings.logOnce("tc6fakeparent:" + key,
                            "TC6 fake research key {} resolved via its real equivalent {}", key, stripped);
                    return stripped;
                }
            }
        }
        Mappings.logOnce("tc6parent:" + key,
                "TC6 research key {} could not be resolved; the parent reference was dropped", key);
        return null;
    }

    // ---------------------------------------------------------------- texture index

    /**
     * Textures actually served: legacy jar assets (LC serves 1.12.2 assets at their paths)
     * plus every FML mod jar's assets. Singularized item/block variants are added because
     * LC modernizes {@code textures/items} to {@code textures/item} for item models.
     */
    private void buildTextureIndex() {
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_12_2)) {
            try {
                indexJar(mod.file());
            } catch (Exception e) {
                LOG.warn("Could not index textures of legacy mod {}", mod.legacyId(), e);
            }
        }
        try {
            ModList.get().getModFiles().forEach(file -> {
                try {
                    indexJar(file.getFile().getFilePath());
                } catch (Exception e) {
                    LOG.debug("Could not index textures of mod file {}", file.getFile().getFilePath(), e);
                }
            });
        } catch (RuntimeException e) {
            LOG.warn("Could not index FML mod textures", e);
        }
        LOG.info("TC6 texture index: {} textures", textureIndex.size());
    }

    private void indexJar(Path jar) throws Exception {
        if (jar == null || !Files.isRegularFile(jar)) return;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.startsWith("assets/")) continue;
                if (name.endsWith(".jpg")) {
                    String[] jpgParts = name.split("/", 3);
                    if (jpgParts.length == 3) {
                        jpgTextures.put((jpgParts[1] + ":" + jpgParts[2]).toLowerCase(Locale.ROOT), jar);
                    }
                    continue;
                }
                if (name.endsWith(".json") && (name.contains("/blockstates/")
                        || name.contains("/models/item/") || name.contains("/models/block/"))) {
                    String[] jsonParts = name.split("/", 3);
                    if (jsonParts.length == 3) {
                        String content = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                        String fileId = (jsonParts[1] + ":" + jsonParts[2]).toLowerCase(Locale.ROOT);
                        if (jsonParts[2].startsWith("blockstates/")) {
                            legacyBlockstates.putIfAbsent(fileId, content);
                        } else if (jsonParts[2].startsWith("models/item/")) {
                            legacyItemModels.putIfAbsent(fileId, content);
                        } else {
                            legacyBlockModels.putIfAbsent(fileId, content);
                        }
                        if (content.contains(".obj") || content.contains("\"tintindex\"")
                                || content.contains(":entity/")) {
                            // OBJ, tint-dependent, and entity-texture models
                            // can render black/empty as research icons
                            // through LC (e.g. caster gauntlet).
                            String modelPath = jsonParts[2].substring(jsonParts[2].lastIndexOf('/') + 1,
                                    jsonParts[2].length() - ".json".length());
                            markUnsafeIconItem(jsonParts[1], modelPath);
                        }
                    }
                    continue;
                }
                if (name.endsWith(".obj") || name.endsWith(".mtl")) {
                    // OBJ models stored under models/block/ or models/item/ are
                    // looked up by LC's OBJ loader at models/<name>.obj (it never
                    // inserts the block/ segment), so they fail to load; aliases
                    // are emitted by emitModelFixes. The item is also unsafe as
                    // a research icon (renders black/missing through LC).
                    String[] objParts = name.split("/", 3);
                    if (objParts.length == 3 && (objParts[2].startsWith("models/item/")
                            || objParts[2].startsWith("models/block/"))) {
                        String base = objParts[2].substring(objParts[2].lastIndexOf('/') + 1);
                        String alias = objParts[1] + ":models/" + base;
                        if (name.endsWith(".obj")) {
                            objFiles.putIfAbsent(alias.toLowerCase(Locale.ROOT), jar);
                            markUnsafeIconItem(objParts[1],
                                    base.substring(0, base.length() - ".obj".length()));
                        } else {
                            mtlFiles.putIfAbsent(alias.toLowerCase(Locale.ROOT), jar);
                        }
                    }
                    continue;
                }
                if (!name.endsWith(".png")) continue;
                String[] parts = name.split("/", 3);
                if (parts.length < 3) continue;
                String id = parts[1] + ":" + parts[2];
                textureIndex.add(id.toLowerCase(Locale.ROOT));
                literalTextures.add(id.toLowerCase(Locale.ROOT));
                pngTextures.putIfAbsent(id.toLowerCase(Locale.ROOT), jar);
                if (parts[2].startsWith("textures/items/")) {
                    textureIndex.add((parts[1] + ":textures/item/" + parts[2].substring("textures/items/".length()))
                            .toLowerCase(Locale.ROOT));
                }
                if (parts[2].startsWith("textures/blocks/")) {
                    textureIndex.add((parts[1] + ":textures/block/" + parts[2].substring("textures/blocks/".length()))
                            .toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    private boolean textureExists(String texture) {
        return texture != null && textureIndex.contains(texture.toLowerCase(Locale.ROOT));
    }

    /**
     * Marks an item unsafe as a research icon, including its base name:
     * meta-variant items (terra_focus_3) share the OBJ basename family
     * (terra_focus_swampland), so the base (terra_focus) is marked too.
     */
    private void markUnsafeIconItem(String namespace, String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        unsafeIconItems.add(namespace + ":" + lower);
        int underscore = lower.lastIndexOf('_');
        while (underscore > 0) {
            unsafeIconItems.add(namespace + ":" + lower.substring(0, underscore));
            underscore = lower.lastIndexOf('_', underscore - 1);
        }
    }

    /**
     * Crops the UV region a legacy element model actually uses from its
     * texture (e.g. the caster gauntlet's armor-texture region) into a
     * square generated icon texture. Returns null when not applicable.
     */
    private String cropModelTextureIcon(ResourceLocation id) {
        String model = legacyItemModels.get(id.getNamespace() + ":models/item/" + id.getPath() + ".json");
        if (model == null) return null;
        java.util.regex.Matcher texMatcher = java.util.regex.Pattern.compile(
                "\"([a-z0-9_]+:[a-z0-9_/]+)\"\\s*[,}]").matcher(model);
        String textureRef = null;
        while (texMatcher.find()) {
            String candidate = texMatcher.group(1);
            if (candidate.contains("/")) { textureRef = candidate; break; }
        }
        if (textureRef == null) return null;
        String texture = textureRef.replace(":entity/", ":textures/entity/")
                .replace(":blocks/", ":textures/block/").replace(":items/", ":textures/item/");
        if (!texture.contains(":textures/")) {
            texture = textureRef.replace(":", ":textures/") ;
        }
        if (!texture.endsWith(".png")) texture = texture + ".png";
        String literal = literalVariant(texture.toLowerCase(Locale.ROOT));
        Path jar = pngTextures.get(literal);
        if (jar == null) return null;
        java.util.regex.Matcher uvMatcher = java.util.regex.Pattern.compile(
                "\"uv\"\\s*:\\s*\\[([^\\]]+)\\]").matcher(model);
        double minU = 16, minV = 16, maxU = 0, maxV = 0;
        boolean any = false;
        while (uvMatcher.find()) {
            String[] parts = uvMatcher.group(1).split(",");
            if (parts.length != 4) continue;
            try {
                double u1 = Double.parseDouble(parts[0].trim());
                double v1 = Double.parseDouble(parts[1].trim());
                double u2 = Double.parseDouble(parts[2].trim());
                double v2 = Double.parseDouble(parts[3].trim());
                minU = Math.min(minU, Math.min(u1, u2));
                maxU = Math.max(maxU, Math.max(u1, u2));
                minV = Math.min(minV, Math.min(v1, v2));
                maxV = Math.max(maxV, Math.max(v1, v2));
                any = true;
            } catch (NumberFormatException ignored) {
            }
        }
        if (!any || maxU <= minU || maxV <= minV) return null;
        try {
            BufferedImage image = CategoryBackgrounds.readJarImage(jar,
                    CategoryBackgrounds.assetPath(literal));
            if (image == null) return null;
            int x = (int) Math.floor(minU / 16.0 * image.getWidth());
            int y = (int) Math.floor(minV / 16.0 * image.getHeight());
            int w = Math.max(1, (int) Math.ceil((maxU - minU) / 16.0 * image.getWidth()));
            int h = Math.max(1, (int) Math.ceil((maxV - minV) / 16.0 * image.getHeight()));
            w = Math.min(w, image.getWidth() - x);
            h = Math.min(h, image.getHeight() - y);
            int side = Math.max(w, h);
            BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
            out.getGraphics().drawImage(image.getSubimage(x, y, w, h), (side - w) / 2, (side - h) / 2, null);
            String outPath = "textures/icons/model_" + id.getNamespace() + "_" + id.getPath() + ".png";
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(out, "png", bytes);
            client.put("assets/" + Mappings6.NS6 + "/" + outPath, bytes.toByteArray());
            String iconId = Mappings6.NS6 + ":" + outPath;
            textureIndex.add(iconId);
            validatedTextures.add(iconId);
            LOG.info("TC6 icon for {} cropped from model texture {} region [{},{}]-[{},{}]",
                    id, literal, minU, minV, maxU, maxV);
            return iconId;
        } catch (Exception e) {
            LOG.warn("Could not crop model texture icon for {}", id, e);
            return null;
        }
    }

    private boolean isUnsafeIconItem(ResourceLocation id) {
        String key = id.toString().toLowerCase(Locale.ROOT);
        if (unsafeIconItems.contains(key)) return true;
        String path = id.getPath().toLowerCase(Locale.ROOT);
        String base = path.replaceAll("_\\d+$", "");
        if (unsafeIconItems.contains(id.getNamespace() + ":" + base)) return true;
        for (String unsafe : unsafeIconItems) {
            if (unsafe.startsWith(id.getNamespace() + ":" + base + "_")) return true;
        }
        return false;
    }

    /**
     * Animated strip textures (e.g. 16x48 seal textures with 3 frames) render
     * as the whole strip squished into the icon box when used as a research
     * icon texture. Crop the first animation frame into a generated asset
     * and return its id; non-strip textures pass through unchanged.
     */
    private String cropStripIfNeeded(String texture) {
        if (texture == null) return null;
        String cached = croppedIcons.get(texture);
        if (cached != null) return cached;
        String literal = literalVariant(texture.toLowerCase(Locale.ROOT));
        Path jar = pngTextures.get(literal);
        if (jar == null) return texture;
        try {
            BufferedImage image = CategoryBackgrounds.readJarImage(jar,
                    CategoryBackgrounds.assetPath(literal));
            if (image == null || image.getHeight() <= image.getWidth()
                    || image.getHeight() % image.getWidth() != 0) {
                return texture;
            }
            int frame = 0;
            String mcmeta = CategoryBackgrounds.readJarText(jar,
                    CategoryBackgrounds.assetPath(literal) + ".mcmeta");
            if (mcmeta != null) {
                java.util.regex.Matcher matcher = java.util.regex.Pattern
                        .compile("\"frames\"\\s*:\\s*\\[\\s*(\\d+)").matcher(mcmeta);
                if (matcher.find()) frame = Math.min(Integer.parseInt(matcher.group(1)),
                        image.getHeight() / image.getWidth() - 1);
            }
            BufferedImage cropped = image.getSubimage(0, frame * image.getWidth(),
                    image.getWidth(), image.getWidth());
            ResourceLocation parsed = ResourceLocation.parse(literal);
            String outPath = "textures/icons/" + parsed.getNamespace() + "_"
                    + parsed.getPath().replace('/', '_');
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(cropped, "png", out);
            client.put("assets/" + Mappings6.NS6 + "/" + outPath, out.toByteArray());
            String id = Mappings6.NS6 + ":" + outPath;
            textureIndex.add(id);
            validatedTextures.add(id);
            croppedIcons.put(texture, id);
            LOG.info("TC6 strip icon {} cropped to frame {} -> {}", texture, frame, id);
            return id;
        } catch (Exception e) {
            LOG.warn("Could not crop strip icon {}", texture, e);
            return texture;
        }
    }

    private String literalVariant(String texture) {
        if (literalTextures.contains(texture)) return texture;
        String plural = texture.replace(":textures/item/", ":textures/items/")
                .replace(":textures/block/", ":textures/blocks/");
        if (literalTextures.contains(plural)) return plural;
        String singular = texture.replace(":textures/items/", ":textures/item/")
                .replace(":textures/blocks/", ":textures/block/");
        if (literalTextures.contains(singular)) return singular;
        return texture;
    }

    /**
     * Original-image version of a legacy category background/overlay
     * texture. Legacy backgrounds are single images; the client mixin
     * renders bridge categories as one cover image instead of
     * Thaumaturge's tiling (see {@link CategoryBackgrounds}). Returns the
     * generated texture id, or null when the source texture cannot be
     * found.
     */
    private String originalBackground(String textureId, String categoryKey, String kind) {
        if (textureId == null || textureId.isBlank()) return null;
        String normalized = textureId.toLowerCase(Locale.ROOT);
        if (!normalized.endsWith(".jpg") && !normalized.endsWith(".png")) normalized += ".png";
        java.awt.image.BufferedImage image = null;
        Path jar = normalized.endsWith(".jpg") ? jpgTextures.get(normalized) : pngTextures.get(normalized);
        if (jar != null) image = CategoryBackgrounds.readJarImage(jar, CategoryBackgrounds.assetPath(normalized));
        if (image == null) {
            Mappings.logOnce("tc6bgtile:" + normalized,
                    "TC6 category {} {} texture {} could not be read for original-image conversion; "
                            + "falling back to the native background", categoryKey, kind, textureId);
            return null;
        }
        String path = "textures/gui/cat_" + Mappings.snake(categoryKey) + "_" + kind + ".png";
        String generatedId = Mappings6.NS6 + ":" + path;
        byte[] png = CategoryBackgrounds.originalPng(generatedId, image);
        if (png == null) return null;
        client.put("assets/" + Mappings6.NS6 + "/" + path, png);
        textureIndex.add(generatedId);
        validatedTextures.add(generatedId);
        return generatedId;
    }

    private boolean isInCategory(ResourceLocation entryId, ResourceLocation categoryId) {
        if (!entryId.getNamespace().equals(Mappings6.NS6)) return false;
        for (Tc6.Entry6 entry : model.entries) {
            if (entryId.equals(Mappings6.resolveResearch6(entry.key()))) {
                return categoryId.equals(categoryIds.get(entry.category()));
            }
        }
        return false;
    }

    /** First ancestor of {@code key} that lives outside {@code categoryId}, or null. */
    private ResourceLocation externalRootOf(String key, ResourceLocation categoryId) {
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        queue.add(key);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) continue;
            Tc6.Entry6 entry = null;
            for (Tc6.Entry6 candidate : model.entries) {
                if (candidate.key().equals(current)) entry = candidate;
            }
            if (entry == null) continue;
            for (String raw : entry.parents()) {
                String value = raw.startsWith("~") ? raw.substring(1) : raw;
                int at = value.lastIndexOf('@');
                if (at > 0) value = value.substring(0, at);
                if (Mappings6.isTriggerKey(value)) continue;
                ResourceLocation resolved = resolveParentKey(value);
                if (resolved != null && !isInCategory(resolved, categoryId)) return resolved;
                queue.add(value);
            }
        }
        return null;
    }

    /** Converts a legacy .jpg texture (TC6 category backgrounds) to a generated PNG asset. */
    private String convertJpgTexture(String jpgId, String context) {
        Path jar = jpgTextures.get(jpgId);
        if (jar == null) return null;
        ResourceLocation parsed = ResourceLocation.tryParse(jpgId);
        if (parsed == null) return null;
        String outPath = "textures/gui/" + parsed.getNamespace() + "_"
                + parsed.getPath().replace('/', '_').replace(".jpg", ".png");
        String clientPath = "assets/" + Mappings6.NS6 + "/" + outPath;
        if (!client.containsKey(clientPath)) {
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
                ZipEntry entry;
                byte[] png = null;
                String wanted = "assets/" + parsed.getNamespace() + "/" + parsed.getPath();
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.getName().equalsIgnoreCase(wanted)) {
                        BufferedImage image = ImageIO.read(zip);
                        if (image != null) {
                            ByteArrayOutputStream out = new ByteArrayOutputStream();
                            ImageIO.write(image, "png", out);
                            png = out.toByteArray();
                        }
                        break;
                    }
                }
                if (png == null) return null;
                client.put(clientPath, png);
            } catch (Exception e) {
                LOG.warn("Could not convert jpg texture {} ({})", jpgId, context, e);
                return null;
            }
        }
        String id = Mappings6.NS6 + ":" + outPath;
        textureIndex.add(id);
        validatedTextures.add(id);
        LOG.info("TC6 jpg texture converted ({}): {} -> {}", context, jpgId, id);
        return id;
    }

    private String validatedTexture(String texture, String context) {
        if (texture == null) return null;
        String normalized = texture.toLowerCase(Locale.ROOT);
        if (normalized.endsWith(".jpg")) {
            String converted = convertJpgTexture(normalized, context);
            if (converted != null) return converted;
            normalized = normalized.substring(0, normalized.length() - 4) + ".png";
        }
        if (!normalized.endsWith(".png")) normalized += ".png";
        if (textureExists(normalized)) {
            // Prefer the literal jar path: LC serves legacy assets at their original
            // paths, so a singularized alias may not resolve on the client.
            String literal = literalVariant(normalized);
            validatedTextures.add(literal);
            return literal;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(normalized);
        if (parsed != null && !parsed.getNamespace().equals("thaumaturge")) {
            String thaumaturge = "thaumaturge:" + parsed.getPath();
            if (textureExists(thaumaturge)) {
                validatedTextures.add(thaumaturge);
                return thaumaturge;
            }
        }
        unresolvedTextureLog.add(context + " -> " + texture);
        LOG.warn("TC6 texture unresolved ({}): {}", context, texture);
        return null;
    }

    // ---------------------------------------------------------------- scanned keys

    private String registerScannedItem(ResourceLocation itemId, ResourceLocation rawId) {
        String key = "thaumaturge:scanned/item/" + itemId.getNamespace() + "/" + itemId.getPath();
        scannedEntries.putIfAbsent(key, new ScannedInfo(itemId.toString(),
                BuiltInRegistries.ITEM.get(itemId).getDescriptionId()));
        Map<String, Object> scan = scanFiles.computeIfAbsent(key, k -> Json.obj("key", key));
        List<Object> items = new ArrayList<>();
        items.add(itemId.toString());
        if (rawId != null && !rawId.equals(itemId) && Mappings.itemExists(rawId)) items.add(rawId.toString());
        scan.put("items", items);
        net.minecraft.world.item.Item item = Mappings.itemById(itemId);
        if (item instanceof BlockItem blockItem) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(blockItem.getBlock());
            if (blockId != null) scan.put("blocks", List.of(blockId.toString()));
        }
        return key;
    }

    private String registerScannedBlock(ResourceLocation blockId) {
        String key = "thaumaturge:scanned/block/" + blockId.getNamespace() + "/" + blockId.getPath();
        scannedEntries.putIfAbsent(key, new ScannedInfo(blockId.toString(),
                BuiltInRegistries.BLOCK.get(blockId).getDescriptionId()));
        scanFiles.computeIfAbsent(key, k -> Json.obj("key", key)).put("blocks", List.of(blockId.toString()));
        return key;
    }

    private String registerScannedEntity(ResourceLocation entityId) {
        return registerScannedEntity(entityId, false);
    }

    /**
     * Registers a scanned-entity key and its generated scan file. With
     * {@code inherited} (TC6 {@code ScanEntity.inheritedClasses}) the entity
     * list also enumerates every registered entity type whose class is a
     * strict subclass of a base candidate's class, mirroring the original
     * {@code entityClass.isAssignableFrom(target.getClass())} check in the
     * exact-id form Thaumaturge scan files express. Strict subclass only:
     * types sharing the exact base class (e.g. LC-synthesized legacy entities
     * behind one wrapper class) are not swept in, since class identity alone
     * cannot tell them apart. Without {@code inherited} the list is exactly
     * the thaumaturge/thaumcraft/original ids, as before. Re-registration
     * merges into any existing list instead of overwriting it, so an
     * inherited registration is never shrunk by a later exact one (or the
     * reverse).
     */
    private String registerScannedEntity(ResourceLocation entityId, boolean inherited) {
        ResourceLocation thaumaturgeEq = ResourceLocation.fromNamespaceAndPath("thaumaturge", entityId.getPath());
        ResourceLocation keyEntity = BuiltInRegistries.ENTITY_TYPE.containsKey(thaumaturgeEq) ? thaumaturgeEq : entityId;
        String key = "thaumaturge:scanned/entity/" + keyEntity.getNamespace() + "/" + keyEntity.getPath();
        List<Object> entities = new ArrayList<>();
        List<ResourceLocation> bases = new ArrayList<>();
        for (ResourceLocation candidate : List.of(thaumaturgeEq,
                ResourceLocation.fromNamespaceAndPath("thaumcraft", entityId.getPath()), entityId)) {
            if (BuiltInRegistries.ENTITY_TYPE.containsKey(candidate) && !entities.contains(candidate.toString())) {
                entities.add(candidate.toString());
                bases.add(candidate);
            }
        }
        if (inherited) {
            java.util.TreeSet<String> subclasses = new java.util.TreeSet<>();
            for (ResourceLocation base : bases) {
                Class<?> baseClass = BuiltInRegistries.ENTITY_TYPE.get(base).getBaseClass();
                if (baseClass == null) continue;
                for (var entry : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
                    Class<?> candidateClass = entry.getValue().getBaseClass();
                    if (candidateClass != null && candidateClass != baseClass
                            && baseClass.isAssignableFrom(candidateClass)) {
                        subclasses.add(entry.getKey().location().toString());
                    }
                }
            }
            for (String subclass : subclasses) {
                if (!entities.contains(subclass)) entities.add(subclass);
            }
            if (!subclasses.isEmpty()) {
                LOG.info("TC6 inherited entity scan {}: enumerated {} subclass entity types {}",
                        key, subclasses.size(), subclasses);
            }
        }
        scannedEntries.putIfAbsent(key, new ScannedInfo(entityIcon(keyEntity),
                BuiltInRegistries.ENTITY_TYPE.get(keyEntity).getDescriptionId()));
        Map<String, Object> scan = scanFiles.computeIfAbsent(key, k -> Json.obj("key", key));
        Object existing = scan.get("entities");
        if (existing instanceof List<?> existingList) {
            List<Object> merged = new ArrayList<>(existingList);
            for (Object entity : entities) {
                if (!merged.contains(entity)) merged.add(entity);
            }
            scan.put("entities", merged);
        } else {
            scan.put("entities", entities);
        }
        return key;
    }

    private String registerScannedAspect(String tag) {
        ResourceLocation aspectId = Mappings6.aspectId6(tag);
        if (aspectId == null) return null;
        String key = "thaumaturge:scanned/aspect/" + aspectId.getNamespace() + "/" + aspectId.getPath();
        String icon = aspectId.getNamespace().equals("thaumaturge")
                ? "thaumaturge:textures/aspects/" + aspectId.getPath() + ".png"
                : "thaumcraft:textures/aspects/" + aspectId.getPath() + ".png";
        String validated = validatedTexture(icon, "scanned aspect " + tag);
        if (validated == null) validated = fallbackTexture("aspect/" + aspectId.getPath(), "aspect:" + tag);
        scannedEntries.putIfAbsent(key, new ScannedInfo(validated, "aspect." + aspectId.getNamespace() + "." + aspectId.getPath()));
        return key;
    }

    private String registerScannedOre(String oreName) {
        List<Object> items = new ArrayList<>();
        for (Object stack : Tc6.oreStacks(oreName)) {
            ResourceLocation id = Mappings6.modernItemId6(stack);
            if (id != null && !items.contains(id.toString())) items.add(id.toString());
            if (items.size() >= 64) break;
        }
        if (items.isEmpty()) return null;
        String key = "thaumaturge:scanned/item/" + Mappings6.NS6 + "/ore_" + Mappings.snake(oreName);
        scannedEntries.putIfAbsent(key, new ScannedInfo(items.get(0).toString(),
                BuiltInRegistries.ITEM.get(ResourceLocation.parse(items.get(0).toString())).getDescriptionId()));
        scanFiles.computeIfAbsent(key, k -> Json.obj("key", key)).put("items", items);
        return key;
    }

    private String registerTrigger(String researchKey) {
        String base = researchKey.startsWith("!") ? researchKey.substring(1) : researchKey;
        String key = "thaumaturge:scanned/trigger/" + Mappings6.NS6 + "/" + Mappings.snake(base);
        String titleKey = "research." + Mappings6.NS6 + ".trigger." + Mappings.snake(base) + ".title";
        if (!scannedEntries.containsKey(key)) {
            scannedEntries.put(key, new ScannedInfo(
                    fallbackTexture("trigger/" + Mappings.snake(base), researchKey), titleKey));
            // Title from the harvested trigger entry itself (its name lang),
            // so completion toasts never show a raw lang key.
            Tc6.Entry6 source = null;
            for (Tc6.Entry6 entry : model.entries) {
                if (entry.key().equals(researchKey) || entry.key().equals(base)
                        || entry.key().equals("!" + base)) {
                    source = entry;
                    break;
                }
            }
            for (String locale : locales()) {
                String title = source == null ? null : text6(locale, source.name());
                if (title == null) title = prettify(base);
                langPut(locale, titleKey, title);
            }
        }
        return key;
    }

    private static String prettify(String base) {
        String cleaned = base.replaceFirst("(?i)^m_", "").replace('_', ' ').toLowerCase(Locale.ROOT);
        return cleaned.isEmpty() ? base
                : Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
    }

    private String entityIcon(ResourceLocation entityId) {
        var type = BuiltInRegistries.ENTITY_TYPE.get(entityId);
        var egg = type == null ? null : net.minecraft.world.item.SpawnEggItem.byId(type);
        if (egg != null) {
            ResourceLocation eggId = BuiltInRegistries.ITEM.getKey(egg);
            if (eggId != null) return eggId.toString();
        }
        // TC4/Thaumaturge research textures squash underscores
        // (r_taintcrawler.png, r_angryzombie.png); try both spellings.
        String path = entityId.getPath();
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
        for (String ns : List.of("thaumaturge", "thaumcraft")) {
            for (String name : names) {
                String texture = ns + ":textures/research/r_" + name + ".png";
                if (textureExists(texture)) {
                    validatedTextures.add(texture);
                    return texture;
                }
            }
        }
        ResourceLocation nativeEgg = ResourceLocation.fromNamespaceAndPath(
                "thaumaturge", path + "_spawn_egg");
        if (Mappings.itemExists(nativeEgg)) return nativeEgg.toString();
        return fallbackTexture("entity/" + entityId.getPath(), "entity:" + entityId);
    }

    /** Scanned key for a TC6 scan-trigger research key (!...), registering it on demand. */
    private String scannedKeyForTrigger(String researchKey) {
        String existing = scanKeyByResearchKey.get(researchKey);
        if (existing != null) return existing;
        ResourceLocation mapped = Mappings6.RESEARCH_MAP6.get(researchKey);
        String key;
        if (mapped != null && isScannedKey(mapped)) {
            key = registerMappedScanned(mapped);
        } else {
            String base = researchKey.startsWith("!") ? researchKey.substring(1) : researchKey;
            String lower = base.toLowerCase(Locale.ROOT);
            if (aspectDefs.containsKey(lower) || Mappings6.isNativeAspect6(lower)) {
                key = registerScannedAspect(lower);
            } else if (lower.equals("gotthaumonomicon")) {
                key = registerScannedItem(ResourceLocation.fromNamespaceAndPath("thaumaturge", "thaumonomicon"),
                        ResourceLocation.fromNamespaceAndPath("thaumcraft", "thaumonomicon"));
            } else {
                key = registerTrigger(researchKey);
            }
        }
        if (key != null) {
            scanKeyByResearchKey.put(researchKey, key);
            Mappings6.GENERATED_IDS6.put(researchKey, ResourceLocation.parse(key));
        }
        return key;
    }

    private String registerMappedScanned(ResourceLocation mapped) {
        String path = mapped.getPath();
        String[] parts = path.split("/");
        if (parts.length == 4 && parts[1].equals("entity")) {
            return registerScannedEntity(ResourceLocation.fromNamespaceAndPath(parts[2], parts[3]));
        }
        if (parts.length == 4 && parts[1].equals("item")) {
            return registerScannedItem(ResourceLocation.fromNamespaceAndPath(parts[2], parts[3]), null);
        }
        if (parts.length == 4 && parts[1].equals("aspect")) {
            return registerScannedAspect(parts[3]);
        }
        scannedEntries.putIfAbsent(mapped.toString(), new ScannedInfo(
                fallbackTexture("mapped/" + mapped.getPath().replace('/', '_'), mapped.toString()),
                "research." + Mappings6.NS6 + ".scanned.title"));
        return mapped.toString();
    }

    private void prepareScans() {
        Map<String, Tc6.Entry6> pseudoEntries = new HashMap<>();
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.key().startsWith("!")) pseudoEntries.put(entry.key(), entry);
        }
        for (Tc6.Scan6 scan : model.scans) {
            String key = scanKeyForScan(scan);
            if (key == null) continue;
            String researchKey = scan.researchKey();
            if (researchKey == null || researchKey.isBlank()) continue;
            if (researchKey.startsWith("!")) {
                scanKeyByResearchKey.putIfAbsent(researchKey, key);
                Mappings6.GENERATED_IDS6.put(researchKey, ResourceLocation.parse(key));
                Tc6.Entry6 pseudo = pseudoEntries.get(researchKey);
                if (pseudo != null) applyPseudoPresentation(key, pseudo);
            } else {
                entryScanRequirements.computeIfAbsent(researchKey, k -> new ArrayList<>()).add(key);
            }
        }
        for (Tc6.Entry6 pseudo : pseudoEntries.values()) {
            if (!scanKeyByResearchKey.containsKey(pseudo.key())) {
                String key = scannedKeyForTrigger(pseudo.key());
                if (key != null) applyPseudoPresentation(key, pseudo);
            }
        }
        // Trigger keys referenced by core-mapped entries (never converted) still need
        // scanned keys so handler sync and recipe gates can resolve them.
        for (Tc6.Entry6 entry : model.entries) {
            for (String parent : entry.parents()) {
                String value = parent.startsWith("~") ? parent.substring(1) : parent;
                int at = value.lastIndexOf('@');
                if (at > 0 && value.substring(at + 1).chars().allMatch(Character::isDigit)) {
                    value = value.substring(0, at);
                }
                if (Mappings6.isTriggerKey(value)) scannedKeyForTrigger(value);
            }
            for (Tc6.Stage6 stage : entry.stages()) {
                for (String requirement : stage.research()) {
                    if (Mappings6.isTriggerKey(requirement)) scannedKeyForTrigger(requirement);
                }
            }
        }
    }

    private void applyPseudoPresentation(String key, Tc6.Entry6 pseudo) {
        ScannedInfo current = scannedEntries.get(key);
        if (current == null) return;
        String title = pseudo.name() == null ? current.titleKey() : pseudo.name();
        scannedEntries.put(key, new ScannedInfo(current.icon(), title));
        for (String locale : locales()) {
            String text = text6(locale, title);
            if (text != null) langPut(locale, title, text);
        }
    }

    private String scanKeyForScan(Tc6.Scan6 scan) {
        switch (scan.kind()) {
            case "item" -> {
                ResourceLocation id = Mappings6.modernItemId6(scan.legacyStack());
                if (id == null) {
                    scanSkipped++;
                    scanSkipReasons.add("item scan " + scan.researchKey() + ": stack did not resolve");
                    return null;
                }
                net.minecraft.world.item.ItemStack raw = LegacyItems.fromLegacy(scan.legacyStack());
                ResourceLocation rawId = raw == null || raw.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(raw.getItem());
                return registerScannedItem(id, rawId);
            }
            case "entity" -> {
                ResourceLocation id = resolveEntityClass(scan.entityClass());
                if (id == null) {
                    scanSkipped++;
                    scanSkipReasons.add("entity scan " + scan.researchKey() + ": class " + scan.entityClass() + " did not resolve");
                    return null;
                }
                return registerScannedEntity(id, scan.inherited());
            }
            case "block" -> {
                String key = null;
                for (String blockId : scan.blockIds()) {
                    ResourceLocation parsed = ResourceLocation.tryParse(blockId.toLowerCase(Locale.ROOT));
                    if (parsed != null && BuiltInRegistries.BLOCK.containsKey(parsed)) key = registerScannedBlock(parsed);
                }
                if (key == null) {
                    scanSkipped++;
                    scanSkipReasons.add("block scan " + scan.researchKey() + ": blocks " + scan.blockIds() + " did not resolve");
                }
                return key;
            }
            case "aspect" -> {
                return scan.aspectTag() == null ? null : registerScannedAspect(scan.aspectTag());
            }
            case "oredict" -> {
                String key = null;
                for (String ore : scan.oreNames()) key = registerScannedOre(ore);
                if (key == null) {
                    scanSkipped++;
                    scanSkipReasons.add("oredict scan " + scan.researchKey() + ": " + scan.oreNames() + " had no items");
                }
                return key;
            }
            case "material" -> {
                scanSkipped++;
                scanSkipReasons.add("material scan " + scan.researchKey() + ": material scans have no Thaumaturge scan target");
                return scan.researchKey() != null && scan.researchKey().startsWith("!")
                        ? registerTrigger(scan.researchKey()) : null;
            }
            default -> {
                // Custom IScanThing: keep the trigger completable through the scan bridge sync.
                scanSkipped++;
                scanSkipReasons.add("custom scan " + scan.researchKey() + " (" + scan.kind() + "): bridged via scan sync only");
                return scan.researchKey() != null && scan.researchKey().startsWith("!")
                        ? registerTrigger(scan.researchKey()) : null;
            }
        }
    }

    /** Resolves a TC6 entity class name to a modern entity type id. */
    private ResourceLocation resolveEntityClass(String className) {
        if (className == null) return null;
        String simple = className.substring(className.lastIndexOf('.') + 1);
        if (simple.startsWith("Entity")) simple = simple.substring("Entity".length());
        String snake = Mappings.snake(simple);
        ResourceLocation fallback = null;
        for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
            if (!id.getPath().equals(snake)) continue;
            if (id.getNamespace().equals("thaumcraft")) return id;
            if (fallback == null) fallback = id;
        }
        return fallback;
    }

    private ResourceLocation resolveEntityName(String name) {
        if (name == null || name.isBlank()) return null;
        ResourceLocation parsed = ResourceLocation.tryParse(name.toLowerCase(Locale.ROOT));
        if (parsed != null && BuiltInRegistries.ENTITY_TYPE.containsKey(parsed)) return parsed;
        String path = parsed == null ? Mappings.snake(name) : parsed.getPath();
        ResourceLocation fallback = null;
        for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
            if (!id.getPath().equals(path)) continue;
            if (id.getNamespace().equals("thaumcraft")) return id;
            if (fallback == null) fallback = id;
        }
        return fallback;
    }

    // ---------------------------------------------------------------- ids and aspects

    private boolean isCoreMappedEntry(Tc6.Entry6 entry) {
        if (Mappings6.coreCategory6(entry.category()) == null) return false;
        ResourceLocation resolved = Mappings6.resolveResearch6(entry.key());
        return resolved != null && !Mappings6.GENERATED_IDS6.containsKey(entry.key());
    }

    private void assignIds() {
        Set<String> used = new HashSet<>();
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.key().startsWith("!")) continue;
            if (Mappings6.GENERATED_IDS6.containsKey(entry.key())) {
                Mappings.logOnce("tc6dupEntryKey:" + entry.key(),
                        "TC6 research key {} harvested more than once; generated id mapping overwritten",
                        entry.key());
            }
            if (isCoreMappedEntry(entry)) {
                entriesCoreMapped++;
                continue;
            }
            String path = Mappings.snake(entry.key());
            String unique = path;
            int n = 2;
            while (!used.add(unique)) unique = path + "_" + (n++);
            Mappings6.GENERATED_IDS6.put(entry.key(),
                    ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, unique));
        }
    }

    private void convertAspects() {
        for (Tc6.AspectDef aspect : model.aspects) {
            ResourceLocation id = Mappings6.aspectId6(aspect.tag());
            if (id == null || id.getNamespace().equals("thaumaturge")) continue;
            if (Mappings6.TC4_GENERATED_TAGS.contains(aspect.tag()) && Harvester.thaumcraftPresent) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("tag", aspect.tag());
            json.put("color", aspect.color());
            if (aspect.components().size() == 2) {
                List<String> ids = new ArrayList<>();
                for (String component : aspect.components()) {
                    ResourceLocation componentId = Mappings6.aspectId6(component);
                    if (componentId != null) ids.add(componentId.toString());
                }
                if (ids.size() == 2) json.put("components", ids);
            }
            String texture = null;
            if (aspect.image() != null && !aspect.image().isBlank()) {
                texture = validatedTexture(aspect.image(), "aspect " + aspect.tag());
            }
            if (texture == null) {
                texture = validatedTexture("thaumcraft:textures/aspects/" + aspect.tag() + ".png",
                        "aspect " + aspect.tag());
            }
            if (texture == null) texture = fallbackTexture("aspect/" + aspect.tag(), aspect.tag());
            json.put("texture", texture);
            putServer("data/" + Mappings6.NS6 + "/thaumaturge/aspect/" + id.getPath() + ".json", json);
            aspectsGenerated++;
            for (String locale : locales()) {
                String name = LangHarvest.get6(locale, "tc.aspect." + aspect.tag());
                if (name != null) langPut(locale, "aspect." + Mappings6.NS6 + "." + id.getPath(), name);
            }
        }
    }

    private List<Object> aspectJsonList(List<Tc6.AspectAmount> aspects) {
        List<Object> out = new ArrayList<>();
        if (aspects == null) return out;
        // Merge by resolved id so duplicate/case-variant tags never emit
        // duplicate aspect ids (same contract as Converter.aspectJsonList).
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (Tc6.AspectAmount amount : aspects) {
            ResourceLocation id = Mappings6.aspectId6(amount.tag());
            if (id != null && amount.amount() > 0) {
                merged.merge(id.toString(), amount.amount(), Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            out.add(Json.obj("aspect", e.getKey(), "amount", e.getValue()));
        }
        return out;
    }

    private Map<String, Integer> primalSplit(List<Tc6.AspectAmount> amounts) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Tc6.AspectAmount amount : amounts) primalSplit(amount.tag(), amount.amount(), out, 0);
        return out;
    }

    private void primalSplit(String tag, int amount, Map<String, Integer> out, int depth) {
        if (amount <= 0 || depth > 8) return;
        Tc6.AspectDef def = aspectDefs.get(tag);
        if (def == null || def.components().size() != 2) {
            out.merge(tag, amount, Integer::sum);
            return;
        }
        for (String component : def.components()) primalSplit(component, amount, out, depth + 1);
    }

    // ---------------------------------------------------------------- item references

    private ResourceLocation refModernId(Tc6.ItemRef ref) {
        if (ref == null) return null;
        if (ref.legacyStack() != null) return Mappings6.modernItemId6(ref.legacyStack());
        if (ref.rawId() != null) return Mappings6.modernItemId6(ref.rawId(), ref.data());
        return null;
    }

    private ResourceLocation refRawId(Tc6.ItemRef ref) {
        if (ref == null) return null;
        if (ref.legacyStack() != null) {
            net.minecraft.world.item.ItemStack raw = LegacyItems.fromLegacy(ref.legacyStack());
            return raw == null || raw.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(raw.getItem());
        }
        if (ref.rawId() != null) {
            ResourceLocation parsed = ResourceLocation.tryParse(ref.rawId().toLowerCase(Locale.ROOT));
            if (parsed == null) return null;
            if (ref.data() > 0) {
                ResourceLocation withData = ResourceLocation.fromNamespaceAndPath(
                        parsed.getNamespace(), parsed.getPath() + "_" + ref.data());
                if (Mappings.itemExists(withData)) return withData;
            }
            return parsed;
        }
        return null;
    }

    private net.minecraft.world.item.ItemStack refModernStack(Tc6.ItemRef ref) {
        ResourceLocation id = refModernId(ref);
        if (id == null || !Mappings.itemExists(id)) return net.minecraft.world.item.ItemStack.EMPTY;
        return new net.minecraft.world.item.ItemStack(Mappings.itemById(id), Math.max(1, ref.count()));
    }

    private List<ResourceLocation> refItemIds(Tc6.ItemRef ref) {
        List<ResourceLocation> out = new ArrayList<>();
        if (ref == null) return out;
        if (ref.oreName() != null) {
            for (Object stack : Tc6.oreStacks(ref.oreName())) {
                ResourceLocation id = Mappings6.modernItemId6(stack);
                if (id != null && !out.contains(id)) out.add(id);
                if (out.size() >= 64) break;
            }
            return out;
        }
        ResourceLocation id = refModernId(ref);
        if (id != null) out.add(id);
        return out;
    }

    private Object ingredientJson(Tc6.Ingredient6 ingredient) {
        if (ingredient == null) return null;
        Set<ResourceLocation> seen = new LinkedHashSet<>();
        for (Tc6.ItemRef ref : ingredient.alternatives()) {
            seen.addAll(refItemIds(ref));
            if (seen.size() >= 32) break;
        }
        if (seen.isEmpty()) return null;
        List<Object> alternatives = new ArrayList<>();
        for (ResourceLocation id : seen) alternatives.add(Json.obj("item", id.toString()));
        return alternatives.size() == 1 ? alternatives.get(0) : alternatives;
    }

    private Object ingredientJson(Tc6.ItemRef ref) {
        return ingredientJson(new Tc6.Ingredient6(List.of(ref)));
    }

    private Map<String, Object> resultJson(Tc6.ItemRef ref) {
        ResourceLocation id = refModernId(ref);
        if (id == null) return null;
        Map<String, Object> json = Json.obj("id", id.toString(), "count", Math.max(1, ref.count()));
        Map<String, Object> components = ref.legacyStack() == null ? null
                : EssentiaItems.tc6ResultComponents(ref.legacyStack(), id);
        if (components == null && ref.nbt() != null) {
            if (ref.nbt().length() > 6000) {
                Mappings.logOnce("nbtOversized6:" + id,
                        "TC6 legacy NBT for {} is {} chars (>6000 limit); custom_data dropped from converted result",
                        id, ref.nbt().length());
            } else {
                Map<String, Object> customData = NbtJson.snbtToJsonMap(ref.nbt(), id.toString());
                if (customData != null) components = Json.obj("minecraft:custom_data", customData);
            }
        }
        if (components != null) json.put("components", components);
        return json;
    }

    // ---------------------------------------------------------------- recipes

    private ResourceLocation nextRecipeId(String kind, String originalId) {
        String base = originalId == null ? "legacy" : Mappings.snake(
                originalId.contains(":") ? originalId.substring(originalId.indexOf(':') + 1) : originalId);
        String key = kind + "/" + base;
        int n = recipeCounters.merge(key, 1, Integer::sum);
        return ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, n == 1 ? key : key + "_" + n);
    }

    /** Converted recipe id for a TC6 stage recipe reference (fake display recipes map to the real one). */
    private ResourceLocation convertedRecipe(String recipeRef) {
        ResourceLocation converted = recipeIdsByOriginal.get(recipeRef);
        if (converted != null) return converted;
        if (recipeRef != null && recipeRef.toLowerCase(Locale.ROOT).endsWith("fake")) {
            String base = recipeRef.substring(0, recipeRef.length() - 4);
            converted = recipeIdsByOriginal.get(base);
            if (converted != null) return converted;
        }
        return vanillaStageRecipe(recipeRef);
    }

    /**
     * Stage references to plain crafting recipes (JSON or code-registered) resolve to a
     * recipe Thaumaturge's stage display can render: the bridge's own override when the
     * output is core-mapped, Legacy Connector's {@code _code} recipe for the exact
     * vanilla classes it re-emits as Shaped/ShapelessRecipe subclasses, or a bridge
     * workbench recipe for ore-dictionary recipes LC wraps as custom recipes.
     * Custom-logic recipes (neither family) stay omitted.
     */
    private ResourceLocation vanillaStageRecipe(String recipeRef) {
        if (recipeRef == null) return null;
        ResourceLocation cached = vanillaStageIds.get(recipeRef);
        if (cached != null) return cached;
        Tc6.VanillaRecipe6 recipe = vanillaById.get(recipeRef);
        if (recipe == null) recipe = vanillaById.get(recipeRef.toLowerCase(Locale.ROOT));
        if (recipe == null || !recipe.familyDisplayable()) return null;
        ResourceLocation resolved = vanillaOverrideIds.get(recipe.id());
        if (resolved == null && recipe.lcDisplayable() && vanillaIngredientsExpressible(recipe)) {
            resolved = lcCodeId(recipe.id());
        }
        if (resolved == null) resolved = emitStageVanillaRecipe(recipe);
        if (resolved != null) {
            vanillaStageIds.put(recipeRef, resolved);
            stageVanillaRecipes++;
        }
        return resolved;
    }

    /** Legacy Connector's modern id for a 1.12.2 registry recipe: {@code <mod>:<normalized path>_code}. */
    private ResourceLocation lcCodeId(String legacyRecipeId) {
        ResourceLocation original = ResourceLocation.tryParse(legacyRecipeId.toLowerCase(Locale.ROOT));
        if (original == null) return null;
        StringBuilder ns = new StringBuilder();
        for (char c : original.getNamespace().toCharArray()) {
            ns.append((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' ? c : '_');
        }
        StringBuilder path = new StringBuilder();
        for (char c : original.getPath().toCharArray()) {
            path.append((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '/' || c == '.' || c == '_' || c == '-' ? c : '_');
        }
        return ResourceLocation.fromNamespaceAndPath(ns.toString(),
                path.toString().replace('/', '_') + "_code");
    }

    /** LC drops shaped/shapeless recipes whose ingredients it cannot express; mirror that with our conversion. Empty slots (no alternatives) are pattern holes, not failures. */
    private boolean vanillaIngredientsExpressible(Tc6.VanillaRecipe6 recipe) {
        for (Tc6.Ingredient6 ingredient : recipe.ingredients()) {
            if (ingredient == null || ingredient.alternatives().isEmpty()) continue;
            if (ingredientJson(ingredient) == null) return false;
        }
        return true;
    }

    private ResourceLocation emitStageVanillaRecipe(Tc6.VanillaRecipe6 recipe) {
        if (!vanillaIngredientsExpressible(recipe)) return null;
        ResourceLocation rawOut = refRawId(recipe.output());
        if (rawOut == null) return null;
        ResourceLocation mapped = Mappings6.CORE_MAP6.get(rawOut.toString());
        if (rawOut.getNamespace().equals("thaumcraft") && rawOut.getPath().startsWith("seal")) {
            ResourceLocation seal = Tc6.sealItemForMeta(recipe.output().data());
            if (seal != null) mapped = seal;
        }
        ResourceLocation output = mapped != null && Mappings.itemExists(mapped) ? mapped : rawOut;
        if (!Mappings.itemExists(output)) return null;
        Map<String, Object> json = recipe.shaped()
                ? vanillaShaped(recipe, output) : vanillaShapeless(recipe, output);
        if (json == null) return null;
        ResourceLocation id = nextRecipeId("workbench", recipe.id());
        putServer("data/" + Mappings6.NS6 + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private ResourceLocation scannedLocation(String researchKey) {
        String key = scannedKeyForTrigger(researchKey);
        return key == null ? null : ResourceLocation.tryParse(key);
    }

    private Map<String, Object> gate(String research) {
        if (research == null || research.isBlank()) return null;
        // TC6 recipe research may combine keys with && and carry @stage suffixes.
        ResourceLocation id = null;
        for (String part : research.split("&&")) {
            String key = part.trim();
            int at = key.lastIndexOf('@');
            if (at > 0 && key.substring(at + 1).chars().allMatch(Character::isDigit)) {
                key = key.substring(0, at);
            }
            ResourceLocation resolved = Mappings6.isTriggerKey(key)
                    ? scannedLocation(key)
                    : Mappings6.resolveResearch6(key);
            if (resolved != null) {
                id = resolved;
                break;
            }
        }
        if (id == null) {
            Mappings.logOnce("tc6gate:" + research, "TC6 recipe research {} could not be resolved; recipe left ungated", research);
            return null;
        }
        return Json.obj("entry", id.toString());
    }

    private void convertRecipes() {
        for (Tc6.Recipe6 recipe : model.recipes) {
            ResourceLocation id = convertRecipe(recipe);
            if (id != null) {
                recipesConverted++;
                if (recipe.kind().startsWith("arcane")) arcaneRecipeIds.add(id.toString());
                if (recipe.id() != null) recipeIdsByOriginal.put(recipe.id(), id);
                if (recipe.research() != null) {
                    recipesByResearch.computeIfAbsent(recipe.research(), k -> new ArrayList<>()).add(id);
                }
            } else {
                recipesSkipped++;
            }
        }
    }

    private ResourceLocation convertRecipe(Tc6.Recipe6 recipe) {
        if (recipe.skipReason() != null) {
            recipeSkipReasons.add(recipe.id() + " (" + recipe.kind() + "): " + recipe.skipReason());
            LOG.info("TC6 recipe skipped: {} ({})", recipe.id(), recipe.skipReason());
            return null;
        }
        return switch (recipe.kind()) {
            case "arcane_shaped" -> convertArcaneShaped(recipe);
            case "arcane_shapeless" -> convertArcaneShapeless(recipe);
            case "crucible" -> convertCrucible(recipe);
            case "infusion" -> convertInfusion(recipe);
            case "infusion_enchantment" -> convertInfusionEnchantment(recipe);
            default -> {
                recipeSkipReasons.add(recipe.id() + ": unsupported kind " + recipe.kind());
                yield null;
            }
        };
    }

    private void visAndCrystals(Map<String, Object> json, Tc6.Recipe6 recipe) {
        json.put("vis", Math.max(1, recipe.vis()));
        Map<String, Integer> primals = primalSplit(recipe.crystals());
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(primals.entrySet());
        sorted.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        List<Object> crystals = new ArrayList<>();
        for (int i = 0; i < Math.min(6, sorted.size()); i++) {
            ResourceLocation id = Mappings6.aspectId6(sorted.get(i).getKey());
            if (id == null) continue;
            Map<String, Object> crystal = Json.obj("aspect", id.toString());
            int clamped = Math.min(64, sorted.get(i).getValue());
            if (clamped != 1) crystal.put("amount", clamped);
            crystals.add(crystal);
        }
        if (sorted.size() > 6) {
            recipeSkipReasons.add(recipe.id() + ": crystals exceeded 6 primal kinds; smallest dropped");
        }
        json.put("crystals", crystals);
    }

    private ResourceLocation convertArcaneShaped(Tc6.Recipe6 recipe) {
        Map<String, Object> result = resultJson(recipe.output());
        if (result == null) {
            recipeSkipReasons.add(recipe.id() + ": output did not resolve");
            return null;
        }
        int width = recipe.width();
        int height = recipe.height();
        if (width <= 0 || height <= 0 || width * height < recipe.ingredients().size()) {
            int size = recipe.ingredients().size();
            width = size <= 1 ? 1 : size <= 4 ? 2 : 3;
            height = Math.max(1, (size + width - 1) / width);
        }
        Map<String, String> charByIngredient = new LinkedHashMap<>();
        Map<String, Object> key = new LinkedHashMap<>();
        List<String> pattern = new ArrayList<>();
        String symbols = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        for (int y = 0; y < height; y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                Tc6.Ingredient6 slot = index < recipe.ingredients().size()
                        ? recipe.ingredients().get(index) : null;
                Object ingredient = ingredientJson(slot);
                if (ingredient == null) {
                    if (slot != null && !slot.alternatives().isEmpty()) {
                        recipeSkipReasons.add(recipe.id() + ": an ingredient did not resolve");
                        return null;
                    }
                    row.append(' ');
                    continue;
                }
                String signature = ingredient.toString();
                String symbol = charByIngredient.get(signature);
                if (symbol == null) {
                    if (charByIngredient.size() >= symbols.length()) {
                        recipeSkipReasons.add(recipe.id() + ": too many distinct ingredients");
                        return null;
                    }
                    symbol = String.valueOf(symbols.charAt(charByIngredient.size()));
                    charByIngredient.put(signature, symbol);
                    key.put(symbol, ingredient);
                }
                row.append(symbol);
            }
            pattern.add(row.toString());
        }
        if (key.isEmpty()) {
            recipeSkipReasons.add(recipe.id() + ": no ingredients resolved");
            return null;
        }
        ResourceLocation id = arcaneRecipeId(recipe);
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:arcane_workbench_shaped",
                "pattern", pattern,
                "key", key,
                "result", result);
        visAndCrystals(json, recipe);
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + id.getNamespace() + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    /**
     * Forge-registry arcane recipes are emitted at Legacy Connector's {@code _code}
     * id, replacing its plain-crafting translation (which drops vis, crystals and
     * the research gate); map-harvested recipes keep bridge-namespace ids.
     */
    private ResourceLocation arcaneRecipeId(Tc6.Recipe6 recipe) {
        if (recipe.forgeRegistry()) {
            ResourceLocation codeId = lcCodeId(recipe.id());
            if (codeId != null) return codeId;
        }
        return nextRecipeId("arcane", recipe.id());
    }

    private ResourceLocation convertArcaneShapeless(Tc6.Recipe6 recipe) {
        Map<String, Object> result = resultJson(recipe.output());
        if (result == null) {
            recipeSkipReasons.add(recipe.id() + ": output did not resolve");
            return null;
        }
        List<Object> ingredients = new ArrayList<>();
        for (Tc6.Ingredient6 ingredient : recipe.ingredients()) {
            Object converted = ingredientJson(ingredient);
            if (converted == null) {
                recipeSkipReasons.add(recipe.id() + ": an ingredient did not resolve");
                return null;
            }
            ingredients.add(converted);
        }
        if (ingredients.isEmpty()) {
            recipeSkipReasons.add(recipe.id() + ": no ingredients");
            return null;
        }
        ResourceLocation id = arcaneRecipeId(recipe);
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:arcane_workbench_shapeless",
                "ingredients", ingredients,
                "result", result);
        visAndCrystals(json, recipe);
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + id.getNamespace() + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private ResourceLocation convertCrucible(Tc6.Recipe6 recipe) {
        Map<String, Object> result = resultJson(recipe.output());
        Object catalyst = ingredientJson(recipe.catalyst());
        if (result == null || catalyst == null) {
            recipeSkipReasons.add(recipe.id() + ": crucible result/catalyst did not resolve");
            return null;
        }
        List<Object> aspects = aspectJsonList(recipe.aspects());
        if (aspects.isEmpty()) {
            recipeSkipReasons.add(recipe.id() + ": crucible has no aspects (Thaumaturge codec requires a non-empty list)");
            return null;
        }
        ResourceLocation id = nextRecipeId("crucible", recipe.id());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:crucible",
                "catalyst", catalyst,
                "aspects", aspects,
                "result", result);
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings6.NS6 + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private ResourceLocation convertInfusion(Tc6.Recipe6 recipe) {
        // A catalyst-patch output is an ItemRef carrying only NBT (no item): the
        // compound is applied to the catalyst via Thaumaturge's catalyst_patch.
        Tc6.ItemRef output = recipe.output();
        boolean catalystPatch = output != null && output.legacyStack() == null
                && output.rawId() == null && output.oreName() == null && output.nbt() != null;
        Map<String, Object> result = catalystPatch ? null : resultJson(output);
        Object catalyst = ingredientJson(recipe.sourceInput());
        if (catalyst == null || (!catalystPatch && result == null)) {
            recipeSkipReasons.add(recipe.id() + ": infusion result/catalyst did not resolve");
            return null;
        }
        Map<String, Object> patchData = catalystPatch ? NbtJson.snbtToJsonMap(output.nbt(), recipe.id()) : null;
        if (catalystPatch && patchData == null) {
            recipeSkipReasons.add(recipe.id() + ": infusion catalyst NBT did not parse");
            return null;
        }
        List<Object> components = new ArrayList<>();
        for (Tc6.Ingredient6 component : recipe.components()) {
            Object converted = ingredientJson(component);
            if (converted == null) {
                recipeSkipReasons.add(recipe.id() + ": an infusion component did not resolve");
                return null;
            }
            components.add(converted);
        }
        if (components.isEmpty()) {
            recipeSkipReasons.add(recipe.id() + ": infusion has no components (Thaumaturge codec requires 1-64)");
            return null;
        }
        List<Object> aspects = aspectJsonList(recipe.aspects());
        if (aspects.isEmpty()) {
            recipeSkipReasons.add(recipe.id() + ": infusion has no aspects (Thaumaturge codec requires a non-empty list)");
            return null;
        }
        ResourceLocation id = nextRecipeId("infusion", recipe.id());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:infusion",
                "catalyst", catalyst,
                "components", components,
                "aspects", aspects,
                "instability", Math.max(0, recipe.instability()));
        if (catalystPatch) {
            json.put("catalyst_patch", Json.obj("minecraft:custom_data", patchData));
        } else {
            json.put("result", result);
        }
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings6.NS6 + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    private ResourceLocation convertInfusionEnchantment(Tc6.Recipe6 recipe) {
        String enchantment = Converter.matchInfusionEnchantment(recipe.enchantment());
        if (enchantment == null) {
            recipeSkipReasons.add(recipe.id() + ": infusion enchantment " + recipe.enchantment()
                    + " has no Thaumaturge InfusionEnchantment equivalent");
            return null;
        }
        List<Object> components = new ArrayList<>();
        for (Tc6.Ingredient6 component : recipe.components()) {
            Object converted = ingredientJson(component);
            if (converted == null) {
                recipeSkipReasons.add(recipe.id() + ": an infusion enchantment component did not resolve");
                return null;
            }
            components.add(converted);
        }
        if (components.isEmpty() || components.size() > 64) {
            recipeSkipReasons.add(recipe.id() + ": infusion enchantment has " + components.size() + " components (Thaumaturge codec requires 1-64)");
            return null;
        }
        List<Object> aspects = aspectJsonList(recipe.aspects());
        if (aspects.isEmpty()) {
            recipeSkipReasons.add(recipe.id() + ": infusion enchantment has no aspects (Thaumaturge codec requires a non-empty list)");
            return null;
        }
        ResourceLocation id = nextRecipeId("infusion_enchantment", recipe.id());
        Map<String, Object> json = Json.obj(
                "type", "thaumaturge:infusion_enchantment",
                "enchantment", enchantment,
                "components", components,
                "aspects", aspects,
                "display_catalyst", Json.obj("item", Converter.displayCatalystFor(enchantment)));
        Map<String, Object> gate = gate(recipe.research());
        if (gate != null) json.put("research", gate);
        putServer("data/" + Mappings6.NS6 + "/recipe/" + id.getPath() + ".json", json);
        return id;
    }

    // ---------------------------------------------------------------- vanilla overrides

    /**
     * Legacy Connector names 1.12.2 code recipes {@code <mod>:<normalized name>_code} and
     * smelting {@code legacyconnector:smelting_1122/<output ns>/<output path>}. Emit same-id
     * overrides for core-mapped outputs so crafting yields the Thaumaturge equivalent.
     */
    private void convertVanillaOverrides() {
        for (Tc6.VanillaRecipe6 recipe : model.vanillaRecipes) {
            ResourceLocation rawOut = refRawId(recipe.output());
            ResourceLocation mapped = rawOut == null ? null : Mappings6.CORE_MAP6.get(rawOut.toString());
            if (rawOut != null && rawOut.getNamespace().equals("thaumcraft") && rawOut.getPath().startsWith("seal")) {
                ResourceLocation seal = Tc6.sealItemForMeta(recipe.output().data());
                if (seal != null) mapped = seal;
            }
            if (mapped == null || mapped.equals(rawOut) || !Mappings.itemExists(mapped)) continue;
            Map<String, Object> json = recipe.shaped()
                    ? vanillaShaped(recipe, mapped) : vanillaShapeless(recipe, mapped);
            if (json == null) continue;
            ResourceLocation original = ResourceLocation.tryParse(recipe.id().toLowerCase(Locale.ROOT));
            if (original == null) continue;
            String path = original.getPath().replace('/', '_') + "_code";
            putServer("data/" + original.getNamespace() + "/recipe/" + path + ".json", json);
            vanillaOverrideIds.put(recipe.id(),
                    ResourceLocation.fromNamespaceAndPath(original.getNamespace(), path));
            vanillaOverrides++;
        }
        Map<String, Integer> smeltingCounters = new HashMap<>();
        for (Tc6.Smelting6 smelting : model.smelting) {
            ResourceLocation rawOut = refRawId(smelting.output());
            ResourceLocation mapped = rawOut == null ? null : Mappings6.CORE_MAP6.get(rawOut.toString());
            if (mapped == null || mapped.equals(rawOut) || !Mappings.itemExists(mapped)) continue;
            Object ingredient = ingredientJson(smelting.input());
            if (ingredient == null) continue;
            String base = "smelting_1122/" + rawOut.getNamespace() + "/" + rawOut.getPath();
            int n = smeltingCounters.merge(base, 1, Integer::sum);
            String path = n == 1 ? base : base + "_" + n;
            Map<String, Object> json = Json.obj(
                    "type", "minecraft:smelting",
                    "category", "misc",
                    "ingredient", ingredient,
                    "result", Json.obj("id", mapped.toString(), "count", Math.max(1, smelting.output().count())),
                    "experience", smelting.xp(),
                    "cookingtime", 200);
            putServer("data/legacyconnector/recipe/" + path + ".json", json);
            smeltingOverrides++;
        }
    }

    private Map<String, Object> vanillaShaped(Tc6.VanillaRecipe6 recipe, ResourceLocation mapped) {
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
                Object ingredient = index < recipe.ingredients().size()
                        ? ingredientJson(recipe.ingredients().get(index)) : null;
                if (ingredient == null) {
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
        return Json.obj("type", "minecraft:crafting_shaped", "pattern", pattern, "key", key,
                "result", Json.obj("id", mapped.toString(), "count", Math.max(1, recipe.output().count())));
    }

    private Map<String, Object> vanillaShapeless(Tc6.VanillaRecipe6 recipe, ResourceLocation mapped) {
        List<Object> ingredients = new ArrayList<>();
        for (Tc6.Ingredient6 ingredient : recipe.ingredients()) {
            Object converted = ingredientJson(ingredient);
            if (converted == null) return null;
            ingredients.add(converted);
        }
        if (ingredients.isEmpty()) return null;
        return Json.obj("type", "minecraft:crafting_shapeless", "ingredients", ingredients,
                "result", Json.obj("id", mapped.toString(), "count", Math.max(1, recipe.output().count())));
    }

    // ---------------------------------------------------------------- model fixes

    /**
     * Repairs legacy 1.12.2 model assets LC cannot load as-is, by emitting
     * corrected files into the generated client pack (TOP priority, above
     * LC's packs). All bytes are read at generation time from the
     * user-supplied legacy jars; nothing is baked into the bridge jar.
     *
     * <ul>
     *   <li>OBJ aliases: LC's OBJ loader resolves {@code ns:<name>.obj} to
     *       {@code ns:models/<name>.obj} and never inserts {@code block/},
     *       so OBJs stored under {@code models/block/} fail with
     *       FileNotFoundException (Thaumic Gadgets lamp/terra focuses/...).
     *       Alias copies at {@code models/<name>.obj} (+ {@code .mtl}) make
     *       the legacy loader find them.</li>
     *   <li>Missing OBJ blockstates: a blockstate referencing a nonexistent
     *       {@code <name>.obj} while {@code models/block/<name>.json}
     *       exists (TG spire_ph) gets a modern blockstate override.</li>
     *   <li>Vanilla model references without the {@code block/} segment
     *       (TG obsidian_ph etc.) get {@code minecraft:block/<x>} models.</li>
     *   <li>Item models whose parent block model LC drops (TG
     *       blast_furnace) get modernized item+block model copies.</li>
     *   <li>OBJ-variant items without item models (TA impulse_cannon
     *       variants) get {@code neoforge:obj} item models.</li>
     *   <li>Custom-loader items with no assets at all (TA morphic_tool)
     *       get a flat fallback model with a real TA texture.</li>
     * </ul>
     */
    private void emitModelFixes() {
        for (Map.Entry<String, Path> e : objFiles.entrySet()) {
            String alias = e.getKey();
            String asset = CategoryBackgrounds.assetPath(alias);
            byte[] bytes = CategoryBackgrounds.readJarBytes(e.getValue(),
                    asset.replace("/models/", "/models/block/"));
            if (bytes == null) {
                bytes = CategoryBackgrounds.readJarBytes(e.getValue(),
                        asset.replace("/models/", "/models/item/"));
            }
            if (bytes == null) continue;
            client.put(asset, bytes);
            objAliases.add(alias);
            String mtlAlias = alias.substring(0, alias.length() - ".obj".length()) + ".mtl";
            Path mtlJar = mtlFiles.get(mtlAlias);
            if (mtlJar != null) {
                String mtlAsset = CategoryBackgrounds.assetPath(mtlAlias);
                byte[] mtl = CategoryBackgrounds.readJarBytes(mtlJar,
                        mtlAsset.replace("/models/", "/models/block/"));
                if (mtl == null) {
                    mtl = CategoryBackgrounds.readJarBytes(mtlJar,
                            mtlAsset.replace("/models/", "/models/item/"));
                }
                if (mtl != null) client.put(mtlAsset, mtl);
            }
        }
        if (!objAliases.isEmpty()) {
            LOG.info("TC6 OBJ aliases emitted: {}", objAliases);
        }

        for (Map.Entry<String, String> e : legacyBlockstates.entrySet()) {
            String blockstateId = e.getKey();
            String content = e.getValue();
            String ns = blockstateId.substring(0, blockstateId.indexOf(':'));
            String name = blockstateId.substring(blockstateId.lastIndexOf('/') + 1,
                    blockstateId.length() - ".json".length());
            java.util.regex.Matcher modelMatcher = java.util.regex.Pattern
                    .compile("\"model\"\\s*:\\s*\"([^\"]+)\"").matcher(content);
            java.util.Set<String> models = new java.util.LinkedHashSet<>();
            while (modelMatcher.find()) models.add(modelMatcher.group(1).toLowerCase(Locale.ROOT));
            for (String model : models) {
                if (model.endsWith(".obj")) {
                    String objName = model.substring(model.lastIndexOf('/') + 1,
                            model.length() - ".obj".length());
                    String objNs = model.contains(":") ? model.substring(0, model.indexOf(':')) : ns;
                    boolean objExists = objFiles.containsKey(objNs + ":models/" + objName + ".obj");
                    if (!objExists && legacyBlockModels.containsKey(
                            objNs + ":models/block/" + objName + ".json")) {
                        emitBlockstateOverride(ns, name, objNs + ":block/" + objName);
                        emitModernizedBlockModel(objNs, objName);
                        emitItemModelParent(ns, name, objNs + ":block/" + objName);
                        modelFixes.add(blockstateId + ": missing " + model
                                + " replaced with " + objNs + ":block/" + objName);
                    }
                } else if (model.startsWith("minecraft:") && !model.contains("/")) {
                    String vanilla = model.substring("minecraft:".length());
                    emitBlockstateOverride(ns, name, "minecraft:block/" + vanilla);
                    emitItemModelParent(ns, name, "minecraft:block/" + vanilla);
                    modelFixes.add(blockstateId + ": " + model + " -> minecraft:block/" + vanilla);
                }
            }
        }

        for (Map.Entry<String, String> e : legacyItemModels.entrySet()) {
            String itemModelId = e.getKey();
            String content = e.getValue();
            java.util.regex.Matcher parentMatcher = java.util.regex.Pattern
                    .compile("\"parent\"\\s*:\\s*\"([^\"]+)\"").matcher(content);
            if (!parentMatcher.find()) continue;
            String parent = parentMatcher.group(1).toLowerCase(Locale.ROOT);
            String ns = itemModelId.substring(0, itemModelId.indexOf(':'));
            String name = itemModelId.substring(itemModelId.lastIndexOf('/') + 1,
                    itemModelId.length() - ".json".length());
            if (parent.equals(ns + ":block/" + name)
                    && legacyBlockModels.containsKey(ns + ":models/block/" + name + ".json")) {
                emitModernizedBlockModel(ns, name);
                client.put("assets/" + ns + "/models/item/" + name + ".json",
                        modernizeModelJson(content).getBytes(StandardCharsets.UTF_8));
                modelFixes.add(itemModelId + ": modernized item+block model pair");
            }
        }

        // OBJ-variant items with no item model JSON (TA impulse_cannon_*):
        // LC synthesizes item models from blockstate inventory variants and
        // fails when models/item/<variant>.json is absent.
        for (String alias : objAliases) {
            String ns = alias.substring(0, alias.indexOf(':'));
            String objName = alias.substring(alias.lastIndexOf('/') + 1,
                    alias.length() - ".obj".length());
            String itemModel = ns + ":models/item/" + objName + ".json";
            if (legacyItemModels.containsKey(itemModel)) continue;
            ResourceLocation itemId = ResourceLocation.tryParse(ns + ":" + objName);
            if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)) continue;
            Map<String, Object> json = Json.obj(
                    "loader", "neoforge:obj",
                    "model", alias,
                    "flip_v", true,
                    "display", objDisplay());
            client.put("assets/" + ns + "/models/item/" + objName + ".json",
                    Json.write(json).getBytes(StandardCharsets.UTF_8));
            modelFixes.add(itemModel + ": neoforge:obj item model for " + alias);
        }

        // TA morphic_tool: custom-loader item with no assets in its jar.
        if (BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse("ta_special:morphic_tool"))
                && textureExists("thaumicaugmentation:textures/items/autocaster.png")) {
            Map<String, Object> json = Json.obj(
                    "parent", "item/generated",
                    "textures", Json.obj("layer0", "thaumicaugmentation:item/autocaster"));
            client.put("assets/ta_special/models/item/morphic_tool.json",
                    Json.write(json).getBytes(StandardCharsets.UTF_8));
            modelFixes.add("ta_special:item/morphic_tool: flat fallback model "
                    + "(TA ships no morphic_tool assets; custom loader not reproducible)");
        }

        // TA strange_crystal: blockstate variants reference the ta_special
        // directional-retexture OBJ loader, which LC cannot run. Emit a
        // plain modern blockstate + neoforge:obj model instead.
        if (legacyBlockstates.containsKey("thaumicaugmentation:blockstates/strange_crystal.json")
                && objFiles.containsKey("thaumicaugmentation:models/strange_crystal.obj")) {
            emitBlockstateOverride("thaumicaugmentation", "strange_crystal",
                    "thaumicaugmentation:block/strange_crystal");
            Map<String, Object> block = Json.obj(
                    "loader", "neoforge:obj",
                    "model", "thaumicaugmentation:models/strange_crystal.obj",
                    "flip_v", true,
                    "display", objDisplay());
            client.put("assets/thaumicaugmentation/models/block/strange_crystal.json",
                    Json.write(block).getBytes(StandardCharsets.UTF_8));
            emitItemModelParent("thaumicaugmentation", "strange_crystal",
                    "thaumicaugmentation:block/strange_crystal");
            modelFixes.add("thaumicaugmentation:strange_crystal: ta_special directional-retexture "
                    + "loader replaced with neoforge:obj model (retexture not reproducible)");
        }
        // Oversized block models (elements beyond one block, e.g. TW
        // catalyzation_chamber spans 3 blocks): LC drops the legacy
        // inventory transform, so the item renders huge. Emit modernized
        // block+item models with display transforms scaled to fit.
        for (Map.Entry<String, String> e : legacyBlockModels.entrySet()) {
            String content = e.getValue();
            double extent = modelExtent(content);
            if (extent <= 16.0) continue;
            String ns = e.getKey().substring(0, e.getKey().indexOf(':'));
            String name = e.getKey().substring(e.getKey().lastIndexOf('/') + 1,
                    e.getKey().length() - ".json".length());
            ResourceLocation itemId = ResourceLocation.tryParse(ns + ":" + name);
            if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)) continue;
            emitModernizedBlockModel(ns, name);
            double scale = 16.0 / extent;
            Map<String, Object> item = Json.obj(
                    "parent", ns + ":block/" + name,
                    "display", scaledDisplay(scale));
            client.put("assets/" + ns + "/models/item/" + name + ".json",
                    Json.write(item).getBytes(StandardCharsets.UTF_8));
            modelFixes.add(e.getKey() + ": oversized model (extent " + extent
                    + ") item display scaled by " + String.format(Locale.ROOT, "%.3f", scale));
        }

        if (!modelFixes.isEmpty()) {
            LOG.info("TC6 model fixes: {}", modelFixes);
        }
    }

    /** Largest element span (max-min over from/to) in a legacy block model. */
    private static double modelExtent(String content) {
        java.util.regex.Pattern numbers = java.util.regex.Pattern.compile(
                "\"(?:from|to)\"\\s*:\\s*\\[([^\\]]+)\\]");
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        java.util.regex.Matcher matcher = numbers.matcher(content);
        while (matcher.find()) {
            for (String part : matcher.group(1).split(",")) {
                try {
                    double v = Double.parseDouble(part.trim());
                    min = Math.min(min, v);
                    max = Math.max(max, v);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return max == -Double.MAX_VALUE ? 0 : max - min;
    }

    private static Map<String, Object> scaledDisplay(double scale) {
        return Json.obj(
                "gui", Json.obj("rotation", List.of(30, 225, 0),
                        "scale", List.of(0.625 * scale, 0.625 * scale, 0.625 * scale)),
                "ground", Json.obj("translation", List.of(0, 3, 0),
                        "scale", List.of(0.25 * scale, 0.25 * scale, 0.25 * scale)),
                "fixed", Json.obj("scale", List.of(0.5 * scale, 0.5 * scale, 0.5 * scale)),
                "thirdperson_righthand", Json.obj("rotation", List.of(75, 45, 0),
                        "translation", List.of(0, 2.5, 0),
                        "scale", List.of(0.375 * scale, 0.375 * scale, 0.375 * scale)),
                "firstperson_righthand", Json.obj("rotation", List.of(0, 45, 0),
                        "scale", List.of(0.4 * scale, 0.4 * scale, 0.4 * scale)));
    }

    private static Map<String, Object> objDisplay() {
        return Json.obj(
                "gui", Json.obj("rotation", List.of(30, 225, 0),
                        "scale", List.of(0.5, 0.5, 0.5)),
                "ground", Json.obj("translation", List.of(0, 3, 0),
                        "scale", List.of(0.25, 0.25, 0.25)),
                "fixed", Json.obj("scale", List.of(0.5, 0.5, 0.5)),
                "thirdperson_righthand", Json.obj("rotation", List.of(75, 45, 0),
                        "translation", List.of(0, 2.5, 0),
                        "scale", List.of(0.375, 0.375, 0.375)),
                "firstperson_righthand", Json.obj("rotation", List.of(0, 45, 0),
                        "scale", List.of(0.4, 0.4, 0.4)));
    }

    private void emitBlockstateOverride(String ns, String name, String model) {
        Map<String, Object> json = Json.obj("variants",
                Json.obj("", Json.obj("model", model)));
        client.put("assets/" + ns + "/blockstates/" + name + ".json",
                Json.write(json).getBytes(StandardCharsets.UTF_8));
    }

    private void emitItemModelParent(String ns, String name, String parent) {
        client.put("assets/" + ns + "/models/item/" + name + ".json",
                Json.write(Json.obj("parent", parent)).getBytes(StandardCharsets.UTF_8));
    }

    private void emitModernizedBlockModel(String ns, String name) {
        String content = legacyBlockModels.get(ns + ":models/block/" + name + ".json");
        if (content == null) return;
        client.put("assets/" + ns + "/models/block/" + name + ".json",
                modernizeModelJson(content).getBytes(StandardCharsets.UTF_8));
    }

    /** Modernizes 1.12.2 texture references (blocks/ -> block/, items/ -> item/). */
    private static String modernizeModelJson(String content) {
        return content.replace(":blocks/", ":block/").replace(":items/", ":item/");
    }

    // ---------------------------------------------------------------- categories

    private ResourceLocation categoryIdFor(String categoryKey) {
        if (categoryKey == null || categoryKey.isBlank()) {
            // An unresolvable category value must never silently fall into a
            // native category; it gets the bridge's uncategorized category.
            return ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, "uncategorized");
        }
        ResourceLocation known = categoryIds.get(categoryKey);
        if (known != null) return known;
        ResourceLocation core = Mappings6.coreCategory6(categoryKey);
        if (core != null) {
            categoryIds.put(categoryKey, core);
            return core;
        }
        return generateCategory(categoryKey, null);
    }

    private void convertCategories() {
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.key().startsWith("!")) continue;
            String category = entry.category() == null || entry.category().isBlank()
                    ? "(none)" : entry.category();
            legacyByCategory.merge(category, 1, Integer::sum);
            if (isCoreMappedEntry(entry)) {
                coreMappedByCategory.merge(category, 1, Integer::sum);
                continue;
            }
            if (entry.category() == null || entry.category().isBlank()) {
                uncategorizedKeys.add(entry.key());
                LOG.warn("TC6 entry {} has no resolvable category; assigned to {}:uncategorized",
                        entry.key(), Mappings6.NS6);
            }
            convertibleByCategory.merge(entry.category(), 1, Integer::sum);
        }
        if (!uncategorizedKeys.isEmpty()) {
            LOG.warn("TC6 {} entries have no resolvable category: {}",
                    uncategorizedKeys.size(), uncategorizedKeys);
            Map<String, Object> json = Json.obj(
                    "formula", List.of(Json.obj("aspect", "thaumaturge:praecantatio", "amount", 10)),
                    "icon", "thaumaturge:textures/research/cat_auromancy.png",
                    "background", "thaumaturge:textures/gui/gui_research_back_3_smooth.png",
                    "overlay_background", "thaumaturge:textures/gui/gui_research_back_over.png",
                    "index", 950);
            putServer("data/" + Mappings6.NS6 + "/thaumaturge/research_category/uncategorized.json", json);
            categoriesGenerated++;
            for (String locale : locales()) {
                langPut(locale, "research_category." + Mappings6.NS6 + ".uncategorized",
                        "ja_jp".equals(locale) ? "未分類" : "Uncategorized");
            }
        }
        int index = 200;
        for (Tc6.Category6 category : model.categories) {
            ResourceLocation core = Mappings6.coreCategory6(category.key());
            if (core != null) {
                categoryIds.put(category.key(), core);
                continue;
            }
            if (convertibleByCategory.getOrDefault(category.key(), 0) == 0) {
                LOG.warn("TC6 category {} has no convertible entries; no empty category was generated",
                        category.key());
                continue;
            }
            generateCategory(category.key(), category, index++);
        }
        // Categories referenced by entries but never harvested still get a definition.
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.category() != null && !categoryIds.containsKey(entry.category())
                    && Mappings6.coreCategory6(entry.category()) == null
                    && convertibleByCategory.getOrDefault(entry.category(), 0) > 0) {
                LOG.warn("TC6 category {} used by {} was not harvested; generating a default category",
                        entry.category(), entry.key());
                generateCategory(entry.category(), null, index++);
            }
        }
    }

    private ResourceLocation generateCategory(String categoryKey, Tc6.Category6 harvested) {
        return generateCategory(categoryKey, harvested, 200 + categoriesGenerated);
    }

    private ResourceLocation generateCategory(String categoryKey, Tc6.Category6 harvested, int index) {
        ResourceLocation existing = categoryIds.get(categoryKey);
        if (existing != null) return existing;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, Mappings.snake(categoryKey));
        for (Map.Entry<String, ResourceLocation> e : categoryIds.entrySet()) {
            if (e.getValue().equals(id) && !e.getKey().equals(categoryKey)) {
                Mappings.logOnce("tc6categoryCollision:" + id,
                        "TC6 categories {} and {} both map to {}; categories are fused",
                        e.getKey(), categoryKey, id);
            }
        }
        categoryIds.put(categoryKey, id);
        List<Object> formula = categoryFormula(categoryKey, harvested);
        String icon = categoryIcon(categoryKey, harvested);
        String background = harvested == null ? null
                : originalBackground(harvested.background(), categoryKey, "back");
        if (background == null) background = "thaumaturge:textures/gui/gui_research_back_3_smooth.png";
        String overlay = harvested == null ? null
                : originalBackground(harvested.background2(), categoryKey, "over");
        if (overlay == null) overlay = "thaumaturge:textures/gui/gui_research_back_over.png";
        Map<String, Object> json = Json.obj(
                "formula", formula,
                "icon", icon,
                "background", background,
                "overlay_background", overlay,
                "index", index);
        if (harvested != null && harvested.researchKey() != null && !harvested.researchKey().isBlank()) {
            ResourceLocation required = Mappings6.isTriggerKey(harvested.researchKey())
                    ? scannedLocation(harvested.researchKey())
                    : Mappings6.resolveResearch6(harvested.researchKey());
            if (required != null && isInCategory(required, id)) {
                required = externalRootOf(harvested.researchKey(), id);
                LOG.warn("TC6 category {} gate {} points inside the category itself; gate moved to {}",
                        categoryKey, harvested.researchKey(), required);
            }
            if (required != null) json.put("required_research", required.toString());
        }
        putServer("data/" + Mappings6.NS6 + "/thaumaturge/research_category/" + id.getPath() + ".json", json);
        categoriesGenerated++;
        for (String locale : locales()) {
            String name = LangHarvest.get6(locale, "tc.research_category." + categoryKey);
            if (name == null) name = LangHarvest.get6(locale, "research_category." + categoryKey);
            if (name == null) name = LangHarvest.get6(locale, "research_category." + categoryKey.toLowerCase(Locale.ROOT));
            langPut(locale, "research_category." + Mappings6.NS6 + "." + id.getPath(),
                    name == null ? categoryKey : name);
        }
        return id;
    }

    private List<Object> categoryFormula(String categoryKey, Tc6.Category6 harvested) {
        Map<String, Integer> formula = new LinkedHashMap<>();
        if (harvested != null) {
            for (Tc6.AspectAmount amount : harvested.formula()) {
                ResourceLocation aspectId = Mappings6.aspectId6(amount.tag());
                if (aspectId != null) formula.merge(aspectId.toString(), amount.amount(), Integer::sum);
            }
        }
        if (formula.isEmpty()) {
            for (Tc6.Entry6 entry : model.entries) {
                if (!categoryKey.equals(entry.category())) continue;
                for (Tc6.Recipe6 recipe : model.recipes) {
                    if (!entry.key().equals(recipe.research())) continue;
                    for (Tc6.AspectAmount amount : recipe.aspects()) {
                        ResourceLocation aspectId = Mappings6.aspectId6(amount.tag());
                        if (aspectId != null) formula.merge(aspectId.toString(), amount.amount(), Integer::sum);
                    }
                    for (Tc6.AspectAmount amount : recipe.crystals()) {
                        ResourceLocation aspectId = Mappings6.aspectId6(amount.tag());
                        if (aspectId != null) formula.merge(aspectId.toString(), amount.amount(), Integer::sum);
                    }
                }
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(formula.entrySet());
        sorted.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        List<Object> out = new ArrayList<>();
        int max = sorted.isEmpty() ? 1 : sorted.get(0).getValue();
        for (int i = 0; i < Math.min(7, sorted.size()); i++) {
            int amount = i == 0 ? 30 : Math.max(5, Math.min(20, Math.round(30.0F * sorted.get(i).getValue() / max)));
            out.add(Json.obj("aspect", sorted.get(i).getKey(), "amount", amount));
        }
        if (out.isEmpty()) out.add(Json.obj("aspect", "thaumaturge:praecantatio", "amount", 10));
        return out;
    }

    private String categoryIcon(String categoryKey, Tc6.Category6 harvested) {
        if (harvested != null && harvested.icon() != null) {
            String icon = harvested.icon().toLowerCase(Locale.ROOT);
            if (icon.endsWith(".png") || icon.endsWith(".jpg")) {
                String validated = validatedTexture(icon, "category " + categoryKey + " icon");
                if (validated != null) return cropStripIfNeeded(validated);
            } else {
                ResourceLocation itemId = Mappings6.modernItemId6(icon, 0);
                if (itemId != null) {
                    String texture = itemId.getNamespace() + ":textures/item/" + itemId.getPath() + ".png";
                    String validated = validatedTexture(texture, "category " + categoryKey + " icon item");
                    if (validated != null) return validated;
                }
            }
        }
        iconFallbacks++;
        iconFallbackLog.add("category " + categoryKey + ": generated fallback icon");
        return fallbackTexture("category/" + Mappings.snake(categoryKey), categoryKey);
    }

    // ---------------------------------------------------------------- icons

    private List<String> resolveIcons(Tc6.Entry6 entry) {
        List<String> out = new ArrayList<>();
        for (Tc6.Icon6 icon : entry.icons()) {
            String resolved = resolveIcon(entry, icon);
            if (resolved != null && !out.contains(resolved)) out.add(resolved);
            if (out.size() >= 4) break;
        }
        if (out.isEmpty()) {
            String fallback = fallbackIcon(entry);
            out.add(fallback);
            iconFallbacks++;
            iconFallbackLog.add(entry.key() + ": raw icons " + entry.icons().stream().map(Tc6.Icon6::describe).toList()
                    + " -> " + fallback);
            LOG.warn("TC6 entry {} icons unresolved {}; using fallback {}", entry.key(),
                    entry.icons().stream().map(Tc6.Icon6::describe).toList(), fallback);
        }
        return out;
    }

    private String safeItemIcon(Tc6.Entry6 entry, ResourceLocation id) {
        if (id == null) return null;
        if (!isUnsafeIconItem(id)) return id.toString();
        String texture = id.getNamespace() + ":textures/item/" + id.getPath() + ".png";
        if (!textureExists(texture)) {
            // Meta-variant items (terra_focus_3) have no own texture; find the
            // family texture (textures/.../terra_focus_<variant>.png).
            String base = id.getPath().replaceAll("_\\d+$", "");
            String prefix = id.getNamespace() + ":textures/";
            String best = null;
            for (String candidate : literalTextures) {
                if (candidate.startsWith(prefix) && candidate.contains("/" + base + "_")
                        && candidate.endsWith(".png")
                        && (best == null || candidate.length() < best.length())) {
                    best = candidate;
                }
            }
            if (best != null) texture = best;
        }
        if (textureExists(texture)) {
            String literal = cropStripIfNeeded(literalVariant(texture));
            validatedTextures.add(literal);
            objTextureIcons++;
            objTextureIconLog.add(entry.key() + " -> " + literal);
            LOG.info("TC6 entry {} icon item {} uses an OBJ model LC cannot translate; "
                    + "using its item texture {} as the icon", entry.key(), id, literal);
            return literal;
        }
        String cropped = cropModelTextureIcon(id);
        if (cropped != null) {
            objTextureIcons++;
            objTextureIconLog.add(entry.key() + " -> " + cropped);
            return cropped;
        }
        LOG.warn("TC6 entry {} icon item {} uses an OBJ model LC cannot translate; falling back",
                entry.key(), id);
        return null;
    }

    private String nbtVariantTexture(String nbtId) {
        ResourceLocation parsed = ResourceLocation.tryParse(nbtId);
        if (parsed == null) return null;
        String suffix = "/" + parsed.getPath() + ".png";
        String best = null;
        for (String candidate : literalTextures) {
            if (candidate.startsWith(parsed.getNamespace() + ":") && candidate.endsWith(suffix)
                    && (best == null || candidate.length() < best.length())) {
                best = candidate;
            }
        }
        if (best == null) return null;
        // Animated strip textures (e.g. 16x64) render squished as research icons;
        // crop the first frame into a generated asset.
        Path jar = pngTextures.get(best);
        if (jar != null) {
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
                ZipEntry entry;
                String wanted = "assets/" + best.replace(':', '/');
                while ((entry = zip.getNextEntry()) != null) {
                    if (!entry.getName().equalsIgnoreCase(wanted)) continue;
                    BufferedImage image = ImageIO.read(zip);
                    if (image != null && image.getHeight() > image.getWidth()
                            && image.getHeight() % image.getWidth() == 0) {
                        BufferedImage frame = image.getSubimage(0, 0, image.getWidth(), image.getWidth());
                        String outPath = "textures/research/variant/" + parsed.getNamespace() + "_"
                                + parsed.getPath() + ".png";
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        ImageIO.write(frame, "png", out);
                        client.put("assets/" + Mappings6.NS6 + "/" + outPath, out.toByteArray());
                        String id = Mappings6.NS6 + ":" + outPath;
                        validatedTextures.add(id);
                        return id;
                    }
                    break;
                }
            } catch (Exception e) {
                LOG.warn("Could not crop variant texture {}", best, e);
            }
        }
        validatedTextures.add(best);
        return best;
    }

    private String resolveIcon(Tc6.Entry6 entry, Tc6.Icon6 icon) {
        if (icon.legacyStack() != null) {
            // NBT-variant stacks (golem strength modifiers) render through legacy NBT
            // model logic LC cannot reproduce; use the variant's own texture.
            String nbt = Tc6.stackNbt(icon.legacyStack());
            if (nbt != null) {
                int idAt = nbt.indexOf("id:\"");
                if (idAt >= 0) {
                    int start = idAt + "id:\"".length();
                    int end = nbt.indexOf('"', start);
                    if (end > start) {
                        String texture = nbtVariantTexture(nbt.substring(start, end));
                        if (texture != null) return texture;
                    }
                }
            }
            ResourceLocation id = Mappings6.modernItemId6(icon.legacyStack());
            String safe = safeItemIcon(entry, id);
            if (safe != null) return safe;
            String registryName = Tc6.stackRegistryName(icon.legacyStack());
            if (registryName != null) {
                ResourceLocation byRaw = Mappings6.modernItemId6(registryName, icon.data());
                // Route through safeItemIcon like the primary id: an unsafe
                // (OBJ-model) item must not enter icons directly, or the
                // checker texture becomes the research icon. Null here falls
                // through to the unresolved path / fallbackIcon.
                String safeByRaw = safeItemIcon(entry, byRaw);
                if (safeByRaw != null) return safeByRaw;
            }
            LOG.warn("TC6 entry {} item icon unresolved: {}", entry.key(), icon.describe());
            return null;
        }
        String raw = icon.raw() == null ? "" : icon.raw().trim();
        if (raw.isEmpty()) return null;
        if (raw.startsWith("focus:")) return focusIcon(entry, raw.substring("focus:".length()));
        // NBT-variant icons (e.g. augment_builder_power;1;0;{id:"ns:strength_frenzy"})
        // render through legacy NBT model logic LC cannot reproduce; use the variant's
        // own texture instead of the checker-textured item model.
        int nbtIdAt = raw.indexOf("{id:\"");
        if (nbtIdAt >= 0) {
            int start = nbtIdAt + "{id:\"".length();
            int end = raw.indexOf('"', start);
            if (end > start) {
                String nbtId = raw.substring(start, end);
                ResourceLocation parsedNbt = ResourceLocation.tryParse(nbtId);
                if (parsedNbt != null) {
                    String suffix = "/" + parsedNbt.getPath() + ".png";
                    String best = null;
                    for (String candidate : textureIndex) {
                        if (candidate.startsWith(parsedNbt.getNamespace() + ":")
                                && candidate.endsWith(suffix)
                                && (best == null || candidate.length() < best.length())) {
                            best = candidate;
                        }
                    }
                    if (best != null) {
                        validatedTextures.add(best);
                        return cropStripIfNeeded(best);
                    }
                }
            }
        }
        String[] parts = raw.split(";");
        String idPart = parts[0].trim();
        int data = parts.length > 1 ? parseInt(parts[1], 0) : 0;
        String lower = idPart.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png") || lower.contains("/textures/")) {
            String validated = validatedTexture(lower, "entry " + entry.key() + " icon");
            return validated == null ? null : cropStripIfNeeded(validated);
        }
        ResourceLocation itemId = Mappings6.modernItemId6(idPart, data);
        String safe = safeItemIcon(entry, itemId);
        if (safe != null) return safe;
        ResourceLocation parsed = ResourceLocation.tryParse(lower);
        if (parsed != null) {
            ResourceLocation snake = ResourceLocation.fromNamespaceAndPath(parsed.getNamespace(),
                    Mappings.snake(parsed.getPath()));
            ResourceLocation snakeId = Mappings6.modernItemId6(snake.toString(), data);
            // Same unsafe(OBJ) guard as the primary id; null falls through
            // to the item-texture probe and then the fallback.
            String safeSnake = safeItemIcon(entry, snakeId);
            if (safeSnake != null) return safeSnake;
            String texture = parsed.getNamespace() + ":textures/item/" + parsed.getPath() + ".png";
            String validated = validatedTexture(texture, "entry " + entry.key() + " icon item texture");
            if (validated != null) return cropStripIfNeeded(validated);
        }
        LOG.warn("TC6 entry {} icon unresolved: {}", entry.key(), raw);
        return null;
    }

    private String focusIcon(Tc6.Entry6 entry, String focusId) {
        String tail = focusId.contains(".") ? focusId.substring(focusId.lastIndexOf('.') + 1) : focusId;
        tail = tail.toLowerCase(Locale.ROOT);
        List<String> candidates = new ArrayList<>();
        for (String ns : Tc6.legacyNamespaces()) {
            candidates.add(ns + ":textures/foci/" + tail + ".png");
            candidates.add(ns + ":textures/focus/" + tail + ".png");
            candidates.add(ns + ":textures/item/focus_" + tail + ".png");
            candidates.add(ns + ":textures/items/focus_" + tail + ".png");
        }
        candidates.add("thaumaturge:textures/foci/" + tail + ".png");
        for (String candidate : candidates) {
            if (textureExists(candidate)) {
                validatedTextures.add(candidate);
                return candidate;
            }
        }
        for (String texture : textureIndex) {
            if (texture.contains("/foci/") && texture.endsWith("/" + tail + ".png")) {
                validatedTextures.add(texture);
                return texture;
            }
        }
        LOG.warn("TC6 entry {} focus icon {} has no served texture; falling back to recipe result", entry.key(), focusId);
        return null;
    }

    private String fallbackIcon(Tc6.Entry6 entry) {
        for (ResourceLocation recipeId : recipesByResearch.getOrDefault(entry.key(), List.of())) {
            String result = recipeResultItem(recipeId);
            if (result != null) {
                String safe = safeItemIcon(entry, ResourceLocation.tryParse(result));
                if (safe != null) return safe;
            }
        }
        for (Tc6.Stage6 stage : entry.stages()) {
            for (String recipeRef : stage.recipes()) {
                ResourceLocation converted = convertedRecipe(recipeRef);
                if (converted != null) {
                    String result = recipeResultItem(converted);
                    if (result != null) {
                        String safe = safeItemIcon(entry, ResourceLocation.tryParse(result));
                        if (safe != null) return safe;
                    }
                }
            }
        }
        for (Tc6.ItemRef reward : entry.rewardItems()) {
            String safe = safeItemIcon(entry, refModernId(reward));
            if (safe != null) return safe;
        }
        for (Tc6.Stage6 stage : entry.stages()) {
            for (Tc6.ItemRef craft : stage.craft()) {
                String safe = safeItemIcon(entry, refModernId(craft));
                if (safe != null) return safe;
            }
        }
        List<Object> noteAspects = noteAspects(entry);
        if (!noteAspects.isEmpty() && noteAspects.get(0) instanceof Map<?, ?> first
                && first.get("aspect") instanceof String aspect) {
            ResourceLocation aspectId = ResourceLocation.parse(aspect);
            String texture = aspectId.getNamespace().equals("thaumaturge")
                    ? "thaumaturge:textures/aspects/" + aspectId.getPath() + ".png"
                    : "thaumcraft:textures/aspects/" + aspectId.getPath() + ".png";
            if (textureExists(texture)) return texture;
        }
        return fallbackTexture("entry/" + Mappings.snake(entry.key()), entry.key());
    }

    private String recipeResultItem(ResourceLocation recipeId) {
        String text = serverFileText("data/" + recipeId.getNamespace() + "/recipe/" + recipeId.getPath() + ".json");
        if (text == null) return null;
        int idAt = text.indexOf("\"result\"");
        if (idAt < 0) return null;
        int idStart = text.indexOf("\"id\": \"", idAt);
        if (idStart < 0) return null;
        int from = idStart + 7;
        int to = text.indexOf('"', from);
        return to > from ? text.substring(from, to) : null;
    }

    private String serverFileText(String path) {
        byte[] bytes = server.get(path);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    /** Generates a distinct per-key fallback icon texture (own asset, seeded by the key). */
    private String fallbackTexture(String path, String seedKey) {
        String texturePath = "textures/research/fallback/" + path + ".png";
        String clientPath = "assets/" + Mappings6.NS6 + "/" + texturePath;
        if (!client.containsKey(clientPath)) {
            client.put(clientPath, fallbackPng(seedKey));
            textureIndex.add(Mappings6.NS6 + ":" + texturePath);
        }
        validatedTextures.add(Mappings6.NS6 + ":" + texturePath);
        return Mappings6.NS6 + ":" + texturePath;
    }

    private byte[] fallbackPng(String seedKey) {
        int hash = seedKey.hashCode();
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        float hue = ((hash & 0xFFFF) / 65535.0F);
        g.setColor(Color.getHSBColor(hue, 0.45F, 0.25F));
        g.fillRect(0, 0, 32, 32);
        g.setColor(Color.getHSBColor(hue, 0.6F, 0.85F));
        g.drawRect(2, 2, 27, 27);
        g.setColor(Color.getHSBColor((hue + 0.5F) % 1.0F, 0.5F, 0.9F));
        int cx = 16;
        int cy = 16;
        for (int i = 0; i < 5; i++) {
            int bits = (hash >> (i * 5)) & 0x1F;
            int x1 = 6 + (bits % 20);
            int y1 = 6 + ((bits / 3) % 20);
            g.drawLine(cx, cy, x1, y1);
            g.fillOval(x1 - 1, y1 - 1, 3, 3);
        }
        g.fillOval(cx - 2, cy - 2, 5, 5);
        g.dispose();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            LOG.warn("Could not generate fallback icon for {}", seedKey, e);
            return new byte[0];
        }
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ---------------------------------------------------------------- entries

    private void convertEntries() {
        categoryShifts = categoryShifts();
        detectParentCycles();
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.key().startsWith("!")) continue;
            if (isCoreMappedEntry(entry)) continue;
            ResourceLocation id = Mappings6.GENERATED_IDS6.get(entry.key());
            String category = entry.category() == null || entry.category().isBlank()
                    ? "(none)" : entry.category();
            if (id == null) {
                droppedReasons.add(entry.key() + ": no generated id assigned");
                droppedByCategory.merge(category, 1, Integer::sum);
                LOG.warn("TC6 entry {} dropped: no generated id assigned", entry.key());
                continue;
            }
            try {
                convertEntry(entry, id);
                entriesConverted++;
                generatedByCategory.merge(categoryIdFor(entry.category()).toString(), 1, Integer::sum);
            } catch (RuntimeException e) {
                droppedReasons.add(entry.key() + ": " + e.getMessage());
                droppedByCategory.merge(category, 1, Integer::sum);
                LOG.warn("TC6 entry {} dropped", entry.key(), e);
            }
        }
    }

    private void convertEntry(Tc6.Entry6 entry, ResourceLocation id) {
        String path = id.getPath();
        ResourceLocation category = categoryIdFor(entry.category());
        List<String> scannedParents = new ArrayList<>();
        List<Object> parents = parentList(entry.parents(), entry.key(), scannedParents);
        List<Object> siblings = siblingList(entry.siblings(), entry.key());
        List<String> extraScan = entryScanRequirements.getOrDefault(entry.key(), List.of());
        List<Object> stages = new ArrayList<>();
        List<Tc6.Stage6> tc6Stages = entry.stages().isEmpty()
                ? List.of(new Tc6.Stage6(null, List.of(), List.of(), List.of(), List.of(), List.of(), 0))
                : entry.stages();
        Set<ResourceLocation> listedRecipes = new HashSet<>();
        for (int i = 0; i < tc6Stages.size(); i++) {
            Tc6.Stage6 stage = tc6Stages.get(i);
            String textKey = "research." + Mappings6.NS6 + "." + path + ".stage_" + i;
            Map<String, Object> json = Json.obj("text", textKey);
            List<Object> recipes = new ArrayList<>();
            for (String recipeRef : stage.recipes()) {
                ResourceLocation converted = convertedRecipe(recipeRef);
                if (converted == null) {
                    stageRecipeOmissions.add(recipeRef);
                    Mappings.logOnce("tc6stagerecipe:" + recipeRef,
                            "TC6 stage recipe {} was not converted; entry {} stage {} omits it", recipeRef, entry.key(), i);
                    continue;
                }
                recipes.add(converted.toString());
                listedRecipes.add(converted);
            }
            if (!recipes.isEmpty()) json.put("recipes", recipes);
            List<Object> requiredResearch = new ArrayList<>();
            for (String requirement : stage.research()) {
                ResourceLocation resolved = Mappings6.isTriggerKey(requirement)
                        ? scannedLocation(requirement)
                        : Mappings6.resolveResearch6(requirement);
                if (resolved != null) {
                    requiredResearch.add(resolved.toString());
                } else {
                    Mappings.logOnce("tc6stagereq:" + requirement,
                            "TC6 stage requirement {} of {} could not be resolved; omitted", requirement, entry.key());
                }
            }
            List<Object> scanned = new ArrayList<>();
            for (Tc6.ItemRef obtain : stage.obtain()) {
                String key = scannedKeyForRef(obtain);
                if (key != null) {
                    scanned.add(key);
                    if (obtain.count() > 1) {
                        // A scanned requirement is a boolean research key
                        // (deduped into required_research below), so an
                        // obtain count cannot be represented; converting it
                        // to a craft amount would change obtain semantics.
                        // Keep the single scanned gate and make the
                        // collapse visible instead of dropping it silently.
                        Mappings.logOnce("tc6obtaincount:" + entry.key() + ":" + key,
                                "TC6 obtain requirement {} x{} of {} stage {} collapsed to a single scanned requirement {}; count is not represented",
                                obtain, obtain.count(), entry.key(), i, key);
                    }
                } else {
                    Mappings.logOnce("tc6obtain:" + entry.key() + ":" + obtain,
                            "TC6 obtain requirement {} of {} stage {} could not be resolved; omitted",
                            obtain, entry.key(), i);
                }
            }
            if (i == 0) {
                for (String parent : scannedParents) scanned.add(parent);
                for (String scan : extraScan) scanned.add(scan);
            }
            for (Object key : scanned) {
                if (!requiredResearch.contains(key)) requiredResearch.add(key);
            }
            if (!requiredResearch.isEmpty()) json.put("required_research", requiredResearch);
            List<Object> craft = new ArrayList<>();
            for (Tc6.ItemRef craftRef : stage.craft()) {
                List<ResourceLocation> itemIds = refItemIds(craftRef);
                if (!itemIds.isEmpty()) {
                    List<String> ids = itemIds.stream().map(ResourceLocation::toString).toList();
                    craft.add(Json.obj("items", ids, "amount", Math.max(1, craftRef.count())));
                } else {
                    Mappings.logOnce("tc6craft:" + craftRef,
                            "TC6 craft requirement of {} could not be resolved; omitted", entry.key());
                }
            }
            if (!craft.isEmpty()) json.put("craft", craft);
            List<Object> requiredKnowledge = new ArrayList<>();
            for (Tc6.Knowledge6 knowledge : stage.know()) {
                Map<String, Object> row = knowledgeRow(knowledge);
                if (row != null) requiredKnowledge.add(row);
            }
            if (!requiredKnowledge.isEmpty()) json.put("required_knowledge", requiredKnowledge);
            if (stage.warp() > 0) json.put("warp", stage.warp());
            if (i == tc6Stages.size() - 1 && !entry.rewardKnow().isEmpty()) {
                List<Object> rewards = new ArrayList<>();
                for (Tc6.Knowledge6 knowledge : entry.rewardKnow()) {
                    Map<String, Object> row = knowledgeRow(knowledge);
                    if (row != null) rewards.add(row);
                }
                if (!rewards.isEmpty()) json.put("knowledge", rewards);
            }
            stages.add(json);
            for (String locale : locales()) {
                String text = text6(locale, stage.text());
                langPut(locale, textKey, text == null ? "" : text);
            }
        }
        List<ResourceLocation> unlisted = new ArrayList<>();
        for (ResourceLocation recipeId : recipesByResearch.getOrDefault(entry.key(), List.of())) {
            if (!listedRecipes.contains(recipeId)) unlisted.add(recipeId);
        }
        if (!unlisted.isEmpty() && !stages.isEmpty() && stages.get(stages.size() - 1) instanceof Map<?, ?> last) {
            Map<String, Object> lastStage = (Map<String, Object>) last;
            List<Object> recipes = new ArrayList<>();
            if (lastStage.get("recipes") instanceof List<?> existing) recipes.addAll(existing);
            for (ResourceLocation recipeId : unlisted) recipes.add(recipeId.toString());
            lastStage.put("recipes", recipes);
        }
        List<Object> addenda = new ArrayList<>();
        for (int i = 0; i < entry.addenda().size(); i++) {
            Tc6.Addendum6 addendum = entry.addenda().get(i);
            String textKey = "research." + Mappings6.NS6 + "." + path + ".addendum_" + i;
            Map<String, Object> json = Json.obj("text", textKey);
            List<Object> recipes = new ArrayList<>();
            for (String recipeRef : addendum.recipes()) {
                ResourceLocation converted = convertedRecipe(recipeRef);
                if (converted != null) {
                    recipes.add(converted.toString());
                } else {
                    stageRecipeOmissions.add(recipeRef);
                    Mappings.logOnce("tc6stagerecipe:" + recipeRef,
                            "TC6 stage recipe {} was not converted; entry {} addendum omits it", recipeRef, entry.key());
                }
            }
            if (!recipes.isEmpty()) json.put("recipes", recipes);
            List<Object> required = new ArrayList<>();
            for (String requirement : addendum.research()) {
                ResourceLocation resolved = Mappings6.isTriggerKey(requirement)
                        ? scannedLocation(requirement)
                        : Mappings6.resolveResearch6(requirement);
                if (resolved != null) {
                    required.add(resolved.toString());
                } else {
                    Mappings.logOnce("tc6addendumreq:" + requirement,
                            "TC6 addendum requirement {} of {} addendum {} could not be resolved; omitted (addendum will show earlier than the original)",
                            requirement, entry.key(), i);
                }
            }
            if (!required.isEmpty()) json.put("required_research", required);
            addenda.add(json);
            for (String locale : locales()) {
                String text = text6(locale, addendum.text());
                langPut(locale, textKey, text == null ? "" : text);
            }
        }
        int[] cell = placeCell(entry, category);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("category", category.toString());
        json.put("name", "research." + Mappings6.NS6 + "." + path + ".title");
        json.put("column", cell[0]);
        json.put("row", cell[1]);
        if (!parents.isEmpty()) json.put("parents", parents);
        if (!siblings.isEmpty()) json.put("siblings", siblings);
        List<String> meta = metaList(entry);
        if (meta.contains("hidden") && parents.isEmpty() && scannedParents.isEmpty()) {
            // A hidden entry with no parents can never become visible; its
            // gating parents were dropped as unresolvable, so unhide it.
            meta.remove("hidden");
            Mappings.logOnce("tc6unhide:" + entry.key(),
                    "TC6 entry {} was hidden with no resolvable parents; hidden meta removed so it stays reachable",
                    entry.key());
        }
        if (!meta.isEmpty()) json.put("meta", meta);
        json.put("icons", resolveIcons(entry));
        json.put("complexity", complexity(entry));
        List<Object> notes = noteAspects(entry);
        if (!notes.isEmpty()) json.put("note_aspects", notes);
        json.put("stages", stages);
        if (!addenda.isEmpty()) json.put("addenda", addenda);
        putServer("data/" + Mappings6.NS6 + "/thaumaturge/research_entry/" + path + ".json", json);
        for (String locale : locales()) {
            String title = text6(locale, entry.name());
            langPut(locale, "research." + Mappings6.NS6 + "." + path + ".title",
                    title == null ? entry.key() : title);
        }
        List<net.minecraft.world.item.ItemStack> rewardStacks = new ArrayList<>();
        for (Tc6.ItemRef reward : entry.rewardItems()) {
            net.minecraft.world.item.ItemStack stack = refModernStack(reward);
            if (!stack.isEmpty()) rewardStacks.add(stack);
        }
        if (!rewardStacks.isEmpty()) rewards.put(id, rewardStacks);
    }

    private Map<String, Object> knowledgeRow(Tc6.Knowledge6 knowledge) {
        String type = knowledge.type() == null ? "" : knowledge.type().toLowerCase(Locale.ROOT);
        if (!type.equals("observation") && !type.equals("theory")) return null;
        // categoryIdFor generates a definition for an unknown non-core
        // category on demand, so the row never points at a category that
        // convertCategories skipped as core-mapped (isCoreMappedEntry is
        // the single decision used there and in categoryShifts).
        if (knowledge.category() != null && !knowledge.category().isBlank()
                && !categoryIds.containsKey(knowledge.category())
                && Mappings6.coreCategory6(knowledge.category()) == null) {
            Mappings.logOnce("tc6knowledgeCategory:" + knowledge.category(),
                    "TC6 knowledge category {} was not generated by convertCategories; "
                            + "generating a default category definition", knowledge.category());
        }
        return Json.obj("type", type, "category", categoryIdFor(knowledge.category()).toString(),
                "amount", Math.max(1, knowledge.amount()));
    }

    /**
     * Detects cycles in the generated-entry parent graph and records the
     * back edges in {@link #droppedParentEdges}; parentList drops exactly
     * those edges. Self-parents are dropped in parentList/siblingList.
     */
    private void detectParentCycles() {
        Map<String, String> keyById = new HashMap<>();
        for (Map.Entry<String, ResourceLocation> e : Mappings6.GENERATED_IDS6.entrySet()) {
            keyById.putIfAbsent(e.getValue().toString(), e.getKey());
        }
        Map<String, List<String>> edges = new LinkedHashMap<>();
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.key().startsWith("!") || isCoreMappedEntry(entry)) continue;
            List<String> targets = new ArrayList<>();
            for (String raw : entry.parents()) {
                String value = raw.startsWith("~") ? raw.substring(1) : raw;
                int at = value.lastIndexOf('@');
                if (at > 0 && value.substring(at + 1).chars().allMatch(Character::isDigit)) {
                    value = value.substring(0, at);
                }
                if (Mappings6.isTriggerKey(value)) continue;
                ResourceLocation resolved = resolveParentKey(value);
                if (resolved == null || isScannedKey(resolved)) continue;
                String targetKey = keyById.get(resolved.toString());
                if (targetKey != null && !targetKey.equals(entry.key()) && !targets.contains(targetKey)) {
                    targets.add(targetKey);
                }
            }
            edges.put(entry.key(), targets);
        }
        Map<String, Integer> state = new HashMap<>();
        for (String key : edges.keySet()) {
            if (!state.containsKey(key)) visitParentGraph(key, edges, state);
        }
    }

    private void visitParentGraph(String key, Map<String, List<String>> edges,
                                  Map<String, Integer> state) {
        state.put(key, 1);
        for (String target : edges.getOrDefault(key, List.of())) {
            Integer targetState = state.get(target);
            if (targetState != null && targetState == 1) {
                ResourceLocation targetId = Mappings6.GENERATED_IDS6.get(target);
                if (targetId != null && droppedParentEdges.add(key + "|" + targetId)) {
                    LOG.warn("TC6 research parent cycle: edge {} -> {} dropped", key, target);
                }
            } else if (targetState == null) {
                visitParentGraph(target, edges, state);
            }
        }
        state.put(key, 2);
    }

    private String scannedKeyForRef(Tc6.ItemRef ref) {
        if (ref.oreName() != null) return registerScannedOre(ref.oreName());
        ResourceLocation id = refModernId(ref);
        if (id == null) return null;
        return registerScannedItem(id, refRawId(ref));
    }

    private List<Object> parentList(List<String> tc6Parents, String entryKey, List<String> scannedParents) {
        List<Object> parents = new ArrayList<>();
        for (String raw : tc6Parents) {
            boolean inherit = raw.startsWith("~");
            String value = inherit ? raw.substring(1) : raw;
            String stageSuffix = "";
            int at = value.lastIndexOf('@');
            if (at > 0 && value.substring(at + 1).chars().allMatch(Character::isDigit)) {
                stageSuffix = value.substring(at);
                value = value.substring(0, at);
            }
            if (Mappings6.isTriggerKey(value)) {
                String key = scannedKeyForTrigger(value);
                if (key != null) scannedParents.add(key);
                continue;
            }
            ResourceLocation resolved = resolveParentKey(value);
            if (resolved == null) continue;
            if (isScannedKey(resolved)) {
                if (!scannedParents.contains(resolved.toString())) {
                    scannedParents.add(resolved.toString());
                }
                continue;
            }
            ResourceLocation ownId = Mappings6.GENERATED_IDS6.get(entryKey);
            if (resolved.equals(ownId)) {
                Mappings.logOnce("tc6selfParent:" + entryKey,
                        "TC6 entry {} lists itself as a parent; self edge dropped", entryKey);
                continue;
            }
            if (droppedParentEdges.contains(entryKey + "|" + resolved)) continue;
            String parent = (inherit ? "~" : "") + resolved + stageSuffix;
            // Dedupe by id+stage, preferring the non-inherit form.
            String dedupeKey = resolved + stageSuffix;
            int existingIndex = -1;
            for (int i = 0; i < parents.size(); i++) {
                String existing = (String) parents.get(i);
                String existingKey = existing.startsWith("~") ? existing.substring(1) : existing;
                if (existingKey.equals(dedupeKey)) existingIndex = i;
            }
            if (existingIndex < 0) {
                parents.add(parent);
            } else if (((String) parents.get(existingIndex)).startsWith("~") && !inherit) {
                parents.set(existingIndex, parent);
            }
        }
        return parents;
    }

    private List<Object> siblingList(List<String> tc6Siblings, String entryKey) {
        List<Object> siblings = new ArrayList<>();
        for (String raw : tc6Siblings) {
            String value = raw.startsWith("~") ? raw.substring(1) : raw;
            String stageSuffix = "";
            int at = value.lastIndexOf('@');
            if (at > 0 && value.substring(at + 1).chars().allMatch(Character::isDigit)) {
                stageSuffix = value.substring(at);
                value = value.substring(0, at);
            }
            if (Mappings6.isTriggerKey(value)) {
                LOG.info("TC6 entry {} scan sibling {} dropped (siblings are alternates, not requirements)", entryKey, raw);
                continue;
            }
            ResourceLocation resolved = resolveParentKey(value);
            if (resolved == null || isScannedKey(resolved)) continue;
            ResourceLocation ownId = Mappings6.GENERATED_IDS6.get(entryKey);
            if (resolved.equals(ownId)) {
                Mappings.logOnce("tc6selfSibling:" + entryKey,
                        "TC6 entry {} lists itself as a sibling; self edge dropped", entryKey);
                continue;
            }
            String sibling = resolved + stageSuffix;
            if (!siblings.contains(sibling)) siblings.add(sibling);
        }
        return siblings;
    }

    private List<String> metaList(Tc6.Entry6 entry) {
        List<String> meta = new ArrayList<>();
        for (String value : entry.meta()) {
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.equals("round") || lower.equals("spiky") || lower.equals("hidden")
                    || lower.equals("hex") || lower.equals("reverse")) {
                if (!meta.contains(lower)) meta.add(lower);
            } else {
                Mappings.logOnce("tc6meta:" + value, "TC6 research meta {} has no Thaumaturge equivalent; dropped", value);
            }
        }
        return meta;
    }

    private int complexity(Tc6.Entry6 entry) {
        boolean infusion = false;
        for (Tc6.Recipe6 recipe : model.recipes) {
            if (entry.key().equals(recipe.research()) && recipe.kind().equals("infusion")) infusion = true;
        }
        int value = entry.stages().size() >= 3 || infusion ? 3 : entry.stages().size() == 2 ? 2 : 1;
        return Math.max(1, Math.min(3, value));
    }

    private List<Object> noteAspects(Tc6.Entry6 entry) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        for (Tc6.Recipe6 recipe : model.recipes) {
            if (!entry.key().equals(recipe.research())) continue;
            for (Tc6.AspectAmount amount : recipe.aspects()) {
                ResourceLocation id = Mappings6.aspectId6(amount.tag());
                if (id != null) totals.merge(id.toString(), amount.amount(), Integer::sum);
            }
            for (Tc6.AspectAmount amount : recipe.crystals()) {
                ResourceLocation id = Mappings6.aspectId6(amount.tag());
                if (id != null) totals.merge(id.toString(), amount.amount(), Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(totals.entrySet());
        sorted.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < Math.min(7, sorted.size()); i++) {
            out.add(Json.obj("aspect", sorted.get(i).getKey(), "amount", Math.max(1, sorted.get(i).getValue())));
        }
        return out;
    }

    /**
     * Per-category coordinate shifts centering each generated category's
     * entry bounding box on the origin (relative layout preserved), so
     * the Thaumonomicon's initial camera opens on the tree. Native
     * categories keep legacy coordinates.
     */
    private Map<String, int[]> categoryShifts() {
        Map<String, int[]> bounds = new HashMap<>();
        for (Tc6.Entry6 entry : model.entries) {
            if (entry.key().startsWith("!")) continue;
            if (isCoreMappedEntry(entry)) continue;
            ResourceLocation category = categoryIdFor(entry.category());
            if (!category.getNamespace().equals(Mappings6.NS6)) continue;
            int[] b = bounds.computeIfAbsent(category.toString(),
                    k -> new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE});
            b[0] = Math.min(b[0], entry.column());
            b[1] = Math.min(b[1], entry.row());
            b[2] = Math.max(b[2], entry.column());
            b[3] = Math.max(b[3], entry.row());
        }
        Map<String, int[]> shifts = new HashMap<>();
        bounds.forEach((category, b) -> shifts.put(category,
                new int[] {-(b[0] + b[2]) / 2, -(b[1] + b[3]) / 2}));
        return shifts;
    }

    private Map<String, int[]> categoryShifts;
    /** Parent edges dropped to break research parent cycles: "entryKey|parentId". */
    private final Set<String> droppedParentEdges = new HashSet<>();

    /**
     * Far-band placement for scanned entries. Unlike the Entry6 overload,
     * no category shift is applied: categoryShifts only holds
     * thaumaturgic_legacy6 categories (see categoryShifts()), so
     * thaumaturge:basics has no shift and the given far-band coordinates
     * are used as-is, spiralling only on collision with native or
     * already-placed cells.
     */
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

    private int[] placeCell(Tc6.Entry6 entry, ResourceLocation category) {
        boolean coreCategory = category.getNamespace().equals("thaumaturge");
        int[] shift = categoryShifts == null ? new int[] {0, 0}
                : categoryShifts.getOrDefault(category.toString(), new int[] {0, 0});
        int column = entry.column() + shift[0];
        int row = entry.row() + shift[1];
        if (!coreCategory) {
            String cell = category + "|" + column + "," + row;
            if (occupiedCells.add(cell)) return new int[] {column, row};
        }
        for (int radius = 0; radius < 40; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != radius) continue;
                    String cell = category + "|" + (column + dx) + "," + (row + dy);
                    if (occupiedCells.add(cell)) return new int[] {column + dx, row + dy};
                }
            }
        }
        return new int[] {column, row};
    }

    // ---------------------------------------------------------------- data maps and scans

    private void convertDataMaps() {
        Map<String, Object> itemValues = new TreeMap<>();
        for (Map.Entry<ResourceLocation, List<Tc6.AspectAmount>> tag : model.objectTags.entrySet()) {
            if (tag.getKey().getNamespace().equals("minecraft")) continue;
            List<Object> aspects = aspectJsonList(tag.getValue());
            if (aspects.isEmpty()) continue;
            itemValues.put(tag.getKey().toString(), aspects);
            ResourceLocation mapped = Mappings6.CORE_MAP6.get(tag.getKey().toString());
            if (mapped != null && Mappings.itemExists(mapped)) itemValues.put(mapped.toString(), aspects);
        }
        if (!itemValues.isEmpty()) {
            putServer("data/thaumaturge/data_maps/item/base_aspects.json", Json.obj("values", itemValues));
        }
        Map<String, Object> entityValues = new TreeMap<>();
        for (Tc6.EntityTag6 tag : model.entityTags) {
            ResourceLocation entity = resolveEntityName(tag.entityName());
            if (entity == null) {
                Mappings.logOnce("tc6entitytag:" + tag.entityName(),
                        "TC6 entity tag {} did not resolve to a modern entity type", tag.entityName());
                continue;
            }
            List<Object> aspects = aspectJsonList(tag.aspects());
            if (aspects.isEmpty()) continue;
            entityValues.put(entity.toString(), aspects);
            ResourceLocation thaumaturgeEq = ResourceLocation.fromNamespaceAndPath("thaumaturge", entity.getPath());
            if (BuiltInRegistries.ENTITY_TYPE.containsKey(thaumaturgeEq)) {
                entityValues.put(thaumaturgeEq.toString(), aspects);
            }
        }
        if (!entityValues.isEmpty()) {
            putServer("data/thaumaturge/data_maps/entity_type/entity_aspects.json", Json.obj("values", entityValues));
        }
    }

    /**
     * Icon for a scanned entry: OBJ-model items fall back to their texture,
     * and animated strip textures are cropped to one frame (the same rules
     * as research entry icons, so the scanned page shows no checker/black
     * or stacked-strip icons).
     */
    private String scannedIcon(String icon) {
        if (icon == null) return icon;
        String lower = icon.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png") || lower.contains("/textures/")) {
            return cropStripIfNeeded(icon);
        }
        ResourceLocation itemId = ResourceLocation.tryParse(icon);
        if (itemId != null && isUnsafeIconItem(itemId)) {
            String texture = itemId.getNamespace() + ":textures/item/" + itemId.getPath() + ".png";
            if (!textureExists(texture)) {
                String base = itemId.getPath().replaceAll("_\\d+$", "");
                String best = null;
                for (String candidate : literalTextures) {
                    if (candidate.startsWith(itemId.getNamespace() + ":textures/")
                            && candidate.contains("/" + base + "_") && candidate.endsWith(".png")
                            && (best == null || candidate.length() < best.length())) {
                        best = candidate;
                    }
                }
                if (best != null) texture = best;
            }
            if (textureExists(texture)) {
                String literal = cropStripIfNeeded(literalVariant(texture));
                validatedTextures.add(literal);
                objTextureIcons++;
                objTextureIconLog.add("scanned " + icon + " -> " + literal);
                return literal;
            }
        }
        return icon;
    }

    private void convertScans() {
        // No scanned category (abolished; the TC6 half must not regenerate
        // it either): mirror the Thaumaturge native scanned pattern
        // (basics, meta=[hex,hidden], no parents). The TC6 far band
        // (column -20..-1, row 20..) is disjoint from the TC4 band
        // (row -8..) as long as TC4 scanned entries stay within ~535
        // (25 native basics cells sit inside the rows -8..19 rectangle,
        // so displacement spill reaches row 20 before 560 entries);
        // shift this band down if that count is exceeded.
        ResourceLocation basics = ResourceLocation.fromNamespaceAndPath("thaumaturge", "basics");
        int index = 0;
        for (Map.Entry<String, ScannedInfo> entry : scannedEntries.entrySet()) {
            ResourceLocation id = ResourceLocation.parse(entry.getKey());
            int[] cell = placeCell(basics, (index % 20) - 20, 20 + index / 20);
            Map<String, Object> json = Json.obj(
                    "category", "thaumaturge:basics",
                    "name", entry.getValue().titleKey(),
                    "column", cell[0],
                    "row", cell[1],
                    "meta", List.of("hex", "hidden"),
                    "icons", List.of(scannedIcon(entry.getValue().icon())),
                    "stages", List.of(Json.obj("text", "research." + Mappings6.NS6 + ".scanned.stage")));
            putServer("data/thaumaturge/thaumaturge/research_entry/" + id.getPath() + ".json", json);
            index++;
            Map<String, Object> scan = scanFiles.get(entry.getKey());
            if (scan != null) {
                String[] parts = id.getPath().split("/");
                if (parts.length == 4) {
                    putServer("data/" + Mappings6.NS6 + "/thaumaturge/scan/" + parts[1] + "/"
                            + parts[2] + "/" + parts[3] + ".json", scan);
                }
            }
        }
        for (String locale : locales()) {
            langPut(locale, "research." + Mappings6.NS6 + ".scanned.stage", "");
            langPut(locale, "research." + Mappings6.NS6 + ".scanned.title", "Scanned");
        }
    }

    // ---------------------------------------------------------------- names and lang

    private void convertLegacyNames() {
        Set<String> namespaces = new HashSet<>(Tc6.legacyNamespaces());
        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
            if (!namespaces.contains(id.getNamespace())) continue;
            String descriptionId = BuiltInRegistries.ITEM.get(id).getDescriptionId();
            for (String locale : locales()) {
                String name = legacyItemName(id, locale);
                if (name != null) modLangPut(id.getNamespace(), locale, descriptionId, name);
            }
        }
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!namespaces.contains(id.getNamespace())) continue;
            String descriptionId = BuiltInRegistries.BLOCK.get(id).getDescriptionId();
            for (String locale : locales()) {
                String name = legacyItemName(id, locale);
                if (name != null) modLangPut(id.getNamespace(), locale, descriptionId, name);
            }
        }
        for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
            if (!namespaces.contains(id.getNamespace())) continue;
            String descriptionId = BuiltInRegistries.ENTITY_TYPE.get(id).getDescriptionId();
            for (String locale : locales()) {
                String name = LangHarvest.legacyEntityName(LangHarvest.LANG6, locale, id.getNamespace(), id.getPath());
                if (name != null) modLangPut(id.getNamespace(), locale, descriptionId, name);
            }
        }
        // Old-key aliases (LangHarvest.ALIASES6): also emit the current key
        // itself into the generated thaumcraft lang, but only for locales
        // whose own harvested map has the old key and lacks the current
        // one, so no locale's existing text (or en_us) is overwritten.
        // This covers keys with no item/block descriptionId path, such as
        // focus.projectile.* upgrade names.
        if (namespaces.contains("thaumcraft")) {
            for (Map.Entry<String, String> alias : LangHarvest.ALIASES6.entrySet()) {
                for (Map.Entry<String, Map<String, String>> locale : LangHarvest.LANG6.entrySet()) {
                    Map<String, String> map = locale.getValue();
                    if (!map.containsKey(alias.getKey()) && map.containsKey(alias.getValue())) {
                        modLangPut("thaumcraft", locale.getKey(), alias.getKey(), map.get(alias.getValue()));
                    }
                }
            }
        }
    }

    private String legacyItemName(ResourceLocation id, String locale) {
        String ns = id.getNamespace();
        String path = id.getPath();
        int underscore = path.lastIndexOf('_');
        int data = -1;
        String base = path;
        if (underscore > 0) {
            try {
                data = Integer.parseInt(path.substring(underscore + 1));
                base = path.substring(0, underscore);
            } catch (NumberFormatException ignored) {
            }
        }
        List<String> candidates = new ArrayList<>();
        candidates.add("item." + base + ".name");
        candidates.add("tile." + base + ".name");
        if (data >= 0) {
            candidates.add(0, "item." + base + "." + data + ".name");
            candidates.add(1, "tile." + base + "." + data + ".name");
        }
        if (ns.equals("thaumcraft")) {
            if (base.equals("seal")) {
                ResourceLocation seal = Tc6.sealItemForMeta(Math.max(0, data));
                if (seal != null) {
                    String sealName = LangHarvest.get6(locale,
                            "item.seal." + seal.getPath().substring("seal_".length()) + ".name");
                    if (sealName != null) return sealName;
                }
                candidates.add(0, "item.seal." + (data <= 0 ? "blank" : String.valueOf(data)) + ".name");
            }
            if (base.equals("ingot") || base.equals("nugget") || base.equals("cluster") || base.equals("plate")
                    || base.equals("curio") || base.equals("loot_bag") || base.equals("primordial_pearl")
                    || base.equals("crystal_essence") || base.equals("focus") || base.equals("nitor")
                    || base.equals("candle") || base.equals("banner")) {
                String[] materials = switch (base) {
                    case "ingot" -> new String[] {"thaumium", "void", "brass"};
                    case "nugget" -> new String[] {"iron", "copper", "tin", "silver", "lead", "quicksilver",
                            "thaumium", "void", "brass", "quartz", "rareearth"};
                    case "cluster" -> new String[] {"iron", "copper", "tin", "silver", "lead", "cinnabar",
                            "gold", "quartz"};
                    case "plate" -> new String[] {"brass", "iron", "thaumium", "void"};
                    case "curio" -> new String[] {"arcane", "preserved", "eldritch", "ancient", "twisted",
                            "knowledge", "rites"};
                    case "loot_bag" -> new String[] {"common", "uncommon", "rare"};
                    case "primordial_pearl" -> new String[] {"mote", "nodule", "pearl"};
                    case "crystal_essence" -> new String[] {"aer", "terra", "ignis", "aqua", "ordo", "perditio",
                            "vitium"};
                    case "focus" -> new String[] {"basic", "advanced", "master"};
                    default -> new String[0];
                };
                if (data >= 0 && data < materials.length) {
                    candidates.add(0, "item." + base + "." + materials[data] + ".name");
                }
            }
        }
        for (String candidate : candidates) {
            String value = LangHarvest.get6(locale, candidate);
            if (value != null) return value;
        }
        return null;
    }

    /**
     * Lifts legacy per-sound {@code subtitle} entries to the modern event-level
     * {@code subtitle} field. Some 1.12.2 addons (ThaumicAugmentation: all 17
     * events) declare the subtitle inside each sound object, a position the
     * modern sound loader does not read, so those subtitles never display.
     * Only namespaces whose installed legacy jar actually uses the inner form
     * get a generated {@code assets/<ns>/sounds.json} override in the
     * generated pack (which sits above Legacy Connector's packs); every other
     * field (category, sound names, stream flags) is carried over unchanged.
     * A subtitle key with no lang entry in any harvested locale is dropped
     * rather than completed with invented text (TA {@code cutter_loop}: the
     * key is absent from all five shipped locales, so the event keeps its
     * sound but shows no subtitle). Kept subtitle keys are also emitted into
     * the generated lang files so they resolve even if the legacy .lang
     * conversion does not carry them. This phase only runs on the TC6 path:
     * with {@code tc6Enabled=false} Harvester6 returns before conversion, so
     * no override is generated and TA subtitles stay absent, consistent with
     * the whole TC6 side being off. The same phase also emits the TC6
     * {@code thaumcraft:runicshieldcharge} alias (see below), likewise
     * TC6-side only.
     */
    private void convertSoundSubtitles() {
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_12_2)) {
            try {
                convertSoundSubtitles(mod);
            } catch (Exception e) {
                LOG.warn("Could not lift sound subtitles of legacy mod {}", mod.legacyId(), e);
            }
        }
    }

    private void convertSoundSubtitles(LegacyMod mod) throws Exception {
        Path jar = mod.file();
        if (jar == null || !Files.isRegularFile(jar)) return;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                String[] parts = name.split("/", 3);
                if (parts.length != 3 || !parts[0].equals("assets") || !parts[2].equals("sounds.json")) {
                    continue;
                }
                String namespace = parts[1];
                com.google.gson.JsonObject root = com.google.gson.JsonParser
                        .parseString(new String(zip.readAllBytes(), StandardCharsets.UTF_8))
                        .getAsJsonObject();
                boolean usesInnerSubtitle = false;
                for (Map.Entry<String, com.google.gson.JsonElement> event : root.entrySet()) {
                    if (!event.getValue().isJsonObject()) continue;
                    com.google.gson.JsonElement sounds = event.getValue().getAsJsonObject().get("sounds");
                    if (sounds == null || !sounds.isJsonArray()) continue;
                    for (com.google.gson.JsonElement sound : sounds.getAsJsonArray()) {
                        if (sound.isJsonObject() && sound.getAsJsonObject().has("subtitle")) {
                            usesInnerSubtitle = true;
                        }
                    }
                }
                // TC6 registers thaumcraft:runicshieldcharge (SoundsTC) but its
                // sounds.json declares the event as runicshieldecharge (extra
                // 'e'), so in a TC6-only install the event has no registration
                // and plays as missing sound (a TC4 install masks it: the TC4
                // sounds.json provides the correctly spelled event). Restore
                // the original intent with an alias event pointing at the
                // original ogg/category, emitted as the only event of a
                // generated sounds.json so every other event stays untouched.
                // No replace flag: with TC4 present the alias merely appends
                // the same ogg to the existing registration and keeps its
                // category; TC6-only it is the first registration.
                boolean runicAlias = namespace.equals("thaumcraft")
                        && root.has("runicshieldecharge") && !root.has("runicshieldcharge")
                        && root.get("runicshieldecharge").isJsonObject();
                if (!usesInnerSubtitle && !runicAlias) continue;
                if (!usesInnerSubtitle) {
                    com.google.gson.JsonObject alias = root.getAsJsonObject("runicshieldecharge")
                            .deepCopy();
                    if (alias.has("category") && !alias.has("legacy_category")) {
                        alias.add("legacy_category", alias.get("category").deepCopy());
                    }
                    com.google.gson.JsonObject aliasRoot = new com.google.gson.JsonObject();
                    aliasRoot.add("runicshieldcharge", alias);
                    putClient("assets/" + namespace + "/sounds.json", gsonToPlain(aliasRoot));
                    LOG.info("Sound alias {}:runicshieldcharge -> runicshieldecharge event "
                            + "(original ogg/category)", namespace);
                    continue;
                }
                int lifted = 0;
                int dropped = 0;
                for (Map.Entry<String, com.google.gson.JsonElement> event : root.entrySet()) {
                    if (!event.getValue().isJsonObject()) continue;
                    com.google.gson.JsonObject eventObj = event.getValue().getAsJsonObject();
                    com.google.gson.JsonElement sounds = eventObj.get("sounds");
                    Set<String> subtitles = new LinkedHashSet<>();
                    if (sounds != null && sounds.isJsonArray()) {
                        for (com.google.gson.JsonElement sound : sounds.getAsJsonArray()) {
                            if (sound.isJsonObject() && sound.getAsJsonObject().has("subtitle")) {
                                subtitles.add(sound.getAsJsonObject().get("subtitle").getAsString());
                                sound.getAsJsonObject().remove("subtitle");
                            }
                        }
                    }
                    if (subtitles.isEmpty() || eventObj.has("subtitle")) continue;
                    if (subtitles.size() == 1) {
                        String key = subtitles.iterator().next();
                        if (subtitleLangExists(key)) {
                            eventObj.addProperty("subtitle", key);
                            // Vanilla SoundManager only adopts a registration's
                            // subtitle on first registration or when replace is
                            // true; later packs merely append sounds to the
                            // existing WeighedSoundEvents. The legacy mod's own
                            // sounds.json (subtitle null) registers first, so
                            // without replace the lifted subtitle is discarded
                            // even though this pack sits on top. Replace also
                            // avoids duplicating the carried-over sounds.
                            eventObj.addProperty("replace", true);
                            // Legacy Connector rewrites category to
                            // legacy_category in its translated sounds.json;
                            // keep that field so replacing its registration
                            // does not drop the legacy category routing.
                            if (eventObj.has("category") && !eventObj.has("legacy_category")) {
                                eventObj.add("legacy_category", eventObj.get("category").deepCopy());
                            }
                            lifted++;
                            for (Map.Entry<String, Map<String, String>> locale : LangHarvest.LANG6.entrySet()) {
                                String value = locale.getValue().get(key);
                                if (value != null) modLangPut(namespace, locale.getKey(), key, value);
                            }
                            continue;
                        }
                        LOG.info("Sound subtitle {}:{} dropped: key {} has no lang entry in any locale",
                                namespace, event.getKey(), key);
                    } else {
                        LOG.info("Sound subtitle {}:{} dropped: {} conflicting inner subtitles {}",
                                namespace, event.getKey(), subtitles.size(), subtitles);
                    }
                    dropped++;
                }
                putClient("assets/" + namespace + "/sounds.json", gsonToPlain(root));
                LOG.info("Lifted sound subtitles for {}: {} event(s) lifted, {} dropped (no lang/conflict)",
                        namespace, lifted, dropped);
            }
        }
    }

    private static boolean subtitleLangExists(String key) {
        for (Map<String, String> locale : LangHarvest.LANG6.values()) {
            if (locale.containsKey(key)) return true;
        }
        return false;
    }

    /** Gson tree to the plain Map/List/scalar shape {@link Json#write} accepts, order preserved. */
    private static Object gsonToPlain(com.google.gson.JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonObject()) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, com.google.gson.JsonElement> e : element.getAsJsonObject().entrySet()) {
                out.put(e.getKey(), gsonToPlain(e.getValue()));
            }
            return out;
        }
        if (element.isJsonArray()) {
            List<Object> out = new ArrayList<>();
            for (com.google.gson.JsonElement e : element.getAsJsonArray()) out.add(gsonToPlain(e));
            return out;
        }
        com.google.gson.JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) return primitive.getAsBoolean();
        if (primitive.isNumber()) {
            double value = primitive.getAsDouble();
            return value == Math.rint(value) && Math.abs(value) < 1.0e15
                    ? (Object) (long) value : (Object) value;
        }
        return primitive.getAsString();
    }

    private void writeLang() {
        for (String locale : locales()) {
            Map<String, String> values = lang.get(locale);
            if (values != null && !values.isEmpty()) {
                putClient("assets/thaumaturge/lang/" + locale + ".json", values);
            }
            for (Map.Entry<String, Map<String, Map<String, String>>> mod : modLang.entrySet()) {
                Map<String, String> modValues = mod.getValue().get(locale);
                if (modValues != null && !modValues.isEmpty()) {
                    putClient("assets/" + mod.getKey() + "/lang/" + locale + ".json", modValues);
                }
            }
        }
    }

    private static String convertMarkup(String text) {
        if (text == null) return null;
        String result = text;
        result = result.replace("<BR><BR>", "<BR>");
        result = result.replace("<P>", "<BR>");
        result = java.util.regex.Pattern.compile("<IMG\\s+([^>]*?)width\\s*=\\s*(\\d+)([^>]*)>",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(result)
                .replaceAll(m -> {
                    int width = Integer.parseInt(m.group(2));
                    int scaled = Math.max(1, Math.round(width * 132.0F / 260.0F));
                    return "<IMG " + m.group(1) + "width=" + scaled + m.group(3) + ">";
                });
        result = result.replace("\u00A75", "\u00A7d").replace("\u00A70", "\u00A7r");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if (c == '\u00A7' && i + 1 < result.length()) {
                char code = Character.toLowerCase(result.charAt(i + 1));
                if (code == 'l' || code == 'n' || code == 'r' || code == 'o' || code == 'd') {
                    out.append(c).append(result.charAt(i + 1));
                }
                i++;
                continue;
            }
            if (c == '~' && i + 1 < result.length() && Character.isLetter(result.charAt(i + 1))) {
                i++;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }
}
