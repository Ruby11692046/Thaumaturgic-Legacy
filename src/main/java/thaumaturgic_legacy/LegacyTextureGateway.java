package thaumaturgic_legacy;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import org.kylepitcock.legacyconnector.api.LegacyApi;
import org.kylepitcock.legacyconnector.api.LegacyMod;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runtime texture gateway for legacy addon textures whose original file names contain
 * upper-case letters (for example Thaumic Tinkerer's
 * {@code assets/ttinkerer/textures/items/focusDeflect.png}). Modern
 * {@link ResourceLocation} paths are lower-case only, so generated models can only
 * reference the lower-case form, which no installed pack serves. This gateway bridges
 * the lower-case request to the original entry inside the installed legacy jar at
 * runtime; no texture bytes are copied into the bridge jar.
 *
 * <p>Aliases served, for every camelCase texture entry found in an installed legacy
 * jar: the lower-case path, the {@code textures/item} &harr; {@code textures/items}
 * directory variant of it, and the same paths under the {@code ttinkerer} &harr;
 * {@code thaumictinkerer} namespace pair (the legacy asset namespace differs from the
 * modern item namespace for that addon).
 */
final class LegacyTextureGateway {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    /** Lower-case asset path (without {@code assets/}) -> original jar entry. */
    private static volatile Map<String, Source> index;
    private static final Map<String, byte[]> CACHE = new HashMap<>();

    private record Source(Path jar, String entry) {}

    private LegacyTextureGateway() {}

    static Set<String> namespaces() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String key : index().keySet()) {
            int slash = key.indexOf('/');
            if (slash > 0) out.add(key.substring(0, slash));
        }
        return out;
    }

    /** Bytes for {@code namespace:path}, or null when the gateway has no such alias. */
    static byte[] read(String namespace, String path) {
        String key = namespace + "/" + path;
        Source source = index().get(key);
        if (source == null) return null;
        synchronized (CACHE) {
            byte[] cached = CACHE.get(key);
            if (cached != null) return cached;
            try (ZipFile zip = new ZipFile(source.jar().toFile())) {
                ZipEntry entry = zip.getEntry(source.entry());
                if (entry == null) return null;
                try (InputStream in = zip.getInputStream(entry)) {
                    byte[] data = in.readAllBytes();
                    CACHE.put(key, data);
                    return data;
                }
            } catch (Exception e) {
                LOG.warn("Legacy texture gateway could not read {} from {}", source.entry(), source.jar(), e);
                return null;
            }
        }
    }

    static void list(String namespace, String path, PackResources.ResourceOutput output) {
        String prefix = namespace + "/" + path + "/";
        for (Map.Entry<String, Source> e : index().entrySet()) {
            if (!e.getKey().startsWith(prefix)) continue;
            String resourcePath = e.getKey().substring(namespace.length() + 1);
            ResourceLocation rl = ResourceLocation.tryBuild(namespace, resourcePath);
            if (rl == null) continue;
            byte[] data = read(namespace, resourcePath);
            if (data != null) output.accept(rl, () -> new java.io.ByteArrayInputStream(data));
        }
    }

    private static Map<String, Source> index() {
        Map<String, Source> local = index;
        if (local != null) return local;
        synchronized (LegacyTextureGateway.class) {
            if (index != null) return index;
            Map<String, Source> built = new TreeMap<>();
            for (LegacyVersion version : LegacyVersion.values()) {
                try {
                    for (LegacyMod mod : LegacyApi.mods(version)) {
                        indexJar(mod.file(), built);
                    }
                } catch (Throwable t) {
                    LOG.warn("Legacy texture gateway could not list {} legacy mods", version, t);
                }
            }
            LOG.info("Legacy texture gateway: {} lower-case texture alias(es) from installed legacy jars",
                    built.size());
            index = Map.copyOf(built);
            return index;
        }
    }

    private static void indexJar(Path jar, Map<String, Source> built) {
        if (jar == null) return;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith("assets/")) continue;
                String asset = name.substring("assets/".length());
                if (!asset.contains("/textures/")) continue;
                if (!asset.endsWith(".png") && !asset.endsWith(".png.mcmeta")) continue;
                String lower = asset.toLowerCase(Locale.ROOT);
                if (lower.equals(asset)) continue;
                Source source = new Source(jar, name);
                putAliases(built, lower, source);
            }
        } catch (Exception e) {
            LOG.debug("Legacy texture gateway skipped {}: {}", jar, e.toString());
        }
    }

    private static void putAliases(Map<String, Source> built, String lower, Source source) {
        built.putIfAbsent(lower, source);
        String swappedDir = swapItemDir(lower);
        if (swappedDir != null) built.putIfAbsent(swappedDir, source);
        String swappedNs = swapTinkererNamespace(lower);
        if (swappedNs != null) {
            built.putIfAbsent(swappedNs, source);
            String both = swapItemDir(swappedNs);
            if (both != null) built.putIfAbsent(both, source);
        }
    }

    private static String swapItemDir(String asset) {
        if (asset.contains("/textures/items/")) {
            return asset.replace("/textures/items/", "/textures/item/");
        }
        if (asset.contains("/textures/item/")) {
            return asset.replace("/textures/item/", "/textures/items/");
        }
        return null;
    }

    private static String swapTinkererNamespace(String asset) {
        if (asset.startsWith("ttinkerer/")) return "thaumictinkerer/" + asset.substring("ttinkerer/".length());
        if (asset.startsWith("thaumictinkerer/")) {
            return "ttinkerer/" + asset.substring("thaumictinkerer/".length());
        }
        return null;
    }
}
