package thaumaturgic_legacy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In-memory pack carrying the converted Thaumcraft 4 and Thaumcraft 6 addon content (research,
 * recipes, aspects, scans, data maps, language files, cap/rod models). Placed on top, above
 * Legacy Connector's generated packs; the bridge mod declares {@code ordering="AFTER"} on Legacy
 * Connector so this finder runs after theirs.
 *
 * <p>Both harvesters contribute file maps through {@link #contribute}; contributions merge with a
 * per-path policy: identical files dedupe, aspect data maps merge their {@code values}, language
 * files merge keys, atlas files merge {@code sources}, and any other conflicting path keeps the
 * first contribution and logs a collision (counted for diagnostics). Generated research ids are
 * namespaced per bridge half ({@code thaumaturgic_legacy} for TC4, {@code thaumaturgic_legacy6}
 * for TC6) so entry files do not collide by construction.
 */
final class GeneratedPack implements PackResources {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final String TITLE = "Thaumaturgic Legacy: converted Thaumcraft addon content";

    private static volatile Map<String, byte[]> serverFiles = Map.of();
    private static volatile Map<String, byte[]> clientFiles = Map.of();
    private static int collisions;
    private static int mergedFiles;
    private static int dataMapConflicts;
    private static final java.util.List<String> dataMapConflictKeys = new java.util.ArrayList<>();

    static int dataMapConflictCount() {
        return dataMapConflicts;
    }

    static java.util.List<String> dataMapConflictKeys() {
        return java.util.List.copyOf(dataMapConflictKeys);
    }

    private final PackLocationInfo location;
    private final PackType type;
    private final TreeMap<String, byte[]> files;

    private GeneratedPack(PackLocationInfo location, PackType type, boolean metadataOnly) {
        this.location = location;
        this.type = type;
        this.files = metadataOnly
                ? new TreeMap<>()
                : new TreeMap<>(type == PackType.SERVER_DATA ? serverFiles : clientFiles);
    }

    static int fileCount() {
        return serverFiles.size() + clientFiles.size();
    }

    static int collisionCount() {
        return collisions;
    }

    static int mergedFileCount() {
        return mergedFiles;
    }

    static byte[] clientFileBytes(String path) {
        return clientFiles.get(path);
    }

    /** Aspect ids (ns:tag) defined by contributed aspect JSON files. */
    static java.util.Set<String> definedAspectIds() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String path : serverFiles.keySet()) {
            if (path.contains("/thaumaturge/aspect/") && path.endsWith(".json")) {
                out.add(path.substring("data/".length(), path.length() - ".json".length())
                        .replace("/thaumaturge/aspect/", ":"));
            }
        }
        return out;
    }

    static String clientFileText(String path) {
        byte[] bytes = clientFiles.get(path);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    static java.util.Set<String> serverFilePaths() {
        return serverFiles.keySet();
    }

    static java.util.Set<String> clientFilePaths() {
        return clientFiles.keySet();
    }

    static String serverFileText(String path) {
        byte[] bytes = serverFiles.get(path);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    /** Merges one harvester's converted files into the shared pack (first contribution wins conflicts). */
    static synchronized void contribute(String source, Map<String, byte[]> server, Map<String, byte[]> client) {
        Map<String, byte[]> mergedServer = new TreeMap<>(serverFiles);
        Map<String, byte[]> mergedClient = new TreeMap<>(clientFiles);
        mergeInto(mergedServer, server, source);
        mergeInto(mergedClient, client, source);
        serverFiles = Map.copyOf(mergedServer);
        clientFiles = Map.copyOf(mergedClient);
        LOG.info("Generated pack contribution from {}: {} data file(s), {} asset file(s); pack now {} data / {} assets "
                        + "({} merged, {} collisions)",
                source, server.size(), client.size(), serverFiles.size(), clientFiles.size(), mergedFiles, collisions);
    }

    static void setFiles(Map<String, byte[]> server, Map<String, byte[]> client) {
        contribute("legacy", server, client);
    }

    private static void mergeInto(Map<String, byte[]> target, Map<String, byte[]> incoming, String source) {
        for (Map.Entry<String, byte[]> e : incoming.entrySet()) {
            String path = e.getKey();
            byte[] existing = target.get(path);
            if (existing == null) {
                target.put(path, e.getValue());
                continue;
            }
            if (java.util.Arrays.equals(existing, e.getValue())) continue;
            byte[] merged = mergeJson(path, existing, e.getValue());
            if (merged != null) {
                target.put(path, merged);
                mergedFiles++;
            } else {
                collisions++;
                LOG.warn("Generated pack collision at {} (contribution {} kept the first file)", path, source);
            }
        }
    }

    /**
     * Merges two JSON files at a shared path, or returns null when the path has no merge rule.
     * Aspect data maps merge {@code values}; language files merge keys; atlas files merge
     * {@code sources}; scanned hidden research entries keep the first (same purpose).
     */
    private static byte[] mergeJson(String path, byte[] existing, byte[] incoming) {
        try {
            com.google.gson.JsonObject a = com.google.gson.JsonParser
                    .parseString(new String(existing, StandardCharsets.UTF_8)).getAsJsonObject();
            com.google.gson.JsonObject b = com.google.gson.JsonParser
                    .parseString(new String(incoming, StandardCharsets.UTF_8)).getAsJsonObject();
            if (path.contains("/data_maps/") && a.has("values") && b.has("values")) {
                // Deterministic conflict rule: the richer aspect assignment
                // (higher total amount, then more aspects) wins; ties go to
                // the later contribution (TC6, the newer game version).
                com.google.gson.JsonObject values = a.getAsJsonObject("values");
                int fileConflicts = 0;
                for (Map.Entry<String, com.google.gson.JsonElement> e : b.getAsJsonObject("values").entrySet()) {
                    if (!values.has(e.getKey())) {
                        values.add(e.getKey(), e.getValue());
                    } else if (!values.get(e.getKey()).equals(e.getValue())) {
                        fileConflicts++;
                        dataMapConflicts++;
                        dataMapConflictKeys.add(path + " " + e.getKey());
                        if (aspectRichness(e.getValue()) >= aspectRichness(values.get(e.getKey()))) {
                            values.add(e.getKey(), e.getValue());
                        }
                    }
                }
                if (fileConflicts > 0) {
                    LOG.info("Data map {}: {} value conflict(s) resolved by the richer-assignment rule "
                            + "(ties to the TC6 value)", path, fileConflicts);
                }
                return new com.google.gson.GsonBuilder().setPrettyPrinting().create()
                        .toJson(a).getBytes(StandardCharsets.UTF_8);
            }
            if (path.contains("/lang/") && path.endsWith(".json")) {
                for (Map.Entry<String, com.google.gson.JsonElement> e : b.entrySet()) {
                    if (!a.has(e.getKey())) a.add(e.getKey(), e.getValue());
                }
                return new com.google.gson.GsonBuilder().setPrettyPrinting().create()
                        .toJson(a).getBytes(StandardCharsets.UTF_8);
            }
            if (path.contains("/atlases/") && a.has("sources") && b.has("sources")) {
                com.google.gson.JsonArray sources = a.getAsJsonArray("sources");
                java.util.Set<String> seen = new HashSet<>();
                for (com.google.gson.JsonElement el : sources) seen.add(el.toString());
                for (com.google.gson.JsonElement el : b.getAsJsonArray("sources")) {
                    if (seen.add(el.toString())) sources.add(el);
                }
                return new com.google.gson.GsonBuilder().setPrettyPrinting().create()
                        .toJson(a).getBytes(StandardCharsets.UTF_8);
            }
            if (path.contains("/research_entry/scanned/")) {
                return existing;
            }
        } catch (Exception e) {
            LOG.warn("Could not merge generated file {}: {}", path, e.toString());
        }
        return null;
    }

    /** Total aspect amount (then aspect count) of a data-map aspect value. */
    private static long aspectRichness(com.google.gson.JsonElement value) {
        long total = 0;
        int count = 0;
        if (value != null && value.isJsonArray()) {
            for (com.google.gson.JsonElement el : value.getAsJsonArray()) {
                if (el.isJsonObject() && el.getAsJsonObject().has("amount")) {
                    total += el.getAsJsonObject().get("amount").getAsInt();
                    count++;
                }
            }
        }
        return total * 1000 + count;
    }

    static void onAddPackFinders(AddPackFindersEvent event) {
        PackType type = event.getPackType();
        PackLocationInfo info = new PackLocationInfo(
                "thaumaturgic_legacy_generated", Component.literal(TITLE), PackSource.BUILT_IN, Optional.empty());
        Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
            @Override
            public PackResources openPrimary(PackLocationInfo location) {
                return new GeneratedPack(location, type, true);
            }

            @Override
            public PackResources openFull(PackLocationInfo location, Pack.Metadata metadata) {
                return new GeneratedPack(location, type, false);
            }
        };
        Pack pack = Pack.readMetaAndCreate(info, supplier, type, new PackSelectionConfig(true, Pack.Position.TOP, false));
        if (pack != null) event.addRepositorySource(consumer -> consumer.accept(pack));
    }

    private static IoSupplier<InputStream> stream(byte[] data) {
        return () -> new ByteArrayInputStream(data);
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... elements) {
        if (elements.length == 1 && elements[0].equals(PACK_META)) {
            int format = SharedConstants.getCurrentVersion().getPackVersion(type);
            byte[] meta = ("{\"pack\":{\"pack_format\":" + format + ",\"description\":\"" + TITLE + "\"}}")
                    .getBytes(StandardCharsets.UTF_8);
            return () -> new ByteArrayInputStream(meta);
        }
        return null;
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType packType, ResourceLocation location) {
        if (packType != type) return null;
        byte[] data = files.get(packType.getDirectory() + "/" + location.getNamespace() + "/" + location.getPath());
        if (data != null) return stream(data);
        if (packType == PackType.CLIENT_RESOURCES) {
            byte[] gateway = LegacyTextureGateway.read(location.getNamespace(), location.getPath());
            if (gateway != null) return stream(gateway);
        }
        return null;
    }

    @Override
    public void listResources(PackType packType, String namespace, String path, ResourceOutput output) {
        if (packType != type) return;
        String prefix = packType.getDirectory() + "/" + namespace + "/" + path + "/";
        String root = packType.getDirectory() + "/" + namespace + "/";
        for (Map.Entry<String, byte[]> e : files.tailMap(prefix, true).entrySet()) {
            if (!e.getKey().startsWith(prefix)) break;
            ResourceLocation rl = ResourceLocation.tryBuild(namespace, e.getKey().substring(root.length()));
            if (rl != null) output.accept(rl, stream(e.getValue()));
        }
        if (packType == PackType.CLIENT_RESOURCES) {
            LegacyTextureGateway.list(namespace, path, output);
        }
    }

    @Override
    public Set<String> getNamespaces(PackType packType) {
        Set<String> out = new HashSet<>();
        if (packType != type) return out;
        String dir = packType.getDirectory() + "/";
        for (String k : files.keySet()) {
            int slash = k.indexOf('/', dir.length());
            if (k.startsWith(dir) && slash > 0) out.add(k.substring(dir.length(), slash));
        }
        if (packType == PackType.CLIENT_RESOURCES) out.addAll(LegacyTextureGateway.namespaces());
        return out;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getMetadataSection(MetadataSectionSerializer<T> serializer) {
        if (serializer.getMetadataSectionName().equals("pack")) {
            return (T) new PackMetadataSection(
                    Component.literal(TITLE), SharedConstants.getCurrentVersion().getPackVersion(type));
        }
        return null;
    }

    @Override
    public PackLocationInfo location() {
        return location;
    }

    @Override
    public void close() {}
}
