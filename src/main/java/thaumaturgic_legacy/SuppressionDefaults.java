package thaumaturgic_legacy;

import element_suppressor.api.SuppressionRegistry;
import element_suppressor.api.TargetRule;
import element_suppressor.core.ConfigParser;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers the bridge's default suppression rules (the 770 core-item
 * mappings) with element-suppressor, so suppression works even when the
 * user never placed {@code config/element_suppressor.json}. Before this,
 * the external config was the only rule source: placing the jars without
 * the config auto-created an empty config and suppression silently stayed
 * completely inactive.
 *
 * <p>This class is the ONLY place in the bridge that references
 * element-suppressor types. It must only be touched when
 * {@code ModList.isLoaded("element_suppressor")} (see
 * {@link ThaumaturgicLegacyMod}); the optional dependency in
 * neoforge.mods.toml (ordering AFTER) guarantees the suppressor's own
 * config rules are already registered when this runs, so a user config
 * replacement wins over a default one and an exempt config rule carves
 * out a default rule, exactly as with config-only rules. Exact duplicates
 * (same target/scopes/replacement/exempt) are deduplicated by
 * {@link SuppressionRegistry#registerAll}, so a bundle that still ships
 * the external config does not double-register to 1072 rules.
 *
 * <p>The whole default set can be turned off with
 * {@code registerDefaultSuppressionRules=false} in
 * config/thaumaturgic_legacy.properties (see {@link BridgeConfig}).
 */
final class SuppressionDefaults {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final String RESOURCE = "/thaumaturgic_legacy/default_suppression_rules.json";

    private SuppressionDefaults() {}

    static void register() {
        try (InputStream in = SuppressionDefaults.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                LOG.error("Default suppression rules resource {} missing from the jar; "
                        + "suppression will rely on config/element_suppressor.json only", RESOURCE);
                return;
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<TargetRule> rules = ConfigParser.parse(json);
            int before = SuppressionRegistry.size();
            SuppressionRegistry.registerAll(rules);
            int added = SuppressionRegistry.size() - before;
            LOG.info("Registered {} default suppression rule(s) from {} "
                    + "({} exact duplicate(s) of config rules skipped; {} rule(s) total). "
                    + "Set registerDefaultSuppressionRules=false in "
                    + "config/thaumaturgic_legacy.properties to opt out.",
                    added, RESOURCE, rules.size() - added, SuppressionRegistry.size());
        } catch (Exception e) {
            // Do not crash startup for a broken default-rules resource;
            // config rules (if any) still apply, and the suppressor's
            // ready/INACTIVE log line shows the resulting rule count.
            LOG.error("Failed to register default suppression rules from {}", RESOURCE, e);
        }
    }
}
