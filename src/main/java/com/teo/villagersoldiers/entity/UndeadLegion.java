package com.teo.villagersoldiers.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.RangedAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Undead Legion (亡灵军势) v2.0 phase 1: vanilla monsters refitted as an army.
 * Zombie infantry, skeleton crossbowmen (synchronized volleys, shield-piercing
 * bolts) and a witch priest (support/debuff instead of damage potions).
 */
public final class UndeadLegion {
    private UndeadLegion() {}

    /** Shared targeting: soldiers first, then villagers, then players, within 64 blocks. */
    static void retarget(Mob mob) {
        if (mob.level().isClientSide || mob.tickCount % 20 != 0) return;
        LivingEntity cur = mob.getTarget();
        List<VillagerSoldierEntity> soldiers = mob.level().getEntitiesOfClass(VillagerSoldierEntity.class,
                mob.getBoundingBox().inflate(64), LivingEntity::isAlive);
        soldiers.sort(Comparator.comparingDouble(mob::distanceToSqr));
        if (!soldiers.isEmpty()) {
            if (cur == null || !cur.isAlive() || !(cur instanceof VillagerSoldierEntity)
                    || mob.distanceToSqr(soldiers.get(0)) < mob.distanceToSqr(cur) * 0.25) {
                mob.setTarget(soldiers.get(0));
            }
            return;
        }
        if (cur != null && cur.isAlive()) return;
        List<Villager> villagers = mob.level().getEntitiesOfClass(Villager.class,
                mob.getBoundingBox().inflate(64), LivingEntity::isAlive);
        if (!villagers.isEmpty()) {
            villagers.sort(Comparator.comparingDouble(mob::distanceToSqr));
            mob.setTarget(villagers.get(0));
            return;
        }
        Player p = mob.level().getNearestPlayer(mob, 64);
        if (p != null && !p.isCreative() && !p.isSpectator()) mob.setTarget(p);
    }

    static ItemStack worn(Item item, double wear) {
        ItemStack s = new ItemStack(item);
        if (s.isDamageableItem()) s.setDamageValue((int) (s.getMaxDamage() * wear));
        s.getOrCreateTag().putBoolean("Unbreakable", true);
        return s;
    }

    static void equip(Mob mob, ItemStack main, ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet) {
        mob.setItemSlot(EquipmentSlot.MAINHAND, main);
        mob.setItemSlot(EquipmentSlot.HEAD, head);
        mob.setItemSlot(EquipmentSlot.CHEST, chest);
        mob.setItemSlot(EquipmentSlot.LEGS, legs);
        mob.setItemSlot(EquipmentSlot.FEET, feet);
        for (EquipmentSlot slot : EquipmentSlot.values()) mob.setDropChance(slot, 0.0f);
    }

    // ---------------- Zombie infantry ----------------
    public static class ZombieInfantry extends Zombie {
        public ZombieInfantry(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            equip(this, worn(Items.IRON_SWORD, 0.4),
                    worn(Items.IRON_HELMET, 0.7), worn(Items.IRON_CHESTPLATE, 0.7),
                    worn(Items.IRON_LEGGINGS, 0.7), worn(Items.IRON_BOOTS, 0.7));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 24.0)
                    .add(Attributes.ATTACK_DAMAGE, 3.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.26)
                    .add(Attributes.FOLLOW_RANGE, 64.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Nullable
        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance diff,
                                            MobSpawnType reason, @Nullable SpawnGroupData data,
                                            @Nullable CompoundTag tag) {
            SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data, tag);
            setBaby(false);
            return d;
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.35f) spawnAtLocation(Items.ROTTEN_FLESH);
        }
    }

    // ---------------- Skeleton crossbowman ----------------
    public static class SkeletonCrossbowman extends Skeleton {
        public SkeletonCrossbowman(EntityType<? extends Skeleton> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().removeIf(g ->
                    g.getGoal() instanceof RangedBowAttackGoal
                            || g.getGoal() instanceof WaterAvoidingRandomStrollGoal);
            goalSelector.addGoal(2, new CrossbowVolleyGoal(this));
            equip(this, worn(Items.CROSSBOW, 0.3),
                    worn(Items.CHAINMAIL_HELMET, 0.5), worn(Items.CHAINMAIL_CHESTPLATE, 0.5),
                    worn(Items.CHAINMAIL_LEGGINGS, 0.5), worn(Items.CHAINMAIL_BOOTS, 0.5));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return AbstractSkeleton.createAttributes()
                    .add(Attributes.MAX_HEALTH, 16.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.25)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        /** Vanilla would swap in bow/melee goals on equip change; we run our own volley goal. */
        @Override
        public void reassessWeaponGoal() {
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
        }
    }

    /**
     * Synchronized volley: 5s cycle aligned to world time. Charge for 4s
     * (standing still), all crossbowmen loose together at the cycle boundary.
     * Bolts pierce shields (blocking only halves the damage, see event handler).
     */
    static class CrossbowVolleyGoal extends Goal {
        private final SkeletonCrossbowman mob;
        private boolean charging = false; // vanilla crossbow use ends after ~25t; track charge ourselves

        CrossbowVolleyGoal(SkeletonCrossbowman mob) {
            this.mob = mob;
            setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            LivingEntity t = mob.getTarget();
            return t != null && t.isAlive();
        }

        @Override
        public boolean canContinueToUse() {
            return canUse();
        }

        @Override
        public void stop() {
            charging = false;
            mob.stopUsingItem();
            mob.getNavigation().stop();
        }

        @Override
        public void tick() {
            LivingEntity target = mob.getTarget();
            if (target == null) return;
            double dist = mob.distanceTo(target);
            boolean los = mob.getSensing().hasLineOfSight(target);
            mob.getLookControl().setLookAt(target, 30.0f, 30.0f);
            long cycle = mob.level().getGameTime() % 100; // 5s volley cycle
            if (dist > 26 || !los) {
                charging = false;
                mob.stopUsingItem();
                mob.getNavigation().moveTo(target, 1.0);
                return;
            }
            mob.getNavigation().stop();
            if (cycle == 0) {
                if (charging) shoot(target);
                charging = false;
                mob.stopUsingItem();
            } else if (cycle >= 20 && !charging) {
                charging = true;
                mob.startUsingItem(InteractionHand.MAIN_HAND); // charge pose
            } else if (charging && cycle == 60) {
                CrossbowItem.setCharged(mob.getMainHandItem(), true); // loaded, awaiting volley
            }
        }

        private void shoot(LivingEntity target) {
            if (mob.level().isClientSide) return;
            Arrow arrow = new Arrow(mob.level(), mob);
            double dx = target.getX() - mob.getX();
            double dy = target.getEyeY() - 0.2 - arrow.getY();
            double dz = target.getZ() - mob.getZ();
            double horiz = Math.sqrt(dx * dx + dz * dz);
            arrow.shoot(dx, dy + horiz * 0.06, dz, 1.9f, 0.5f);
            arrow.setBaseDamage(3.6);
            arrow.setPierceLevel((byte) 1);
            arrow.getPersistentData().putBoolean("VSPierce", true);
            arrow.getPersistentData().putFloat("VSPierceDamage", 6.0f);
            mob.level().addFreshEntity(arrow);
            CrossbowItem.setCharged(mob.getMainHandItem(), false);
            mob.level().playSound(null, mob.blockPosition(), SoundEvents.CROSSBOW_SHOOT,
                    SoundSource.HOSTILE, 1.0f, 0.9f + mob.getRandom().nextFloat() * 0.2f);
        }
    }

    // ---------------- Witch priest ----------------
    public static class WitchPriest extends Witch {
        private int castCooldown = 40;

        public WitchPriest(EntityType<? extends Witch> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().removeIf(g ->
                    g.getGoal() instanceof RangedAttackGoal
                            || g.getGoal() instanceof WaterAvoidingRandomStrollGoal);
            goalSelector.addGoal(2, new PriestMoveGoal(this));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Witch.createAttributes()
                    .add(Attributes.MAX_HEALTH, 26.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.27)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        static boolean isAlly(Mob m, Mob self) {
            return m != self && m.isAlive()
                    && (m.getMobType() == MobType.UNDEAD || m instanceof WitchPriest);
        }

        List<Mob> allies(double range) {
            return level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(range),
                    m -> isAlly(m, this));
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
            if (level().isClientSide) return;
            if (--castCooldown > 0) return;
            castCooldown = 60; // cast every 3s
            // 1) Heal the most wounded undead ally (direct heal: instant-health
            //    potions would harm undead, regeneration does nothing to them).
            Mob wounded = allies(18).stream()
                    .filter(a -> a.getHealth() < a.getMaxHealth() * 0.65f)
                    .min(Comparator.comparingDouble(a -> a.getHealth() / a.getMaxHealth()))
                    .orElse(null);
            if (wounded != null) {
                wounded.heal(4.0f);
                if (level() instanceof ServerLevel sl)
                    sl.sendParticles(ParticleTypes.HEART, wounded.getX(), wounded.getY() + 1.8,
                            wounded.getZ(), 6, 0.4, 0.3, 0.4, 0.05);
                playSound(SoundEvents.WITCH_THROW, 1.0f, 1.1f);
                return;
            }
            // 2) Strength splash on the ally group.
            List<Mob> group = allies(14);
            if (group.size() >= 2 && random.nextBoolean()) {
                Mob center = group.get(0);
                throwPotion(center.position().add(0, 1, 0), Potions.STRENGTH);
                return;
            }
            // 3) Poison / slowness splash at soldiers.
            LivingEntity target = getTarget();
            if (target instanceof VillagerSoldierEntity && distanceTo(target) < 18) {
                throwPotion(target.position().add(0, 1, 0),
                        random.nextBoolean() ? Potions.POISON : Potions.SLOWNESS);
            }
        }

        private void throwPotion(Vec3 dest, net.minecraft.world.item.alchemy.Potion potion) {
            ThrownPotion tp = new ThrownPotion(level(), this);
            tp.setItem(PotionUtils.setPotion(new ItemStack(Items.SPLASH_POTION), potion));
            Vec3 from = position().add(0, getEyeHeight(), 0);
            Vec3 dir = dest.subtract(from);
            tp.shoot(dir.x, dir.y + dir.horizontalDistance() * 0.18, dir.z, 0.75f, 2.0f);
            level().addFreshEntity(tp);
            playSound(SoundEvents.WITCH_THROW, 1.0f, 0.9f);
        }

        @Override
        public void die(DamageSource cause) {
            if (!level().isClientSide) {
                // Death poison cloud.
                net.minecraft.world.entity.AreaEffectCloud cloud =
                        new net.minecraft.world.entity.AreaEffectCloud(level(), getX(), getY() + 0.5, getZ());
                cloud.setOwner(this);
                cloud.setRadius(3.0f);
                cloud.setDuration(100);
                cloud.setPotion(Potions.POISON);
                level().addFreshEntity(cloud);
            }
            super.die(cause);
        }
    }

    /** Keep 9-15 blocks from soldiers, stay near the undead group. */
    static class PriestMoveGoal extends Goal {
        private final WitchPriest mob;
        private int repath;

        PriestMoveGoal(WitchPriest mob) {
            this.mob = mob;
            setFlags(EnumSet.of(Flag.MOVE));
        }

        @Override
        public boolean canUse() {
            return true;
        }

        @Override
        public void tick() {
            if (--repath > 0) return;
            repath = 15;
            LivingEntity target = mob.getTarget();
            if (target != null && mob.distanceTo(target) < 9) {
                Vec3 away = mob.position().subtract(target.position()).normalize().scale(10)
                        .add(mob.position());
                mob.getNavigation().moveTo(away.x, away.y, away.z, 1.15);
                return;
            }
            List<Mob> allies = mob.allies(48);
            if (!allies.isEmpty()) {
                allies.sort(Comparator.comparingDouble(mob::distanceToSqr));
                Mob nearest = allies.get(0);
                if (mob.distanceTo(nearest) > 13)
                    mob.getNavigation().moveTo(nearest, 1.0);
                else if (target != null && mob.distanceTo(target) > 16)
                    mob.getNavigation().moveTo(target, 0.9);
            } else if (target != null && mob.distanceTo(target) > 14) {
                mob.getNavigation().moveTo(target, 0.9);
            }
        }
    }
}
