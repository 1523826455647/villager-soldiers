package com.teo.villagersoldiers.item;

import com.teo.villagersoldiers.entity.HookProjectileEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Grappling fishing rod: launches a barbed iron hook that pulls struck players
 * or mobs toward the thrower (blockable by shields). Melee villager soldiers
 * automatically use one stored in their backpack.
 */
public class HookRodItem extends Item {
    public HookRodItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.getCooldowns().isOnCooldown(this)) {
            return InteractionResultHolder.pass(stack);
        }
        if (!level.isClientSide) {
            HookProjectileEntity hook = new HookProjectileEntity(level, player);
            hook.setPos(player.getX(), player.getEyeY() - 0.1, player.getZ());
            hook.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0f, 1.85f, 1.0f);
            level.addFreshEntity(hook);
            level.playSound(null, player.blockPosition(), SoundEvents.FISHING_BOBBER_THROW,
                    SoundSource.PLAYERS, 0.9f, 0.9f);
            level.playSound(null, player.blockPosition(), SoundEvents.CHAIN_PLACE,
                    SoundSource.PLAYERS, 0.5f, 1.3f);
            player.getCooldowns().addCooldown(this, 40);
            if (!player.getAbilities().instabuild) {
                stack.hurtAndBreak(1, player, LivingEntity.getSlotForHand(hand));
            }
        }
        player.swing(hand);
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.hook_rod.desc"));
    }
}
