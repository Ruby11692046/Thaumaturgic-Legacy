package thaumaturgic_legacy;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.kylepitcock.legacyconnector.api.LegacyApi;
import org.kylepitcock.legacyconnector.api.LegacyMod;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads legacy {@code .lang} (and flat JSON) language files straight from the legacy mod jars, so
 * research text conversion works on both logical sides before any resource reload.
 */
final class LangHarvest {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    /** locale -&gt; (key -&gt; value), merged across 1.7.10 legacy mods (TC4 path). */
    static final Map<String, Map<String, String>> LANG = new TreeMap<>();
    /** locale -&gt; (key -&gt; value), merged across 1.12.2 legacy mods (TC6 path; kept separate: key spaces differ). */
    static final Map<String, Map<String, String>> LANG6 = new TreeMap<>();
    private static boolean loaded;
    private static boolean loaded6;

    private LangHarvest() {}

    static synchronized void load() {
        if (loaded) return;
        loaded = true;
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_7_10)) {
            try {
                readMod(mod, LANG);
            } catch (Exception e) {
                LOG.warn("Could not read language files of legacy mod {}", mod.legacyId(), e);
            }
        }
        LOG.info("Read legacy language files: {} locale(s)", LANG.size());
    }

    static synchronized void load6() {
        if (loaded6) return;
        loaded6 = true;
        for (LegacyMod mod : LegacyApi.mods(LegacyVersion.V1_12_2)) {
            try {
                readMod(mod, LANG6);
            } catch (Exception e) {
                LOG.warn("Could not read language files of legacy mod {}", mod.legacyId(), e);
            }
        }
        LOG.info("Read 1.12.2 language files: {} locale(s)", LANG6.size());
    }

    private static void readMod(LegacyMod mod, Map<String, Map<String, String>> target) throws Exception {
        try (ZipFile zip = new ZipFile(mod.file().toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                int langAt = name.indexOf("/lang/");
                if (langAt < 0 || !name.startsWith("assets/")) continue;
                String file = name.substring(langAt + 6);
                if (file.contains("/")) continue;
                String locale;
                boolean json;
                if (file.endsWith(".lang")) {
                    locale = file.substring(0, file.length() - 5).toLowerCase(Locale.ROOT);
                    json = false;
                } else if (file.endsWith(".json")) {
                    locale = file.substring(0, file.length() - 5).toLowerCase(Locale.ROOT);
                    json = true;
                } else {
                    continue;
                }
                Map<String, String> map = target.computeIfAbsent(locale, k -> new HashMap<>());
                try (InputStream in = zip.getInputStream(entry)) {
                    if (json) parseJson(in, map);
                    else parseLang(in, map);
                }
            }
        }
    }

    private static void parseLang(InputStream in, Map<String, String> map) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            map.putIfAbsent(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
    }

    /** Flat string-map JSON parser (language files only). */
    private static void parseJson(InputStream in, Map<String, String> map) throws Exception {
        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        int i = 0;
        int n = text.length();
        while (i < n) {
            int keyStart = text.indexOf('"', i);
            if (keyStart < 0) break;
            StringBuilder key = new StringBuilder();
            i = readString(text, keyStart, key);
            if (i < 0) break;
            int colon = text.indexOf(':', i);
            if (colon < 0) break;
            int valueStart = text.indexOf('"', colon);
            if (valueStart < 0) break;
            StringBuilder value = new StringBuilder();
            i = readString(text, valueStart, value);
            if (i < 0) break;
            map.putIfAbsent(key.toString(), value.toString());
        }
    }

    private static int readString(String text, int start, StringBuilder out) {
        int i = start + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char e = text.charAt(i + 1);
                switch (e) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        if (i + 5 < text.length()) {
                            out.append((char) Integer.parseInt(text.substring(i + 2, i + 6), 16));
                            i += 4;
                        }
                    }
                    default -> out.append(e);
                }
                i += 2;
            } else if (c == '"') {
                return i + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return -1;
    }

    /** Value for a key in a locale, falling back to en_us, or null. */
    static String get(String locale, String key) {
        return getFrom(LANG, locale, key);
    }

    /**
     * TC6 current key -&gt; old key that still carries the original text in
     * some shipped locales (ja_jp for all eight; the ja seeking.friendly
     * entry is even misspelled {@code frieandly} in the original). The
     * current keys exist in en_us, so a plain en_us fallback returned
     * English names even though the original translation was in the jar.
     * Only original legacy text is ever returned through these aliases;
     * no Legacy-authored translation is added.
     */
    static final Map<String, String> ALIASES6 = Map.of(
            "item.cloud_ring.name", "item.nimbus_ring.name",
            "tile.banner_lightblue.name", "tile.banner_light_blue.name",
            "tile.candle_lightblue.name", "tile.candle_light_blue.name",
            "tile.nitor_lightblue.name", "tile.nitor_light_blue.name",
            "tile.pillar_arcane.name", "tile.pillar_normal.name",
            "focus.projectile.bouncy", "focus.common.bouncy",
            "focus.projectile.seeking.friendly", "focus.common.seeking.frieandly",
            "focus.projectile.seeking.hostile", "focus.common.seeking.hostile");

    /** TC6 counterpart of {@link #get}, with {@link #ALIASES6} old-key lookup. */
    static String get6(String locale, String key) {
        Map<String, String> map = LANG6.get(locale);
        String value = map == null ? null : map.get(key);
        String alias = ALIASES6.get(key);
        if (value == null && alias != null && map != null) value = map.get(alias);
        if (value == null && !"en_us".equals(locale)) {
            Map<String, String> en = LANG6.get("en_us");
            value = en == null ? null : en.get(key);
            if (value == null && alias != null && en != null) value = en.get(alias);
        }
        return value;
    }

    /** Legacy entity display name for a modern entity id, from a harvested lang map. */
    static String legacyEntityName(Map<String, Map<String, String>> lang, String locale, String ns, String path) {
        Map<String, String> map = lang.get(locale);
        if (map == null) return null;
        String direct = map.get("entity." + ns + "." + path + ".name");
        if (direct != null) return direct;
        String squashed = path.replace("_", "");
        String namespaced = ns.replace("_", "") + squashed;
        // Deterministic priority, independent of HashMap iteration order:
        // exact squashed name, then namespace-prefixed name, then the
        // shortest remaining suffix match (least extra prefix, so e.g.
        // Golem beats EldritchGolem and BrainyZombie beats
        // GiantBrainyZombie). A tie between different values at the best
        // rank is ambiguous: generate nothing rather than a wrong name.
        int bestRank = Integer.MAX_VALUE;
        int bestLength = Integer.MAX_VALUE;
        String best = null;
        boolean ambiguous = false;
        for (Map.Entry<String, String> e : map.entrySet()) {
            String key = e.getKey();
            if (!key.startsWith("entity.") || !key.endsWith(".name")) continue;
            String middle = key.substring("entity.".length(), key.length() - ".name".length())
                    .toLowerCase(java.util.Locale.ROOT).replace("_", "").replace(".", "");
            if (!middle.endsWith(squashed)) continue;
            int rank = middle.equals(squashed) ? 0 : middle.equals(namespaced) ? 1 : 2;
            if (rank < bestRank || (rank == bestRank && middle.length() < bestLength)) {
                bestRank = rank;
                bestLength = middle.length();
                best = e.getValue();
                ambiguous = false;
            } else if (rank == bestRank && middle.length() == bestLength
                    && !e.getValue().equals(best)) {
                ambiguous = true;
            }
        }
        return ambiguous ? null : best;
    }

    private static String getFrom(Map<String, Map<String, String>> source, String locale, String key) {
        Map<String, String> map = source.get(locale);
        String value = map == null ? null : map.get(key);
        if (value == null && !"en_us".equals(locale)) {
            Map<String, String> en = source.get("en_us");
            value = en == null ? null : en.get(key);
        }
        return value;
    }
}
