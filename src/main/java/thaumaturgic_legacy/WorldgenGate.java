package thaumaturgic_legacy;

import java.lang.reflect.Field;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stops TC4 world generation that duplicates Thaumaturge generation
 * (card 0my2ndbke2y1f0d2k2f1m3t611d29, eldest decision
 * 0my2nwbrw651u210a636t70480i4w / table approval
 * 0my2o2dks4o3g0u6s42355r0p6x0i).
 *
 * <p>Bytecode-verified entry points in ThaumcraftWorldGenerator:
 * genTrees gates generateVegetation (greatwood/silverwood/cinderpearl
 * flowers), genAura gates wild nodes (surface + nether), genStructure
 * gates mound/eldritch ring/hilltop stones and generateTotem,
 * genCinnibar/genAmber/genInfusedStone gate the three ore sections.
 * generateNether only runs totem + wild nodes (no quartz section);
 * mana pods only run from the BiomeGenMagicalForest decorator, so
 * stopping magical-forest biome placement stops them in new chunks.
 * Village wizard tower / banker home are a separate registration and
 * are not touched. Biome and dim_-42 registration stays; only
 * placement/new generation is gated, existing worlds keep placed
 * blocks, biomes and dim_-42.
 *
 * <p>The gate overrides TC4 Config static fields after the user's
 * thaumcraft_world.cfg has been read; the cfg file is never rewritten
 * and cfg=true does not restore duplicate generation. Escape hatch is
 * the explicit Legacy opt-in {@code tc4WorldgenEnabled=true} in
 * config/thaumaturgic_legacy.properties (default: gate on).
 *
 * <p>Applied at mod construction, common setup and server starting
 * because the relative order of Legacy Connector legacy-mod init
 * (Config read + ThaumcraftWorldGenerator.initialize reading the biome
 * weights) and this mod's construction is not guaranteed; each apply
 * logs the effective values so E2 can show which stage took effect.
 * Addon generators are separate classes/modIds and are not gated.
 */
public final class WorldgenGate {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private static final String[] BOOLEAN_FIELDS = {
        "genAura", "genStructure", "genCinnibar", "genAmber",
        "genInfusedStone", "genTrees", "genTaint",
        "regenAura", "regenStructure", "regenCinnibar", "regenAmber",
        "regenInfusedStone", "regenTrees", "regenTaint",
    };
    private static final String[] WEIGHT_FIELDS = {
        "biomeMagicalForestWeight", "biomeTaintWeight",
    };

    private WorldgenGate() {}

    public static void apply(String stage) {
        if (BridgeConfig.tc4WorldgenEnabled()) {
            LOG.info("WorldgenGate[{}]: tc4WorldgenEnabled=true opt-in, TC4 worldgen left as configured", stage);
            return;
        }
        Class<?> config;
        try {
            config = Class.forName("thaumcraft.common.config.Config");
        } catch (Throwable t) {
            LOG.info("WorldgenGate[{}]: TC4 Config not present ({}), nothing to gate", stage, t.toString());
            return;
        }
        StringBuilder effective = new StringBuilder();
        for (String name : BOOLEAN_FIELDS) {
            effective.append(name).append('=').append(setBoolean(config, name, false)).append(' ');
        }
        for (String name : WEIGHT_FIELDS) {
            effective.append(name).append('=').append(setInt(config, name, 0)).append(' ');
        }
        LOG.info("WorldgenGate[{}]: TC4 duplicate worldgen gated off; effective {}", stage, effective);
    }

    private static String setBoolean(Class<?> config, String name, boolean value) {
        try {
            Field field = config.getField(name);
            field.setBoolean(null, value);
            return Boolean.toString(field.getBoolean(null));
        } catch (Throwable t) {
            LOG.warn("WorldgenGate: could not set Config.{} ({})", name, t.toString());
            return "?";
        }
    }

    private static String setInt(Class<?> config, String name, int value) {
        try {
            Field field = config.getField(name);
            field.setInt(null, value);
            return Integer.toString(field.getInt(null));
        } catch (Throwable t) {
            LOG.warn("WorldgenGate: could not set Config.{} ({})", name, t.toString());
            return "?";
        }
    }
}
