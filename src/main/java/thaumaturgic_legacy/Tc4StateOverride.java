package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.capability.PlayerResearch;
import com.leclowndu93150.thaumaturge.api.capability.PlayerResearchAccess;
import com.leclowndu93150.thaumaturge.api.research.pool.AspectPoolAccess;
import com.leclowndu93150.thaumaturge.api.warp.IPlayerWarp;
import com.leclowndu93150.thaumaturge.api.warp.WarpHelper;
import com.leclowndu93150.thaumaturge.api.warp.WarpType;
import java.lang.reflect.Field;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Layer A of the TC4 state override (TC4_STATE_OVERRIDE_DESIGN.md, eldest
 * decision A on card 0mxpcohnk684r4a6y426g0o3b3a1l): TC4's
 * {@code PlayerKnowledge} progress maps are replaced with maps that hold no
 * state of their own. Reads are answered from Thaumaturge (the single
 * authority for research progress); writes are converted to the modern side
 * or ignored per the design's write table. The {@code .thaum} file is
 * therefore neither read as authority nor needed for persistence: a TC4-side
 * completion lands in Thaumaturge state and survives relogin through
 * Thaumaturge's own saving.
 *
 * <p>Layer B (method mixins on LC-translated TC4 classes) does not reach its
 * targets (probe E2, positive control fired), so nothing here depends on it.
 * Known gaps, kept explicit: scanned string keys have no established
 * correspondence to modern scanned entries (only {@code thaumaturge:scanned/}
 * ids convert, the rest are logged once and ignored); warp absolute-value
 * puts are ignored (design table); a pre-existing {@code .thaum} loaded by
 * TC4 would still feed put-conversion for research/aspects, so discarding
 * TC4-only progress from old worlds is not yet guaranteed for those two
 * (measured current-environment files carry {@code RESEARCH=[]}).
 */
final class Tc4StateOverride {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private static boolean installed;

    private Tc4StateOverride() {}

    /** Idempotent; safe to call before TC4 is present (retries on later calls). */
    static synchronized void install() {
        if (installed) return;
        try {
            Object knowledge = playerKnowledge();
            if (knowledge == null) return;
            swap(knowledge, "researchCompleted", new ResearchCompletedMap());
            swap(knowledge, "aspectsDiscovered", new AspectsDiscoveredMap());
            swap(knowledge, "objectsScanned", new ScannedMap("objectsScanned"));
            swap(knowledge, "entitiesScanned", new ScannedMap("entitiesScanned"));
            swap(knowledge, "phenomenaScanned", new ScannedMap("phenomenaScanned"));
            swap(knowledge, "warpCount", new WarpMap("warpCount", null));
            swap(knowledge, "warp", new WarpMap("warp", WarpType.NORMAL));
            swap(knowledge, "warpSticky", new WarpMap("warpSticky", WarpType.PERMANENT));
            swap(knowledge, "warpTemp", new WarpMap("warpTemp", WarpType.TEMPORARY));
            installed = true;
            LOG.info("TC4 PlayerKnowledge maps replaced (layer A state override)");
        } catch (Throwable t) {
            LOG.warn("TC4 layer A state override install failed; TC4 maps left as-is", t);
        }
    }

    static boolean installed() {
        return installed;
    }

    private static Object playerKnowledge() throws Exception {
        Class<?> thaumcraft = Tc4.cls("thaumcraft.common.Thaumcraft");
        if (thaumcraft == null) return null;
        Object proxy = field(thaumcraft, "proxy").get(null);
        return proxy == null ? null : field(proxy.getClass(), "playerKnowledge").get(proxy);
    }

    private static void swap(Object knowledge, String name, Map<String, ?> replacement) throws Exception {
        Field f = field(knowledge.getClass(), name);
        Object old = f.get(knowledge);
        if (old != null && old.getClass().getEnclosingClass() == Tc4StateOverride.class) return;
        f.set(knowledge, replacement);
        LOG.info("TC4 PlayerKnowledge.{} replaced (old size {})", name,
                old instanceof Map<?, ?> m ? m.size() : -1);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> k = type; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    private static ServerPlayer player(Object username) {
        return username instanceof String name ? Tc4Handler.serverPlayer(name) : null;
    }

    private static List<ServerPlayer> onlinePlayers() {
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        return server == null ? List.of() : server.getPlayerList().getPlayers();
    }

    // ---------------------------------------------------------------- research

    /**
     * TC4 keys whose modern entry is completed for this player, sorted.
     *
     * <p>The research map is many-to-one (29 modern entries cover 98 TC4 keys;
     * e.g. BASICTHAUMATURGY, CAP_iron and ROD_wood all map to
     * {@code thaumaturge:base_auromancy}). TC4's own list held every completed
     * TC4 key, and {@code contains} already answers true for every sibling key
     * of a completed modern entry, so enumeration lists all of them too:
     * picking one representative key would make enumeration, size and
     * {@code contains} disagree with each other.
     */
    private static List<String> completedKeys(ServerPlayer player) {
        PlayerResearch research = PlayerResearchAccess.of(player);
        if (research == null) return List.of();
        Set<ResourceLocation> completed = new HashSet<>();
        for (ResourceLocation id : research.knownEntries()) {
            if (research.hasCompleted(id)) completed.add(id);
        }
        Set<String> out = new LinkedHashSet<>();
        Mappings.RESEARCH_MAP.forEach((key, id) -> {
            if (completed.contains(id)) out.add(key);
        });
        Mappings.GENERATED_IDS.forEach((key, id) -> {
            if (completed.contains(id)) out.add(key);
        });
        List<String> sorted = new ArrayList<>(out);
        sorted.sort(null);
        return sorted;
    }

    /** Every TC4 key that maps to the same modern entry as {@code key}, sorted. */
    private static List<String> siblingKeys(String key) {
        ResourceLocation id = Mappings.resolveResearch(key);
        Set<String> out = new LinkedHashSet<>();
        out.add(key);
        if (id != null) {
            Mappings.RESEARCH_MAP.forEach((k, v) -> {
                if (id.equals(v)) out.add(k);
            });
            Mappings.GENERATED_IDS.forEach((k, v) -> {
                if (id.equals(v)) out.add(k);
            });
        }
        List<String> sorted = new ArrayList<>(out);
        sorted.sort(null);
        return sorted;
    }

    private static boolean convertCompletion(ServerPlayer player, String key) {
        if (player == null || key == null) {
            Mappings.logOnce("layerA:offlineCompletion:" + key,
                    "TC4 research completion {} ignored (no online player)", key);
            return false;
        }
        ResourceLocation id = Mappings.resolveResearch(key);
        if (id == null) {
            Mappings.logOnce("layerA:unmappedCompletion:" + key,
                    "TC4 research completion {} has no Thaumaturge entry; ignored", key);
            return false;
        }
        // AutoUnlock completions convert only once modern prerequisites are
        // satisfied, exactly as the former login mirror gated them.
        return Tc4Handler.mirrorLegacyCompletion(player, key, id);
    }

    private static final class ResearchCompletedMap extends AbstractMap<String, ArrayList<String>> {
        @Override
        public ArrayList<String> get(Object username) {
            ServerPlayer player = player(username);
            return new CompletedList(player, player == null ? List.of() : completedKeys(player));
        }

        @Override
        public boolean containsKey(Object username) {
            return player(username) != null;
        }

        @Override
        public ArrayList<String> put(String username, ArrayList<String> keys) {
            ServerPlayer player = player(username);
            if (keys != null) {
                // Snapshot first: keys may be one of our own views.
                for (String key : new ArrayList<>(keys)) convertCompletion(player, key);
            }
            return get(username);
        }

        @Override
        public ArrayList<String> remove(Object username) {
            // Wipe protection: TC4 must not erase Thaumaturge progress.
            Mappings.logOnce("layerA:researchRemove",
                    "TC4 researchCompleted.remove ignored (Thaumaturge state is authoritative)");
            return get(username);
        }

        @Override
        public void clear() {
            Mappings.logOnce("layerA:researchClear",
                    "TC4 researchCompleted.clear ignored (Thaumaturge state is authoritative)");
        }

        @Override
        public Set<Entry<String, ArrayList<String>>> entrySet() {
            Map<String, ArrayList<String>> snapshot = new LinkedHashMap<>();
            for (ServerPlayer player : onlinePlayers()) {
                String name = player.getGameProfile().getName();
                snapshot.put(name, new CompletedList(player, completedKeys(player)));
            }
            return snapshot.entrySet();
        }
    }

    /**
     * The per-player completed list TC4 code mutates directly
     * ({@code list.add(key)} then {@code map.put(name, list)}; probe-verified
     * write path).
     *
     * <p>The snapshot is the backing store, so {@code contains}, {@code size},
     * iteration, {@code toString}, {@code equals} and {@code hashCode} all
     * describe the same contents (an earlier version extended an empty
     * {@code ArrayList} and overrode only some reads, which left
     * {@code equals}/{@code hashCode} answering for the empty backing list
     * while iteration showed the snapshot). {@code add} converts the write to
     * Thaumaturge and, on success, folds the key and its sibling keys into
     * the snapshot so the list stays self-consistent; removal is ignored
     * (wipe protection), which is the one deliberate deviation from plain
     * {@code ArrayList} behaviour.
     */
    private static final class CompletedList extends ArrayList<String> {
        private final ServerPlayer player;

        CompletedList(ServerPlayer player, List<String> snapshot) {
            super(snapshot);
            this.player = player;
        }

        @Override
        public boolean add(String key) {
            if (!convertCompletion(player, key)) return false;
            for (String sibling : siblingKeys(key)) {
                if (!super.contains(sibling)) super.add(sibling);
            }
            sort(null);
            return true;
        }

        @Override
        public void add(int index, String key) {
            add(key);
        }

        @Override
        public boolean addAll(Collection<? extends String> keys) {
            boolean changed = false;
            for (String key : new ArrayList<>(keys)) changed |= add(key);
            return changed;
        }

        @Override
        public boolean addAll(int index, Collection<? extends String> keys) {
            return addAll(keys);
        }

        @Override
        public boolean remove(Object key) {
            return false;
        }

        @Override
        public String remove(int index) {
            return get(index);
        }

        @Override
        public boolean removeAll(Collection<?> keys) {
            return false;
        }

        @Override
        public boolean retainAll(Collection<?> keys) {
            return false;
        }

        @Override
        public void clear() {
        }

        @Override
        public String set(int index, String key) {
            String previous = get(index);
            add(key);
            return previous;
        }
    }

    // ---------------------------------------------------------------- aspects

    private static Registry<IAspect> aspectRegistry(ServerPlayer player) {
        return player == null ? null
                : player.registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
    }

    private static Map<String, Integer> discoveredAspects(ServerPlayer player) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Registry<IAspect> registry = aspectRegistry(player);
        if (player == null || registry == null) return out;
        for (Holder.Reference<IAspect> holder : registry.holders().toList()) {
            if (AspectPoolAccess.isDiscovered(player, holder)) {
                String tag = Mappings.tc4Tag(holder.key().location());
                if (tag != null) out.put(tag, Math.max(1, AspectPoolAccess.amount(player, holder)));
            }
        }
        return out;
    }

    /** Map value type is TC4's AspectList, reached only as Object (no thaumcraft.* classes here). */
    private static final class AspectsDiscoveredMap extends AbstractMap<String, Object> {
        @Override
        public Object get(Object username) {
            ServerPlayer player = player(username);
            return Tc4.aspectList(player == null ? Map.of() : discoveredAspects(player));
        }

        @Override
        public boolean containsKey(Object username) {
            return player(username) != null;
        }

        @Override
        public Object put(String username, Object aspectList) {
            ServerPlayer player = player(username);
            Registry<IAspect> registry = aspectRegistry(player);
            if (player != null && registry != null) {
                for (Map.Entry<String, Integer> e : Tc4.aspectMap(aspectList).entrySet()) {
                    Holder<IAspect> holder = Mappings.holder(registry, e.getKey());
                    if (holder == null) {
                        Mappings.logOnce("layerA:unmappedAspect:" + e.getKey(),
                                "TC4 aspect {} has no Thaumaturge counterpart; ignored", e.getKey());
                        continue;
                    }
                    int delta = e.getValue() - AspectPoolAccess.amount(player, holder);
                    if (delta > 0 || !AspectPoolAccess.isDiscovered(player, holder)) {
                        AspectPoolAccess.grant(player, holder, Math.max(0, delta));
                    }
                }
            }
            return get(username);
        }

        @Override
        public Object remove(Object username) {
            Mappings.logOnce("layerA:aspectRemove",
                    "TC4 aspectsDiscovered.remove ignored (Thaumaturge state is authoritative)");
            return get(username);
        }

        @Override
        public void clear() {
            Mappings.logOnce("layerA:aspectClear",
                    "TC4 aspectsDiscovered.clear ignored (Thaumaturge state is authoritative)");
        }

        @Override
        public Set<Entry<String, Object>> entrySet() {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            for (ServerPlayer player : onlinePlayers()) {
                snapshot.put(player.getGameProfile().getName(), get(player.getGameProfile().getName()));
            }
            return snapshot.entrySet();
        }
    }

    // ---------------------------------------------------------------- scanned

    private static final class ScannedMap extends AbstractMap<String, ArrayList<String>> {
        private final String name;

        ScannedMap(String name) {
            this.name = name;
        }

        @Override
        public ArrayList<String> get(Object username) {
            ServerPlayer player = player(username);
            return new ScannedList(name, player, scannedKeys(player));
        }

        @Override
        public boolean containsKey(Object username) {
            return player(username) != null;
        }

        @Override
        public ArrayList<String> put(String username, ArrayList<String> keys) {
            ServerPlayer player = player(username);
            if (keys != null) {
                for (String key : new ArrayList<>(keys)) convertScanned(name, player, key);
            }
            return get(username);
        }

        @Override
        public ArrayList<String> remove(Object username) {
            return get(username);
        }

        @Override
        public void clear() {
        }

        @Override
        public Set<Entry<String, ArrayList<String>>> entrySet() {
            Map<String, ArrayList<String>> snapshot = new LinkedHashMap<>();
            for (ServerPlayer player : onlinePlayers()) {
                String playerName = player.getGameProfile().getName();
                snapshot.put(playerName, get(playerName));
            }
            return snapshot.entrySet();
        }
    }

    private static boolean convertScanned(String mapName, ServerPlayer player, String key) {
        if (player != null && key != null && key.startsWith("thaumaturge:scanned/")) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id != null) {
                return com.leclowndu93150.thaumaturge.content.research.ResearchManager.complete(player, id);
            }
        }
        Mappings.logOnce("layerA:unmappedScanned:" + mapName + ":" + key,
                "TC4 {} key {} has no established Thaumaturge scanned entry; ignored", mapName, key);
        return false;
    }

    /**
     * Completed {@code thaumaturge:scanned/} entry ids for this player, sorted.
     * TC4 scanned string keys have no established correspondence yet, so only
     * the modern scanned ids that {@link #convertScanned} accepts are listed;
     * that keeps enumeration and {@code contains} in agreement instead of
     * reporting size 0 for entries {@code contains} calls scanned.
     */
    private static List<String> scannedKeys(ServerPlayer player) {
        if (player == null) return List.of();
        PlayerResearch research = PlayerResearchAccess.of(player);
        if (research == null) return List.of();
        List<String> out = new ArrayList<>();
        for (ResourceLocation id : research.knownEntries()) {
            if (id.getPath().startsWith("scanned/") && research.hasCompleted(id)) {
                out.add(id.toString());
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * Snapshot-backed like {@link CompletedList}: {@code contains}, size,
     * iteration, {@code equals} and {@code hashCode} describe the same
     * contents, {@code add} converts and folds a successful write into the
     * snapshot, and removal is ignored.
     */
    private static final class ScannedList extends ArrayList<String> {
        private final String mapName;
        private final ServerPlayer player;

        ScannedList(String mapName, ServerPlayer player, List<String> snapshot) {
            super(snapshot);
            this.mapName = mapName;
            this.player = player;
        }

        @Override
        public boolean add(String key) {
            if (!convertScanned(mapName, player, key)) return false;
            if (!super.contains(key)) {
                super.add(key);
                sort(null);
            }
            return true;
        }

        @Override
        public void add(int index, String key) {
            add(key);
        }

        @Override
        public boolean addAll(Collection<? extends String> keys) {
            boolean changed = false;
            for (String key : new ArrayList<>(keys)) changed |= add(key);
            return changed;
        }

        @Override
        public boolean addAll(int index, Collection<? extends String> keys) {
            return addAll(keys);
        }

        @Override
        public boolean remove(Object key) {
            return false;
        }

        @Override
        public String remove(int index) {
            return get(index);
        }

        @Override
        public boolean removeAll(Collection<?> keys) {
            return false;
        }

        @Override
        public boolean retainAll(Collection<?> keys) {
            return false;
        }

        @Override
        public void clear() {
        }

        @Override
        public String set(int index, String key) {
            String previous = get(index);
            add(key);
            return previous;
        }
    }

    // ---------------------------------------------------------------- warp

    private static final class WarpMap extends AbstractMap<String, Integer> {
        private final String name;
        private final WarpType type; // null means the warp counter

        WarpMap(String name, WarpType type) {
            this.name = name;
            this.type = type;
        }

        @Override
        public Integer get(Object username) {
            ServerPlayer player = player(username);
            if (player == null) return 0;
            IPlayerWarp warp = WarpHelper.getWarp(player);
            if (warp == null) return 0;
            return type == null ? warp.getCounter() : warp.get(type);
        }

        @Override
        public boolean containsKey(Object username) {
            return player(username) != null;
        }

        @Override
        public Integer put(String username, Integer value) {
            // Absolute-value puts are ignored (design write table): warp
            // changes arrive as deltas through Tc4Handler.addWarp, which
            // already converts to WarpHelper before delegating to TC4.
            Mappings.logOnce("layerA:warpPut:" + name,
                    "TC4 {}.put absolute value ignored (warp deltas convert via WarpHelper)", name);
            return get(username);
        }

        @Override
        public Integer remove(Object username) {
            return get(username);
        }

        @Override
        public void clear() {
        }

        @Override
        public Set<Entry<String, Integer>> entrySet() {
            Map<String, Integer> snapshot = new LinkedHashMap<>();
            for (ServerPlayer player : onlinePlayers()) {
                String playerName = player.getGameProfile().getName();
                snapshot.put(playerName, get(playerName));
            }
            return snapshot.entrySet();
        }
    }
}
