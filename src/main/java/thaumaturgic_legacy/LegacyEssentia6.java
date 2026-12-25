package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCapabilities;
import com.leclowndu93150.thaumaturge.api.essentia.IAspectQuery;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaConduit;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaStorage;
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
            if (isTc6(tile, "thaumcraft.api.aspects.IAspectContainer")) {
                return new ContainerConduit(tile, host);
            }
            return null;
        });
        caps.forAnyTile(EssentiaCapabilities.STORAGE, (tile, side, host) ->
                isTc6(tile, "thaumcraft.api.aspects.IAspectContainer")
                        ? new ContainerStorage(tile, host) : null);
        caps.forAnyTile(EssentiaCapabilities.ASPECT_QUERY, (tile, side, host) ->
                isTc6(tile, "thaumcraft.api.aspects.IAspectContainer")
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

    private static int intResult(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static boolean boolResult(Object value) {
        return value instanceof Boolean b && b;
    }

    /** TC6 IEssentiaTransport as a Thaumaturge conduit (through the deprecated transport bridge). */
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
            if (count <= 0 || !canInputFrom(side)) return 0;
            Holder<IAspect> held = getEssentiaType(side);
            return held == null || held.equals(type) ? count : 0;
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
            if (simulate) return amount;
            int leftover = intResult(LegacyAccess.invoke(tile, "addToContainer", tc6, amount));
            return Math.max(0, amount - leftover);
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
            for (Tc6.AspectAmount amount : Tc6.aspectAmounts(LegacyAccess.invoke(tile, "getAspects"))) {
                if (amount.amount() > 0) return holder(host, amount.tag());
            }
            return null;
        }

        @Override
        public int heldAmount(Direction side) {
            int total = 0;
            for (Tc6.AspectAmount amount : Tc6.aspectAmounts(LegacyAccess.invoke(tile, "getAspects"))) {
                total += Math.max(0, amount.amount());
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
            if (simulate) return amount;
            int leftover = intResult(LegacyAccess.invoke(tile, "addToContainer", tc6, amount));
            int added = Math.max(0, amount - leftover);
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
