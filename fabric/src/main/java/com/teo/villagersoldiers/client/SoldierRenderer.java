package com.teo.villagersoldiers.client;

import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.SoldierClass;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;

/**
 * Renderer for all ten soldier classes: player-style humanoid model with
 * armor + held-item layers, texture chosen by soldier class
 * (textures/entity/&lt;class id&gt;.png).
 *
 * Arm poses are derived from client-visible entity state (the Fabric entity
 * contract has no synced pose flags like the Forge version): shield blocking
 * and bow drawing come from isUsingItem(), crossbow hold from a charged
 * crossbow, healer casting from the swing animation.
 */
public class SoldierRenderer extends MobRenderer<VillagerSoldierEntity, SoldierRenderer.SoldierModel> {

    private static final ResourceLocation[] TEXTURES = new ResourceLocation[SoldierClass.values().length];

    static {
        for (SoldierClass cls : SoldierClass.values()) {
            TEXTURES[cls.ordinal()] = Reg.id("textures/entity/" + cls.id + ".png");
        }
    }

    public SoldierRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new SoldierModel(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5f);
        addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                ctx.getModelManager()));
        addLayer(new ItemInHandLayer<>(this, ctx.getItemInHandRenderer()));
    }

    @Override
    public ResourceLocation getTextureLocation(VillagerSoldierEntity entity) {
        SoldierClass cls = entity.soldierClass();
        return TEXTURES[cls != null ? cls.ordinal() : SoldierClass.SOLDIER.ordinal()];
    }

    /**
     * Humanoid model with separated arms (never the villager folded-hands pose):
     * melee chop on swing, shield raised while blocking, bow-draw pose while
     * aiming, both arms forward for a crossbow, raised waving arms for a
     * healer's cast swing.
     */
    static class SoldierModel extends net.minecraft.client.model.PlayerModel<VillagerSoldierEntity> {
        SoldierModel(ModelPart root) {
            super(root, false);
        }

        @Override
        public void setupAnim(VillagerSoldierEntity entity, float limbSwing, float limbSwingAmount,
                              float ageInTicks, float netHeadYaw, float headPitch) {
            super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);

            ItemStack mainHand = entity.getMainHandItem();
            int pose = entity.getPoseFlags();
            boolean usingMain = entity.isUsingItem() && entity.getUsedItemHand() == InteractionHand.MAIN_HAND;
            boolean usingOff = entity.isUsingItem() && entity.getUsedItemHand() == InteractionHand.OFF_HAND;
            boolean blocking = usingOff || (pose & VillagerSoldierEntity.POSE_BLOCKING) != 0;
            boolean aimingFlag = (pose & VillagerSoldierEntity.POSE_AIMING) != 0;
            boolean aimingBow = (usingMain || aimingFlag) && mainHand.getItem() instanceof BowItem;
            boolean crossbow = mainHand.getItem() instanceof CrossbowItem
                    && (usingMain || aimingFlag || CrossbowItem.isCharged(mainHand));
            boolean casting = (entity.soldierClass() == SoldierClass.HEALER
                    || entity.soldierClass() == SoldierClass.PRIEST)
                    && (attackTime > 0.0f || (pose & VillagerSoldierEntity.POSE_CASTING) != 0);

            if (blocking) {
                // Shield arm raised in front of chest, main arm pulled back ready.
                leftArm.xRot = -1.35f;
                leftArm.yRot = 0.55f;
                leftArm.zRot = 0.15f;
                rightArm.xRot = Math.min(rightArm.xRot, -0.25f);
                rightArm.zRot = -0.25f;
                body.yRot = 0.35f;
            } else if (aimingBow) {
                // Bow draw: left arm straight forward, right arm drawn to cheek.
                float pitch = headPitch * 0.017453292f;
                leftArm.xRot = -1.57f + pitch;
                leftArm.yRot = 0.12f;
                rightArm.xRot = -1.45f + pitch;
                rightArm.yRot = -0.65f;
                rightArm.zRot = -0.35f;
                body.yRot = 0.45f;
                head.yRot = netHeadYaw * 0.017453292f - 0.45f;
            } else if (crossbow) {
                // Both arms forward holding the crossbow level.
                float pitch = headPitch * 0.017453292f;
                rightArm.xRot = -1.45f + pitch;
                rightArm.yRot = -0.35f;
                leftArm.xRot = -1.45f + pitch;
                leftArm.yRot = 0.35f;
                body.yRot = 0.25f;
                head.yRot = netHeadYaw * 0.017453292f - 0.25f;
            } else if (casting) {
                float wave = Mth.sin(ageInTicks * 0.35f) * 0.18f;
                rightArm.xRot = -2.35f + wave;
                rightArm.zRot = -0.45f;
                leftArm.xRot = -2.35f - wave;
                leftArm.zRot = 0.45f;
            } else if (attackTime > 0.0f) {
                // Melee swing: main arm chops down with the attack animation.
                float swing = Mth.sin(attackTime * (float) Math.PI);
                rightArm.xRot = -2.2f * swing - 0.4f;
                rightArm.zRot = -0.3f * swing;
                body.yRot = -0.35f * swing;
            }

            hat.copyFrom(head);
            jacket.copyFrom(body);
            leftSleeve.copyFrom(leftArm);
            rightSleeve.copyFrom(rightArm);
            leftPants.copyFrom(leftLeg);
            rightPants.copyFrom(rightLeg);
        }
    }
}
