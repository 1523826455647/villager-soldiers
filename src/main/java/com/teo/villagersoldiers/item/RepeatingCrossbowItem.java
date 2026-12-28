package com.teo.villagersoldiers.item;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;

/**
 * Repeating Siege Crossbow: 3-bolt hopper magazine crossbow paired with
 * villager crossbowmen (counterpart to {@link HunterLongbowItem}).
 * Uses Rhythm 2 (steady 11-tick burst spacing, 32-tick base reload for players).
 */
public class RepeatingCrossbowItem extends CrossbowItem {
    public static final int MAX_AMMO = 3;
    public static final int SHOT_COOLDOWN_TICKS = 11;
    public static final int BUILTIN_PIERCE = 2;
    public static final float BOLT_SPEED = 2.8f;
    public static final double PLAYER_BASE_DAMAGE = 2.0;
    public static final float PLAYER_PIERCE_DAMAGE = 7.0f;

    private static final String TAG_AMMO = "VSMagAmmo";
    private static final String TAG_ARROWS = "VSMagArrows";

    public RepeatingCrossbowItem(Properties properties) {
        super(properties);
    }

    @Override
    public Predicate<ItemStack> getSupportedHeldProjectiles() {
        return ARROW_ONLY;
    }

    @Override
    public Predicate<ItemStack> getAllSupportedProjectiles() {
        return ARROW_ONLY;
    }

    @Override
    public int getDefaultProjectileRange() {
        return 32;
    }

    public static int getReloadDuration(ItemStack stack, @Nullable LivingEntity entity) {
        return Math.max(12, Math.round(CrossbowItem.getChargeDuration(stack) * 1.28f));
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return getReloadDuration(stack, null) + 3;
    }

    public static int getLoadedAmmo(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return 0;
        return Math.max(0, Math.min(MAX_AMMO, tag.getInt(TAG_AMMO)));
    }

    public static ItemStack popBolt(ItemStack stack) {
        CompoundTag tag = stack.getOrCreateTag();
        int cur = Math.max(0, Math.min(MAX_AMMO, tag.getInt(TAG_AMMO)));
        ItemStack popped = new ItemStack(Items.ARROW);
        ListTag list = tag.getList(TAG_ARROWS, Tag.TAG_COMPOUND);
        if (!list.isEmpty()) {
            CompoundTag first = list.getCompound(0);
            list.remove(0);
            ItemStack loaded = ItemStack.of(first);
            if (!loaded.isEmpty()) popped = loaded;
            tag.put(TAG_ARROWS, list);
        }
        int next = Math.max(0, cur - 1);
        tag.putInt(TAG_AMMO, next);
        CrossbowItem.setCharged(stack, next > 0);
        return popped;
    }

    public static int loadMagazine(LivingEntity entity, ItemStack stack) {
        boolean creative = entity instanceof Player p && p.getAbilities().instabuild;
        ListTag list = new ListTag();
        int loaded = 0;
        if (creative) {
            ItemStack sample = entity.getProjectile(stack);
            ItemStack arrow = sample.isEmpty() ? new ItemStack(Items.ARROW) : sample.copy();
            arrow.setCount(1);
            for (int i = 0; i < MAX_AMMO; i++) {
                list.add(arrow.save(new CompoundTag()));
            }
            loaded = MAX_AMMO;
        } else {
            for (int i = 0; i < MAX_AMMO; i++) {
                ItemStack ammo = entity.getProjectile(stack);
                if (ammo.isEmpty()) break;
                ItemStack one = ammo.split(1);
                if (one.isEmpty()) break;
                list.add(one.save(new CompoundTag()));
                loaded++;
            }
        }
        CompoundTag tag = stack.getOrCreateTag();
        tag.putInt(TAG_AMMO, loaded);
        tag.put(TAG_ARROWS, list);
        CrossbowItem.setCharged(stack, loaded > 0);
        return loaded;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (getLoadedAmmo(stack) > 0) {
            if (player.getCooldowns().isOnCooldown(this)) {
                return InteractionResultHolder.pass(stack);
            }
            if (!level.isClientSide) {
                fireOneBolt(level, player, hand, stack);
            }
            player.getCooldowns().addCooldown(this, SHOT_COOLDOWN_TICKS);
            return InteractionResultHolder.consume(stack);
        }
        if (!player.getProjectile(stack).isEmpty() || player.getAbilities().instabuild) {
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        return InteractionResultHolder.fail(stack);
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        if (level.isClientSide) return;
        int elapsed = getUseDuration(stack) - remainingUseDuration;
        int charge = getReloadDuration(stack, entity);
        if (elapsed == 1) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.CROSSBOW_LOADING_START, SoundSource.PLAYERS, 0.5f, 1.0f);
        } else if (elapsed == charge / 2) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.CROSSBOW_LOADING_MIDDLE, SoundSource.PLAYERS, 0.5f, 1.0f);
        } else if (elapsed == charge) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.CROSSBOW_LOADING_END, SoundSource.PLAYERS, 0.7f, 1.0f);
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        int elapsed = getUseDuration(stack) - timeLeft;
        int charge = getReloadDuration(stack, entity);
        if (elapsed >= charge && getLoadedAmmo(stack) == 0 && !level.isClientSide) {
            int loaded = loadMagazine(entity, stack);
            if (loaded > 0) {
                level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                        SoundEvents.CROSSBOW_LOADING_END, SoundSource.PLAYERS, 1.0f, 1.0f);
                if (entity instanceof Player p) {
                    p.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.repeating_crossbow_loaded", loaded, MAX_AMMO), true);
                }
            }
        }
    }

    private void fireOneBolt(Level level, Player player, InteractionHand hand, ItemStack stack) {
        ItemStack ammoStack = popBolt(stack);
        int remaining = getLoadedAmmo(stack);
        AbstractArrow bolt = ammoStack.getItem() instanceof ArrowItem ai
                ? ai.createArrow(level, ammoStack, player)
                : new Arrow(level, player);
        bolt.setBaseDamage(PLAYER_BASE_DAMAGE);
        bolt.setCritArrow(true);
        bolt.setShotFromCrossbow(true);
        int enchPierce = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.PIERCING, stack);
        bolt.setPierceLevel((byte) Math.min(5, BUILTIN_PIERCE + enchPierce));
        bolt.getPersistentData().putBoolean("VSPierce", true);
        bolt.getPersistentData().putFloat("VSPierceDamage", PLAYER_PIERCE_DAMAGE);
        if (player.getAbilities().instabuild) {
            bolt.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
        }
        bolt.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0f, BOLT_SPEED, 1.0f);
        level.addFreshEntity(bolt);
        stack.hurtAndBreak(1, player, e -> e.broadcastBreakEvent(hand));
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.CROSSBOW_SHOOT, SoundSource.PLAYERS, 1.0f, remaining > 0 ? 1.15f : 0.90f);
        player.displayClientMessage(Component.translatable(
                "message.villagersoldiers.repeating_crossbow_ammo", remaining, MAX_AMMO), true);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        int ammo = getLoadedAmmo(stack);
        tooltip.add(Component.translatable("item.villagersoldiers.repeating_crossbow.desc")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.villagersoldiers.repeating_crossbow.ammo", ammo, MAX_AMMO)
                .withStyle(ammo > 0 ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY));
    }
}
