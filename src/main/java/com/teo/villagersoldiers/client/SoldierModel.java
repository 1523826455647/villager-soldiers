package com.teo.villagersoldiers.client;

import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;

/**
 * Player-based humanoid model with separated arms and full 3D second layers
 * (hat, jacket, sleeves, pants) synced across all combat poses:
 * - main hand swings with attackAnim (melee swing)
 * - blocking: offhand arm raised forward holding shield up
 * - aiming: bow draw pose (offhand extended, main hand pulled back) or
 *   two-handed crossbow level hold
 * - casting: both arms raised forward, gentle wave
 */
public class SoldierModel extends PlayerModel<VillagerSoldierEntity> {
    public SoldierModel(ModelPart root) { super(root, false); }

    @Override
    public void setupAnim(VillagerSoldierEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
        int pose = entity.getPoseFlags();
        ItemStack mainHand = entity.getMainHandItem();
        boolean crossbow = mainHand.getItem() instanceof CrossbowItem
                && ((pose & VillagerSoldierEntity.POSE_AIMING) != 0 || CrossbowItem.isCharged(mainHand));

        // melee swing: main arm chops down with attack animation
        if (attackTime > 0) {
            float t = attackTime;
            rightArm.xRot = -2.2f * Mth.sin(t * (float) Math.PI) - 0.4f;
            rightArm.zRot = -0.3f * Mth.sin(t * (float) Math.PI);
            body.yRot = -0.35f * Mth.sin(t * (float) Math.PI);
        }

        if ((pose & VillagerSoldierEntity.POSE_BLOCKING) != 0) {
            // shield arm raised in front of chest, main arm pulled back ready
            leftArm.xRot = -1.35f;
            leftArm.yRot = 0.55f;
            leftArm.zRot = 0.15f;
            rightArm.xRot = Math.min(rightArm.xRot, -0.25f);
            rightArm.zRot = -0.25f;
            body.yRot = 0.35f;
        } else if (crossbow) {
            float pitch = headPitch * 0.017453292f;
            rightArm.xRot = -1.45f + pitch;
            rightArm.yRot = -0.35f;
            leftArm.xRot = -1.45f + pitch;
            leftArm.yRot = 0.35f;
            body.yRot = 0.25f;
            head.yRot = netHeadYaw * 0.017453292f - 0.25f;
        } else if ((pose & VillagerSoldierEntity.POSE_AIMING) != 0) {
            // bow draw: left arm straight forward, right arm drawn to cheek
            leftArm.xRot = -1.57f + headPitch * 0.017453292f;
            leftArm.yRot = 0.12f;
            rightArm.xRot = -1.45f + headPitch * 0.017453292f;
            rightArm.yRot = -0.65f;
            rightArm.zRot = -0.35f;
            body.yRot = 0.45f;
            head.yRot = netHeadYaw * 0.017453292f - 0.45f;
        } else if ((pose & VillagerSoldierEntity.POSE_CASTING) != 0) {
            float wave = Mth.sin(ageInTicks * 0.35f) * 0.18f;
            rightArm.xRot = -2.35f + wave;
            rightArm.zRot = -0.45f;
            leftArm.xRot = -2.35f - wave;
            leftArm.zRot = 0.45f;
        }

        hat.copyFrom(head);
        jacket.copyFrom(body);
        leftSleeve.copyFrom(leftArm);
        rightSleeve.copyFrom(rightArm);
        leftPants.copyFrom(leftLeg);
        rightPants.copyFrom(rightLeg);
    }
}
