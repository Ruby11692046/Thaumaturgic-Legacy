package thaumaturgic_legacy;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Curated TC6 -&gt; Thaumaturge mapping tables. Generated TC6 content lives under the
 * {@code thaumaturgic_legacy6} namespace so it never collides with TC4-generated content;
 * TC6 core research keys resolve to the same Thaumaturge entries as their TC4 counterparts
 * (native entries first, then the audited TC6 table, then TC4-generated core entries).
 */
public final class Mappings6 {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    static final String NS6 = "thaumaturgic_legacy6";

    /** TC6 core research key -> Thaumaturge entry id (audited table). */
    static final Map<String, ResourceLocation> RESEARCH_MAP6 = new HashMap<>();
    /** TC6 thaumcraft item/block id -> modern id. */
    static final Map<String, ResourceLocation> CORE_MAP6 = new HashMap<>();
    /** Generated entry ids by TC6 research key, filled by the TC6 converter. */
    static final Map<String, ResourceLocation> GENERATED_IDS6 = new HashMap<>();

    /**
     * Aspect tags the TC4 half generates under thaumaturgic_legacy (TC4 aspects Thaumaturge
     * lacks). TC6 references to these resolve to the TC4-generated aspect when TC4 is present;
     * the TC6 converter generates them under thaumaturgic_legacy6 when TC4 is absent.
     */
    static final Set<String> TC4_GENERATED_TAGS = Set.of(
            "meto", "telum", "sano", "iter", "lucrum", "tempestas", "limus", "corpus", "fames",
            "venenum", "arbor", "perfodio", "pannus", "messis");

    static {
        loadTsv("/thaumaturgic_legacy/research_map_tc6.tsv",
                (k, v) -> RESEARCH_MAP6.put(k, ResourceLocation.parse(v)));
        loadTsv("/thaumaturgic_legacy/core_map_tc6.tsv",
                (k, v) -> CORE_MAP6.put(k, ResourceLocation.parse(v)));
    }

    private Mappings6() {}

    private interface TsvSink {
        void put(String key, String value);
    }

    private static void loadTsv(String path, TsvSink sink) {
        try (InputStream in = Mappings6.class.getResourceAsStream(path)) {
            if (in == null) {
                LOG.warn("Mapping resource {} is missing", path);
                return;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                int tab = line.indexOf('\t');
                if (tab > 0) sink.put(line.substring(0, tab).trim(), line.substring(tab + 1).trim());
            }
        } catch (Exception e) {
            LOG.warn("Could not load mapping resource {}", path, e);
        }
    }

    // ---------------------------------------------------------------- research

    /**
     * Resolves a TC6 research key to a Thaumaturge entry id: generated TC6 entries first,
     * then the audited core table, then a TC4-generated core entry of the same key (so both
     * cores share one entry), then the TC4 core table, then native-entry name matching.
     * Scan pseudo-keys ({@code !...}) resolve through the core table as well; the converter
     * turns them into scanned requirements rather than parents.
     */
    static ResourceLocation resolveResearch6(String key) {
        if (key == null || key.isBlank()) return null;
        String trimmed = key.trim();
        if (trimmed.contains(":")) {
            ResourceLocation parsed = ResourceLocation.tryParse(trimmed.toLowerCase(Locale.ROOT));
            if (parsed != null) return parsed;
        }
        ResourceLocation generated = GENERATED_IDS6.get(trimmed);
        if (generated != null) return generated;
        ResourceLocation core = RESEARCH_MAP6.get(trimmed);
        if (core != null) return core;
        ResourceLocation tc4Generated = Mappings.GENERATED_IDS.get(trimmed);
        if (tc4Generated != null) return tc4Generated;
        ResourceLocation tc4Core = Mappings.RESEARCH_MAP.get(trimmed);
        if (tc4Core != null) return tc4Core;
        return Mappings.resolveResearch(trimmed);
    }

    static boolean isCoreResearch6(String key) {
        return key != null && (RESEARCH_MAP6.containsKey(key) || Mappings.RESEARCH_MAP.containsKey(key));
    }

    /** TC6 category key -> Thaumaturge category id, or null for addon categories. */
    /** TC6 scan/milestone/phenomenon trigger keys (!scan, m_milestone, f_flux, c_). */
    static boolean isTriggerKey(String key) {
        return key != null && (key.startsWith("!") || key.startsWith("m_")
                || key.startsWith("f_") || key.startsWith("c_"));
    }

    /** Category id for handler/knowledge routing: core mapping, else the generated NS6 id. */
    static ResourceLocation categoryIdForHandler(String category) {
        if (category == null) return null;
        ResourceLocation core = coreCategory6(category);
        return core != null ? core
                : ResourceLocation.fromNamespaceAndPath(NS6, Mappings.snake(category));
    }

    static ResourceLocation coreCategory6(String category) {
        if (category == null) return null;
        return switch (category.toUpperCase(Locale.ROOT)) {
            case "BASICS", "FUNDAMENTALS" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "basics");
            case "AUROMANCY" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "auromancy");
            case "ALCHEMY" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "alchemy");
            case "ARTIFICE" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "artifice");
            case "GOLEMANCY" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "golemancy");
            case "ELDRITCH" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "eldritch");
            case "INFUSION" -> ResourceLocation.fromNamespaceAndPath("thaumaturge", "infusion");
            default -> null;
        };
    }

    // ---------------------------------------------------------------- aspects

    /**
     * Thaumaturge aspect id for a TC6 aspect tag. Native Thaumaturge tags map directly;
     * TC4-generated tags resolve to the TC4 half's aspect when TC4 is present (the TC6
     * converter generates them under NS6 otherwise); anything else is generated under NS6.
     */
    static ResourceLocation aspectId6(String tag) {
        String lower = Mappings.normalizeAspectTag(tag);
        if (lower == null) return null;
        ResourceLocation tc4 = Mappings.aspectId(lower);
        if (tc4 != null && tc4.getNamespace().equals("thaumaturge")) return tc4;
        if (TC4_GENERATED_TAGS.contains(lower) && Harvester.thaumcraftPresent) return tc4;
        return ResourceLocation.fromNamespaceAndPath(NS6, lower);
    }

    static boolean isNativeAspect6(String tag) {
        ResourceLocation id = aspectId6(tag);
        return id != null && id.getNamespace().equals("thaumaturge");
    }

    // ---------------------------------------------------------------- items

    static ResourceLocation coreMapped6(ResourceLocation legacyId) {
        return legacyId == null ? null : CORE_MAP6.get(legacyId.toString());
    }

    public static boolean isCoreMapped6(ResourceLocation id) {
        if (id == null) return false;
        if (CORE_MAP6.containsKey(id.toString())) return true;
        int underscore = id.getPath().lastIndexOf('_');
        if (underscore > 0 && id.getPath().substring(underscore + 1).chars().allMatch(Character::isDigit)) {
            return CORE_MAP6.containsKey(id.getNamespace() + ":" + id.getPath().substring(0, underscore));
        }
        return false;
    }

    /**
     * Modern stack for a 1.12.2 legacy stack object, with TC6 core items remapped onto their
     * Thaumaturge equivalents. Returns EMPTY for null/unresolvable stacks.
     */
    static net.minecraft.world.item.ItemStack modernStack6(Object legacyStack) {
        if (legacyStack == null) return net.minecraft.world.item.ItemStack.EMPTY;
        net.minecraft.world.item.ItemStack modern =
                org.kylepitcock.legacyconnector.api.LegacyItems.fromLegacy(legacyStack);
        if (modern == null || modern.isEmpty()) return net.minecraft.world.item.ItemStack.EMPTY;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(modern.getItem());
        ResourceLocation mapped = id == null ? null : CORE_MAP6.get(id.toString());
        if (id != null && id.getNamespace().equals("thaumcraft")
                && (id.getPath().equals("seal") || id.getPath().startsWith("seal_"))) {
            // Seal subtypes follow the live seal registry order, not a fixed table.
            ResourceLocation seal = Tc6.sealItemForMeta(Tc6.stackMeta(legacyStack));
            if (seal != null) mapped = seal;
        }
        if (mapped != null && Mappings.itemExists(mapped) && !mapped.equals(id)) {
            net.minecraft.world.item.ItemStack out =
                    new net.minecraft.world.item.ItemStack(Mappings.itemById(mapped), modern.getCount());
            out.applyComponents(modern.getComponentsPatch());
            net.minecraft.world.item.ItemStack focus = Foci.convertTc6FocusStack(legacyStack, out);
            return focus != null ? focus : out;
        }
        net.minecraft.world.item.ItemStack focus = Foci.convertTc6FocusStack(legacyStack, modern);
        return focus != null ? focus : modern;
    }

    static ResourceLocation modernItemId6(Object legacyStack) {
        net.minecraft.world.item.ItemStack modern = modernStack6(legacyStack);
        return modern.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(modern.getItem());
    }

    /** Resolves a 1.12.2 item id string (possibly with data) to a modern item id, core-mapped. */
    static ResourceLocation modernItemId6(String legacyId, int data) {
        if (legacyId == null || legacyId.isBlank()) return null;
        String normalized = legacyId.trim().toLowerCase(Locale.ROOT);
        ResourceLocation parsed = ResourceLocation.tryParse(normalized);
        if (parsed == null) return null;
        if (parsed.getNamespace().equals("thaumcraft") && parsed.getPath().equals("seal")) {
            ResourceLocation seal = Tc6.sealItemForMeta(data);
            if (seal != null) return seal;
        }
        if (parsed.getNamespace().equals("thaumcraft") && parsed.getPath().equals("focus")
                && data >= 0 && data <= 2) {
            // Blank-focus tiers: the semantic registry ids are focus_1..3 for
            // metas 0..2, so the _<data> core_map rows carry the registry-id
            // meaning and the string+data path resolves the tier directly.
            ResourceLocation tier = ResourceLocation.fromNamespaceAndPath(
                    "thaumaturge", "focus_" + (data + 1));
            if (Mappings.itemExists(tier)) return tier;
        }
        if (data > 0) {
            ResourceLocation withData = ResourceLocation.fromNamespaceAndPath(
                    parsed.getNamespace(), parsed.getPath() + "_" + data);
            ResourceLocation mappedData = CORE_MAP6.get(withData.toString());
            if (mappedData != null && Mappings.itemExists(mappedData)) return mappedData;
            if (Mappings.itemExists(withData)) return withData;
        }
        ResourceLocation mapped = CORE_MAP6.get(parsed.toString());
        if (mapped != null && Mappings.itemExists(mapped)) return mapped;
        if (Mappings.itemExists(parsed)) return parsed;
        return null;
    }
}
