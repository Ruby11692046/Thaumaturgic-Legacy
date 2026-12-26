package thaumaturgic_legacy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge configuration (config/thaumaturgic_legacy.properties).
 *
 * <p>TC6 support is disabled by default from 0.4.0 (user decision
 * 2026-12-10): the TC6 harvest/conversion/sync code is preserved in the
 * jar but does not run unless {@code tc6Enabled=true} is set. With TC6
 * disabled the bridge never touches TC6 content, so a TC6 jar left in
 * mods/1.12.2/ cannot break the bridge (Legacy Connector may still load
 * it on its own; removing the TC6 jar is recommended).
 *
 * <p>{@code registerDefaultSuppressionRules} (default true) controls the
 * jar-bundled default suppression rules registered with element-suppressor
 * (see {@link SuppressionDefaults}). Set it to false to rely solely on
 * config/element_suppressor.json; individual default rules can also be
 * carved out with exempt rules in that config without opting out entirely.
 */
public final class BridgeConfig {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final Properties PROPERTIES = load();
    private static final boolean TC6_ENABLED = flag("tc6Enabled", false);
    private static final boolean REGISTER_DEFAULT_SUPPRESSION_RULES =
            flag("registerDefaultSuppressionRules", true);
    private static final boolean TC4_WORLDGEN_ENABLED = flag("tc4WorldgenEnabled", false);

    private BridgeConfig() {}

    public static boolean tc6Enabled() {
        return TC6_ENABLED;
    }

    public static boolean registerDefaultSuppressionRules() {
        return REGISTER_DEFAULT_SUPPRESSION_RULES;
    }

    /**
     * Explicit opt-in restoring TC4 world generation that duplicates
     * Thaumaturge generation. Default false: WorldgenGate stops the TC4
     * side regardless of thaumcraft_world.cfg values.
     */
    public static boolean tc4WorldgenEnabled() {
        return TC4_WORLDGEN_ENABLED;
    }

    private static boolean flag(String key, boolean defaultValue) {
        String property = System.getProperty("thaumaturgic_legacy." + key);
        if (property != null) return Boolean.parseBoolean(property);
        String value = PROPERTIES.getProperty(key);
        return value == null ? defaultValue : Boolean.parseBoolean(value);
    }

    private static Properties load() {
        Properties properties = new Properties();
        try {
            Path file = FMLPaths.CONFIGDIR.get().resolve("thaumaturgic_legacy.properties");
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, """
                        # Thaumaturgic Legacy configuration
                        # TC6 (Thaumcraft 6) support: disabled by default since 0.4.0.
                        # The TC6 bridge code is preserved; set true to re-enable it.
                        tc6Enabled=false
                        # Register the jar-bundled default suppression rules with
                        # element-suppressor, so suppression works without placing
                        # config/element_suppressor.json. Set false to rely on that
                        # config only (individual rules: use exempt rules there).
                        registerDefaultSuppressionRules=true
                        # TC4 world generation duplicating Thaumaturge generation
                        # (biomes, greatwood/silverwood, nodes, ores, structures):
                        # stopped by default; set true to restore TC4 generation.
                        tc4WorldgenEnabled=false
                        """);
                return properties;
            }
            try (var in = Files.newInputStream(file)) {
                properties.load(in);
            }
        } catch (Exception e) {
            LOG.warn("Could not read thaumaturgic_legacy.properties; defaults apply "
                    + "(tc6Enabled=false, registerDefaultSuppressionRules=true, "
                    + "tc4WorldgenEnabled=false)", e);
        }
        return properties;
    }
}
