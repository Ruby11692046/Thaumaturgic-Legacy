package thaumaturgic_legacy.trunk.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import thaumaturgic_legacy.ThaumaturgicLegacyMod;
import thaumaturgic_legacy.trunk.TrunkRegistration;

/** Client-only registration for the Traveling Trunk renderer/screen. */
@EventBusSubscriber(value = Dist.CLIENT, modid = ThaumaturgicLegacyMod.MOD_ID,
        bus = EventBusSubscriber.Bus.MOD)
public final class TrunkClient {

    private TrunkClient() {}

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(
                TrunkRegistration.TRAVELING_TRUNK.get(), TravelingTrunkRenderer::new);
    }

    @SubscribeEvent
    public static void onRegisterLayerDefinitions(
            EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(TravelingTrunkRenderer.LAYER,
                TravelingTrunkRenderer.TrunkModel::createBodyLayer);
    }

    @SubscribeEvent
    public static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(TrunkRegistration.TRUNK_MENU.get(), TravelingTrunkScreen::new);
    }
}
