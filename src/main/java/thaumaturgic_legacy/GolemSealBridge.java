package thaumaturgic_legacy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Seal-to-core bridge for TC4 golems (golem coexistence card
 * 0mxwxxp5s4t57222r1j5d1u3f6t1p, eldest decision
 * 0my1d7bdo1h390i5c2w2z3j6y2b2s).
 *
 * <p>TC4's own fitting path (EntityGolemBase.func_70085_c) only accepts the
 * TC4 animation-core item by object identity, so a Thaumaturge seal can
 * never pass it. This handler reproduces exactly what that path does when
 * the held item is the corresponding seal: setCore(meta), setupGolem(),
 * setupGolemInventory(), consume one item, play the upgrade sound, swing,
 * entity state 7. The original fitting path sets no owner/home (that is
 * the placer item's job), so neither does this bridge.
 *
 * <p>Mapping is the inverse of core_map.tsv restricted to the unique and
 * primary correspondences: seal_fill-&gt;0 Fill, seal_empty-&gt;1 Empty,
 * seal_pickup-&gt;2 Gather, seal_harvest-&gt;3 Harvest, seal_guard-&gt;4
 * Guard, seal_lumber-&gt;7 Chop, seal_use-&gt;8 Use, seal_butcher-&gt;9
 * Butcher, seal_stock-&gt;10 Sorting. Decanting (5), Alchemy (6) and
 * Fishing (11) have no corresponding seal and stay fittable only with the
 * old animation cores (core_map.tsv no longer converts them to unrelated
 * seals). breaker/provider/advanced/blank seals are not handled and pass
 * through untouched and unconsumed.
 *
 * <p>Recovery (card 0my1dbf0l4u2e5u0j3k00294e2f6i, user proposal
 * 0my3u0utn680l4403436s5g5k4n6p, eldest decision
 * 0my3w17t24769632b0j264e3f3z4x): the fitted seal ItemStack itself is
 * held on the golem side, like the original add-on fitting holds its
 * state on the golem, instead of vanishing into the core byte. The
 * stack (exactly one, components included) is stored in the host
 * entity's persistent data, so it survives world save/load with the
 * golem. The core byte is still driven exactly as the original
 * fitting path drives it. On bell left-click dismantle the original
 * return paths stay in charge - sneak drops the animation core item,
 * non-sneak drops the placer carrying the core byte - and this bridge
 * only swaps what those paths hand back: the dropped TC4 core becomes
 * the held seal stack, and the dropped placer carries the held seal
 * so placing it re-attaches the seal (and restores the core if the
 * placer's own core tag did not survive) on the new golem. Death and
 * decoration loss keep the original behaviour: no return path is
 * invented for them. A golem fitted with a TC4 animation core holds
 * no seal and dismantles exactly as the original.
 */
public final class GolemSealBridge {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private static final String GOLEM_BASE_CLASS =
            "thaumcraft.common.entities.golems.EntityGolemBase";

    private static final Map<String, Byte> SEAL_TO_CORE = Map.of(
            "thaumaturge:seal_fill", (byte) 0,
            "thaumaturge:seal_empty", (byte) 1,
            "thaumaturge:seal_pickup", (byte) 2,
            "thaumaturge:seal_harvest", (byte) 3,
            "thaumaturge:seal_guard", (byte) 4,
            "thaumaturge:seal_lumber", (byte) 7,
            "thaumaturge:seal_use", (byte) 8,
            "thaumaturge:seal_butcher", (byte) 9,
            "thaumaturge:seal_stock", (byte) 10);

    /** Persistent-data key holding the fitted seal stack tag. */
    private static final String SEAL_KEY = "thaumaturgic_legacy_seal";
    /** Persistent-data key holding the core byte the seal drives. */
    private static final String SEAL_CORE_KEY = "thaumaturgic_legacy_seal_core";
    /** Custom-data key carrying the held seal on a dropped placer. */
    private static final String PLACER_KEY = "thaumaturgic_legacy_seal_hold";
    private static final String BELL_ID = "thaumcraft:golembell";

    /**
     * A bell dismantle whose return drop still has to be swapped for
     * the held seal (sneak) or tagged with it (non-sneak placer).
     * Processed on server ticks after the attack, because the bell's
     * own dismantle runs inside the same attack call.
     */
    private record PendingDismantle(ServerLevel level, Vec3 pos, UUID golemId,
            CompoundTag sealTag, byte core, boolean sneak, UUID playerId,
            Set<UUID> existingDrops, int[] ticksLeft) {}

    /** A placer placement whose new golem still has to receive the seal. */
    private record PendingPlacement(ServerLevel level, Vec3 pos,
            CompoundTag sealTag, byte core, Set<UUID> existingGolems,
            int[] ticksLeft) {}

    private static final List<PendingDismantle> PENDING_DISMANTLES =
            new ArrayList<>();
    private static final List<PendingPlacement> PENDING_PLACEMENTS =
            new ArrayList<>();

    private GolemSealBridge() {}

    public static void register() {
        // EntityInteractSpecific fires before EntityInteract; listen to
        // both so the bridge does not depend on which one the host entity
        // lets through. The Core == -1 gate below makes a second firing
        // for the same click a no-op after a successful fit.
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onAttackEntity);
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onServerTick);
    }

    private static void onEntityInteractSpecific(
            PlayerInteractEvent.EntityInteractSpecific event) {
        handle(event, event.getTarget(), event::setCancellationResult,
                () -> event.setCanceled(true));
    }

    private static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        handle(event, event.getTarget(), event::setCancellationResult,
                () -> event.setCanceled(true));
    }

    private static void handle(PlayerInteractEvent event, Entity target,
            java.util.function.Consumer<InteractionResult> setResult,
            Runnable cancel) {
        // The original path reads the main-hand item only and does nothing
        // while sneaking (func_70093_af check at its head).
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (player.isShiftKeyDown()) return;
        ItemStack held = event.getItemStack();
        if (held.isEmpty()) return;
        ResourceLocation heldId = BuiltInRegistries.ITEM.getKey(held.getItem());
        Byte core = heldId == null ? null : SEAL_TO_CORE.get(heldId.toString());
        if (core == null) return;
        // In the real client the clicked entity is the Legacy Connector
        // host wrapper (LegacyMobHost), not the TC4 golem itself, so the
        // class check and every legacy call must run on the unwrapped
        // legacy entity. This was the silent-return path behind the
        // seal p7 Fail (card 0my1dbf0l4u2e5u0j3k00294e2f6i).
        Object golem = unwrapLegacy(target);
        if (!isTc4Golem(golem)) {
            LOG.info("Seal bridge: {} held, target {} unwrapped to {}"
                    + " is not a TC4 golem; passing through",
                    heldId, target.getClass().getName(),
                    golem == null ? "null" : golem.getClass().getName());
            return;
        }
        try {
            Object current = LegacyAccess.invoke(golem, "getCore");
            if (!(current instanceof Number n) || n.byteValue() != -1) {
                LOG.info("Seal bridge: {} held, golem core is {}; no fit",
                        heldId, current);
                return;
            }
            LegacyAccess.invoke(golem, "setCore", core);
            LegacyAccess.invoke(golem, "setupGolem");
            LegacyAccess.invoke(golem, "setupGolemInventory");
            Object after = LegacyAccess.invoke(golem, "getCore");
            if (!(after instanceof Number m) || m.byteValue() != core.byteValue()) {
                LOG.warn("Seal bridge: core did not transition ({} -> {}) on {}",
                        current, after, target.getClass().getName());
                return;
            }
        } catch (Throwable t) {
            LOG.warn("Seal bridge failed on {}: {}",
                    target.getClass().getName(), t.toString());
            return;
        }
        // Success only: consume one seal. The original path decrements the
        // stack unconditionally (creative included, verified in E2 with
        // itemgolemcore_2), so this does the same.
        // Hold the seal stack itself on the golem side before consuming
        // it, so dismantle can hand back this exact stack.
        storeSeal(target, held, core);
        held.shrink(1);
        playUpgradeSound(target);
        player.swing(event.getHand(), true);
        target.level().broadcastEntityEvent(target, (byte) 7);
        setResult.accept(InteractionResult.SUCCESS);
        cancel.run();
    }

    /**
     * Returns the legacy entity behind a Legacy Connector host wrapper,
     * or the entity itself when it is not wrapped. LegacyMobHost exposes
     * the legacy entity through mcc$legacy(); the private legacy field is
     * the fallback.
     */
    private static Object unwrapLegacy(Entity target) {
        String name = target.getClass().getName();
        if (!name.endsWith(".LegacyMobHost")
                && !name.endsWith(".LegacyEntityHost")) {
            return target;
        }
        try {
            Object legacy = LegacyAccess.invoke(target, "mcc$legacy");
            if (legacy != null) return legacy;
        } catch (Throwable ignored) {
            // fall through to the field
        }
        try {
            Object legacy = LegacyAccess.getField(target, "legacy");
            if (legacy != null) return legacy;
        } catch (Throwable ignored) {
            // fall through to the wrapper itself
        }
        return target;
    }

    private static boolean isTc4Golem(Object target) {
        if (target == null) return false;
        try {
            if (LegacyAccess.isInstance(target, GOLEM_BASE_CLASS)) return true;
        } catch (Throwable ignored) {
            // fall through to the name walk
        }
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            if (c.getName().equals(GOLEM_BASE_CLASS)) return true;
        }
        return false;
    }


    /** Stores one copy of the fitted seal stack on the host entity. */
    private static void storeSeal(Entity host, ItemStack held, byte core) {
        try {
            CompoundTag tag = (CompoundTag) held.copyWithCount(1)
                    .save(host.level().registryAccess());
            CompoundTag data = host.getPersistentData();
            data.put(SEAL_KEY, tag);
            data.putByte(SEAL_CORE_KEY, core);
        } catch (Throwable t) {
            LOG.warn("Seal bridge: could not hold seal stack on {}: {}",
                    host.getClass().getName(), t.toString());
        }
    }

    private static void attachSeal(Entity host, CompoundTag sealTag, byte core) {
        CompoundTag data = host.getPersistentData();
        data.put(SEAL_KEY, sealTag.copy());
        data.putByte(SEAL_CORE_KEY, core);
    }

    /**
     * Bell left-click on a seal-holding golem: remember the held seal
     * and the drops that already exist, so the tick handler can swap
     * the dismantle's own return drop for the seal (sneak) or tag the
     * dropped placer with it (non-sneak). The dismantle itself, its
     * upgrade rolls and its inventory drop stay entirely original.
     */
    private static void onAttackEntity(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack held = player.getMainHandItem();
        ResourceLocation heldId = BuiltInRegistries.ITEM.getKey(held.getItem());
        if (heldId == null || !BELL_ID.equals(heldId.toString())) return;
        Entity target = event.getTarget();
        CompoundTag data = target.getPersistentData();
        if (!data.contains(SEAL_KEY)) return;
        Object golem = unwrapLegacy(target);
        if (!isTc4Golem(golem)) return;
        byte core = data.getByte(SEAL_CORE_KEY);
        try {
            Object current = LegacyAccess.invoke(golem, "getCore");
            if (!(current instanceof Number n) || n.byteValue() != core) {
                // Core no longer matches the held seal (changed outside
                // this bridge): drop the stale hold, dismantle original.
                LOG.info("Seal bridge: held seal core {} but golem core is {};"
                        + " clearing hold", core, current);
                data.remove(SEAL_KEY);
                data.remove(SEAL_CORE_KEY);
                return;
            }
        } catch (Throwable t) {
            LOG.warn("Seal bridge: getCore failed on dismantle check: {}",
                    t.toString());
            return;
        }
        ServerLevel level = player.serverLevel();
        Set<UUID> existing = new HashSet<>();
        for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class,
                new AABB(target.position(), target.position()).inflate(4.0))) {
            existing.add(drop.getUUID());
        }
        PENDING_DISMANTLES.add(new PendingDismantle(level, target.position(),
                target.getUUID(), data.getCompound(SEAL_KEY).copy(), core,
                player.isShiftKeyDown(), player.getUUID(), existing,
                new int[] {10}));
        LOG.info("Seal bridge: bell dismantle of seal-holding golem"
                + " (core {}, sneak {})", core, player.isShiftKeyDown());
    }

    /**
     * Placer carrying a held seal used on a block: remember the golems
     * already nearby so the tick handler can attach the seal to the
     * newly placed one.
     */
    private static void onRightClickBlock(
            PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack held = event.getItemStack();
        CustomData custom = held.get(DataComponents.CUSTOM_DATA);
        if (custom == null) return;
        CompoundTag tag = custom.copyTag();
        if (!tag.contains(PLACER_KEY)) return;
        CompoundTag hold = tag.getCompound(PLACER_KEY);
        if (!hold.contains(SEAL_KEY)) return;
        ServerLevel level = player.serverLevel();
        Vec3 pos = Vec3.atCenterOf(event.getPos());
        Set<UUID> existing = new HashSet<>();
        for (Entity e : level.getEntities((Entity) null,
                new AABB(pos, pos).inflate(6.0),
                e -> isTc4Golem(unwrapLegacy(e)))) {
            existing.add(e.getUUID());
        }
        PENDING_PLACEMENTS.add(new PendingPlacement(level, pos,
                hold.getCompound(SEAL_KEY).copy(), hold.getByte(SEAL_CORE_KEY),
                existing, new int[] {10}));
        LOG.info("Seal bridge: placer with held seal used at {}",
                event.getPos());
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        if (!PENDING_DISMANTLES.isEmpty()) {
            PENDING_DISMANTLES.removeIf(GolemSealBridge::processDismantle);
        }
        if (!PENDING_PLACEMENTS.isEmpty()) {
            PENDING_PLACEMENTS.removeIf(GolemSealBridge::processPlacement);
        }
    }

    /** Returns true when the pending dismantle is finished. */
    private static boolean processDismantle(PendingDismantle pending) {
        // New drops from this dismantle only; pre-existing drops and
        // other players' items are never touched.
        ItemEntity found = null;
        for (ItemEntity drop : pending.level().getEntitiesOfClass(
                ItemEntity.class,
                new AABB(pending.pos(), pending.pos()).inflate(4.0))) {
            if (pending.existingDrops().contains(drop.getUUID())) continue;
            if (pending.sneak() ? isTc4Core(drop.getItem())
                    : isPlacer(drop.getItem())) {
                found = drop;
                break;
            }
        }
        if (found != null) {
            if (pending.sneak()) {
                ItemStack seal = parseSeal(pending.level(), pending.sealTag());
                if (seal.isEmpty()) return true;
                if (found.getItem().getCount() <= 1) {
                    found.setItem(seal);
                } else {
                    found.getItem().shrink(1);
                    ItemEntity sealDrop = new ItemEntity(pending.level(),
                            found.getX(), found.getY(), found.getZ(), seal);
                    sealDrop.setDefaultPickUpDelay();
                    pending.level().addFreshEntity(sealDrop);
                }
                LOG.info("Seal bridge: sneak dismantle returned held seal {}",
                        BuiltInRegistries.ITEM.getKey(seal.getItem()));
            } else {
                tagPlacer(found.getItem(), pending.sealTag(), pending.core());
                LOG.info("Seal bridge: placer tagged with held seal (core {})",
                        pending.core());
            }
            return true;
        }
        if (--pending.ticksLeft()[0] > 0) return false;
        // Timed out: if the golem is still there the bell did not
        // dismantle it and the seal stays held. If it is gone but no
        // drop was found, the return stack may already be in the
        // player's inventory; convert/tag it there as a last resort.
        Entity golem = pending.level().getEntity(pending.golemId());
        if (golem != null && golem.isAlive()) {
            LOG.info("Seal bridge: bell attack did not dismantle golem;"
                    + " seal stays held");
            return true;
        }
        ServerPlayer player = pending.level().getServer()
                .getPlayerList().getPlayer(pending.playerId());
        if (player != null) {
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (pending.sneak() && isTc4Core(stack)
                        && stack.getCount() == 1) {
                    ItemStack seal = parseSeal(pending.level(),
                            pending.sealTag());
                    if (!seal.isEmpty()) {
                        player.getInventory().setItem(i, seal);
                        LOG.info("Seal bridge: converted TC4 core in"
                                + " inventory to held seal");
                    }
                    return true;
                }
                if (!pending.sneak() && isPlacer(stack)
                        && !hasPlacerTag(stack)) {
                    tagPlacer(stack, pending.sealTag(), pending.core());
                    LOG.info("Seal bridge: tagged placer in inventory"
                            + " with held seal");
                    return true;
                }
            }
        }
        LOG.warn("Seal bridge: dismantle return drop not found;"
                + " held seal could not be returned");
        return true;
    }

    /** Returns true when the pending placement is finished. */
    private static boolean processPlacement(PendingPlacement pending) {
        for (Entity e : pending.level().getEntities((Entity) null,
                new AABB(pending.pos(), pending.pos()).inflate(6.0),
                e -> isTc4Golem(unwrapLegacy(e)))) {
            if (pending.existingGolems().contains(e.getUUID())) continue;
            if (e.getPersistentData().contains(SEAL_KEY)) continue;
            Object golem = unwrapLegacy(e);
            try {
                Object current = LegacyAccess.invoke(golem, "getCore");
                int coreNow = current instanceof Number n ? n.byteValue() : -99;
                if (coreNow == -1) {
                    // The placer's own core tag did not restore the core;
                    // drive it from the held seal exactly as fitting does.
                    LegacyAccess.invoke(golem, "setCore", pending.core());
                    LegacyAccess.invoke(golem, "setupGolem");
                    LegacyAccess.invoke(golem, "setupGolemInventory");
                    LOG.info("Seal bridge: placed golem core restored to {}"
                            + " from held seal", pending.core());
                } else if (coreNow != pending.core()) {
                    continue;
                }
            } catch (Throwable t) {
                LOG.warn("Seal bridge: placed golem core check failed: {}",
                        t.toString());
                continue;
            }
            attachSeal(e, pending.sealTag(), pending.core());
            LOG.info("Seal bridge: held seal re-attached to placed golem"
                    + " (core {})", pending.core());
            return true;
        }
        if (--pending.ticksLeft()[0] > 0) return false;
        LOG.warn("Seal bridge: placed golem not found;"
                + " held seal could not be re-attached");
        return true;
    }

    private static ItemStack parseSeal(ServerLevel level, CompoundTag sealTag) {
        return ItemStack.parse(level.registryAccess(), sealTag)
                .orElse(ItemStack.EMPTY);
    }

    private static boolean isTc4Core(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && id.getNamespace().equals("thaumcraft")
                && id.getPath().startsWith("itemgolemcore");
    }

    private static boolean isPlacer(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && id.getNamespace().equals("thaumcraft")
                && (id.getPath().equals("itemgolemplacer")
                        || id.getPath().endsWith("_golem"));
    }

    private static boolean hasPlacerTag(ItemStack stack) {
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        return custom != null && custom.copyTag().contains(PLACER_KEY);
    }

    private static void tagPlacer(ItemStack placer, CompoundTag sealTag,
            byte core) {
        CustomData custom = placer.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = custom == null ? new CompoundTag() : custom.copyTag();
        CompoundTag hold = new CompoundTag();
        hold.put(SEAL_KEY, sealTag.copy());
        hold.putByte(SEAL_CORE_KEY, core);
        tag.put(PLACER_KEY, hold);
        placer.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    private static void playUpgradeSound(Entity target) {
        UpgradeSound.resolve().ifPresent(sound ->
                target.level().playSound(null, target, sound,
                        SoundSource.NEUTRAL, 0.5f, 1.0f));
    }
}
