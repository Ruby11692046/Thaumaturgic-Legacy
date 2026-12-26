package thaumaturgic_legacy;

import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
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

    private GolemSealBridge() {}

    public static void register() {
        // EntityInteractSpecific fires before EntityInteract; listen to
        // both so the bridge does not depend on which one the host entity
        // lets through. The Core == -1 gate below makes a second firing
        // for the same click a no-op after a successful fit.
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(GolemSealBridge::onEntityInteract);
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

    private static void playUpgradeSound(Entity target) {
        UpgradeSound.resolve().ifPresent(sound ->
                target.level().playSound(null, target, sound,
                        SoundSource.NEUTRAL, 0.5f, 1.0f));
    }
}
