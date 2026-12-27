package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCapabilities;
import com.leclowndu93150.thaumaturge.api.essentia.IAspectQuery;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaConduit;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaStorage;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyCapabilities;

/**
 * Exposes real TC6 essentia tiles to Thaumaturge, mirroring {@link LegacyEssentia} for
 * TC4: 1.12.2 {@code IEssentiaTransport} tiles as conduits, {@code IAspectContainer}
 * tiles as conduits, storages and aspect queries. Without this, Thaumaturge tubes and
 * jars cannot exchange essentia with TC6 jars/tubes/smelters even though the aspects
 * themselves are converted. TC6 types are reached reflectively.
 */
final class LegacyEssentia6 {
    private LegacyEssentia6() {}

    static void register(LegacyCapabilities caps) {
        caps.forAnyTile(EssentiaCapabilities.CONDUIT, (tile, side, host) -> {
            if (isTc6(tile, "thaumcraft.api.aspects.IEssentiaTransport")) {
                return new TransportConduit(tile, host);
            }
            if (!isCrucible(tile) && isTc6(tile, "thaumcraft.api.aspects.IAspectContainer")) {
                return new ContainerConduit(tile, host);
            }
            return null;
        });
        caps.forAnyTile(EssentiaCapabilities.STORAGE, (tile, side, host) ->
                !isCrucible(tile) && isTc6(tile, "thaumcraft.api.aspects.IAspectContainer")
                        ? new ContainerStorage(tile, host) : null);
        caps.forAnyTile(EssentiaCapabilities.ASPECT_QUERY, (tile, side, host) ->
                !isCrucible(tile) && isTc6(tile, "thaumcraft.api.aspects.IAspectContainer")
                        ? new ContainerQuery(tile, host) : null);
    }


    /** Version-strict TC6 instanceof (LegacyAccess.isInstance can resolve to the TC4 class). */
    private static boolean isTc6(Object tile, String className) {
        Class<?> cls = Tc6.cls(className);
        return cls != null && cls.isInstance(tile);
    }

    private static int containedAmount(Object tile, Holder<IAspect> aspect) {
        if (aspect == null) return 0;
        String tag = aspect.value().tag().equals("praemunio") ? "tutamen" : aspect.value().tag();
        int total = 0;
        for (Tc6.AspectAmount e : Tc6.aspectAmounts(LegacyAccess.invoke(tile, "getAspects"))) {
            if (e.tag().equals(tag)) total += Math.max(0, e.amount());
        }
        return total;
    }

    private static Object facing(Direction side) {
        if (side == null) return null;
        try {
            Class<?> cls = Tc6.cls("net.minecraft.util.EnumFacing");
            return LegacyAccess.invokeStatic(cls, "valueOf", side.name());
        } catch (Throwable t) {
            return null;
        }
    }

    private static Registry<IAspect> registry(BlockEntity host) {
        return host == null || host.getLevel() == null
                ? null
                : host.getLevel().registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
    }

    private static Holder<IAspect> holder(BlockEntity host, Object aspect) {
        if (aspect == null) return null;
        Object tag = LegacyAccess.invoke(aspect, "getTag");
        if (!(tag instanceof String s)) return null;
        ResourceLocation id = Mappings6.aspectId6(s);
        Registry<IAspect> registry = registry(host);
        if (id == null || registry == null) return null;
        return registry.getHolder(ResourceKey.create(IAspect.REGISTRY_KEY, id)).orElse(null);
    }

    private static Holder<IAspect> holder(BlockEntity host, String tag) {
        ResourceLocation id = Mappings6.aspectId6(tag);
        Registry<IAspect> registry = registry(host);
        if (id == null || registry == null) return null;
        return registry.getHolder(ResourceKey.create(IAspect.REGISTRY_KEY, id)).orElse(null);
    }

    private static Object aspect(Holder<IAspect> holder) {
        if (holder == null) return null;
        String tag = holder.unwrapKey().map(k -> k.location().getPath()).orElse(null);
        if (tag == null) return null;
        if (tag.equals("praemunio")) tag = "tutamen";
        try {
            Class<?> cls = Tc6.cls("thaumcraft.api.aspects.Aspect");
            return LegacyAccess.invokeStatic(cls, "getAspect", tag);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Map<String, Integer> positiveAmounts(Object tile) {
        Map<String, Integer> out = new TreeMap<>();
        for (Tc6.AspectAmount e : Tc6.aspectAmounts(LegacyAccess.invoke(tile, "getAspects"))) {
            if (e.amount() > 0) out.merge(e.tag(), e.amount(), Integer::sum);
        }
        return out;
    }

    private static int totalHeld(Object tile) {
        int total = 0;
        for (int amount : positiveAmounts(tile).values()) total += amount;
        return total;
    }

    /** First positive entry in tag order; heldAspect/heldAmount both read this. */
    private static Map.Entry<String, Integer> heldEntry(Object tile) {
        Map<String, Integer> amounts = positiveAmounts(tile);
        return amounts.isEmpty() ? null : amounts.entrySet().iterator().next();
    }

    private static boolean hasSimpleName(Object tile, String simpleName) {
        for (Class<?> cls = tile == null ? null : tile.getClass(); cls != null; cls = cls.getSuperclass()) {
            if (cls.getSimpleName().equals(simpleName)) return true;
        }
        return false;
    }

    /**
     * The original crucible is an IAspectContainer stub: doesContainerAccept
     * is true but addToContainer does nothing and reports leftover 0, so
     * exposing it as storage/conduit makes inserted essentia vanish. It is
     * not an essentia sink in the original, so do not expose it at all.
     */
    private static boolean isCrucible(Object tile) {
        return hasSimpleName(tile, "TileCrucible");
    }

    /**
     * Best-effort essentia capacity, or -1 when unknown (guest4 patch
     * 0my22a0as + CAPACITY probe 0my2l07n64). IAspectContainer /
     * IEssentiaTransport expose no capacity, so probe the field/method
     * names jar-like tiles carry (TC4 jar/alembic maxAmount, TC6 jar
     * static CAPACITY=250, TC6 alembic maxAmount).
     */
    private static int capacity(Object tile) {
        for (String field : new String[] {"maxAmount", "CAPACITY", "capacity", "maxEssentia", "essentiaCapacity"}) {
            try {
                Object value = LegacyAccess.getField(tile, field);
                if (value instanceof Number n && n.intValue() > 0) return n.intValue();
            } catch (Throwable ignored) {
            }
        }
        for (String method : new String[] {"getMaxAmount", "getCapacity", "getEssentiaCapacity", "getMaxEssentia"}) {
            try {
                Object value = LegacyAccess.invoke(tile, method);
                if (value instanceof Number n && n.intValue() > 0) return n.intValue();
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    /**
     * How much a simulate insert may promise: free capacity when known,
     * otherwise 0 (real insert unchanged). The void jar is the original
     * exception: it accepts everything and voids the excess, and its real
     * insert reports the full amount, so simulate matches it.
     */
    private static int simulateRoom(Object tile, int heldTotal, int amount) {
        if (hasSimpleName(tile, "TileJarFillableVoid")) return amount;
        int capacity = capacity(tile);
        return capacity < 0 ? 0 : Math.min(amount, Math.max(0, capacity - Math.max(0, heldTotal)));
    }

    /**
     * Single-aspect tiles (jar/alembic) carry an aspect field (and alembics
     * an aspectFilter); doesContainerAccept alone does not reject a
     * different aspect there, but the real insert does, so a simulate must
     * not promise it. Tiles without those fields (multi-aspect reservoirs
     * etc.) are left to doesContainerAccept.
     */
    private static boolean acceptsAspect(Object tile, Holder<IAspect> aspect) {
        if (aspect == null) return false;
        String requested = aspect.value().tag().equals("praemunio") ? "tutamen" : aspect.value().tag();
        for (String field : new String[] {"aspect", "aspectFilter"}) {
            try {
                Object value = LegacyAccess.getField(tile, field);
                if (value == null) continue;
                Object tag = LegacyAccess.invoke(value, "getTag");
                if (tag instanceof String t && !t.equals(requested)) return false;
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    private static int intResult(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static boolean boolResult(Object value) {
        return value instanceof Boolean b && b;
    }

    /** TC6 IEssentiaTransport as a Thaumaturge conduit (through the deprecated transport bridge). */
    @SuppressWarnings({"deprecation", "removal"})
    private static final class TransportConduit implements com.leclowndu93150.thaumaturge.api.essentia.IEssentiaTransport {
        private final Object tile;
        private final BlockEntity host;

        TransportConduit(Object tile, BlockEntity host) {
            this.tile = tile;
            this.host = host;
        }

        @Override
        public int addEssentia(Holder<IAspect> type, int count, Direction side) {
            Object aspect = aspect(type);
            return aspect == null || count <= 0 ? 0
                    : intResult(LegacyAccess.invoke(tile, "addEssentia", aspect, count, facing(side)));
        }

        @Override
        public int takeEssentia(Holder<IAspect> type, int count, Direction side) {
            Object aspect = aspect(type);
            return aspect == null || count <= 0 ? 0
                    : intResult(LegacyAccess.invoke(tile, "takeEssentia", aspect, count, facing(side)));
        }

        @Override
        public int addEssentia(Holder<IAspect> type, int count, Direction side, boolean simulate) {
            if (!simulate) return addEssentia(type, count, side);
            if (count <= 0) return 0;
            return Math.min(count, spaceFor(type, side));
        }

        @Override
        public int spaceFor(Holder<IAspect> type, Direction side) {
            if (type == null || !canInputFrom(side)) return 0;
            Holder<IAspect> held = getEssentiaType(side);
            if (held != null && !held.equals(type)) return 0;
            return simulateRoom(tile, getEssentiaAmount(side), Integer.MAX_VALUE);
        }

        @Override
        public Holder<IAspect> getEssentiaType(Direction side) {
            return holder(host, LegacyAccess.invoke(tile, "getEssentiaType", facing(side)));
        }

        @Override
        public int getEssentiaAmount(Direction side) {
            return Math.max(0, intResult(LegacyAccess.invoke(tile, "getEssentiaAmount", facing(side))));
        }

        @Override
        public void setSuction(Holder<IAspect> type, int count) {
            LegacyAccess.invoke(tile, "setSuction", aspect(type), count);
        }

        @Override
        public Holder<IAspect> getSuctionType(Direction side) {
            return holder(host, LegacyAccess.invoke(tile, "getSuctionType", facing(side)));
        }

        @Override
        public int getSuctionAmount(Direction side) {
            return Math.max(0, intResult(LegacyAccess.invoke(tile, "getSuctionAmount", facing(side))));
        }

        @Override
        public int getMinimumSuction() {
            return Math.max(0, intResult(LegacyAccess.invoke(tile, "getMinimumSuction")));
        }

        @Override
        public boolean canOutputTo(Direction side) {
            return boolResult(LegacyAccess.invoke(tile, "canOutputTo", facing(side)));
        }

        @Override
        public boolean canInputFrom(Direction side) {
            return boolResult(LegacyAccess.invoke(tile, "canInputFrom", facing(side)));
        }

        @Override
        public boolean isConnectable(Direction side) {
            return boolResult(LegacyAccess.invoke(tile, "isConnectable", facing(side)));
        }
    }

    /** TC6 IAspectContainer as a conduit: accepts what the container accepts, releases what it holds. */
    private static final class ContainerConduit implements IEssentiaConduit {
        private final Object tile;
        private final BlockEntity host;

        ContainerConduit(Object tile, BlockEntity host) {
            this.tile = tile;
            this.host = host;
        }

        @Override
        public int insert(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
            Object tc6 = aspect(aspect);
            if (tc6 == null || amount <= 0 || !boolResult(LegacyAccess.invoke(tile, "doesContainerAccept", tc6))) return 0;
            if (simulate) return acceptsAspect(tile, aspect) ? simulateRoom(tile, totalHeld(tile), amount) : 0;
            int leftover = intResult(LegacyAccess.invoke(tile, "addToContainer", tc6, amount));
            return Math.min(amount, Math.max(0, amount - leftover));
        }

        @Override
        public int roomFor(Holder<IAspect> aspect, Direction side) {
            Object tc6 = aspect(aspect);
            if (tc6 == null || !boolResult(LegacyAccess.invoke(tile, "doesContainerAccept", tc6))) return 0;
            return acceptsAspect(tile, aspect) ? simulateRoom(tile, totalHeld(tile), Integer.MAX_VALUE) : 0;
        }

        @Override
        public int extract(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
            Object tc6 = aspect(aspect);
            if (tc6 == null || amount <= 0) return 0;
            // containerContains has an AspectList overload; read the amount from getAspects instead.
            int take = Math.min(amount, containedAmount(tile, aspect));
            if (take <= 0) return 0;
            if (simulate) return take;
            return boolResult(LegacyAccess.invoke(tile, "takeFromContainer", tc6, take)) ? take : 0;
        }

        @Override
        public Holder<IAspect> heldAspect(Direction side) {
            Map.Entry<String, Integer> held = heldEntry(tile);
            return held == null ? null : holder(host, held.getKey());
        }

        @Override
        public int heldAmount(Direction side) {
            Map.Entry<String, Integer> held = heldEntry(tile);
            if (held == null || holder(host, held.getKey()) == null) return 0;
            return held.getValue();
        }

        @Override
        public com.leclowndu93150.thaumaturge.api.essentia.EssentiaPull pull(Direction side) {
            return com.leclowndu93150.thaumaturge.api.essentia.EssentiaPull.any(32);
        }

        @Override
        public int pullThreshold() {
            return 0;
        }

        @Override
        public boolean releasesOn(Direction side) {
            return true;
        }

        @Override
        public boolean receivesOn(Direction side) {
            return true;
        }

        @Override
        public boolean connectsOn(Direction side) {
            return true;
        }
    }

    private static final class ContainerStorage implements IEssentiaStorage {
        private static final AtomicLong REVISION = new AtomicLong();
        private final Object tile;
        private final BlockEntity host;

        ContainerStorage(Object tile, BlockEntity host) {
            this.tile = tile;
            this.host = host;
        }

        @Override
        public AspectList contents() {
            REVISION.incrementAndGet();
            AspectList out = AspectList.EMPTY;
            for (Tc6.AspectAmount amount : Tc6.aspectAmounts(LegacyAccess.invoke(tile, "getAspects"))) {
                Holder<IAspect> holder = holder(host, amount.tag());
                if (holder != null && amount.amount() > 0) out = out.add(holder, amount.amount());
            }
            return out;
        }

        @Override
        public int insert(Holder<IAspect> aspect, int amount, boolean simulate) {
            Object tc6 = aspect(aspect);
            if (tc6 == null || amount <= 0 || !boolResult(LegacyAccess.invoke(tile, "doesContainerAccept", tc6))) return 0;
            if (simulate) return acceptsAspect(tile, aspect) ? simulateRoom(tile, totalHeld(tile), amount) : 0;
            int leftover = intResult(LegacyAccess.invoke(tile, "addToContainer", tc6, amount));
            int added = Math.min(amount, Math.max(0, amount - leftover));
            if (added > 0) REVISION.incrementAndGet();
            return added;
        }

        @Override
        public int extract(Holder<IAspect> aspect, int amount, boolean simulate) {
            Object tc6 = aspect(aspect);
            if (tc6 == null || amount <= 0) return 0;
            // containerContains has an AspectList overload; read the amount from getAspects instead.
            int take = Math.min(amount, containedAmount(tile, aspect));
            if (take <= 0) return 0;
            if (simulate) return take;
            boolean done = boolResult(LegacyAccess.invoke(tile, "takeFromContainer", tc6, take));
            if (done) REVISION.incrementAndGet();
            return done ? take : 0;
        }

        @Override
        public long contentRevision() {
            return REVISION.get();
        }
    }

    private static final class ContainerQuery implements IAspectQuery {
        private final Object tile;
        private final BlockEntity host;

        ContainerQuery(Object tile, BlockEntity host) {
            this.tile = tile;
            this.host = host;
        }

        @Override
        public AspectList queryAspects() {
            AspectList out = AspectList.EMPTY;
            for (Tc6.AspectAmount amount : Tc6.aspectAmounts(LegacyAccess.invoke(tile, "getAspects"))) {
                Holder<IAspect> holder = holder(host, amount.tag());
                if (holder != null) out = out.add(holder, 1);
            }
            return out;
        }
    }
}
