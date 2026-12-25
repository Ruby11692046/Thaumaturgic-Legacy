package thaumaturgic_legacy6;

/**
 * Pure decision logic for the Thaumostatic Girdle, kept free of Minecraft
 * types so it can be unit-tested without a running game.
 *
 * <p>Original TC4 behaviour being reproduced: the girdle is a belt bauble
 * worn together with the Thaumostatic Harness. It does not grant flight by
 * itself; while the harness is flying it greatly boosts flying speed at
 * the cost of slightly higher fuel consumption, and it prevents most fall
 * damage.
 *
 * <p>Constants were collated against the TC4 original
 * (Thaumcraft-1.7.10-4.2.3.5.jar, javap, 2026-12-23):
 * <ul>
 *   <li>Speed: thaumcraft.common.items.armor.Hover multiplies client
 *       motionX/Z by 0.7 + 0.075*Haste, plus 0.21 with the girdle
 *       (0.91, capped at 1.0). There is no flyingSpeed multiplier in the
 *       original; Thaumaturge 1.1.1's HoverManager has no such damping,
 *       so {@link #FLYING_SPEED_FACTOR} is a modern translation of the
 *       boost, not an original constant.</li>
 *   <li>Fuel: Hover.expendCharge consumes 1 potentia per 360*mod ticks,
 *       mod=0.8 with the girdle, 1.0 without (288 vs 360 ticks), i.e.
 *       exactly x1.25 consumption. {@link #EXTRA_FUEL_INTERVAL_TICKS}
 *       realises the same rate against Thaumaturge's 360-tick interval.</li>
 *   <li>Fall: ItemGirdleHover.onWornTick subtracts
 *       {@link #FALL_DISTANCE_DECAY_PER_TICK} from fallDistance every
 *       tick while worn (harness or not). No damage multiplier exists
 *       in the original.</li>
 * </ul>
 */
public final class GirdleLogic {

    /** How the speed boost is applied; swap after E2 if the default is inert. */
    public enum SpeedMode {
        /**
         * Multiply {@code abilities.flyingSpeed} while boosting and restore
         * the recorded baseline afterwards. Default: Thaumaturge's harness
         * flight is creative-flight based (CREATIVE_FLIGHT attribute +
         * abilities mayfly/flying, no FLYING_SPEED reference), and vanilla
         * creative flight speed is driven by {@code abilities.flyingSpeed}.
         * A CREATIVE_FLIGHT modifier was rejected: that attribute is a
         * BooleanAttribute (mayfly on/off, no speed), and a girdle-owned
         * modifier could keep the player flying after harness fuel runs out.
         */
        FLYING_SPEED,
        /** Per-tick horizontal velocity scaling (v1 behaviour, fallback). */
        VELOCITY_SCALE
    }

    public static final SpeedMode SPEED_MODE = SpeedMode.FLYING_SPEED;

    /** abilities.flyingSpeed multiplier while boosting (FLYING_SPEED mode). */
    public static final float FLYING_SPEED_FACTOR = 1.75F;

    /** Horizontal velocity multiplier per tick (VELOCITY_SCALE mode). */
    public static final double TICK_BOOST = 1.04;

    /** Horizontal speed cap in blocks per tick (VELOCITY_SCALE mode). */
    public static final double MAX_HORIZONTAL_SPEED = 1.20;

    /** TC4 ItemGirdleHover.onWornTick: fallDistance -= 0.33 per tick while worn. */
    public static final float FALL_DISTANCE_DECAY_PER_TICK = 0.33F;

    /**
     * Target harness fuel consumption multiplier while the girdle is worn.
     * Thaumaturge's IHoverGear has no amount parameter, so this is realised
     * as extra {@code consumeHoverFuel} calls: one extra call per
     * {@link #EXTRA_FUEL_INTERVAL_TICKS} boosting ticks. The interval is a
     * calibrated at integration (guest2, eldest decision 2026-12-21):
     * HoverManager.FUEL_INTERVAL_TICKS=360 in Thaumaturge 1.1.1, so the
     * x1.25 rate gives 360 / 0.25 = 1440. x1.25 is the TC4 original rate
     * (Hover.expendCharge mod 0.8: 288 vs 360 ticks per potentia),
     * collated 2026-12-23.
     */
    public static final double FUEL_CONSUMPTION_FACTOR = 1.25;

    /** Boosting ticks between extra consumeHoverFuel calls (see above). */
    public static final long EXTRA_FUEL_INTERVAL_TICKS = 1440L;

    private GirdleLogic() {
    }

    /**
     * Whether the speed boost applies this tick.
     *
     * @param girdleEquipped girdle is in the belt curio slot
     * @param harnessEquipped thaumaturge:thaumostatic_harness is in the chest slot
     * @param flying the player is currently flying (harness active)
     * @param spectator spectator mode (never boost; vanilla flight is free)
     */
    public static boolean shouldBoost(boolean girdleEquipped, boolean harnessEquipped,
                                      boolean flying, boolean spectator) {
        return girdleEquipped && harnessEquipped && flying && !spectator;
    }

    /**
     * TC4 fall protection: while the girdle is worn, fallDistance decays
     * by {@link #FALL_DISTANCE_DECAY_PER_TICK} per tick (only when
     * positive; the original does not clamp at zero, the next tick's
     * check simply stops applying).
     */
    public static float decayedFallDistance(float fallDistance) {
        return fallDistance > 0.0F
                ? fallDistance - FALL_DISTANCE_DECAY_PER_TICK
                : fallDistance;
    }

    /** Boosted abilities.flyingSpeed for a recorded baseline. */
    public static float boostedFlyingSpeed(float baseline) {
        return baseline * FLYING_SPEED_FACTOR;
    }

    /**
     * Whether an extra fuel consumption is due after this many consecutive
     * boosting ticks (1-based count maintained by the caller).
     */
    public static boolean isExtraFuelTick(long boostingTicks) {
        return boostingTicks > 0 && boostingTicks % EXTRA_FUEL_INTERVAL_TICKS == 0;
    }

    /**
     * Scale a horizontal velocity vector for one boosting tick, respecting
     * {@link #MAX_HORIZONTAL_SPEED}. Returns {vx, vz}. A zero vector stays
     * zero (the girdle amplifies harness motion, it does not create motion).
     * Only used in {@link SpeedMode#VELOCITY_SCALE} mode.
     */
    public static double[] boostHorizontal(double vx, double vz) {
        double speed = Math.hypot(vx, vz);
        if (speed <= 0.0 || speed >= MAX_HORIZONTAL_SPEED) {
            return new double[] {vx, vz};
        }
        double scaled = Math.min(speed * TICK_BOOST, MAX_HORIZONTAL_SPEED);
        double factor = scaled / speed;
        return new double[] {vx * factor, vz * factor};
    }

    /** Harness fuel cost while the girdle is worn (target factor, see above). */
    public static double fuelCost(double baseCost) {
        return baseCost * FUEL_CONSUMPTION_FACTOR;
    }
}
