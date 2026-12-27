package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.casters.FocusCaster;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound;
import legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagString;
import legacyconnector.v1_7_10.net.minecraft.util.MovingObjectPosition;
import legacyconnector.v1_7_10.net.minecraft.util.Vec3;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.kylepitcock.legacyconnector.v1_7_10.bridge.EntityBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Original-delegation casting for TC4 core foci (card
 * 0mxwy553m503r3633132q2u5o4a3s), generalised from the Shock probe. Casting runs
 * the original {@code ItemFocusBasic} subclass code through LegacyConnector: a
 * legacy {@code thaumcraft:wandcasting} stack is built with the original focus
 * installed via {@code ItemWandCasting.setFocus}, its vis NBT is seeded from the
 * Thaumaturge wand ({@link Mappings#wandWriteBackVis}), the original
 * {@code onFocusRightClick} / {@code onUsingFocusTick} run against the legacy
 * player/world proxies, and the legacy wand's remaining vis is written back to
 * the Thaumaturge wand ({@link Mappings#wandApplyVisFromLegacy}).
 *
 * <p>Pulse interval (original jar, javap): {@code ItemWandCasting} gates both
 * right-click and using-tick on {@code WandManager.isOnCooldown} and calls
 * {@code WandManager.setCooldown(player, focus.getActivationCooldown(focusStack))}
 * before dispatching; the cooldown is wall-clock milliseconds
 * ({@code System.currentTimeMillis() + ms}). Shock is 250 ms base (500 chain
 * lightning, 1000 earth shock), {@code isVisCostPerTick=false} inherited from
 * {@code ItemFocusBasic}. Core values: Fire 0 (1000 with the fireball upgrade),
 * perTick; Frost 200 (500 upgraded); Excavation 0, perTick; Trade/Warding/
 * PortableHole 0 (no override); Pech 250; Hellbat 1000; Primal 500. The caster
 * replicates the WandManager gate with the original per-focus value read from
 * the original class at cast time, so Thaumaturge's channeled pulse rate
 * (measured ~14 pulses in ~3 s for Shock, i.e. faster than 250 ms) is throttled
 * to the original interval instead of firing on every pulse. Per-tick foci
 * (Fire/Excavation, cooldown 0) still fire once per Thaumaturge pulse, not
 * once per server tick as in the original; that rate difference is unverified
 * and not silently assumed away.
 *
 * <p>MovingObjectPosition is constructed from a modern block ray trace
 * (5 blocks, matching the original wand right-click ray) with the legacy side
 * ordinal (down/up/north/south/west/east = modern Direction ordinal). A miss
 * passes null, as the original wand does. Entity hits are not constructed;
 * foci that need an entity MOP are unverified.
 *
 * <p>Limits (unverified): rod/cap tags are fixed greatwood/gold, so
 * {@code getFocusPotency} may differ from the Thaumaturge wand's parts; focus
 * upgrade NBT is carried verbatim in the bridge focus's CUSTOM_DATA (see
 * Foci.mapFocusStack) and handed back to the original focus stack here, but
 * that round-trip is E2-unverified; client-side FX of the
 * original code and legacy entity rendering are E2 items.
 */
final class Tc4FocusCaster {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private Tc4FocusCaster() {}

    // The native caster path adjusts wand vis after the scripted effect runs
    // (its own charge, and aura refine while the wand stays in use), which
    // overwrote the original-code write-back and made vis increase instead of
    // decrease (measured 2026-12-22, Shock). Re-apply the original remaining
    // vis after each cast, under these conditions so stale vis never wins:
    //  - the player is online and alive;
    //  - the exact same wand stack object is still in a hand (not switched,
    //    dropped, or replaced);
    //  - the socketed bridge focus is still the one that cast;
    //  - while the player keeps using that wand, re-apply every tick (aura
    //    refine must not add vis during a channeled/instant hold), then for a
    //    10-tick grace after release (native charge/refine landing late);
    //  - a hard budget of 200 ticks per cast bounds the window, so a long
    //    hold cannot block legitimate refine indefinitely; each new cast
    //    replaces the pending entry with fresh vis and a fresh budget.
    private record PendingVis(net.minecraft.world.item.ItemStack wand,
                              ResourceLocation bridgeFocusId,
                              Map<String, Integer> vis, int graceTicks, int budgetTicks) {}
    private static final java.util.Map<java.util.UUID, PendingVis> PENDING =
            new java.util.HashMap<>();
    private static final int GRACE_TICKS = 10;
    private static final int BUDGET_TICKS = 200;

    // WandManager replica: wall-clock next-allowed time per player.
    private static final java.util.Map<java.util.UUID, Long> NEXT_ALLOWED_MS =
            new java.util.HashMap<>();

    // Original foci keep state on the legacy wand stack's tag compound
    // (measured 2026-12-23 session23/24, ItemFocusTrade javap:
    // storePickedBlock writes tag "picked", getPickedBlock returns null
    // without it and onFocusRightClick then returns before any swap or vis
    // consumption). The legacy wand is rebuilt per cast, so without carrying
    // the tag over, sneak-pick state never reaches the next cast. Keep the
    // last legacy tag per modern wand stack object (identity, as in
    // PendingVis) and restore it before rod/cap/vis/focus are re-seeded, so
    // vis still comes from the Thaumaturge wand every cast. A copied/replaced
    // modern stack starts with no carried tag, matching a fresh wand.
    private static final java.util.Map<net.minecraft.world.item.ItemStack, NBTTagCompound>
            LEGACY_WAND_TAGS = new java.util.WeakHashMap<>();

    static void applyPending(MinecraftServer server) {
        PENDING.entrySet().removeIf(e -> {
            PendingVis pending = e.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null || !player.isAlive()) return true;
            net.minecraft.world.item.ItemStack held = null;
            for (net.minecraft.world.item.ItemStack stack
                    : List.of(player.getMainHandItem(), player.getOffhandItem())) {
                if (stack == pending.wand()) held = stack;
            }
            if (held == null) return true;
            if (!(held.getItem() instanceof FocusCaster caster)) return true;
            net.minecraft.world.item.ItemStack focus = caster.socketedFocus(held);
            if (focus.isEmpty() || !pending.bridgeFocusId().equals(
                    BuiltInRegistries.ITEM.getKey(focus.getItem()))) return true;
            // Diagnostic (session31, eldest review 0my0j3s08660m0n2f223v6i385l27):
            // if the modern wand vis differs from the pending value before
            // re-applying, something (native spell charge / aura refine)
            // changed it since the last tick; log when and by how much.
            Map<String, Integer> modernBefore = modernVis(pending.wand());
            if (!modernBefore.equals(pending.vis())) {
                LOG.info("visdiag pending-diff t={} grace={} budget={} using={}"
                                + " modernBeforeReapply={} pending={}",
                        System.currentTimeMillis(), pending.graceTicks(),
                        pending.budgetTicks(),
                        player.isUsingItem() && player.getUseItem() == pending.wand(),
                        modernBefore, pending.vis());
            }
            for (Map.Entry<String, Integer> vis : pending.vis().entrySet()) {
                com.leclowndu93150.thaumaturge.content.wands.WandVisHelper.storeVis(
                        pending.wand(),
                        net.minecraft.resources.ResourceKey.create(
                                com.leclowndu93150.thaumaturge.api.aspect.IAspect.REGISTRY_KEY,
                                ResourceLocation.fromNamespaceAndPath("thaumaturge", vis.getKey())),
                        vis.getValue());
            }
            if (pending.budgetTicks() <= 1) {
                LOG.info("visdiag pending-end t={} reason=budget modern={}",
                        System.currentTimeMillis(), modernVis(pending.wand()));
                return true;
            }
            boolean using = player.isUsingItem() && player.getUseItem() == pending.wand();
            int grace = using ? GRACE_TICKS : pending.graceTicks() - 1;
            if (grace <= 0) {
                LOG.info("visdiag pending-end t={} reason=grace modern={}",
                        System.currentTimeMillis(), modernVis(pending.wand()));
                return true;
            }
            e.setValue(new PendingVis(pending.wand(), pending.bridgeFocusId(), pending.vis(),
                    grace, pending.budgetTicks() - 1));
            return false;
        });
    }

    static void cast(ServerPlayer player, String bridgePath) {
        ResourceLocation bridgeId =
                ResourceLocation.fromNamespaceAndPath(Mappings.NS, bridgePath);
        net.minecraft.world.item.ItemStack wand = wandWith(player, bridgeId);
        if (wand == null) {
            LOG.warn("TC4 focus cast: no Thaumaturge wand with bridge {} in hands", bridgePath);
            return;
        }
        // Diagnostic (session31): modern wand vis at scripted-effect entry,
        // before any original-code consumption. Compared against cast-end
        // and pending-diff logs this pins when the native spell charge
        // lands relative to the scripted effect (and whether sneak pick
        // is charged at all).
        LOG.info("visdiag entry {}: t={} sneak={} modern={}",
                bridgePath, System.currentTimeMillis(), player.isShiftKeyDown(),
                modernVis(wand));
        ResourceLocation legacyFocusId = Foci.legacyIdFor(bridgeId);
        var legacyFocusItem = legacyFocusId == null ? null
                : BuiltInRegistries.ITEM.getOptional(legacyFocusId).orElse(null);
        // TC4+TC6 side-by-side: TC4 lives under thaumcraft_l1710, plain
        // thaumcraft is TC6 (Mappings.tc4Namespace), so look the wand up
        // there first and only then under the plain namespace.
        var legacyWandItem = BuiltInRegistries.ITEM
                .getOptional(ResourceLocation.fromNamespaceAndPath(
                        Mappings.tc4Namespace(), "wandcasting"))
                .or(() -> BuiltInRegistries.ITEM
                        .getOptional(ResourceLocation.parse("thaumcraft:wandcasting")))
                .orElse(null);
        if (legacyFocusItem == null || legacyWandItem == null) {
            LOG.warn("TC4 focus cast: legacy focus {} or {}:wandcasting missing",
                    legacyFocusId, Mappings.tc4Namespace());
            return;
        }
        // Carry the bridge focus's legacy tag (focal-manipulator upgrades,
        // kept verbatim in CUSTOM_DATA by Foci.mapFocusStack) into the
        // original focus stack, so upgrade-dependent getVisCost /
        // getActivationCooldown / effect branches read the upgraded values
        // instead of the un-upgraded ones. LegacyConnector exposes the
        // modern stack's CUSTOM_DATA as the legacy tag compound.
        net.minecraft.world.item.ItemStack modernLegacyFocus =
                new net.minecraft.world.item.ItemStack(legacyFocusItem);
        if (wand.getItem() instanceof FocusCaster caster) {
            net.minecraft.world.item.ItemStack bridgeFocus = caster.socketedFocus(wand);
            var customData = bridgeFocus == null || bridgeFocus.isEmpty() ? null
                    : bridgeFocus.get(DataComponents.CUSTOM_DATA);
            if (customData != null) {
                modernLegacyFocus.set(DataComponents.CUSTOM_DATA, customData);
            }
        }
        ItemStack legacyFocus = (ItemStack) LegacyItems.toLegacy(
                modernLegacyFocus, LegacyVersion.V1_7_10);
        // Keep the backing modern stack: the legacy stack is a live view of
        // it (tag in CUSTOM_DATA), and drainSwapQueue installs it into the
        // selected slot so the original deferred-swap handler can find an
        // ItemWandCasting there.
        net.minecraft.world.item.ItemStack modernLegacyWand =
                new net.minecraft.world.item.ItemStack(legacyWandItem);
        ItemStack legacyWand = (ItemStack) LegacyItems.toLegacy(
                modernLegacyWand, LegacyVersion.V1_7_10);
        if (legacyFocus == null || legacyWand == null) {
            LOG.warn("TC4 focus cast: LegacyItems.toLegacy returned null (focus={}, wand={})",
                    legacyFocus, legacyWand);
            return;
        }
        Object focus = LegacyAccess.invoke(legacyFocus, "getItem");
        Object wandItem = LegacyAccess.invoke(legacyWand, "getItem");
        if (focus == null || wandItem == null
                || !LegacyAccess.isInstance(focus, "thaumcraft.api.wands.ItemFocusBasic")) {
            LOG.warn("TC4 focus cast: legacy focus item is not ItemFocusBasic ({})", focus);
            return;
        }

        // WandManager gate with the original cooldown value (wall-clock ms).
        Object cooldownObj = LegacyAccess.invoke(focus, "getActivationCooldown", legacyFocus);
        int cooldownMs = cooldownObj instanceof Number n ? n.intValue() : 0;
        long now = System.currentTimeMillis();
        Long nextAllowed = NEXT_ALLOWED_MS.get(player.getUUID());
        if (nextAllowed != null && now < nextAllowed) return;
        NEXT_ALLOWED_MS.put(player.getUUID(), now + cooldownMs);

        NBTTagCompound carriedTag = LEGACY_WAND_TAGS.get(wand);
        if (carriedTag != null) {
            legacyWand.setTagCompound((NBTTagCompound) carriedTag.copy());
        }
        LegacyAccess.invoke(legacyWand, "setTagInfo", "rod", new NBTTagString("greatwood"));
        LegacyAccess.invoke(legacyWand, "setTagInfo", "cap", new NBTTagString("gold"));
        Mappings.wandWriteBackVis(legacyWand, wand);
        LegacyAccess.invoke(wandItem, "setFocus", legacyWand, legacyFocus);

        Object wrapped = EntityBridge.wrap(player);
        if (!(wrapped instanceof EntityPlayer legacyPlayer)) {
            LOG.warn("TC4 focus cast: EntityBridge.wrap did not yield EntityPlayer ({})", wrapped);
            return;
        }
        // Measured 2026-12-23 session11: direct reflective call still NPE'd
        // world.isRemote for Frost/Primal/Hellbat/Pech/Trade/Warding, so
        // legacyPlayer.worldObj itself is null on the server-side wrap (the
        // earlier "non-null" note was wrong). Wrap the modern level and bind
        // it back onto the legacy player before delegating.
        World legacyWorld = legacyPlayer.worldObj;
        if (legacyWorld == null) {
            legacyWorld = World.mcc$wrap(player.level());
            legacyPlayer.worldObj = legacyWorld;
        }
        Map<String, Integer> cost = Tc4.aspectMap(LegacyAccess.invoke(focus, "getVisCost", legacyFocus));
        boolean perTick = Boolean.TRUE.equals(
                LegacyAccess.invoke(focus, "isVisCostPerTick", legacyFocus));
        Map<String, Integer> visBefore = Mappings.wandVis(legacyWand);
        LOG.info("TC4 focus cast {}: t={} cooldownMs={} getVisCost={} perTick={} visBefore={}",
                bridgePath, now, cooldownMs, cost, perTick, visBefore);

        // Original entry points, in the original wand's order. Tick foci
        // (Fire/Excavation/Shock) do their work in onUsingFocusTick and only
        // arm item-in-use in onFocusRightClick; the other core foci work in
        // onFocusRightClick and inherit the no-op tick.
        MovingObjectPosition mop = blockMop(player);
        LOG.info("TC4 focus cast {}: sneak={} mop={} pickedBefore={}",
                bridgePath, player.isShiftKeyDown(),
                mop == null ? "null"
                        : mop.blockX + "," + mop.blockY + "," + mop.blockZ
                                + " side=" + mop.sideHit + " type=" + mop.typeOfHit,
                pickedTag(legacyWand));
        Object rightClickReturn = null;
        // Direct reflective calls, not LegacyAccess.invoke: measured
        // 2026-12-22, LegacyAccess argument marshalling delivered a null
        // World to onFocusRightClick (Frost/Primal/Hellbat/Pech NPE on
        // world.isRemote) even though legacyPlayer.worldObj is non-null
        // (Shock/Fire/Excavation tick paths read it fine). The legacy
        // parameter types are the imported legacyconnector classes.
        try {
            rightClickReturn = focus.getClass().getMethod("onFocusRightClick",
                    ItemStack.class, World.class, EntityPlayer.class,
                    MovingObjectPosition.class)
                    .invoke(focus, legacyWand, legacyWorld, legacyPlayer, mop);
            focus.getClass().getMethod("onUsingFocusTick",
                    ItemStack.class, EntityPlayer.class, int.class)
                    .invoke(focus, legacyWand, legacyPlayer, 0);
        } catch (ReflectiveOperationException e) {
            // Do not return here: the original code may already have
            // consumed vis, mutated the legacy wand tag (e.g. Trade
            // "picked") or queued Equal Trade swaps before throwing.
            // On a real legacy wand that state would persist, so the
            // drain / vis write-back / tag carry below must run on the
            // exception path exactly as on the normal path.
            Throwable cause = e instanceof java.lang.reflect.InvocationTargetException ite
                    ? ite.getCause() : e;
            LOG.warn("TC4 focus cast {}: original call failed; "
                    + "still draining swaps and writing back vis/tag", bridgePath, cause);
        }

        // Equal Trade (and any focus using ServerTickEventsFML.addSwapper)
        // only queues the swap in onFocusRightClick; the original
        // tickBlockSwap does the replacement, vis consumption and inventory
        // consumption on a later world tick, and only if the recorded
        // currentItem slot holds a legacy ItemWandCasting. The bridge hand
        // holds the Thaumaturge wand, so the queued entry was discarded
        // every time (measured session29, static read of the original jar
        // 2026-12-24). Drain the queue synchronously here instead.
        drainSwapQueue(player, legacyPlayer, focus, legacyWorld, modernLegacyWand);

        // Each finishing step is guarded separately so a failure in one
        // (e.g. vis read-back) cannot skip the others (tag carry, the
        // pending-vis re-apply that stops native charge/refine from
        // overwriting the original consumption).
        Map<String, Integer> visAfter = null;
        try {
            visAfter = Mappings.wandVis(legacyWand);
            Mappings.wandApplyVisFromLegacy(wand, legacyWand);
        } catch (RuntimeException e) {
            LOG.warn("TC4 focus cast {}: vis write-back failed", bridgePath, e);
        }
        try {
            NBTTagCompound legacyTag = legacyWand.getTagCompound();
            if (legacyTag != null) {
                LEGACY_WAND_TAGS.put(wand, (NBTTagCompound) legacyTag.copy());
            }
        } catch (RuntimeException e) {
            LOG.warn("TC4 focus cast {}: legacy tag carry failed", bridgePath, e);
        }
        if (visAfter != null) {
            PENDING.put(player.getUUID(),
                    new PendingVis(wand, bridgeId, visAfter, GRACE_TICKS, BUDGET_TICKS));
        }
        LOG.info("visdiag cast-end {}: t={} sneak={} modern={}",
                bridgePath, System.currentTimeMillis(), player.isShiftKeyDown(),
                modernVis(wand));
        LOG.info("TC4 focus cast {}: visAfter={} (written back to Thaumaturge wand)"
                        + " rightClickReturn={} pickedAfter={}",
                bridgePath, visAfter,
                rightClickReturn == null ? "null"
                        : rightClickReturn.getClass().getSimpleName()
                                + "(" + rightClickReturn + ")",
                pickedTag(legacyWand));
    }

    /**
     * Runs the original {@code ServerTickEventsFML.tickBlockSwap} for swaps
     * queued by the cast that just ran, with the synthetic legacy wand
     * temporarily installed in the selected slot (the slot addSwapper
     * recorded as {@code player.inventory.currentItem}, and the slot
     * tickBlockSwap requires to hold an {@code ItemWandCasting}).
     *
     * <p>Replacement, vis consumption ({@code consumeAllVis} on the legacy
     * wand tag, which writes through to the backing modern stack), picked
     * material consumption and drops all stay original code. The one
     * deviation is pacing: the original processes one successful swap per
     * world tick (neighbours re-queued with lifespan-1), this drains the
     * whole propagation inside the cast, bounded at 1024 tickBlockSwap
     * calls. The slot is restored in {@code finally}, within the cast call,
     * before any inventory sync can show the legacy wand in hand.
     *
     * <p>Scoping: the queue is per-dimension, and the original
     * {@code tickBlockSwap} polls exactly the head entry and checks the
     * recorded player's wand slot (javap of the original jar,
     * {@code VirtualSwapper.player}/{@code wand}). Draining blindly would
     * therefore poll other players' entries while only this player's slot
     * holds the synthetic legacy wand, discarding their swaps. So only a
     * head entry whose {@code VirtualSwapper.player} is this cast's legacy
     * player is handed to {@code tickBlockSwap}; foreign head entries are
     * set aside and re-offered in their original relative order after the
     * drain, untouched. Entries this player queued in an earlier cast
     * (e.g. left over at the 1024 cap) match the same player check and are
     * drained by the next cast instead of being stranded.
     *
     * <p>Edge: if the bridge wand is in the offhand and the selected slot
     * holds the only stack of the picked material, that stack is out of the
     * inventory during the drain and the original carrying check fails.
     * Main-hand casting (selected slot = Thaumaturge wand) is unaffected.
     */
    private static void drainSwapQueue(ServerPlayer player, EntityPlayer legacyPlayer,
                                       Object focus, World legacyWorld,
                                       net.minecraft.world.item.ItemStack modernLegacyWand) {
        java.util.Queue<Object> queue = null;
        java.util.List<Object> foreignHeld = new java.util.ArrayList<>();
        int slot = -1;
        net.minecraft.world.item.ItemStack original = null;
        try {
            Class<?> tickEvents = Class.forName(
                    "thaumcraft.common.lib.events.ServerTickEventsFML", true,
                    focus.getClass().getClassLoader());
            Map<?, ?> swapList = (Map<?, ?>) tickEvents.getField("swapList").get(null);
            int dimensionId = World.mcc$get$provider(legacyWorld).dimensionId;
            Object queueObj = swapList.get(dimensionId);
            if (!(queueObj instanceof java.util.Queue<?> q) || q.isEmpty()) return;
            @SuppressWarnings("unchecked")
            java.util.Queue<Object> typedQueue = (java.util.Queue<Object>) q;
            queue = typedQueue;
            int queuedBefore = queue.size();
            var tickBlockSwap = tickEvents.getDeclaredMethod("tickBlockSwap", World.class);
            tickBlockSwap.setAccessible(true);
            Object handler = tickEvents.getDeclaredConstructor().newInstance();
            // VirtualSwapper is a package-private-field holder; read its
            // player field reflectively for the scoping check.
            java.lang.reflect.Field playerField = null;
            slot = player.getInventory().selected;
            original = player.getInventory().items.get(slot);
            int calls = 0;
            player.getInventory().items.set(slot, modernLegacyWand);
            try {
                while (!queue.isEmpty() && calls < 1024) {
                    Object head = queue.peek();
                    if (head == null) break;
                    if (playerField == null) {
                        playerField = head.getClass().getDeclaredField("player");
                        playerField.setAccessible(true);
                    }
                    if (playerField.get(head) != legacyPlayer) {
                        // Another player's swap: set aside, restore below.
                        foreignHeld.add(queue.poll());
                        continue;
                    }
                    tickBlockSwap.invoke(handler, legacyWorld);
                    calls++;
                }
            } finally {
                player.getInventory().items.set(slot, original);
                slot = -1;
            }
            LOG.info("TC4 focus cast: swap queue drained queuedBefore={} tickBlockSwapCalls={}"
                            + " foreignHeldAside={} remaining={}",
                    queuedBefore, calls, foreignHeld.size(), queue.size());
        } catch (ReflectiveOperationException | RuntimeException e) {
            Throwable cause = e instanceof java.lang.reflect.InvocationTargetException ite
                    ? ite.getCause() : e;
            LOG.warn("TC4 focus cast: swap queue drain failed", cause);
        } finally {
            // Foreign entries go back in original relative order even if
            // the drain threw, and the selected slot is restored.
            if (queue != null) {
                for (Object entry : foreignHeld) queue.offer(entry);
            }
            if (slot >= 0) {
                player.getInventory().items.set(slot, original);
            }
        }
    }

    /** Modern Thaumaturge wand vis (centivis per primal), for visdiag logs. */
    private static Map<String, Integer> modernVis(
            net.minecraft.world.item.ItemStack wand) {
        Map<String, Integer> out = new java.util.HashMap<>();
        for (String primal : List.of("aer", "ignis", "aqua", "terra", "ordo", "perditio")) {
            out.put(primal, com.leclowndu93150.thaumaturge.content.wands.WandVisHelper.getVis(
                    wand, net.minecraft.resources.ResourceKey.create(
                            com.leclowndu93150.thaumaturge.api.aspect.IAspect.REGISTRY_KEY,
                            ResourceLocation.fromNamespaceAndPath("thaumaturge", primal))));
        }
        return out;
    }

    /** ItemFocusTrade "picked" tag on the legacy wand, for cast logging. */
    private static String pickedTag(ItemStack legacyWand) {
        NBTTagCompound tag = legacyWand.getTagCompound();
        if (tag == null || !tag.hasKey("picked")) return "none";
        return String.valueOf(tag.getCompoundTag("picked"));
    }

    /** Legacy MOP from a modern block ray trace, or null on a miss (as the original). */
    private static MovingObjectPosition blockMop(ServerPlayer player) {
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 end = eye.add(player.getLookAngle().scale(5.0));
        BlockHitResult hit = player.level().clip(new ClipContext(eye, end,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = hit.getBlockPos();
        var loc = hit.getLocation();
        return new MovingObjectPosition(pos.getX(), pos.getY(), pos.getZ(),
                hit.getDirection().ordinal(), new Vec3(loc.x, loc.y, loc.z));
    }

    private static net.minecraft.world.item.ItemStack wandWith(ServerPlayer player,
                                                                ResourceLocation bridgeId) {
        // Prefer the wand actually in use: with the same bridge focus in
        // both hands, main-hand-first would charge/carry the wrong wand
        // when the offhand wand is the one being channeled. Falls back to
        // main-then-offhand when no candidate is in use (instant casts).
        net.minecraft.world.item.ItemStack inUse =
                player.isUsingItem() ? player.getUseItem() : null;
        java.util.List<net.minecraft.world.item.ItemStack> candidates =
                inUse != null && !inUse.isEmpty()
                        ? List.of(inUse, player.getMainHandItem(), player.getOffhandItem())
                        : List.of(player.getMainHandItem(), player.getOffhandItem());
        for (net.minecraft.world.item.ItemStack stack : candidates) {
            if (stack.getItem() instanceof FocusCaster caster) {
                net.minecraft.world.item.ItemStack focus = caster.socketedFocus(stack);
                if (!focus.isEmpty() && bridgeId.equals(
                        BuiltInRegistries.ITEM.getKey(focus.getItem()))) {
                    return stack;
                }
            }
        }
        return null;
    }
}
