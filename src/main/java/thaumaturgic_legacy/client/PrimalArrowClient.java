package thaumaturgic_legacy.client;

import net.minecraft.client.renderer.entity.ArrowRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import thaumaturgic_legacy.PrimalArrowEntity;
import thaumaturgic_legacy.PrimalArrows;
import thaumaturgic_legacy.ThaumaturgicLegacyMod;

/**
 * Client-only renderer registration for the primal arrow entity.
 *
 * <p>The entity type is registered conditionally (TC4 present only) from
 * {@code Harvester.onLegacyRegistered()} while registries are still open, which is before
 * {@link EntityRenderersEvent.RegisterRenderers} fires during Minecraft construction.
 * When TC4 is absent the entity type is null and nothing is registered, matching the
 * conditional entity registration. Without this registration the entity renderer is
 * null and shooting a primal arrow crashes in
 * {@code EntityRenderDispatcher.shouldRender}.</p>
 */
@EventBusSubscriber(value = Dist.CLIENT, modid = ThaumaturgicLegacyMod.MOD_ID,
        bus = EventBusSubscriber.Bus.MOD)
public final class PrimalArrowClient {

    private PrimalArrowClient() {}

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        EntityType<PrimalArrowEntity> type = PrimalArrows.primalArrowEntityType();
        if (type == null) return; // TC4 absent: entity itself is not registered either
        event.registerEntityRenderer(type, PrimalArrowRenderer::new);
    }

    /** Vanilla arrow geometry and texture; no Legacy-original asset. */
    static final class PrimalArrowRenderer extends ArrowRenderer<PrimalArrowEntity> {
        private static final ResourceLocation TEXTURE =
                ResourceLocation.withDefaultNamespace("textures/entity/projectiles/arrow.png");

        PrimalArrowRenderer(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override
        public ResourceLocation getTextureLocation(PrimalArrowEntity entity) {
            return TEXTURE;
        }
    }
}
