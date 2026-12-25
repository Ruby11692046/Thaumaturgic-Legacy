package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectIndexAccess;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.capability.PlayerResearchAccess;
import com.leclowndu93150.thaumaturge.api.research.pool.AspectPoolAccess;
import com.leclowndu93150.thaumaturge.api.warp.WarpHelper;
import com.leclowndu93150.thaumaturge.api.warp.WarpType;
import com.leclowndu93150.thaumaturge.content.research.ResearchManager;
import com.leclowndu93150.thaumaturge.content.wands.ItemWand;
import com.leclowndu93150.thaumaturge.content.wands.WandVisHelper;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wraps TC4's {@code ThaumcraftApi.internalMethods} with a delegating proxy:
 * wand vis payment, object aspects, warp and research queries route to
 * Thaumaturge-backed logic where the bridge owns the modern equivalent, and
 * delegate to TC4's original handler otherwise (genuine legacy wand stacks
 * keep working in TC4 systems). Research progress is not synced: Thaumaturge
 * is the single authority, TC4-side state is overridden by
 * {@link Tc4StateOverride} (layer A), and the queries below answer from the
 * modern side only whenever a server player is resolvable.
 */
final class Tc4Handler {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private static Object original;
    private static boolean installed;

    private Tc4Handler() {}

    static synchronized void install() {
        if (installed) return;
        Class<?> iface = Tc4.internalHandlerInterface();
        Object current = Tc4.internalMethods();
        if (iface == null || current == null) {
            LOG.warn("ThaumcraftApi.internalMethods not available; handler wrap skipped");
            return;
        }
        original = current;
        Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] {iface}, new Handler());
        Tc4.setInternalMethods(proxy);
        installed = true;
        LOG.info("ThaumcraftApi.internalMethods wrapped (original: {})", current.getClass().getName());
    }

    static Object original() {
        return original;
    }

    private static Object delegate(Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(original, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static final class Handler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (args == null) args = new Object[0];
            return switch (method.getName()) {
                case "getObjectAspects" -> getObjectAspects((ItemStack) args[0], method, args);
                case "generateTags" -> getObjectAspects(
                        new ItemStack((legacyconnector.v1_7_10.net.minecraft.item.Item) args[0], 1,
                                ((Number) args[1]).intValue()), method, args);
                case "consumeVisFromWand" -> consumeVisFromWand(
                        (ItemStack) args[0], (EntityPlayer) args[1], Tc4.aspectMap(args[2]),
                        (Boolean) args[3], (Boolean) args[4], method, args);
                case "consumeVisFromWandCrafting" -> consumeVisFromWand(
                        (ItemStack) args[0], (EntityPlayer) args[1], Tc4.aspectMap(args[2]),
                        (Boolean) args[3], true, method, args);
                case "consumeVisFromInventory" -> consumeVisFromInventory(
                        (EntityPlayer) args[0], Tc4.aspectMap(args[1]), method, args);
                case "isResearchComplete" -> isResearchComplete((String) args[0], (String) args[1], method, args);
                case "hasDiscoveredAspect" -> hasDiscoveredAspect((String) args[0], args[1], method, args);
                case "getDiscoveredAspects" -> getDiscoveredAspects((String) args[0], method, args);
                case "addWarpToPlayer" -> {
                    addWarp((EntityPlayer) args[0], ((Number) args[1]).intValue(),
                            (Boolean) args[2] ? WarpType.TEMPORARY : WarpType.NORMAL);
                    yield delegate(method, args);
                }
                case "addStickyWarpToPlayer" -> {
                    addWarp((EntityPlayer) args[0], ((Number) args[1]).intValue(), WarpType.PERMANENT);
                    yield delegate(method, args);
                }
                default -> delegate(method, args);
            };
        }
    }

    // ---------------------------------------------------------------- helpers

    private static ServerPlayer serverPlayer(EntityPlayer player) {
        return player != null && player.mcc$player() instanceof ServerPlayer server ? server : null;
    }

    static ServerPlayer serverPlayer(String username) {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || username == null) return null;
        ServerPlayer player = server.getPlayerList().getPlayerByName(username);
        if (player != null) return player;
        // Fallback: players not in the player list (e.g. fake players in tests).
        for (var level : server.getAllLevels()) {
            for (ServerPlayer candidate : level.players()) {
                if (candidate.getGameProfile().getName().equals(username)) return candidate;
            }
        }
        return null;
    }

    private static Registry<IAspect> aspectRegistry(ServerPlayer player) {
        return player == null ? null : player.registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
    }

    /** Legacy AspectList (as a tag map) for a modern stack from Thaumaturge's aspect index. */
    private static Map<String, Integer> thaumaturgeAspects(net.minecraft.world.item.ItemStack modern) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (modern == null || modern.isEmpty()) return out;
        for (var entry : AspectIndexAccess.of(modern).entries()) {
            String tag = Mappings.tc4Tag(entry.aspect().unwrapKey().map(ResourceKey::location).orElse(null));
            // tc4Tag collapses namespaces (praemunio/tutamen etc.): sum on
            // collision instead of overwriting, or amount is silently lost.
            if (tag != null) out.merge(tag, entry.amount(), Integer::sum);
        }
        return out;
    }

    private static Object legacyAspectList(Map<String, Integer> aspects) {
        Class<?> listClass = Tc4.cls("thaumcraft.api.aspects.AspectList");
        if (listClass == null) return null;
        Object list = LegacyAccess.newInstance(listClass);
        Registry<IAspect> registry = null;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) registry = server.registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
        for (Map.Entry<String, Integer> e : aspects.entrySet()) {
            Object aspect = Tc4.aspect(e.getKey());
            if (aspect == null && registry != null) {
                Holder<IAspect> holder = Mappings.holder(registry, e.getKey());
                if (holder != null) aspect = Tc4.mirrorAspect(holder.value());
            }
            if (aspect != null) LegacyAccess.invoke(list, "add", aspect, e.getValue());
        }
        return list;
    }

    // ---------------------------------------------------------------- handler routes

    private static Object getObjectAspects(ItemStack stack, Method method, Object[] args) throws Throwable {
        if (stack == null) return delegate(method, args);
        net.minecraft.world.item.ItemStack modern = Mappings.modernStack(stack);
        if (modern.isEmpty()) return delegate(method, args);
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(modern.getItem());
        boolean bridgeOwned = id != null && (id.getNamespace().equals("thaumaturge")
                || id.getNamespace().equals("minecraft") || id.getNamespace().equals(Mappings.NS));
        if (!bridgeOwned) return delegate(method, args);
        Map<String, Integer> aspects = thaumaturgeAspects(modern);
        return aspects.isEmpty() ? delegate(method, args) : legacyAspectList(aspects);
    }

    /** TC4 aspect cost -> primal centivis costs for Thaumaturge wand payment. */
    private static Map<ResourceKey<IAspect>, Integer> primalCosts(ServerPlayer player, Map<String, Integer> cost) {
        Map<ResourceKey<IAspect>, Integer> costs = new HashMap<>();
        Registry<IAspect> registry = aspectRegistry(player);
        com.leclowndu93150.thaumaturge.api.aspect.AspectList converted =
                com.leclowndu93150.thaumaturge.api.aspect.AspectList.EMPTY;
        int totalCentivis = 0;
        for (Map.Entry<String, Integer> e : cost.entrySet()) {
            int amount = e.getValue();
            if (amount <= 0) continue;
            totalCentivis += amount * 100;
            Holder<IAspect> holder = registry == null ? null : Mappings.holder(registry, e.getKey());
            if (holder != null) converted = converted.add(holder, amount);
            else if (Mappings.isPrimal(e.getKey())) {
                ResourceLocation id = Mappings.aspectId(e.getKey());
                if (id != null) costs.merge(ResourceKey.create(IAspect.REGISTRY_KEY, id), amount * 100, Integer::sum);
            }
        }
        if (!converted.isEmpty()) return WandVisHelper.primalSplit(totalCentivis, converted);
        return costs;
    }

    private static boolean consumeVisFromWand(ItemStack wand, EntityPlayer player, Map<String, Integer> cost,
            boolean doit, boolean crafting, Method method, Object[] args) throws Throwable {
        ServerPlayer server = serverPlayer(player);
        if (server == null) return (Boolean) delegate(method, args);
        Map<ResourceKey<IAspect>, Integer> costs = primalCosts(server, cost);
        if (costs.isEmpty()) return true;
        if (wand != null) {
            net.minecraft.world.item.ItemStack modern = Mappings.modernStack(wand);
            if (!modern.isEmpty() && modern.getItem() instanceof ItemWand) {
                if (WandVisHelper.payCosts(modern, server, costs, doit, crafting)) {
                    if (doit) Mappings.wandWriteBackVis(wand, modern);
                    return true;
                }
            }
        }
        if (WandVisHelper.consumeSpecificFromHotbar(server, costs, doit)) return true;
        return (Boolean) delegate(method, args);
    }

    private static boolean consumeVisFromInventory(EntityPlayer player, Map<String, Integer> cost,
            Method method, Object[] args) throws Throwable {
        ServerPlayer server = serverPlayer(player);
        if (server == null) return (Boolean) delegate(method, args);
        Map<ResourceKey<IAspect>, Integer> costs = primalCosts(server, cost);
        if (costs.isEmpty() || WandVisHelper.consumeSpecificFromHotbar(server, costs, true)) return true;
        return (Boolean) delegate(method, args);
    }

    private static boolean isResearchComplete(String username, String key, Method method, Object[] args) throws Throwable {
        ServerPlayer server = serverPlayer(username);
        if (server == null) {
            // No server player (dedicated client): keep TC4's own answer for
            // display; progress authority only exists server-side.
            return (Boolean) delegate(method, args);
        }
        ResourceLocation id = Mappings.resolveResearch(key);
        if (id == null) return false;
        var research = PlayerResearchAccess.of(server);
        return research != null && research.hasCompleted(id);
    }

    /**
     * Mirrors one legacy completion into Thaumaturge by completing exactly
     * that entry. The previous recursive grant also completed every parent
     * and stage requirement, so TC4's load-time autoUnlock completions
     * cascaded into whole trees in a fresh world. AutoUnlock completions are
     * only mirrored once their modern prerequisites are satisfied (see
     * {@link AutoUnlockGates}); a gated autoUnlock entry therefore reports
     * incomplete to legacy callers until its parents are done.
     *
     * @return true when the entry is (now) completed on the modern side
     */
    static boolean mirrorLegacyCompletion(ServerPlayer player, String key, ResourceLocation id) {
        if (PlayerResearchAccess.of(player).hasCompleted(id)) return true;
        if (AutoUnlockGates.isAutoUnlockKey(key)
                && !AutoUnlockGates.prerequisitesSatisfied(player, id)) {
            return false;
        }
        return ResearchManager.complete(player, id);
    }

    private static boolean hasDiscoveredAspect(String username, Object aspect, Method method, Object[] args) throws Throwable {
        ServerPlayer server = serverPlayer(username);
        String tag = Tc4.aspectTag(aspect);
        if (server == null || tag == null) return (Boolean) delegate(method, args);
        Holder<IAspect> holder = Mappings.holder(aspectRegistry(server), tag);
        return holder != null && AspectPoolAccess.isDiscovered(server, holder);
    }

    private static Object getDiscoveredAspects(String username, Method method, Object[] args) throws Throwable {
        ServerPlayer server = serverPlayer(username);
        if (server == null) return delegate(method, args);
        Map<String, Integer> modern = new LinkedHashMap<>();
        Registry<IAspect> registry = aspectRegistry(server);
        if (registry != null) {
            for (Holder.Reference<IAspect> holder : registry.holders().toList()) {
                if (AspectPoolAccess.isDiscovered(server, holder)) {
                    String tag = Mappings.tc4Tag(holder.key().location());
                    if (tag != null) modern.put(tag, Math.max(1, AspectPoolAccess.amount(server, holder)));
                }
            }
        }
        return legacyAspectList(modern);
    }

    private static void addWarp(EntityPlayer player, int amount, WarpType type) {
        ServerPlayer server = serverPlayer(player);
        if (server != null) WarpHelper.addWarp(server, amount, type);
    }

    // ---------------------------------------------------------------- research sync

    /**
     * Login/command reconcile, reduced to native auto-completions. The former
     * bidirectional research sync is abolished (design section 2): TC4-side
     * completions convert at write time through {@link Tc4StateOverride}'s
     * maps (autoUnlock gating included, re-attempted by TC4's playerLoad on
     * every login), and TC4-side reads answer from Thaumaturge, so neither
     * direction needs a reconcile pass. Native entries with no legacy key
     * (base_infusion) still complete from their trigger entries here.
     */
    static void syncResearch(ServerPlayer player) {
        if (player == null) return;
        boolean progressed = true;
        while (progressed) {
            progressed = AutoUnlockGates.applyNativeAutoCompletions(player);
        }
    }
}
