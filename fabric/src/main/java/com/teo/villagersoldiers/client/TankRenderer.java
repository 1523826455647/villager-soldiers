package com.teo.villagersoldiers.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.teo.villagersoldiers.entity.TankEntity;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;

/** Tank model: tracks, hull, turret, long barrel (v2.9). */
public class TankRenderer extends MobRenderer<TankEntity, TankRenderer.TankModel> {
    private static final ResourceLocation TEX =
            ResourceLocation.fromNamespaceAndPath("villagersoldiers", "textures/entity/tank.png");
    public static final ModelLayerLocation LAYER =
            new ModelLayerLocation(ResourceLocation.fromNamespaceAndPath("villagersoldiers", "tank"), "main");

    public TankRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new TankModel(ctx.bakeLayer(LAYER)), 1.4f);
    }

    @Override
    public ResourceLocation getTextureLocation(TankEntity entity) { return TEX; }

    @Override
    protected void scale(TankEntity entity, PoseStack pose, float partial) {
        pose.scale(1.15f, 1.15f, 1.15f);
    }

    public static class TankModel extends EntityModel<TankEntity> {
        private final ModelPart root;
        public TankModel(ModelPart root) { this.root = root; }

        public static LayerDefinition createBodyLayer() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = root.addOrReplaceChild("body",
                    CubeListBuilder.create(), PartPose.offset(0, 24, 0));
            // tracks
            body.addOrReplaceChild("track_l",
                    CubeListBuilder.create().texOffs(0, 46)
                            .addBox(-16, -8, -19, 6, 8, 38),
                    PartPose.ZERO);
            body.addOrReplaceChild("track_r",
                    CubeListBuilder.create().texOffs(0, 46)
                            .addBox(10, -8, -19, 6, 8, 38),
                    PartPose.ZERO);
            // hull
            body.addOrReplaceChild("hull",
                    CubeListBuilder.create().texOffs(0, 0)
                            .addBox(-14, -15, -18, 28, 9, 36),
                    PartPose.ZERO);
            // turret + barrel (front = -z)
            body.addOrReplaceChild("turret",
                    CubeListBuilder.create().texOffs(140, 0)
                            .addBox(-8, -21, -9, 16, 7, 18),
                    PartPose.ZERO);
            body.addOrReplaceChild("barrel",
                    CubeListBuilder.create().texOffs(140, 30)
                            .addBox(-1.5f, -19.5f, -30, 3, 3, 22),
                    PartPose.ZERO);
            return LayerDefinition.create(mesh, 256, 128);
        }

        @Override
        public void setupAnim(TankEntity entity, float limbSwing, float limbSwingAmount,
                              float ageInTicks, float netHeadYaw, float headPitch) {}

        @Override
        public void renderToBuffer(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer buf,
                                   int light, int overlay, int color) {
            root.render(pose, buf, light, overlay, color);
        }
    }
}
