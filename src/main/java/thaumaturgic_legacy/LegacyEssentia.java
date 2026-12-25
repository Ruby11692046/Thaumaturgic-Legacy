package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCapabilities;
import com.leclowndu93150.thaumaturge.api.essentia.IAspectQuery;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaConduit;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaStorage;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyCapabilities;

/**
 * Exposes real TC4 essentia tiles to Thaumaturge: {@code IEssentiaTransport}
 * tiles as essentia conduits, {@code IAspectContainer} tiles as conduits,
 * storages and aspect queries. TC4 types are reached reflectively
 * ({@link LegacyAccess#isInstance} + reflective calls); the bridge jar holds
 * no thaumcraft.* classes.
 */
final class LegacyEssentia {
    private LegacyEssentia() {}

    static void register(LegacyCapabilities caps) {
        caps.forAnyTile(EssentiaCapabilities.CONDUIT, (tile, side, host) -> {
            if (LegacyAccess.isInstance(tile, "thaumcraft.api.aspects.IEssentiaTransport")) {
                return new TransportConduit(tile, host);
            }
            if (LegacyAccess.isInstance(tile, "thaumcraft.api.aspects.IAspectContainer")) {
                return new ContainerConduit(tile, host);
            }
            return null;
        });
        caps.forAnyTile(EssentiaCapabilities.STORAGE, (tile, side, host) ->
                LegacyAccess.isInstance(tile, "thaumcraft.api.aspects.IAspectContainer")
                        ? new ContainerStorage(tile, host) : null);
        caps.forAnyTile(EssentiaCapabilities.ASPECT_QUERY, (tile, side, host) ->
                LegacyAccess.isInstance(tile, "thaumcraft.api.aspects.IAspectContainer")
                        ? new ContainerQuery(tile, host) : null);
    }

    private static ForgeDirection forge(Direction side) {
        if (side == null) return ForgeDirection.UNKNOWN;
        return switch (side) {
            case DOWN -> ForgeDirection.DOWN;
            case UP -> ForgeDirection.UP;
            case NORTH -> ForgeDirection.NORTH;
            case SOUTH -> ForgeDirection.SOUTH;
            case WEST -> ForgeDirection.WEST;
            case EAST -> ForgeDirection.EAST;
        };
    }

    private static Registry<IAspect> registry(BlockEntity host) {
        return host == null || host.getLevel() == null
                ? null
                : host.getLevel().registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
    }

    private static Holder<IAspect> holder(BlockEntity host, Object aspect) {
        String tag = Tc4.aspectTag(aspect);
        return tag == null ? null : Mappings.holder(registry(host), tag);
    }

    private static Object aspect(Holder<IAspect> holder) {
        return holder == null ? null : Tc4.mirrorAspect(holder.value());
    }

    private static int containedAmount(Object tile, Holder<IAspect> aspect) {
        if (aspect == null) return 0;
        String tag = aspect.value().tag().equals("praemunio") ? "tutamen" : aspect.value().tag();
        int total = 0;
        for (Map.Entry<String, Integer> e : Tc4.aspectMap(LegacyAccess.invoke(tile, "getAspects")).entrySet()) {
            if (e.getKey().equals(tag)) total += Math.max(0, e.getValue());
        }
        return total;
    }

    private static int intResult(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static boolean boolResult(Object value) {
        return value instanceof Boolean b && b;
    }

    /** TC4 IEssentiaTransport as a Thaumaturge conduit (through the deprecated transport bridge). */
    @SuppressWarnings("deprecation")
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
                    : intResult(LegacyAccess.invoke(tile, "addEssentia", aspect, count, forge(side)));
        }

        @Override
        public int takeEssentia(Holder<IAspect> type, int count, Direction side) {
            Object aspect = aspect(type);
            return aspect == null || count <= 0 ? 0
                    : intResult(LegacyAccess.invoke(tile, "takeEssentia", aspect, count, forge(side)));
        }

        @Override
        public int addEssentia(Holder<IAspect> type, int count, Direction side, boolean simulate) {
            if (!simulate) return addEssentia(type, count, side);
            if (count <= 0 || !canInputFrom(side)) return 0;
            Holder<IAspect> held = getEssentiaType(side);
            return held == null || held.equals(type) ? count : 0;
        }

        @Override
        public Holder<IAspect> getEssentiaType(Direction side) {
            return holder(host, LegacyAccess.invoke(tile, "getEssentiaType", forge(side)));
        }

        @Override
        public int getEssentiaAmount(Direction side) {
            return Math.max(0, intResult(LegacyAccess.invoke(tile, "getEssentiaAmount", forge(side))));
        }

        @Override
        public void setSuction(Holder<IAspect> type, int count) {
            LegacyAccess.invoke(tile, "setSuction", aspect(type), count);
        }

        @Override
        public Holder<IAspect> getSuctionType(Direction side) {
            return holder(host, LegacyAccess.invoke(tile, "getSuctionType", forge(side)));
        }

        @Override
        public int getSuctionAmount(Direction side) {
            return Math.max(0, intResult(LegacyAccess.invoke(tile, "getSuctionAmount", forge(side))));
        }

        @Override
        public int getMinimumSuction() {
            return Math.max(0, intResult(LegacyAccess.invoke(tile, "getMinimumSuction")));
        }

        @Override
        public boolean canOutputTo(Direction side) {
            return boolResult(LegacyAccess.invoke(tile, "canOutputTo", forge(side)));
        }

        @Override
        public boolean canInputFrom(Direction side) {
            return boolResult(LegacyAccess.invoke(tile, "canInputFrom", forge(side)));
        }

        @Override
        public boolean isConnectable(Direction side) {
            return boolResult(LegacyAccess.invoke(tile, "isConnectable", forge(side)));
        }
    }

    /** TC4 IAspectContainer as a conduit: accepts what the container accepts, releases what it holds. */
    private static final class ContainerConduit implements IEssentiaConduit {
        private final Object tile;
        private final BlockEntity host;

        ContainerConduit(Object tile, BlockEntity host) {
            this.tile = tile;
            this.host = host;
        }

        @Override
        public int insert(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
            Object tc4 = aspect(aspect);
            if (tc4 == null || amount <= 0 || !boolResult(LegacyAccess.invoke(tile, "doesContainerAccept", tc4))) return 0;
            if (simulate) return amount;
            int leftover = intResult(LegacyAccess.invoke(tile, "addToContainer", tc4, amount));
            return Math.max(0, amount - leftover);
        }

        @Override
        public int extract(Holder<IAspect> aspect, int amount, Direction side, boolean simulate) {
            Object tc4 = aspect(aspect);
            if (tc4 == null || amount <= 0) return 0;
            // containerContains has an AspectList overload; read the amount from getAspects instead.
            int take = Math.min(amount, containedAmount(tile, aspect));
            if (take <= 0) return 0;
            if (simulate) return take;
            return boolResult(LegacyAccess.invoke(tile, "takeFromContainer", tc4, take)) ? take : 0;
        }

        @Override
        public Holder<IAspect> heldAspect(Direction side) {
            for (Map.Entry<String, Integer> e : Tc4.aspectMap(LegacyAccess.invoke(tile, "getAspects")).entrySet()) {
                if (e.getValue() > 0) return Mappings.holder(registry(host), e.getKey());
            }
            return null;
        }

        @Override
        public int heldAmount(Direction side) {
            int total = 0;
            for (int amount : Tc4.aspectMap(LegacyAccess.invoke(tile, "getAspects")).values()) {
                total += Math.max(0, amount);
            }
            return total;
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
            for (Map.Entry<String, Integer> e : Tc4.aspectMap(LegacyAccess.invoke(tile, "getAspects")).entrySet()) {
                Holder<IAspect> holder = Mappings.holder(registry(host), e.getKey());
                if (holder != null && e.getValue() > 0) out = out.add(holder, e.getValue());
            }
            return out;
        }

        @Override
        public int insert(Holder<IAspect> aspect, int amount, boolean simulate) {
            Object tc4 = aspect(aspect);
            if (tc4 == null || amount <= 0 || !boolResult(LegacyAccess.invoke(tile, "doesContainerAccept", tc4))) return 0;
            if (simulate) return amount;
            int leftover = intResult(LegacyAccess.invoke(tile, "addToContainer", tc4, amount));
            int added = Math.max(0, amount - leftover);
            if (added > 0) REVISION.incrementAndGet();
            return added;
        }

        @Override
        public int extract(Holder<IAspect> aspect, int amount, boolean simulate) {
            Object tc4 = aspect(aspect);
            if (tc4 == null || amount <= 0) return 0;
            // containerContains has an AspectList overload; read the amount from getAspects instead.
            int take = Math.min(amount, containedAmount(tile, aspect));
            if (take <= 0) return 0;
            if (simulate) return take;
            boolean done = boolResult(LegacyAccess.invoke(tile, "takeFromContainer", tc4, take));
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
            for (String tag : Tc4.aspectMap(LegacyAccess.invoke(tile, "getAspects")).keySet()) {
                Holder<IAspect> holder = Mappings.holder(registry(host), tag);
                if (holder != null) out = out.add(holder, 1);
            }
            return out;
        }
    }
}
