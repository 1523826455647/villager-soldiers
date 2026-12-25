package com.teo.villagersoldiers.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.teo.villagersoldiers.entity.HookProjectileEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Renders the barbed grappling hook head and its sagging iron chain line back to the owner. */
public class HookProjectileRenderer extends EntityRenderer<HookProjectileEntity> {
    private static final ResourceLocation TEX =
            new ResourceLocation("villagersoldiers", "textures/entity/hook_head.png");

    public HookProjectileRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
    }

    @Override
    public ResourceLocation getTextureLocation(HookProjectileEntity entity) {
        return TEX;
    }

    @Override
    public void render(HookProjectileEntity entity, float yaw, float partialTick,
                       PoseStack pose, MultiBufferSource buf, int packedLight) {
        pose.pushPose();
        pose.scale(0.5f, 0.5f, 0.5f);
        pose.mulPose(this.entityRenderDispatcher.cameraOrientation());
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180.0f));
        PoseStack.Pose last = pose.last();
        Matrix4f mat = last.pose();
        Matrix3f norm = last.normal();
        VertexConsumer vc = buf.getBuffer(RenderType.entityCutoutNoCull(TEX));
        vc.vertex(mat, -0.5f, -0.25f, 0.0f).color(255, 255, 255, 255).uv(0.0f, 1.0f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(norm, 0.0f, 1.0f, 0.0f).endVertex();
        vc.vertex(mat, 0.5f, -0.25f, 0.0f).color(255, 255, 255, 255).uv(1.0f, 1.0f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(norm, 0.0f, 1.0f, 0.0f).endVertex();
        vc.vertex(mat, 0.5f, 0.75f, 0.0f).color(255, 255, 255, 255).uv(1.0f, 0.0f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(norm, 0.0f, 1.0f, 0.0f).endVertex();
        vc.vertex(mat, -0.5f, 0.75f, 0.0f).color(255, 255, 255, 255).uv(0.0f, 0.0f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(norm, 0.0f, 1.0f, 0.0f).endVertex();
        pose.popPose();

        if (entity.getOwnerEntity() instanceof LivingEntity owner) {
            double hx = Mth.lerp(partialTick, entity.xo, entity.getX());
            double hy = Mth.lerp(partialTick, entity.yo, entity.getY()) + 0.12;
            double hz = Mth.lerp(partialTick, entity.zo, entity.getZ());

            float bodyYaw = Mth.lerp(partialTick, owner.yBodyRotO, owner.yBodyRot) * ((float) Math.PI / 180.0f);
            double sin = Mth.sin(bodyYaw);
            double cos = Mth.cos(bodyYaw);
            double ox = Mth.lerp(partialTick, owner.xo, owner.getX()) - cos * 0.35 - sin * 0.45;
            double oy = Mth.lerp(partialTick, owner.yo, owner.getY()) + owner.getBbHeight() * 0.65;
            double oz = Mth.lerp(partialTick, owner.zo, owner.getZ()) - sin * 0.35 + cos * 0.45;

            float dx = (float) (ox - hx);
            float dy = (float) (oy - hy);
            float dz = (float) (oz - hz);

            pose.pushPose();
            PoseStack.Pose linePose = pose.last();
            Matrix4f lMat = linePose.pose();
            Matrix3f lNorm = linePose.normal();
            VertexConsumer line = buf.getBuffer(RenderType.lineStrip());
            int segments = 16;
            for (int i = 0; i <= segments; i++) {
                float t = (float) i / segments;
                float sag = -0.35f * t * (1.0f - t) * 4.0f;
                float nextT = (float) Math.min(segments, i + 1) / segments;
                float nextSag = -0.35f * nextT * (1.0f - nextT) * 4.0f;
                float x = dx * t;
                float y = 0.12f + dy * t + sag;
                float z = dz * t;
                float nx = dx * (nextT - t);
                float ny = dy * (nextT - t) + (nextSag - sag);
                float nz = dz * (nextT - t);
                float len = Mth.sqrt(nx * nx + ny * ny + nz * nz);
                if (len < 1e-4f) {
                    nx = 0.0f; ny = 1.0f; nz = 0.0f;
                } else {
                    nx /= len; ny /= len; nz /= len;
                }
                line.vertex(lMat, x, y, z).color(45, 50, 58, 255).normal(lNorm, nx, ny, nz).endVertex();
            }
            pose.popPose();
        }
        super.render(entity, yaw, partialTick, pose, buf, packedLight);
    }
}
