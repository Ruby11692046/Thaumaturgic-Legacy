package thaumaturgic_legacy6;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Thaumostatic Girdle registration, integrated into Thaumaturgic Legacy
 * (guest2, 2026-12-21) from guest4 patch v2. The standalone @Mod harness
 * is dropped; Legacy's constructor calls {@link #register(IEventBus)}.
 * Item namespace stays thaumaturgic_legacy6 per eldest review, so the
 * item is thaumaturgic_legacy6:thaumostatic_girdle and core_map maps
 * thaumcraft:itemgirdlehover to it. Research gating stays on
 * thaumaturge:thaumostatic_harness (research_map HOVERGIRDLE).
 */
public final class GirdleRegistration {

    public static final String ITEM_NAMESPACE = "thaumaturgic_legacy6";

    public static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(ITEM_NAMESPACE);

    public static final DeferredItem<ThaumostaticGirdleItem> THAUMOSTATIC_GIRDLE =
            ITEMS.register("thaumostatic_girdle", ThaumostaticGirdleItem::new);

    private GirdleRegistration() {
    }

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener(GirdleRegistration::onBuildTabContents);
        NeoForge.EVENT_BUS.addListener(GirdleEvents::onPlayerLoggedOut);
    }

    private static void onBuildTabContents(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().location().equals(
                ResourceLocation.withDefaultNamespace("tools_and_utilities"))) {
            event.accept(THAUMOSTATIC_GIRDLE.get());
        }
    }
}
