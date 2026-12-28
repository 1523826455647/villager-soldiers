package com.teo.villagersoldiers.item;

import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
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
        int base = entity != null ? CrossbowItem.getChargeDuration(stack, entity) : 25;
        return Math.max(12, Math.round(base * 1.28f));
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return getReloadDuration(stack, entity) + 3;
    }

    public static int getLoadedAmmo(ItemStack stack) {
        ChargedProjectiles cp = stack.getOrDefault(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
        return Math.min(MAX_AMMO, cp.getItems().size());
    }

    public static ItemStack popBolt(ItemStack stack) {
        ChargedProjectiles cp = stack.getOrDefault(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
        List<ItemStack> items = new ArrayList<>(cp.getItems());
        if (items.isEmpty()) {
            stack.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
            return new ItemStack(Items.ARROW);
        }
        ItemStack popped = items.remove(0);
        stack.set(DataComponents.CHARGED_PROJECTILES,
                items.isEmpty() ? ChargedProjectiles.EMPTY : ChargedProjectiles.of(items));
        return popped;
    }

    public static int loadMagazine(LivingEntity entity, ItemStack stack) {
        boolean creative = entity instanceof Player p && p.getAbilities().instabuild;
        List<ItemStack> loaded = new ArrayList<>();
        if (creative) {
            ItemStack sample = entity.getProjectile(stack);
            ItemStack arrow = sample.isEmpty() ? new ItemStack(Items.ARROW) : sample.copyWithCount(1);
            for (int i = 0; i < MAX_AMMO; i++) {
                loaded.add(arrow.copyWithCount(1));
            }
        } else {
            for (int i = 0; i < MAX_AMMO; i++) {
                ItemStack ammo = entity.getProjectile(stack);
                if (ammo.isEmpty()) break;
                ItemStack one = ammo.split(1);
                if (one.isEmpty()) break;
                loaded.add(one);
            }
        }
        stack.set(DataComponents.CHARGED_PROJECTILES,
                loaded.isEmpty() ? ChargedProjectiles.EMPTY : ChargedProjectiles.of(loaded));
        return loaded.size();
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
        int elapsed = getUseDuration(stack, entity) - remainingUseDuration;
        int charge = getReloadDuration(stack, entity);
        if (elapsed == 1) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.CROSSBOW_LOADING_START.value(), SoundSource.PLAYERS, 0.5f, 1.0f);
        } else if (elapsed == charge / 2) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.CROSSBOW_LOADING_MIDDLE.value(), SoundSource.PLAYERS, 0.5f, 1.0f);
        } else if (elapsed == charge) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.PLAYERS, 0.7f, 1.0f);
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        int elapsed = getUseDuration(stack, entity) - timeLeft;
        int charge = getReloadDuration(stack, entity);
        if (elapsed >= charge && getLoadedAmmo(stack) == 0 && !level.isClientSide) {
            int loaded = loadMagazine(entity, stack);
            if (loaded > 0) {
                level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                        SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.PLAYERS, 1.0f, 1.0f);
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
        ItemStack pickup = ammoStack.isEmpty() ? new ItemStack(Items.ARROW) : ammoStack.copyWithCount(1);
        VillagerSoldierEntity.PierceArrow bolt = new VillagerSoldierEntity.PierceArrow(
                level, player, PLAYER_PIERCE_DAMAGE, pickup, stack);
        bolt.setBaseDamage(PLAYER_BASE_DAMAGE);
        bolt.setCritArrow(true);
        int enchPierce = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolder(Enchantments.PIERCING)
                .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, stack))
                .orElse(0);
        bolt.setPierceLevel((byte) Math.min(5, BUILTIN_PIERCE + enchPierce));
        if (player.getAbilities().instabuild) {
            bolt.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
        }
        bolt.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0f, BOLT_SPEED, 1.0f);
        level.addFreshEntity(bolt);
        stack.hurtAndBreak(1, player, LivingEntity.getSlotForHand(hand));
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.CROSSBOW_SHOOT, SoundSource.PLAYERS, 1.0f, remaining > 0 ? 1.15f : 0.90f);
        player.displayClientMessage(Component.translatable(
                "message.villagersoldiers.repeating_crossbow_ammo", remaining, MAX_AMMO), true);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        int ammo = getLoadedAmmo(stack);
        tooltip.add(Component.translatable("item.villagersoldiers.repeating_crossbow.desc")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.villagersoldiers.repeating_crossbow.ammo", ammo, MAX_AMMO)
                .withStyle(ammo > 0 ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY));
    }
}
