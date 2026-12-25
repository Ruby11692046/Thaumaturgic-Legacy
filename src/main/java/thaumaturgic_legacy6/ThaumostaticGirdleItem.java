package thaumaturgic_legacy6;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.phys.Vec3;
import top.theillusivec4.curios.api.SlotContext;
import top.theillusivec4.curios.api.type.capability.ICurioItem;

/**
 * Thaumostatic Girdle (TC4 {@code itemgirdlehover}): belt bauble worn with
 * the Thaumostatic Harness. Boosts flying speed while the harness is
 * flying (at extra fuel cost) and prevents most fall damage; it does not
 * grant flight on its own. See {@link GirdleLogic} and SPEC.md.
 */
public final class ThaumostaticGirdleItem extends Item implements ICurioItem {

    /** Thaumaturge harness item id (core_map: thaumcraft:hoverharness). */
    public static final ResourceLocation HARNESS_ID =
            ResourceLocation.fromNamespaceAndPath("thaumaturge", "thaumostatic_harness");

    /**
     * Boost state is managed on the server side only. In integrated
     * singleplayer the client and server players share one JVM and UUID,
     * and HoverManager.isHovering reads a server-only attachment, so a
     * client-side curioTick always sees "not hovering"; if it touched
     * these maps it would clear the server's counter/baseline every tick
     * (measured 2026-12-23: extra fuel never fired, speed leaked after
     * hover OFF / fuel-out). Client ticks therefore only apply the TC4
     * fallDistance decay, which is per-side player state, not shared.
     *
     * <p>Baseline abilities.flyingSpeed recorded when the boost starts,
     * per player. The boost only ever writes baseline * factor and
     * restores exactly this baseline on unequip / landing / fuel-out
     * (any tick where the boost no longer applies) and on logout, so no
     * state leaks past the girdle.
     */
    private static final Map<UUID, Float> FLYING_SPEED_BASELINE = new ConcurrentHashMap<>();

    /** Consecutive boosting ticks per player, for extra fuel timing. */
    private static final Map<UUID, Long> BOOST_TICKS = new ConcurrentHashMap<>();

    public ThaumostaticGirdleItem() {
        super(new Item.Properties().stacksTo(1).rarity(Rarity.RARE));
    }

    public static ItemStack harnessStack(Player player) {
        // HoverManager.wornHoverGear also searches Curios slots; the chest
        // check below is the fallback when Thaumaturge is absent/differs.
        ItemStack worn = ThaumaturgeHoverAdapter.wornHoverGear(player);
        if (!worn.isEmpty()
                && HARNESS_ID.equals(BuiltInRegistries.ITEM.getKey(worn.getItem()))) {
            return worn;
        }
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        return !chest.isEmpty()
                && HARNESS_ID.equals(BuiltInRegistries.ITEM.getKey(chest.getItem()))
                ? chest : ItemStack.EMPTY;
    }

    public static boolean harnessEquipped(Player player) {
        return !harnessStack(player).isEmpty();
    }

    @Override
    public void curioTick(SlotContext slotContext, ItemStack stack) {
        if (!(slotContext.entity() instanceof Player player)) {
            return;
        }
        // TC4 ItemGirdleHover.onWornTick, both sides, harness or not.
        player.fallDistance = GirdleLogic.decayedFallDistance(player.fallDistance);
        if (player.level().isClientSide) {
            return; // boost state is server-only (see field docs)
        }
        ItemStack harness = harnessStack(player);
        boolean harnessWorn = !harness.isEmpty();

        // Prefer Thaumaturge's own hovering state; fall back to abilities.
        Boolean hovering = ThaumaturgeHoverAdapter.isHovering(player);
        boolean flying = hovering != null ? hovering : player.getAbilities().flying;

        if (!GirdleLogic.shouldBoost(true, harnessWorn, flying, player.isSpectator())) {
            stopBoost(player);
            return;
        }

        long ticks = BOOST_TICKS.merge(player.getUUID(), 1L, Long::sum);
        if (GirdleLogic.isExtraFuelTick(ticks)) {
            ThaumaturgeHoverAdapter.consumeExtraFuel(harness);
        }

        switch (GirdleLogic.SPEED_MODE) {
            case FLYING_SPEED -> applyFlyingSpeedBoost(player);
            case VELOCITY_SCALE -> {
                Vec3 motion = player.getDeltaMovement();
                double[] boosted = GirdleLogic.boostHorizontal(motion.x, motion.z);
                if (boosted[0] != motion.x || boosted[1] != motion.z) {
                    player.setDeltaMovement(boosted[0], motion.y, boosted[1]);
                }
            }
        }
    }

    private static void applyFlyingSpeedBoost(Player player) {
        float baseline = FLYING_SPEED_BASELINE.computeIfAbsent(
                player.getUUID(), id -> player.getAbilities().getFlyingSpeed());
        float boosted = GirdleLogic.boostedFlyingSpeed(baseline);
        if (player.getAbilities().getFlyingSpeed() != boosted) {
            player.getAbilities().setFlyingSpeed(boosted);
            syncAbilities(player);
        }
    }

    /**
     * Restore baseline flying speed and clear boost counters. Idempotent.
     * Server side only; a client-side call must not clear server state
     * in integrated singleplayer (shared JVM/UUID).
     */
    static void stopBoost(Player player) {
        if (player.level().isClientSide) {
            return;
        }
        BOOST_TICKS.remove(player.getUUID());
        Float baseline = FLYING_SPEED_BASELINE.remove(player.getUUID());
        if (baseline != null
                && player.getAbilities().getFlyingSpeed()
                        == GirdleLogic.boostedFlyingSpeed(baseline)) {
            // Only restore if the current value is still ours; if the
            // harness or another system changed it meanwhile, leave it.
            player.getAbilities().setFlyingSpeed(baseline);
            syncAbilities(player);
        }
    }

    private static void syncAbilities(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.onUpdateAbilities();
        }
    }

    @Override
    public void onUnequip(SlotContext slotContext, ItemStack newStack, ItemStack stack) {
        if (slotContext.entity() instanceof Player player) {
            stopBoost(player); // no-op on the client side
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(
                        "item.thaumaturgic_legacy6.thaumostatic_girdle.tooltip")
                .withStyle(ChatFormatting.GRAY));
    }
}
