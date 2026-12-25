package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectIndexAccess;
import com.leclowndu93150.thaumaturge.api.capability.KnowledgeType;
import com.leclowndu93150.thaumaturge.api.capability.PlayerResearch;
import com.leclowndu93150.thaumaturge.api.capability.PlayerResearchAccess;
import com.leclowndu93150.thaumaturge.api.research.IResearchCategory;
import com.leclowndu93150.thaumaturge.api.warp.WarpHelper;
import com.leclowndu93150.thaumaturge.api.warp.WarpType;
import com.leclowndu93150.thaumaturge.content.research.ResearchProgression;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wraps TC6's {@code ThaumcraftApi.internalMethods} with a delegating proxy mirroring the
 * TC4 handler: research completion and knowledge sync both ways between TC6's knowledge
 * capability and Thaumaturge research, warp routed to Thaumaturge, aspect lookups for
 * modern (Thaumaturge/minecraft/bridge) stacks answered from the Thaumaturge aspect index.
 * Aura and golem-seal methods delegate to TC6: TC6 casters keep working against TC6 aura
 * while Thaumaturge progression uses its own systems (documented split).
 */
final class Tc6Handler implements InvocationHandler {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final Object UNSUPPORTED = new Object();

    private final Object delegate;
    private final Set<String> unsupportedLogged = new HashSet<>();

    private Tc6Handler(Object delegate) {
        this.delegate = delegate;
    }

    static void install() {
        Object original = Tc6.internalMethods();
        Class<?> iface = Tc6.internalHandlerInterface();
        if (original == null || iface == null) {
            LOG.warn("TC6 internalMethods unavailable; handler not installed");
            return;
        }
        if (isWrapper(original)) return;
        Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] {iface},
                new Tc6Handler(original));
        Tc6.setInternalMethods(proxy);
        LOG.info("TC6 internalMethods wrapped");
    }

    static boolean isWrapper(Object handler) {
        return handler != null && Proxy.isProxyClass(handler.getClass())
                && Proxy.getInvocationHandler(handler) instanceof Tc6Handler;
    }

    static Object delegateOf(Object handler) {
        return isWrapper(handler) ? ((Tc6Handler) Proxy.getInvocationHandler(handler)).delegate : handler;
    }

    static void delegateCompleteResearch(Object legacyPlayer, String key) {
        Object handler = Tc6.internalMethods();
        if (handler == null || legacyPlayer == null || key == null) return;
        Tc6.call(delegateOf(handler), "completeResearch", legacyPlayer, key);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        try {
            Object result = dispatch(method, args);
            if (result != UNSUPPORTED) return result;
        } catch (RuntimeException e) {
            LOG.warn("TC6 handler method {} failed; delegating", method.getName(), e);
        }
        return method.invoke(delegate, args);
    }

    private Object dispatch(Method method, Object[] args) {
        return switch (method.getName()) {
            case "addKnowledge" -> addKnowledge(args);
            case "progressResearch" -> progressOrComplete(args, false);
            case "completeResearch" -> progressOrComplete(args, true);
            case "doesPlayerHaveRequisites" -> doesPlayerHaveRequisites(args);
            case "addWarpToPlayer" -> addWarp(args);
            case "getObjectAspects" -> objectAspects(args, false);
            case "generateTags" -> objectAspects(args, true);
            default -> {
                if (unsupportedLogged.add(method.getName())) {
                    LOG.debug("TC6 handler delegates {}", method.getName());
                }
                yield UNSUPPORTED;
            }
        };
    }

    private Object callDelegate(String name, Object... args) {
        return Tc6.call(delegate, name, args);
    }

    private ServerPlayer modernPlayer(Object legacyPlayer) {
        return Tc6.modernPlayer(legacyPlayer);
    }

    private static ResourceKey<IResearchCategory> categoryKey(ResourceLocation id) {
        return ResourceKey.create(IResearchCategory.REGISTRY_KEY, id);
    }

    private Object addKnowledge(Object[] args) {
        Object result = callDelegate("addKnowledge", args);
        ServerPlayer player = modernPlayer(args[0]);
        if (player != null && args.length >= 4) {
            String type = Tc6.enumName(args[1]);
            ResourceLocation category = Mappings6.categoryIdForHandler(Tc6.categoryKey(args[2]));
            int amount = args[3] instanceof Number n ? n.intValue() : 0;
            if (category != null && amount != 0) {
                PlayerResearch research = PlayerResearchAccess.of(player);
                if (research != null) {
                    KnowledgeType knowledgeType = "THEORY".equals(type)
                            ? KnowledgeType.THEORY : KnowledgeType.OBSERVATION;
                    research.addKnowledgePoints(knowledgeType, categoryKey(category), amount);
                }
            }
        }
        return result;
    }

    private Object progressOrComplete(Object[] args, boolean complete) {
        Object result = callDelegate(complete ? "completeResearch" : "progressResearch", args);
        ServerPlayer player = modernPlayer(args[0]);
        String key = args.length > 1 && args[1] instanceof String s ? s : null;
        if (player != null && key != null) {
            if (Mappings6.isTriggerKey(key)) {
                String scanned = Harvester6.scanKeyByResearchKey.get(key);
                if (scanned != null) {
                    ResourceLocation id = ResourceLocation.tryParse(scanned);
                    if (id != null) ResearchProgression.grant(player, id);
                }
            } else {
                ResourceLocation id = Mappings6.resolveResearch6(key);
                if (id != null) ResearchProgression.grant(player, id);
            }
        }
        return result;
    }

    private Object doesPlayerHaveRequisites(Object[] args) {
        ServerPlayer player = modernPlayer(args[0]);
        String key = args.length > 1 && args[1] instanceof String s ? s : null;
        if (player != null && key != null && !Mappings6.isTriggerKey(key)) {
            ResourceLocation id = Mappings6.resolveResearch6(key);
            PlayerResearch research = PlayerResearchAccess.of(player);
            if (id != null && research != null && research.hasCompleted(id)) return Boolean.TRUE;
        }
        return UNSUPPORTED;
    }

    private Object addWarp(Object[] args) {
        Object result = callDelegate("addWarpToPlayer", args);
        ServerPlayer player = modernPlayer(args[0]);
        int amount = args.length > 1 && args[1] instanceof Number n ? n.intValue() : 0;
        String type = args.length > 2 ? Tc6.enumName(args[2]) : "";
        if (player != null && amount != 0) {
            WarpType warpType = switch (type) {
                case "PERMANENT" -> WarpType.PERMANENT;
                case "TEMPORARY" -> WarpType.TEMPORARY;
                default -> WarpType.NORMAL;
            };
            WarpHelper.addWarp(player, amount, warpType);
        }
        return result;
    }

    private Object objectAspects(Object[] args, boolean generate) {
        ItemStack modern = args.length > 0 ? Mappings6.modernStack6(args[0]) : ItemStack.EMPTY;
        if (modern.isEmpty()) return UNSUPPORTED;
        String ns = BuiltInRegistries.ITEM.getKey(modern.getItem()).getNamespace();
        boolean bridgeOwned = ns.equals("thaumaturge") || ns.equals("minecraft")
                || ns.equals(Mappings6.NS6) || ns.equals(Mappings.NS);
        if (!bridgeOwned) {
            Object delegated = callDelegate(generate ? "generateTags" : "getObjectAspects", args);
            if (delegated != null && !Tc6.aspectListEmpty(delegated)) return delegated;
        }
        List<Tc6.AspectAmount> amounts = new ArrayList<>();
        for (var entry : AspectIndexAccess.of(modern).entries()) {
            String tag = entry.aspect().unwrapKey().map(ResourceKey::location)
                    .map(ResourceLocation::getPath).orElse(null);
            if (tag != null && entry.amount() > 0) amounts.add(new Tc6.AspectAmount(tag, entry.amount()));
        }
        return Tc6.aspectListOf(amounts);
    }

    /** Two-way research + knowledge reconciliation for one player (login and post-scan). */
    static void syncResearch(ServerPlayer player) {
        if (player == null || !Harvester6.thaumcraftPresent) return;
        PlayerResearch research = PlayerResearchAccess.of(player);
        if (research == null) return;
        for (String key : Tc6.researchForPlayer(player)) {
            if (Mappings6.isTriggerKey(key)) {
                String scanned = Harvester6.scanKeyByResearchKey.get(key);
                if (scanned != null) {
                    ResourceLocation id = ResourceLocation.tryParse(scanned);
                    if (id != null && !research.hasCompleted(id)) ResearchProgression.grant(player, id);
                }
                continue;
            }
            ResourceLocation id = Mappings6.resolveResearch6(key);
            if (id != null && !research.hasCompleted(id)) ResearchProgression.grant(player, id);
        }
        for (Map.Entry<String, ResourceLocation> entry : Mappings6.RESEARCH_MAP6.entrySet()) {
            if (Mappings6.isTriggerKey(entry.getKey())) continue;
            if (research.hasCompleted(entry.getValue()) && !Tc6.isResearchComplete(player, entry.getKey())) {
                Tc6.completeResearch(player, entry.getKey());
            }
        }
        for (Map.Entry<String, ResourceLocation> entry : Mappings6.GENERATED_IDS6.entrySet()) {
            if (Mappings6.isTriggerKey(entry.getKey())) continue;
            if (research.hasCompleted(entry.getValue()) && !Tc6.isResearchComplete(player, entry.getKey())) {
                Tc6.completeResearch(player, entry.getKey());
            }
        }
        syncKnowledge(player, research);
    }

    private static void syncKnowledge(ServerPlayer player, PlayerResearch research) {
        if (Harvester6.model == null) return;
        for (Tc6.Category6 category : Harvester6.model.categories()) {
            ResourceLocation categoryId = Mappings6.categoryIdForHandler(category.key());
            if (categoryId == null) continue;
            for (String type : List.of("OBSERVATION", "THEORY")) {
                KnowledgeType knowledgeType = type.equals("THEORY")
                        ? KnowledgeType.THEORY : KnowledgeType.OBSERVATION;
                int legacy = Tc6.knowledgePoints(player, type, category.key());
                if (legacy < 0) continue;
                int modern = research.knowledgePoints(knowledgeType, categoryKey(categoryId));
                if (legacy > modern) {
                    research.addKnowledgePoints(knowledgeType, categoryKey(categoryId), legacy - modern);
                } else if (modern > legacy) {
                    Tc6.addKnowledge(player, type, category.key(), modern - legacy);
                }
            }
        }
    }
}
