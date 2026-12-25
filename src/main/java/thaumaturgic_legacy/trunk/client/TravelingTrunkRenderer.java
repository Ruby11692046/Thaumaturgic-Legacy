package thaumaturgic_legacy.trunk.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import thaumaturgic_legacy.ThaumaturgicLegacyMod;
import thaumaturgic_legacy.trunk.TravelingTrunkEntity;

/**
 * RenderTravelingTrunk / ModelTrunk port skeleton. TODO(texture): original
 * trunk.png / trunkangry.png are NOT used and no texture file is placed yet
 * (eldest ruling pending); the paths below will show the missing texture in
 * E2 until a non-original texture is supplied. Model geometry is a plain
 * chest-like box, unverified against ModelTrunk.
 */
public class TravelingTrunkRenderer
        extends MobRenderer<TravelingTrunkEntity, TravelingTrunkRenderer.TrunkModel> {

    public static final ModelLayerLocation LAYER = new ModelLayerLocation(
            ResourceLocation.fromNamespaceAndPath(
                    ThaumaturgicLegacyMod.MOD_ID, "traveling_trunk"), "main");

    private static final ResourceLocation TEXTURE_NORMAL = ResourceLocation.fromNamespaceAndPath(
            ThaumaturgicLegacyMod.MOD_ID, "textures/entity/traveling_trunk.png");
    private static final ResourceLocation TEXTURE_ANGRY = ResourceLocation.fromNamespaceAndPath(
            ThaumaturgicLegacyMod.MOD_ID, "textures/entity/traveling_trunk_angry.png");

    public TravelingTrunkRenderer(EntityRendererProvider.Context context) {
        super(context, new TrunkModel(context.bakeLayer(LAYER)), 0.4F);
    }

    @Override
    public ResourceLocation getTextureLocation(TravelingTrunkEntity trunk) {
        // Angry texture while Fire defence is active (anger > 0).
        return trunk.getAnger() > 0 ? TEXTURE_ANGRY : TEXTURE_NORMAL;
    }

    public static class TrunkModel extends EntityModel<TravelingTrunkEntity> {
        private final ModelPart root;
        private final ModelPart lid;

        public TrunkModel(ModelPart root) {
            this.root = root;
            this.lid = root.getChild("lid");
        }

        public static LayerDefinition createBodyLayer() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition part = mesh.getRoot();
            part.addOrReplaceChild("body",
                    CubeListBuilder.create().texOffs(0, 19)
                            .addBox(-7.0F, -10.0F, -7.0F, 14.0F, 10.0F, 14.0F),
                    PartPose.offset(0.0F, 24.0F, 0.0F));
            part.addOrReplaceChild("lid",
                    CubeListBuilder.create().texOffs(0, 0)
                            .addBox(-7.0F, -5.0F, -7.0F, 14.0F, 5.0F, 14.0F),
                    PartPose.offset(0.0F, 14.0F, 7.0F));
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        public void setupAnim(TravelingTrunkEntity trunk, float limbSwing, float limbSwingAmount,
                float ageInTicks, float netHeadYaw, float headPitch) {
            this.lid.xRot = -(float) (trunk.getLidRot() + (trunk.isOpen() ? 0.5F : 0.0F));
        }

        @Override
        public void renderToBuffer(PoseStack poseStack, VertexConsumer buffer, int packedLight,
                int packedOverlay, int color) {
            this.root.render(poseStack, buffer, packedLight, packedOverlay, color);
        }
    }
}
