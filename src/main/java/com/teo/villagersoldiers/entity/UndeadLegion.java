package com.teo.villagersoldiers.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import com.teo.villagersoldiers.SoldierClass;
import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.world.entity.animal.horse.SkeletonHorse;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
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
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerType;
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

    public static final String INVASION_TAG = "vs_invasion";

    /** Shared targeting: soldiers first, then villagers, then players, within 64 blocks. */
    static void retarget(Mob mob) {
        retarget(mob, 64.0);
    }

    /** Range-aware retarget; non-persistent natural spawns enforce a 16-block Y guard so caves ignore surface towns. */
    static void retarget(Mob mob, double range) {
        if (mob.level().isClientSide || mob.tickCount % 20 != 0) return;
        boolean isInvasion = mob.getTags().contains(INVASION_TAG);
        if (isInvasion) range = Math.max(range, 110.0);
        boolean guardY = !mob.isPersistenceRequired() && !isInvasion;
        LivingEntity cur = mob.getTarget();
        // Stone golems hunt tanks first (tank weakness, v2.9).
        if (mob instanceof StoneGolem) {
            List<TankEntity> tanks = mob.level().getEntitiesOfClass(TankEntity.class,
                    mob.getBoundingBox().inflate(range), LivingEntity::isAlive);
            if (!tanks.isEmpty()) {
                tanks.sort(Comparator.comparingDouble(mob::distanceToSqr));
                mob.setTarget(tanks.get(0));
                return;
            }
        }
        List<VillagerSoldierEntity> soldiers = mob.level().getEntitiesOfClass(VillagerSoldierEntity.class,
                mob.getBoundingBox().inflate(range),
                s -> s.isAlive() && (!guardY || Math.abs(s.getY() - mob.getY()) <= 16.0));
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
                mob.getBoundingBox().inflate(range),
                v -> v.isAlive() && (!guardY || Math.abs(v.getY() - mob.getY()) <= 16.0));
        if (!villagers.isEmpty()) {
            villagers.sort(Comparator.comparingDouble(mob::distanceToSqr));
            mob.setTarget(villagers.get(0));
            return;
        }
        Player p = mob.level().getNearestPlayer(mob, range);
        if (p != null && !p.isCreative() && !p.isSpectator()
                && (!guardY || Math.abs(p.getY() - mob.getY()) <= 16.0)) {
            mob.setTarget(p);
        }
    }

    static boolean isFriendlyUndead(LivingEntity e) {
        return e.getMobType() == MobType.UNDEAD
                || e instanceof Zombie
                || e instanceof AbstractSkeleton
                || e instanceof WitchPriest
                || e instanceof WitchMage
                || e instanceof StoneGolem;
    }

    static boolean isNonUndeadEnemy(LivingEntity e, Mob self) {
        if (e == self || !e.isAlive() || isFriendlyUndead(e)) return false;
        if (e instanceof Player p && (p.isCreative() || p.isSpectator())) return false;
        return true;
    }

    /** Natural Overworld spawn predicate for the 10 new zombie variants. */
    public static boolean checkZombieVariantSpawnRules(
            EntityType<? extends net.minecraft.world.entity.monster.Monster> type,
            ServerLevelAccessor level, MobSpawnType reason, BlockPos pos,
            net.minecraft.util.RandomSource rng) {
        var biome = level.getBiome(pos);
        if (biome.is(net.minecraft.world.level.biome.Biomes.MUSHROOM_FIELDS)
                || biome.is(net.minecraft.world.level.biome.Biomes.DEEP_DARK)) {
            return false;
        }
        return net.minecraft.world.entity.monster.Monster.checkMonsterSpawnRules(type, level, reason, pos, rng);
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

        @Override
        protected boolean isSunSensitive() {
            return !getTags().contains(INVASION_TAG);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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

        @Override
        protected boolean isSunBurnTick() {
            return !getTags().contains(INVASION_TAG) && super.isSunBurnTick();
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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

    // ---------------- Creeper bomber ----------------
    /**
     * Siege bomber state machine: marches to defensive works (doors, fences,
     * fence gates, walls) and only then lights a 3s fuse. It NEVER targets or
     * destroys the supply crate (or barracks): block destruction is a strict
     * whitelist and those blocks are explicitly excluded. Knocking it more
     * than ~3.5 blocks from its target cancels the fuse. Low health far from
     * the target does not self-destruct; only being surrounded and immobile
     * for 5s triggers a self-destruct fuse. Explosion deals half damage to
     * villager soldiers.
     */
    public static class CreeperBomber extends Creeper {
        private BlockPos targetBlock;
        private int fuseTicks = -1;
        private boolean selfDestruct = false;
        private boolean fuseOnTank = false;
        private int stuckTicks = 0;
        private int scanCooldown = 0;
        private int repathCooldown = 0;
        private Vec3 lastPos;

        public CreeperBomber(EntityType<? extends Creeper> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().removeIf(g -> !(g.getGoal() instanceof FloatGoal));
            targetSelector.getAvailableGoals().clear();
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Creeper.createAttributes()
                    .add(Attributes.MAX_HEALTH, 20.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.23)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        /** Vanilla flint-and-steel / swell ignition must never light this bomber. */
        @Override
        public void ignite() {
        }

        static boolean isDefensiveWork(BlockState state) {
            // Explicit hard exclusion: never the supply crate, never the barracks.
            if (state.is(VillagerSoldiers.SUPPLY_CRATE.get()) || state.is(VillagerSoldiers.BARRACKS.get()))
                return false;
            if (state.is(VillagerSoldiers.ARROW_TOWER.get())) return true; // defensive work
            if (state.getBlock() instanceof com.teo.villagersoldiers.block.ChevalDeFriseBlock)
                return true; // cheval de frise: defensive work, may be blown up
            if (state.getBlock() instanceof com.teo.villagersoldiers.block.WallBrickBlock)
                return true; // wall brick (v2.8): chipped 200 HP per blast
            if (state.getBlock() instanceof com.teo.villagersoldiers.block.PortcullisBlock
                    || state.getBlock() instanceof com.teo.villagersoldiers.block.FortressGateBlock
                    || state.getBlock() instanceof com.teo.villagersoldiers.block.ArrowSlitBlock)
                return true; // gates and arrow slits: chipped 200 HP per blast
            return state.getBlock() instanceof DoorBlock
                    || state.getBlock() instanceof FenceBlock
                    || state.getBlock() instanceof FenceGateBlock
                    || state.getBlock() instanceof WallBlock;
        }

        private BlockPos scanDefensiveWork() {
            BlockPos origin = blockPosition();
            BlockPos best = null;
            double bestDist = Double.MAX_VALUE;
            for (BlockPos pos : BlockPos.betweenClosed(
                    origin.offset(-40, -3, -40), origin.offset(40, 5, 40))) {
                if (!isDefensiveWork(level().getBlockState(pos))) continue;
                double d = pos.distSqr(origin);
                if (d < bestDist) { bestDist = d; best = pos.immutable(); }
            }
            return best;
        }

        private LivingEntity nearestDefender() {
            // Bombers prefer tanks in range (tank weakness, v2.9).
            List<TankEntity> tanks = level().getEntitiesOfClass(
                    TankEntity.class, getBoundingBox().inflate(32), LivingEntity::isAlive);
            if (!tanks.isEmpty()) {
                tanks.sort(Comparator.comparingDouble(this::distanceToSqr));
                return tanks.get(0);
            }
            List<VillagerSoldierEntity> soldiers = level().getEntitiesOfClass(
                    VillagerSoldierEntity.class, getBoundingBox().inflate(64), LivingEntity::isAlive);
            if (!soldiers.isEmpty()) {
                soldiers.sort(Comparator.comparingDouble(this::distanceToSqr));
                return soldiers.get(0);
            }
            List<Villager> villagers = level().getEntitiesOfClass(
                    Villager.class, getBoundingBox().inflate(64), LivingEntity::isAlive);
            if (!villagers.isEmpty()) {
                villagers.sort(Comparator.comparingDouble(this::distanceToSqr));
                return villagers.get(0);
            }
            return null;
        }

        private void cancelFuse() {
            fuseTicks = -1;
            selfDestruct = false;
            fuseOnTank = false;
            setSwellDir(-1);
        }

        @Override
        public void tick() {
            super.tick();
            if (level().isClientSide) return;
            Vec3 now = position();
            double moved = lastPos == null ? 1.0 : Math.sqrt(now.distanceToSqr(lastPos));
            lastPos = now;

            if (fuseTicks >= 0) {
                getNavigation().stop();
                // Pulse the swell so vanilla Creeper.tick never reaches its
                // own maxSwell explosion (30t): our 3s fuse is authoritative.
                setSwellDir((fuseTicks / 15) % 2 == 0 ? 1 : -1);
                boolean interrupted;
                if (fuseOnTank) {
                    interrupted = level().getEntitiesOfClass(TankEntity.class,
                            getBoundingBox().inflate(5), LivingEntity::isAlive).isEmpty();
                } else if (selfDestruct) {
                    // Defenders escaped the blast: stand down.
                    interrupted = level().getEntitiesOfClass(VillagerSoldierEntity.class,
                            getBoundingBox().inflate(4), LivingEntity::isAlive).isEmpty();
                } else if (targetBlock == null
                        || !isDefensiveWork(level().getBlockState(targetBlock))) {
                    interrupted = true; // target already gone
                } else {
                    // Knocked away from the target: fuse is interrupted.
                    interrupted = distanceToSqr(Vec3.atCenterOf(targetBlock)) > 3.5 * 3.5;
                }
                if (interrupted) {
                    cancelFuse();
                } else if (++fuseTicks >= 60) { // 3 second fuse
                    detonate();
                }
                return;
            }
            setSwellDir(-1);

            if (--scanCooldown <= 0) {
                scanCooldown = 20;
                if (targetBlock == null || !isDefensiveWork(level().getBlockState(targetBlock)))
                    targetBlock = scanDefensiveWork();
            }

            boolean wantMove = false;
            if (targetBlock != null) {
                Vec3 center = Vec3.atCenterOf(targetBlock);
                double dist = Math.sqrt(distanceToSqr(center));
                if (dist <= 2.2) { // within 2 blocks of the works: light the fuse
                    fuseTicks = 0;
                    selfDestruct = false;
                    playSound(SoundEvents.CREEPER_PRIMED, 1.0f, 0.6f);
                    return;
                }
                wantMove = true;
                if (--repathCooldown <= 0) {
                    repathCooldown = 10;
                    getNavigation().moveTo(center.x, center.y, center.z, 1.0);
                }
            } else {
                // No defensive works in range: march toward the defenders but
                // do not explode on them (march state never detonates).
                LivingEntity defender = nearestDefender();
                if (defender instanceof TankEntity && distanceTo(defender) <= 3.5) {
                    // Tanks are a bomber target (tank weakness, v2.9).
                    fuseTicks = 0;
                    selfDestruct = false;
                    fuseOnTank = true;
                    playSound(SoundEvents.CREEPER_PRIMED, 1.0f, 0.6f);
                    return;
                }
                if (defender != null && distanceTo(defender) > (defender instanceof TankEntity ? 3.5 : 6)) {
                    wantMove = true;
                    if (--repathCooldown <= 0) {
                        repathCooldown = 10;
                        getNavigation().moveTo(defender, 1.0);
                    }
                } else {
                    getNavigation().stop();
                }
            }

            // Surrounded and immobile for 5s -> self-destruct. Low health
            // alone (far from target) never triggers this.
            int nearbySoldiers = level().getEntitiesOfClass(VillagerSoldierEntity.class,
                    getBoundingBox().inflate(3.5), LivingEntity::isAlive).size();
            if (wantMove && nearbySoldiers >= 2 && moved < 0.01) {
                if (++stuckTicks >= 100) {
                    stuckTicks = 0;
                    fuseTicks = 0;
                    selfDestruct = true;
                    playSound(SoundEvents.CREEPER_PRIMED, 1.0f, 0.6f);
                }
            } else {
                stuckTicks = Math.max(0, stuckTicks - 2);
            }
        }

        private void detonate() {
            if (level().isClientSide) return;
            ServerLevel sl = (ServerLevel) level();
            // Whitelist-only block destruction in radius 3: doors / fences /
            // gates / walls. Supply crate and barracks can never be destroyed.
            BlockPos origin = blockPosition();
            for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-3, -2, -3), origin.offset(3, 3, 3))) {
                if (pos.distSqr(origin) > 10) continue;
                BlockState state = sl.getBlockState(pos);
                if (!isDefensiveWork(state)) continue;
                // Durability works are chipped, not insta-broken (v2.8):
                // blast deals 200 durability damage - wood/iron cheval
                // break, diamond cheval (450) and wall brick (600) need
                // three bombers. Doors/fences/walls still blow open.
                if (com.teo.villagersoldiers.block.DefenseWorks.isWork(sl, pos))
                    com.teo.villagersoldiers.block.DefenseWorks.damage(sl, pos, 200.0f, this);
                else
                    sl.destroyBlock(pos, false);
            }
            // Damage: full to others, half to villager soldiers.
            for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class,
                    getBoundingBox().inflate(4.5), LivingEntity::isAlive)) {
                if (e == this) continue;
                double dist = distanceTo(e);
                if (dist > 4.5) continue;
                float dmg = (float) (16.0 * (1.0 - dist / 5.0));
                if (e instanceof VillagerSoldierEntity) dmg *= 0.5f;
                e.hurt(damageSources().explosion(this, this), dmg);
                Vec3 push = e.position().subtract(position());
                if (push.lengthSqr() > 0.001) {
                    push = push.normalize().scale(0.9);
                    e.setDeltaMovement(e.getDeltaMovement().add(push.x, 0.4, push.z));
                }
            }
            sl.sendParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 0.5, getZ(),
                    1, 0, 0, 0, 0);
            playSound(SoundEvents.GENERIC_EXPLODE, 1.0f, 0.8f);
            discard();
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(Items.GUNPOWDER); // killed before detonating: drops gunpowder
        }
    }

    // ---------------- Zombie sapper (v2.8) ----------------
    /**
     * Siege engineer: ignores soldiers while durability defensive works
     * (cheval / wall brick) stand within 48 blocks and bashes them down
     * with an iron pickaxe, 12 durability per second - far faster than a
     * normal monster. Fights back only when a soldier is on top of it,
     * and fights like infantry when no works remain.
     */
    public static class ZombieSapper extends Zombie {
        public ZombieSapper(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            goalSelector.addGoal(2, new SapperGoal(this));
            equip(this, worn(Items.IRON_PICKAXE, 0.3),
                    worn(Items.CHAINMAIL_HELMET, 0.4), worn(Items.LEATHER_CHESTPLATE, 0.4),
                    worn(Items.LEATHER_LEGGINGS, 0.4), worn(Items.LEATHER_BOOTS, 0.4));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 28.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.27)
                    .add(Attributes.FOLLOW_RANGE, 64.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() {
            return !getTags().contains(INVASION_TAG);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            if (random.nextFloat() < 0.3f) spawnAtLocation(Items.IRON_INGOT);
        }
    }

    static class SapperGoal extends Goal {
        private final ZombieSapper mob;
        private BlockPos workPos;
        private int bashCooldown;
        private int fightCooldown;
        private int scanCooldown;

        SapperGoal(ZombieSapper mob) {
            this.mob = mob;
            setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            if (!(mob.level() instanceof ServerLevel sl)) return false;
            if (--scanCooldown > 0) return workPos != null;
            scanCooldown = 20;
            workPos = com.teo.villagersoldiers.block.DefenseWorks.nearest(sl, mob.position(), 48);
            return workPos != null;
        }

        @Override
        public boolean canContinueToUse() {
            if (!(mob.level() instanceof ServerLevel sl) || workPos == null) return false;
            if (!com.teo.villagersoldiers.block.DefenseWorks.isWork(sl, workPos)) {
                workPos = com.teo.villagersoldiers.block.DefenseWorks.nearest(sl, mob.position(), 48);
            }
            return workPos != null;
        }

        @Override
        public void stop() { workPos = null; }

        @Override
        public void tick() {
            if (!(mob.level() instanceof ServerLevel sl) || workPos == null) return;
            // A soldier right on top of the sapper gets fought off first.
            LivingEntity target = mob.getTarget();
            if (target instanceof VillagerSoldierEntity && mob.distanceTo(target) < 3.0) {
                mob.getLookControl().setLookAt(target, 30f, 30f);
                if (mob.distanceTo(target) < 2.2 && --fightCooldown <= 0) {
                    fightCooldown = 20;
                    mob.swing(InteractionHand.MAIN_HAND);
                    mob.doHurtTarget(target);
                }
                return;
            }
            Vec3 center = Vec3.atCenterOf(workPos);
            mob.getLookControl().setLookAt(center.x, center.y, center.z);
            if (mob.position().distanceTo(center) > 2.4) {
                mob.getNavigation().moveTo(center.x, workPos.getY(), center.z, 1.1);
                return;
            }
            mob.getNavigation().stop();
            if (--bashCooldown > 0) return;
            bashCooldown = 20; // 12 durability damage per second
            mob.swing(InteractionHand.MAIN_HAND);
            com.teo.villagersoldiers.block.DefenseWorks.damage(sl, workPos, 12.0f, mob);
        }
    }

    // ---------------- Witch mage + stone golem (v2.8) ----------------
    /**
     * Battle mage: summons stone golems (max 2 alive per mage, 20s
     * cooldown) when defenders are near, and lobs poison at soldiers.
     * Kill the mage to stop the golem supply; summoned golems fight on.
     */
    public static class WitchMage extends Witch {
        private int summonCooldown = 60;
        private int castCooldown = 100;
        private int repath;

        public WitchMage(EntityType<? extends Witch> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().removeIf(g ->
                    g.getGoal() instanceof RangedAttackGoal
                            || g.getGoal() instanceof WaterAvoidingRandomStrollGoal);
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Witch.createAttributes()
                    .add(Attributes.MAX_HEALTH, 30.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.27)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        public int livingGolems() {
            return (int) level().getEntitiesOfClass(StoneGolem.class,
                    getBoundingBox().inflate(64),
                    g -> g.isAlive() && getUUID().equals(g.ownerUuid())).size();
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
            if (level().isClientSide || !(level() instanceof ServerLevel sl)) return;
            LivingEntity target = getTarget();
            // Keep 9-15 blocks from the fight.
            if (--repath <= 0) {
                repath = 15;
                if (target != null && distanceTo(target) < 9) {
                    Vec3 away = position().subtract(target.position()).normalize().scale(10).add(position());
                    getNavigation().moveTo(away.x, away.y, away.z, 1.15);
                } else if (target != null && distanceTo(target) > 16) {
                    getNavigation().moveTo(target, 0.9);
                }
            }
            if (--summonCooldown <= 0) {
                summonCooldown = 100; // retry check every 5s
                Player nearP = level().getNearestPlayer(this, 28.0);
                boolean defendersNear = !level().getEntitiesOfClass(VillagerSoldierEntity.class,
                        getBoundingBox().inflate(28), LivingEntity::isAlive).isEmpty()
                        || !level().getEntitiesOfClass(Villager.class,
                        getBoundingBox().inflate(28), LivingEntity::isAlive).isEmpty()
                        || (nearP != null && !nearP.isCreative() && !nearP.isSpectator());
                if (defendersNear && livingGolems() < 2) {
                    StoneGolem golem = VillagerSoldiers.STONE_GOLEM.get().create(sl);
                    if (golem != null) {
                        golem.setOwnerUuid(getUUID());
                        golem.moveTo(getX() + (random.nextDouble() - 0.5) * 4, getY(),
                                getZ() + (random.nextDouble() - 0.5) * 4, getYRot(), 0);
                        golem.finalizeSpawn(sl, sl.getCurrentDifficultyAt(golem.blockPosition()),
                                MobSpawnType.MOB_SUMMONED, null, null);
                        golem.setPersistenceRequired();
                        if (getTags().contains(INVASION_TAG)) golem.addTag(INVASION_TAG);
                        sl.addFreshEntity(golem);
                        sl.sendParticles(ParticleTypes.LARGE_SMOKE, golem.getX(), golem.getY() + 1,
                                golem.getZ(), 30, 0.6, 1.0, 0.6, 0.05);
                        playSound(SoundEvents.EVOKER_CAST_SPELL, 1.0f, 0.7f);
                        summonCooldown = 400; // 20s between summons
                    }
                }
            }
            if (--castCooldown <= 0) {
                castCooldown = 100;
                if (target instanceof VillagerSoldierEntity && distanceTo(target) < 18) {
                    ThrownPotion tp = new ThrownPotion(level(), this);
                    tp.setItem(PotionUtils.setPotion(new ItemStack(Items.SPLASH_POTION), Potions.POISON));
                    Vec3 dest = target.position().add(0, 1, 0);
                    Vec3 dir = dest.subtract(position().add(0, getEyeHeight(), 0));
                    tp.shoot(dir.x, dir.y + dir.horizontalDistance() * 0.18, dir.z, 0.75f, 2.0f);
                    level().addFreshEntity(tp);
                    playSound(SoundEvents.WITCH_THROW, 1.0f, 0.9f);
                }
            }
        }
    }

    /**
     * Stone golem: 70 HP siege brute. High melee damage, a charging dash
     * that slams soldiers with heavy knockback, and it smashes chevals /
     * wall bricks blocking its path (60 durability per smash, debris
     * flying). Summoned by witch mages, at most 2 per mage.
     */
    public static class StoneGolem extends net.minecraft.world.entity.animal.IronGolem {
        private java.util.UUID ownerUuid;
        private int dashCooldown = 100;
        private int dashTicks = 0;
        private boolean dashHitDone = false;
        private int smashCooldown = 0;

        public StoneGolem(EntityType<? extends net.minecraft.world.entity.animal.IronGolem> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().clear();
            targetSelector.getAvailableGoals().clear();
            goalSelector.addGoal(1, new FloatGoal(this));
            goalSelector.addGoal(2, new net.minecraft.world.entity.ai.goal.MeleeAttackGoal(this, 1.0, true));
            goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 0.6));
            goalSelector.addGoal(6, new net.minecraft.world.entity.ai.goal.LookAtPlayerGoal(this, Player.class, 8.0f));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return net.minecraft.world.entity.animal.IronGolem.createAttributes()
                    .add(Attributes.MAX_HEALTH, 70.0)
                    .add(Attributes.ATTACK_DAMAGE, 12.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.24)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.8)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        public java.util.UUID ownerUuid() { return ownerUuid; }
        public void setOwnerUuid(java.util.UUID uuid) { this.ownerUuid = uuid; }

        @Override
        public void addAdditionalSaveData(CompoundTag tag) {
            super.addAdditionalSaveData(tag);
            if (ownerUuid != null) tag.putUUID("VSOwner", ownerUuid);
        }

        @Override
        public void readAdditionalSaveData(CompoundTag tag) {
            super.readAdditionalSaveData(tag);
            if (tag.hasUUID("VSOwner")) ownerUuid = tag.getUUID("VSOwner");
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            boolean ok = super.doHurtTarget(target);
            if (ok && target instanceof LivingEntity le) {
                Vec3 dir = le.position().subtract(position());
                if (dir.lengthSqr() > 0.01) {
                    dir = dir.normalize().scale(1.2);
                    le.push(dir.x, 0.45, dir.z); // heavy knockback
                }
            }
            return ok;
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
            if (level().isClientSide || !(level() instanceof ServerLevel sl)) return;
            LivingEntity target = getTarget();

            // Smash defensive works blocking the way (cheval / wall brick).
            if (--smashCooldown <= 0) {
                smashCooldown = 20;
                BlockPos work = com.teo.villagersoldiers.block.DefenseWorks.nearest(sl, position(), 3.4);
                if (work != null && target != null
                        && Vec3.atCenterOf(work).distanceTo(target.position()) < distanceTo(target)) {
                    swing(InteractionHand.MAIN_HAND);
                    com.teo.villagersoldiers.block.DefenseWorks.damage(sl, work, 60.0f, this);
                    sl.sendParticles(ParticleTypes.EXPLOSION, work.getX() + 0.5, work.getY() + 0.8,
                            work.getZ() + 0.5, 6, 0.4, 0.4, 0.4, 0.1);
                    playSound(SoundEvents.IRON_GOLEM_ATTACK, 1.0f, 0.6f);
                }
            }

            // Charging dash: 6-16 blocks out, slam on contact.
            if (dashTicks > 0) {
                dashTicks--;
                if (target != null && !dashHitDone && distanceTo(target) < 2.4) {
                    dashHitDone = true;
                    target.hurt(damageSources().mobAttack(this), 14.0f);
                    Vec3 dir = target.position().subtract(position());
                    if (dir.lengthSqr() > 0.01) {
                        dir = dir.normalize().scale(1.7);
                        target.push(dir.x, 0.65, dir.z);
                    }
                    playSound(SoundEvents.IRON_GOLEM_ATTACK, 1.2f, 0.8f);
                }
            } else if (--dashCooldown <= 0) {
                dashCooldown = 40; // retry check
                if (target != null && onGround()) {
                    double dist = distanceTo(target);
                    if (dist >= 6 && dist <= 16 && getSensing().hasLineOfSight(target)) {
                        Vec3 dir = target.position().subtract(position());
                        dir = new Vec3(dir.x, 0, dir.z).normalize().scale(1.15);
                        setDeltaMovement(dir.x, 0.38, dir.z);
                        dashTicks = 14;
                        dashHitDone = false;
                        dashCooldown = 160; // 8s between charges
                        playSound(SoundEvents.IRON_GOLEM_STEP, 1.2f, 0.6f);
                    }
                }
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(Items.COBBLESTONE, 3 + random.nextInt(3));
        }
    }

    // ---------------- Skeleton rider ----------------
    /**
     * Mounted skeleton on a low-health skeleton horse. Charges the back line:
     * healers and archers first. A mounted charge hit knocks the target down
     * (heavy slowness + knockback for 1s). Kill the horse first.
     */
    public static class SkeletonRider extends Skeleton {
        private boolean horseSpawned = false;
        private int attackCooldown = 0;
        private int knockdownCooldown = 0;
        private int repathCooldown = 0;

        public SkeletonRider(EntityType<? extends Skeleton> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().removeIf(g -> !(g.getGoal() instanceof FloatGoal));
            equip(this, worn(Items.IRON_SWORD, 0.3),
                    worn(Items.CHAINMAIL_HELMET, 0.4), worn(Items.CHAINMAIL_CHESTPLATE, 0.4),
                    worn(Items.AIR, 0), worn(Items.AIR, 0));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return AbstractSkeleton.createAttributes()
                    .add(Attributes.MAX_HEALTH, 20.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.27)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        @Override
        protected boolean isSunBurnTick() {
            return !getTags().contains(INVASION_TAG) && super.isSunBurnTick();
        }

        /**
         * Sit on the skeleton horse like a player: vanilla Player overrides
         * this to -0.35 while the Entity default is 0, which left the rider
         * hovering above the saddle (same fix as villager cavalry in 2.6.3).
         */
        @Override
        public double getMyRidingOffset() {
            return -0.35;
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
        }

        @Override
        public void reassessWeaponGoal() {
        }

        private void spawnHorse() {
            if (!(level() instanceof ServerLevel sl)) return;
            SkeletonHorse horse = EntityType.SKELETON_HORSE.create(sl);
            if (horse == null) return;
            horse.moveTo(getX(), getY(), getZ(), getYRot(), 0);
            horse.setTamed(true);
            horse.equipSaddle(SoundSource.HOSTILE);
            horse.setPersistenceRequired();
            horse.getAttribute(Attributes.MAX_HEALTH).setBaseValue(15.0);
            horse.setHealth(15.0f);
            if (horse.getAttribute(Attributes.MOVEMENT_SPEED) != null)
                horse.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.32);
            horse.addTag("vs_rider_horse");
            sl.addFreshEntity(horse);
            startRiding(horse, true);
        }

        /** Back line first: healers/archers, then other soldiers, then villagers. */
        private void pickTarget() {
            if (tickCount % 20 != 0) return;
            List<VillagerSoldierEntity> soldiers = level().getEntitiesOfClass(
                    VillagerSoldierEntity.class, getBoundingBox().inflate(64), LivingEntity::isAlive);
            soldiers.sort(Comparator.comparingDouble(this::distanceToSqr));
            for (VillagerSoldierEntity s : soldiers) {
                if (s.getSoldierClass() == SoldierClass.HEALER
                        || s.getSoldierClass() == SoldierClass.ARCHER
                        || s.getSoldierClass() == SoldierClass.CROSSBOWMAN
                        || s.getSoldierClass() == SoldierClass.PRIEST) {
                    setTarget(s);
                    return;
                }
            }
            if (!soldiers.isEmpty()) { setTarget(soldiers.get(0)); return; }
            List<Villager> villagers = level().getEntitiesOfClass(
                    Villager.class, getBoundingBox().inflate(64), LivingEntity::isAlive);
            if (!villagers.isEmpty()) {
                villagers.sort(Comparator.comparingDouble(this::distanceToSqr));
                setTarget(villagers.get(0));
                return;
            }
            Player p = level().getNearestPlayer(this, 64);
            if (p != null && !p.isCreative() && !p.isSpectator()) setTarget(p);
        }

        private void steerMountToward(Vec3 dest, double blocksPerTick) {
            if (!(getVehicle() instanceof Mob mount)) return;
            Vec3 to = dest.subtract(mount.position());
            double horiz = Math.sqrt(to.x * to.x + to.z * to.z);
            if (horiz < 0.05) return;
            double step = Math.min(blocksPerTick, horiz);
            Vec3 delta = new Vec3(to.x / horiz * step, 0, to.z / horiz * step);
            float yaw = (float) (Math.atan2(-delta.x, delta.z) * 180.0 / Math.PI);
            mount.setYRot(yaw);
            mount.yBodyRot = yaw;
            mount.yHeadRot = yaw;
            setYRot(yaw);
            mount.move(net.minecraft.world.entity.MoverType.SELF, delta);
            mount.setDeltaMovement(delta.x, mount.getDeltaMovement().y, delta.z);
        }

        @Override
        public void tick() {
            super.tick();
            if (level().isClientSide) return;
            if (!horseSpawned) {
                horseSpawned = true;
                if (!isPassenger()) spawnHorse();
            }
            pickTarget();
            if (attackCooldown > 0) attackCooldown--;
            if (knockdownCooldown > 0) knockdownCooldown--;
            LivingEntity t = getTarget();
            if (t == null || !t.isAlive()) return;
            getLookControl().setLookAt(t, 30f, 30f);
            double dist = distanceTo(t);
            boolean mounted = isPassenger();
            if (mounted) {
                if (dist > 2.4) steerMountToward(t.position(), dist > 8 ? 0.34 : 0.26);
            } else if (--repathCooldown <= 0) {
                repathCooldown = 10;
                getNavigation().moveTo(t, 1.25);
            }
            double reach = mounted ? 3.2 : 2.2;
            if (dist < reach && attackCooldown <= 0) {
                swing(InteractionHand.MAIN_HAND);
                boolean hit = doHurtTarget(t);
                attackCooldown = 20;
                if (hit && mounted && knockdownCooldown <= 0) {
                    // Charge knockdown: down for 1s, heavy knockback.
                    knockdownCooldown = 140;
                    t.hurt(damageSources().mobAttack(this), 2.0f);
                    t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 20, 6));
                    t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 20, 2));
                    Vec3 push = t.position().subtract(position());
                    if (push.lengthSqr() > 0.001) {
                        push = push.normalize().scale(0.85);
                        t.setDeltaMovement(push.x, 0.38, push.z);
                    }
                    playSound(SoundEvents.HORSE_GALLOP, 1.0f, 0.7f);
                }
            }
        }

        @Override
        public void addAdditionalSaveData(CompoundTag tag) {
            super.addAdditionalSaveData(tag);
            tag.putBoolean("VSHorseSpawned", horseSpawned);
        }

        @Override
        public void readAdditionalSaveData(CompoundTag tag) {
            super.readAdditionalSaveData(tag);
            horseSpawned = tag.getBoolean("VSHorseSpawned");
        }
    }

    // ---------------- Spider scout ----------------
    /**
     * Fast wall-climbing scout that rushes villagers first (walls are not
     * absolute). Poisonous bite. Invasion waves cap scouts at 8.
     */
    public static class SpiderScout extends Spider {
        public SpiderScout(EntityType<? extends Spider> type, Level level) {
            super(type, level);
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Spider.createAttributes()
                    .add(Attributes.MAX_HEALTH, 16.0)
                    .add(Attributes.ATTACK_DAMAGE, 3.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.36)
                    .add(Attributes.FOLLOW_RANGE, 64.0);
        }

        @Override
        public void tick() {
            super.tick();
            if (level().isClientSide || tickCount % 20 != 0) return;
            // Villagers first, then soldiers, then players.
            List<Villager> villagers = level().getEntitiesOfClass(
                    Villager.class, getBoundingBox().inflate(64), LivingEntity::isAlive);
            if (!villagers.isEmpty()) {
                villagers.sort(Comparator.comparingDouble(this::distanceToSqr));
                setTarget(villagers.get(0));
                return;
            }
            List<VillagerSoldierEntity> soldiers = level().getEntitiesOfClass(
                    VillagerSoldierEntity.class, getBoundingBox().inflate(64), LivingEntity::isAlive);
            if (!soldiers.isEmpty()) {
                soldiers.sort(Comparator.comparingDouble(this::distanceToSqr));
                setTarget(soldiers.get(0));
                return;
            }
            Player p = level().getNearestPlayer(this, 64);
            if (p != null && !p.isCreative() && !p.isSpectator()) setTarget(p);
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            boolean hit = super.doHurtTarget(target);
            if (hit && target instanceof LivingEntity living && random.nextFloat() < 0.35f)
                living.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 0));
            return hit;
        }
    }

    // ---------------- Zombie elite (phase 3) ----------------
    /**
     * Squad leader: zombie villager in a full diamond set with sword+shield.
     * Block-counter: raises the shield against incoming hits, then strikes
     * back with knockback. At half health it roars and summons 2 zombie
     * infantry (once). Easter egg: vanilla curing still works - weakness +
     * golden apple converts it back into a villager.
     */
    public static class ZombieElite extends ZombieVillager {
        private int blockTicks = 0;
        private int blockCooldown = 0;
        private LivingEntity counterTarget;
        private boolean summoned = false;

        public ZombieElite(EntityType<? extends ZombieVillager> type, Level level) {
            super(type, level);
            equip(this, worn(Items.DIAMOND_SWORD, 0.2),
                    worn(Items.DIAMOND_HELMET, 0.3), worn(Items.DIAMOND_CHESTPLATE, 0.3),
                    worn(Items.DIAMOND_LEGGINGS, 0.3), worn(Items.DIAMOND_BOOTS, 0.3));
            setItemSlot(EquipmentSlot.OFFHAND, worn(Items.SHIELD, 0.2));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 45.0)
                    .add(Attributes.ATTACK_DAMAGE, 6.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.27)
                    .add(Attributes.FOLLOW_RANGE, 64.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.4)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() {
            return !getTags().contains(INVASION_TAG);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
        }

        @Nullable
        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance diff,
                                            MobSpawnType reason, @Nullable SpawnGroupData data,
                                            @Nullable CompoundTag tag) {
            SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data, tag);
            setBaby(false);
            // No profession: plain zombie-villager look under the diamond set.
            setVillagerData(new VillagerData(VillagerType.PLAINS, VillagerProfession.NONE, 1));
            return d;
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            // Raise the shield before the hit lands so vanilla shield logic
            // blocks it, then counter after the block window.
            if (!level().isClientSide && !isConverting() && blockTicks <= 0 && blockCooldown <= 0
                    && source.getEntity() instanceof LivingEntity attacker
                    && attacker.isAlive() && !(attacker instanceof ZombieElite)
                    && distanceTo(attacker) < 8 && random.nextFloat() < 0.5f) {
                double dx = attacker.getX() - getX(), dz = attacker.getZ() - getZ();
                setYRot((float) (Math.atan2(-dx, dz) * 180.0 / Math.PI));
                yBodyRot = getYRot();
                startUsingItem(InteractionHand.OFF_HAND);
                blockTicks = 20;
                blockCooldown = 100;
                counterTarget = attacker;
            }
            return super.hurt(source, amount);
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
            if (level().isClientSide) return;
            if (blockCooldown > 0) blockCooldown--;
            if (blockTicks > 0) {
                getNavigation().stop();
                if (--blockTicks == 0) {
                    stopUsingItem();
                    if (counterTarget != null && counterTarget.isAlive()
                            && distanceTo(counterTarget) < 3.8) {
                        swing(InteractionHand.MAIN_HAND);
                        doHurtTarget(counterTarget);
                        Vec3 push = counterTarget.position().subtract(position());
                        if (push.lengthSqr() > 0.001) {
                            push = push.normalize().scale(0.7);
                            counterTarget.setDeltaMovement(push.x, 0.35, push.z);
                        }
                        playSound(SoundEvents.SHIELD_BLOCK, 1.0f, 0.7f);
                    }
                    counterTarget = null;
                }
            }
            // Half health: roar and summon shieldbearer + berserker, once.
            if (!summoned && !isConverting() && getHealth() <= getMaxHealth() * 0.5f
                    && level() instanceof ServerLevel sl) {
                summoned = true;
                playSound(SoundEvents.RAVAGER_ROAR, 1.2f, 0.6f);
                sl.sendParticles(ParticleTypes.ANGRY_VILLAGER, getX(), getY() + 2.1, getZ(),
                        10, 0.5, 0.3, 0.5, 0.05);
                EntityType<? extends Mob>[] reinforcements = new EntityType[]{
                        VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(),
                        VillagerSoldiers.ZOMBIE_BERSERKER.get()
                };
                for (EntityType<? extends Mob> rt : reinforcements) {
                    Mob mob = rt.create(sl);
                    if (mob == null) continue;
                    double a = random.nextDouble() * Math.PI * 2;
                    mob.moveTo(getX() + Math.cos(a) * 2.0, getY(), getZ() + Math.sin(a) * 2.0,
                            random.nextFloat() * 360, 0);
                    mob.finalizeSpawn(sl, sl.getCurrentDifficultyAt(mob.blockPosition()),
                            MobSpawnType.MOB_SUMMONED, null, null);
                    mob.setPersistenceRequired();
                    if (getTags().contains(INVASION_TAG)) mob.addTag(INVASION_TAG);
                    sl.addFreshEntity(mob);
                }
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(Items.GOLDEN_APPLE);
            if (random.nextFloat() < 0.5f) spawnAtLocation(VillagerSoldiers.XP_CRYSTAL.get());
        }

        @Override
        public void addAdditionalSaveData(CompoundTag tag) {
            super.addAdditionalSaveData(tag);
            tag.putBoolean("VSSummoned", summoned);
        }

        @Override
        public void readAdditionalSaveData(CompoundTag tag) {
            super.readAdditionalSaveData(tag);
            summoned = tag.getBoolean("VSSummoned");
        }
    }

    // ---------------- Lich King boss (phase 3) ----------------
    /**
     * Boss: enlarged wither skeleton with a crown, HP 220, diamond set and
     * enchanted sword. Three phases:
     *  1 (>66%): mounted charge on a skeleton horse, summons infantry.
     *  2 (33-66%): dismounts, block-counter + wither nova (telegraphed AoE).
     *  3 (<33%): enrage - faster, stronger, summons a witch priest, wither hits.
     * Leads the decisive invasion wave. Drops undead cores + xp crystals.
     */
    public static class LichKing extends WitherSkeleton {
        private final ServerBossEvent bossBar = new ServerBossEvent(
                Component.translatable("entity.villagersoldiers.lich_king"),
                BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.NOTCHED_10);
        private boolean horseSpawned = false;
        private boolean priestSummoned = false;
        private int phase = 1;
        private int summonCooldown = 300;
        private int novaCooldown = 160;
        private int novaTelegraph = -1;
        private int blockTicks = 0;
        private int blockCooldown = 0;
        private LivingEntity counterTarget;
        private int attackCooldown = 0;
        private int repathCooldown = 0;

        public LichKing(EntityType<? extends WitherSkeleton> type, Level level) {
            super(type, level);
            goalSelector.getAvailableGoals().removeIf(g -> !(g.getGoal() instanceof FloatGoal));
            ItemStack sword = worn(Items.DIAMOND_SWORD, 0.1);
            sword.enchant(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS, 2);
            equip(this, sword,
                    worn(Items.AIR, 0), worn(Items.DIAMOND_CHESTPLATE, 0.2),
                    worn(Items.DIAMOND_LEGGINGS, 0.2), worn(Items.DIAMOND_BOOTS, 0.2));
            setItemSlot(EquipmentSlot.OFFHAND, worn(Items.SHIELD, 0.2));
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return WitherSkeleton.createAttributes()
                    .add(Attributes.MAX_HEALTH, 220.0)
                    .add(Attributes.ATTACK_DAMAGE, 6.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.28)
                    .add(Attributes.FOLLOW_RANGE, 64.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.7);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
        }

        @Override
        public void reassessWeaponGoal() {
        }

        @Nullable
        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance diff,
                                            MobSpawnType reason, @Nullable SpawnGroupData data,
                                            @Nullable CompoundTag tag) {
            SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data, tag);
            if (getAttribute(Attributes.ATTACK_DAMAGE) != null) {
                getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(6.0);
            }
            return d;
        }

        @Override
        public void startSeenByPlayer(ServerPlayer player) {
            super.startSeenByPlayer(player);
            bossBar.addPlayer(player);
        }

        @Override
        public void stopSeenByPlayer(ServerPlayer player) {
            super.stopSeenByPlayer(player);
            bossBar.removePlayer(player);
        }

        private void spawnHorse(ServerLevel sl) {
            SkeletonHorse horse = EntityType.SKELETON_HORSE.create(sl);
            if (horse == null) return;
            horse.moveTo(getX(), getY(), getZ(), getYRot(), 0);
            horse.setTamed(true);
            horse.equipSaddle(SoundSource.HOSTILE);
            horse.setPersistenceRequired();
            horse.getAttribute(Attributes.MAX_HEALTH).setBaseValue(30.0);
            horse.setHealth(30.0f);
            if (horse.getAttribute(Attributes.MOVEMENT_SPEED) != null)
                horse.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.32);
            horse.addTag("vs_lich_horse");
            sl.addFreshEntity(horse);
            startRiding(horse, true);
        }

        private int allyCount(double range) {
            return level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(range),
                    m -> m != this && m.isAlive()
                            && (m.getMobType() == MobType.UNDEAD || m instanceof WitchPriest)).size();
        }

        private void summon(ServerLevel sl, EntityType<? extends Mob> type, int count) {
            for (int i = 0; i < count; i++) {
                Mob mob = type.create(sl);
                if (mob == null) continue;
                double a = random.nextDouble() * Math.PI * 2;
                mob.moveTo(getX() + Math.cos(a) * 3.0, getY(), getZ() + Math.sin(a) * 3.0,
                        random.nextFloat() * 360, 0);
                mob.finalizeSpawn(sl, sl.getCurrentDifficultyAt(mob.blockPosition()),
                        MobSpawnType.MOB_SUMMONED, null, null);
                mob.setPersistenceRequired();
                if (getTags().contains(INVASION_TAG)) mob.addTag(INVASION_TAG);
                sl.addFreshEntity(mob);
                sl.sendParticles(ParticleTypes.SOUL, mob.getX(), mob.getY() + 1.0, mob.getZ(),
                        12, 0.4, 0.6, 0.4, 0.03);
            }
            playSound(SoundEvents.WITHER_SPAWN, 0.8f, 1.4f);
        }

        private void witherNova(ServerLevel sl) {
            sl.sendParticles(ParticleTypes.EXPLOSION, getX(), getY() + 1.0, getZ(),
                    8, 2.5, 0.5, 2.5, 0.1);
            playSound(SoundEvents.WITHER_SHOOT, 1.2f, 0.6f);
            for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class,
                    getBoundingBox().inflate(6), LivingEntity::isAlive)) {
                if (e == this || e.getMobType() == MobType.UNDEAD || e instanceof WitchPriest)
                    continue;
                if (distanceTo(e) > 6) continue;
                e.hurt(damageSources().magic(), 4.0f);
                e.addEffect(new MobEffectInstance(MobEffects.WITHER, 80, 1));
                Vec3 push = e.position().subtract(position());
                if (push.lengthSqr() > 0.001) {
                    push = push.normalize().scale(0.8);
                    e.setDeltaMovement(push.x, 0.4, push.z);
                }
            }
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            if (!level().isClientSide && phase >= 2 && !isPassenger()
                    && blockTicks <= 0 && blockCooldown <= 0
                    && source.getEntity() instanceof LivingEntity attacker
                    && attacker.isAlive() && distanceTo(attacker) < 8
                    && random.nextFloat() < 0.5f) {
                double dx = attacker.getX() - getX(), dz = attacker.getZ() - getZ();
                setYRot((float) (Math.atan2(-dx, dz) * 180.0 / Math.PI));
                yBodyRot = getYRot();
                startUsingItem(InteractionHand.OFF_HAND);
                blockTicks = 20;
                blockCooldown = 120;
                counterTarget = attacker;
            }
            return super.hurt(source, amount);
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this);
            if (!(level() instanceof ServerLevel sl)) return;
            bossBar.setProgress(Math.max(0.0f, getHealth() / getMaxHealth()));
            if (!horseSpawned) {
                horseSpawned = true;
                if (!isPassenger()) spawnHorse(sl);
            }
            float ratio = getHealth() / getMaxHealth();
            int newPhase = ratio > 0.66f ? 1 : (ratio > 0.33f ? 2 : 3);
            if (newPhase > phase) {
                phase = newPhase;
                playSound(SoundEvents.WITHER_SPAWN, 1.2f, 0.8f);
                sl.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, getX(), getY() + 1.5, getZ(),
                        40, 0.8, 1.0, 0.8, 0.05);
                if (phase == 2 && getVehicle() != null) {
                    // Dismount: the steed crumbles to soul flame.
                    net.minecraft.world.entity.Entity horse = getVehicle();
                    stopRiding();
                    horse.discard();
                }
                if (phase == 3) {
                    double curSpd = getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                    getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(Math.max(0.36, curSpd * 1.15));
                    double curDmg = getAttribute(Attributes.ATTACK_DAMAGE).getBaseValue();
                    getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(Math.max(10.0, curDmg + 2.5));
                    addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 20 * 60, 0));
                    if (!priestSummoned) {
                        priestSummoned = true;
                        summon(sl, VillagerSoldiers.WITCH_PRIEST.get(), 1);
                    }
                }
            }
            if (blockCooldown > 0) blockCooldown--;
            if (blockTicks > 0) {
                getNavigation().stop();
                if (--blockTicks == 0) {
                    stopUsingItem();
                    if (counterTarget != null && counterTarget.isAlive()
                            && distanceTo(counterTarget) < 4.2) {
                        swing(InteractionHand.MAIN_HAND);
                        doHurtTarget(counterTarget);
                        Vec3 push = counterTarget.position().subtract(position());
                        if (push.lengthSqr() > 0.001) {
                            push = push.normalize().scale(0.9);
                            counterTarget.setDeltaMovement(push.x, 0.4, push.z);
                        }
                    }
                    counterTarget = null;
                }
                return;
            }
            // Summons (capped so the arena cannot flood).
            if (--summonCooldown <= 0) {
                summonCooldown = phase == 3 ? 400 : 500;
                if (allyCount(48) < 16) {
                    List<EntityType<? extends Mob>> pool = List.of(
                            VillagerSoldiers.ZOMBIE_BERSERKER.get(),
                            VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(),
                            VillagerSoldiers.ZOMBIE_HALBERDIER.get(),
                            VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get());
                    summon(sl, pool.get(random.nextInt(pool.size())), 1);
                    summon(sl, pool.get(random.nextInt(pool.size())), 1);
                }
            }
            // Wither nova from phase 2, telegraphed for 1s.
            if (phase >= 2) {
                if (novaTelegraph > 0) {
                    sl.sendParticles(ParticleTypes.SOUL_FIRE_FLAME,
                            getX(), getY() + 0.3, getZ(), 6, 3.0, 0.2, 3.0, 0.02);
                    if (--novaTelegraph == 0) witherNova(sl);
                } else if (--novaCooldown <= 0) {
                    novaCooldown = 280;
                    novaTelegraph = 20;
                    playSound(SoundEvents.WITHER_AMBIENT, 1.2f, 0.6f);
                }
            }
            // Movement / melee (manual, like the skeleton rider).
            if (attackCooldown > 0) attackCooldown--;
            LivingEntity t = getTarget();
            if (t == null || !t.isAlive()) return;
            getLookControl().setLookAt(t, 30f, 30f);
            double dist = distanceTo(t);
            boolean mounted = isPassenger();
            if (mounted) {
                if (dist > 2.8 && getVehicle() instanceof Mob mount) {
                    Vec3 to = t.position().subtract(mount.position());
                    double horiz = Math.sqrt(to.x * to.x + to.z * to.z);
                    if (horiz > 0.05) {
                        double step = Math.min(dist > 8 ? 0.36 : 0.28, horiz);
                        Vec3 delta = new Vec3(to.x / horiz * step, 0, to.z / horiz * step);
                        float yaw = (float) (Math.atan2(-delta.x, delta.z) * 180.0 / Math.PI);
                        mount.setYRot(yaw); mount.yBodyRot = yaw; mount.yHeadRot = yaw;
                        setYRot(yaw);
                        mount.move(net.minecraft.world.entity.MoverType.SELF, delta);
                        mount.setDeltaMovement(delta.x, mount.getDeltaMovement().y, delta.z);
                    }
                }
            } else if (dist > 2.6 && --repathCooldown <= 0) {
                repathCooldown = 10;
                getNavigation().moveTo(t, phase == 3 ? 1.5 : 1.25);
            }
            double reach = mounted ? 3.6 : 3.0;
            if (dist < reach && attackCooldown <= 0) {
                swing(InteractionHand.MAIN_HAND);
                doHurtTarget(t); // vanilla wither-skeleton hit applies wither
                attackCooldown = phase == 3 ? 16 : 20;
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(new ItemStack(VillagerSoldiers.UNDEAD_CORE.get(), 3));
            spawnAtLocation(new ItemStack(VillagerSoldiers.XP_CRYSTAL.get(), 2));
            spawnAtLocation(Items.NETHERITE_SCRAP);
        }

        @Override
        public void die(DamageSource cause) {
            bossBar.removeAllPlayers();
            super.die(cause);
        }

        @Override
        public void addAdditionalSaveData(CompoundTag tag) {
            super.addAdditionalSaveData(tag);
            tag.putBoolean("VSHorseSpawned", horseSpawned);
            tag.putBoolean("VSPriestSummoned", priestSummoned);
            tag.putInt("VSPhase", phase);
        }

        @Override
        public void readAdditionalSaveData(CompoundTag tag) {
            super.readAdditionalSaveData(tag);
            horseSpawned = tag.getBoolean("VSHorseSpawned");
            priestSummoned = tag.getBoolean("VSPriestSummoned");
            phase = Math.max(1, tag.getInt("VSPhase"));
        }
    }

    // ---------------- Zombie Shieldbearer ----------------
    public static class ZombieShieldbearer extends Zombie {
        private int shieldDisabledTicks = 0;
        private int bashCooldown = 80;

        public ZombieShieldbearer(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.IRON_AXE, 0.25));
            setItemSlot(EquipmentSlot.OFFHAND, worn(Items.SHIELD, 0.15));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 36.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.22)
                    .add(Attributes.ARMOR, 8.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.65)
                    .add(Attributes.FOLLOW_RANGE, 40.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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

        private boolean isFrontal(DamageSource source) {
            Vec3 srcPos = source.getSourcePosition();
            if (srcPos == null && source.getDirectEntity() != null) srcPos = source.getDirectEntity().position();
            if (srcPos == null) return false;
            Vec3 look = getViewVector(1.0f);
            Vec3 flatLook = new Vec3(look.x, 0, look.z);
            Vec3 flatTo = new Vec3(srcPos.x - getX(), 0, srcPos.z - getZ());
            if (flatLook.lengthSqr() < 1e-4 || flatTo.lengthSqr() < 1e-4) return false;
            return flatLook.normalize().dot(flatTo.normalize()) > 0.0;
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            if (!level().isClientSide && shieldDisabledTicks <= 0 && isFrontal(source)) {
                if (source.getDirectEntity() instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow) {
                    boolean piercing = arrow.getPierceLevel() > 0 || arrow.getPersistentData().getBoolean("VSPierce");
                    if (piercing) {
                        stopUsingItem();
                        shieldDisabledTicks = 40;
                        playSound(SoundEvents.SHIELD_BREAK, 1.0f, 0.9f);
                        return super.hurt(source, amount * 0.70f);
                    } else {
                        boolean wasUsing = isUsingItem();
                        if (wasUsing) stopUsingItem();
                        playSound(SoundEvents.SHIELD_BLOCK, 1.0f, 0.85f);
                        boolean res = super.hurt(source, amount * 0.30f);
                        if (wasUsing && isAlive()) startUsingItem(InteractionHand.OFF_HAND);
                        return res;
                    }
                }
                if (source.getDirectEntity() instanceof LivingEntity atk
                        && atk.getMainHandItem().getItem() instanceof net.minecraft.world.item.AxeItem) {
                    stopUsingItem();
                    shieldDisabledTicks = 80;
                    playSound(SoundEvents.SHIELD_BREAK, 1.0f, 0.85f);
                }
            }
            return super.hurt(source, amount);
        }

        @Override
        public void tick() {
            super.tick();
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide) return;
            if (shieldDisabledTicks > 0) {
                shieldDisabledTicks--;
                if (isUsingItem()) stopUsingItem();
            }
            if (bashCooldown > 0) bashCooldown--;
            LivingEntity t = getTarget();
            if (t != null && t.isAlive()) {
                double dist = distanceTo(t);
                if (shieldDisabledTicks <= 0 && dist > 2.8 && swinging == false) {
                    if (!isUsingItem()) startUsingItem(InteractionHand.OFF_HAND);
                } else if (isUsingItem() && (dist <= 2.8 || swinging)) {
                    stopUsingItem();
                }
                if (shieldDisabledTicks <= 0 && dist < 2.8 && bashCooldown <= 0) {
                    bashCooldown = 120;
                    t.hurt(damageSources().mobAttack(this), 3.0f);
                    Vec3 push = t.position().subtract(position());
                    push = new Vec3(push.x, 0, push.z);
                    if (push.lengthSqr() > 1e-4) {
                        push = push.normalize().scale(0.85);
                        t.setDeltaMovement(t.getDeltaMovement().add(push.x, 0.3, push.z));
                    }
                    t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 0));
                    playSound(SoundEvents.SHIELD_BLOCK, 1.0f, 0.75f);
                }
            } else if (isUsingItem()) {
                stopUsingItem();
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.35f) spawnAtLocation(Items.IRON_INGOT);
        }
    }

    // ---------------- Zombie Plaguebearer ----------------
    public static class ZombiePlaguebearer extends Zombie {
        public ZombiePlaguebearer(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.BONE, 0.0));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 28.0)
                    .add(Attributes.ATTACK_DAMAGE, 3.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.23)
                    .add(Attributes.ARMOR, 3.0)
                    .add(Attributes.FOLLOW_RANGE, 40.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() {
            return !getTags().contains(INVASION_TAG);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (!level().isClientSide && tickCount % 12 == 0 && level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.SNEEZE, getX(), getY() + 1.1, getZ(), 2, 0.3, 0.4, 0.3, 0.02);
            }
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            boolean ok = super.doHurtTarget(target);
            if (ok && target instanceof LivingEntity le) {
                le.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 0));
                le.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, 0));
            }
            return ok;
        }

        @Override
        public void die(DamageSource cause) {
            if (!level().isClientSide && level() instanceof ServerLevel sl) {
                net.minecraft.world.entity.AreaEffectCloud cloud =
                        new net.minecraft.world.entity.AreaEffectCloud(sl, getX(), getY() + 0.35, getZ());
                cloud.setOwner(this);
                cloud.setRadius(3.2f);
                cloud.setDuration(120);
                cloud.setWaitTime(5);
                cloud.setPotion(Potions.POISON);
                sl.addFreshEntity(cloud);
                sl.sendParticles(ParticleTypes.SNEEZE, getX(), getY() + 0.9, getZ(), 18, 0.8, 0.5, 0.8, 0.04);
                playSound(SoundEvents.SLIME_SQUISH, 1.0f, 0.7f);
            }
            super.die(cause);
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.60f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.35f) {
                spawnAtLocation(random.nextBoolean() ? Items.SPIDER_EYE : Items.POISONOUS_POTATO);
            }
        }
    }

    // ---------------- Zombie Sprinter ----------------
    public static class ZombieSprinter extends Zombie {
        private int pounceCooldown = 60;
        private int pounceWindow = 0;

        public ZombieSprinter(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.STONE_SWORD, 0.2));
            setItemSlot(EquipmentSlot.OFFHAND, worn(Items.STONE_SWORD, 0.4));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 18.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.35)
                    .add(Attributes.ARMOR, 1.0)
                    .add(Attributes.FOLLOW_RANGE, 44.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() {
            return !getTags().contains(INVASION_TAG);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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

        private void pickBacklineTarget() {
            if (tickCount % 20 != 0) return;
            double range = isPersistenceRequired() ? 40.0 : 24.0;
            boolean guardY = !isPersistenceRequired();
            List<VillagerSoldierEntity> soldiers = level().getEntitiesOfClass(
                    VillagerSoldierEntity.class, getBoundingBox().inflate(range),
                    s -> s.isAlive() && (!guardY || Math.abs(s.getY() - getY()) <= 16.0));
            soldiers.sort(Comparator.comparingDouble(this::distanceToSqr));
            for (VillagerSoldierEntity s : soldiers) {
                SoldierClass c = s.getSoldierClass();
                if (c == SoldierClass.ARCHER || c == SoldierClass.CROSSBOWMAN
                        || c == SoldierClass.HEALER || c == SoldierClass.PRIEST
                        || s.getHealth() < s.getMaxHealth() * 0.6f) {
                    setTarget(s);
                    return;
                }
            }
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
        }

        @Override
        public void tick() {
            super.tick();
            if (level().isClientSide) return;
            pickBacklineTarget();
            if (pounceCooldown > 0) pounceCooldown--;
            if (pounceWindow > 0) pounceWindow--;
            LivingEntity t = getTarget();
            if (t != null && t.isAlive() && onGround() && pounceCooldown <= 0) {
                double dist = distanceTo(t);
                if (dist >= 5.0 && dist <= 12.0 && getSensing().hasLineOfSight(t)) {
                    Vec3 dir = new Vec3(t.getX() - getX(), 0, t.getZ() - getZ());
                    if (dir.lengthSqr() > 1e-4) {
                        dir = dir.normalize().scale(0.95);
                        setDeltaMovement(dir.x, 0.42, dir.z);
                        pounceWindow = 16;
                        pounceCooldown = 120;
                        playSound(SoundEvents.ZOMBIE_AMBIENT, 1.0f, 1.55f);
                        if (level() instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.POOF, getX(), getY() + 0.2, getZ(), 6, 0.25, 0.1, 0.25, 0.04);
                            sl.sendParticles(ParticleTypes.DAMAGE_INDICATOR, getX(), getY() + 1.0, getZ(), 2, 0.2, 0.2, 0.2, 0.02);
                        }
                    }
                }
            }
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            if (pounceWindow > 0) {
                pounceWindow = 0;
                var attr = getAttribute(Attributes.ATTACK_DAMAGE);
                if (attr != null) {
                    double base = attr.getBaseValue();
                    try {
                        attr.setBaseValue(base + 2.5);
                        return super.doHurtTarget(target);
                    } finally {
                        attr.setBaseValue(base);
                    }
                }
            }
            return super.doHurtTarget(target);
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.25f) spawnAtLocation(Items.LEATHER);
        }
    }

    // ---------------- Zombie Juggernaut ----------------
    public static class ZombieJuggernaut extends Zombie {
        private int smashCooldown = 30;
        private int slamCooldown = 100;
        private int slamTelegraph = 0;

        public ZombieJuggernaut(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.NETHERITE_AXE, 0.15));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 90.0)
                    .add(Attributes.ATTACK_DAMAGE, 9.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.20)
                    .add(Attributes.ARMOR, 12.0)
                    .add(Attributes.ARMOR_TOUGHNESS, 4.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.85)
                    .add(Attributes.FOLLOW_RANGE, 48.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide || !(level() instanceof ServerLevel sl)) return;
            if (slamTelegraph > 0) {
                getNavigation().stop();
                sl.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 0.3, getZ(), 5, 1.4, 0.2, 1.4, 0.02);
                if (--slamTelegraph == 0) {
                    sl.sendParticles(ParticleTypes.EXPLOSION, getX(), getY() + 0.4, getZ(), 6, 1.5, 0.3, 1.5, 0.08);
                    playSound(SoundEvents.GENERIC_EXPLODE, 0.8f, 0.7f);
                    for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class,
                            getBoundingBox().inflate(4.2), en -> isNonUndeadEnemy(en, this))) {
                        if (distanceTo(e) > 4.2) continue;
                        e.hurt(damageSources().mobAttack(this), 6.0f);
                        Vec3 push = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ());
                        if (push.lengthSqr() > 1e-4) {
                            push = push.normalize().scale(1.15);
                            e.setDeltaMovement(e.getDeltaMovement().add(push.x, 0.45, push.z));
                        }
                    }
                }
                return;
            }
            if (--smashCooldown <= 0) {
                smashCooldown = 50;
                BlockPos work = com.teo.villagersoldiers.block.DefenseWorks.nearest(sl, position(), 3.6);
                if (work != null) {
                    swing(InteractionHand.MAIN_HAND);
                    com.teo.villagersoldiers.block.DefenseWorks.damage(sl, work, 45.0f, this);
                    sl.sendParticles(ParticleTypes.EXPLOSION, work.getX() + 0.5, work.getY() + 0.6,
                            work.getZ() + 0.5, 4, 0.4, 0.4, 0.4, 0.08);
                    playSound(SoundEvents.ANVIL_LAND, 1.0f, 0.6f);
                }
            }
            if (slamCooldown > 0) slamCooldown--;
            if (slamCooldown <= 0 && onGround()) {
                boolean enemyNear = !sl.getEntitiesOfClass(LivingEntity.class,
                        getBoundingBox().inflate(4.0),
                        en -> isNonUndeadEnemy(en, this) && distanceTo(en) <= 4.0).isEmpty();
                if (enemyNear) {
                    slamTelegraph = 16;
                    slamCooldown = 140;
                    getNavigation().stop();
                    playSound(SoundEvents.RAVAGER_ROAR, 1.0f, 0.55f);
                }
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(new ItemStack(Items.IRON_INGOT, 2 + random.nextInt(2)));
            if (random.nextFloat() < 0.40f) spawnAtLocation(VillagerSoldiers.XP_CRYSTAL.get());
            if (random.nextFloat() < 0.20f) spawnAtLocation(VillagerSoldiers.UNDEAD_CORE.get());
        }
    }

    // ---------------- Zombie Bannerman ----------------
    public static class ZombieBannerman extends Zombie {
        private int hornCooldown = 60;

        public ZombieBannerman(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.IRON_SWORD, 0.3));
            setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(VillagerSoldiers.WAR_BANNER.get()));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 30.0)
                    .add(Attributes.ATTACK_DAMAGE, 3.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.25)
                    .add(Attributes.ARMOR, 5.0)
                    .add(Attributes.FOLLOW_RANGE, 48.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide || !(level() instanceof ServerLevel sl)) return;
            if (tickCount % 15 == 0) {
                sl.sendParticles(ParticleTypes.WITCH, getX(), getY() + 1.8, getZ(), 2, 0.35, 0.25, 0.35, 0.02);
            }
            if (--hornCooldown <= 0) {
                LivingEntity t = getTarget();
                boolean hasThreat = (t != null && t.isAlive() && distanceTo(t) <= 32.0)
                        || !sl.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(32.0),
                        en -> isNonUndeadEnemy(en, this)).isEmpty();
                if (hasThreat) {
                    hornCooldown = 240;
                    playSound(SoundEvents.RAID_HORN.value(), 1.6f, 1.15f);
                    sl.sendParticles(ParticleTypes.WITCH, getX(), getY() + 1.4, getZ(), 20, 1.2, 0.8, 1.2, 0.05);
                    for (LivingEntity ally : sl.getEntitiesOfClass(LivingEntity.class,
                            getBoundingBox().inflate(14.0),
                            e -> e.isAlive() && isFriendlyUndead(e))) {
                        ally.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 120, 0));
                        ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 120, 0));
                    }
                } else {
                    hornCooldown = 40;
                }
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.35f) {
                spawnAtLocation(random.nextBoolean() ? Items.GOLD_INGOT : Items.EMERALD);
            }
        }
    }

    // ---------------- Zombie Hurler (Husk) ----------------
    public static class ZombieHurler extends net.minecraft.world.entity.monster.Husk {
        private int throwCooldown = 50;

        public ZombieHurler(EntityType<? extends net.minecraft.world.entity.monster.Husk> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.TRIDENT, 0.3));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 24.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.25)
                    .add(Attributes.ARMOR, 3.0)
                    .add(Attributes.FOLLOW_RANGE, 44.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide) return;
            if (throwCooldown > 0) throwCooldown--;
            LivingEntity t = getTarget();
            if (t == null || !t.isAlive()) return;
            double dist = distanceTo(t);
            if (dist >= 6.0 && dist <= 18.0 && getSensing().hasLineOfSight(t) && throwCooldown <= 0) {
                throwCooldown = 75;
                getNavigation().stop();
                getLookControl().setLookAt(t, 30f, 30f);
                net.minecraft.world.entity.projectile.ThrownTrident spear =
                        new net.minecraft.world.entity.projectile.ThrownTrident(level(), this, worn(Items.TRIDENT, 0.3));
                spear.pickup = net.minecraft.world.entity.projectile.AbstractArrow.Pickup.DISALLOWED;
                spear.getPersistentData().putBoolean("VSHurlerSpear", true);
                double dx = t.getX() - getX();
                double dy = t.getY(0.45) - spear.getY();
                double dz = t.getZ() - getZ();
                double horiz = Math.sqrt(dx * dx + dz * dz);
                spear.shoot(dx, dy + horiz * 0.16, dz, 1.55f, 3.5f);
                level().addFreshEntity(spear);
                swing(InteractionHand.MAIN_HAND);
                playSound(SoundEvents.DROWNED_SHOOT, 1.0f, 0.85f);
            }
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.35f) spawnAtLocation(new ItemStack(Items.IRON_NUGGET, 2 + random.nextInt(3)));
        }
    }

    // ---------------- Zombie Berserker ----------------
    public static class ZombieBerserker extends Zombie {
        private boolean enraged = false;
        private int hitCount = 0;

        public ZombieBerserker(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.IRON_AXE, 0.2));
            setItemSlot(EquipmentSlot.OFFHAND, worn(Items.IRON_AXE, 0.4));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 32.0)
                    .add(Attributes.ATTACK_DAMAGE, 5.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.28)
                    .add(Attributes.ARMOR, 2.0)
                    .add(Attributes.FOLLOW_RANGE, 44.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() {
            return !getTags().contains(INVASION_TAG);
        }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide || !(level() instanceof ServerLevel sl)) return;
            if (!enraged && getHealth() < getMaxHealth() * 0.5f) {
                enraged = true;
                playSound(SoundEvents.RAVAGER_ROAR, 0.9f, 1.3f);
                sl.sendParticles(ParticleTypes.ANGRY_VILLAGER, getX(), getY() + 2.0, getZ(), 8, 0.4, 0.3, 0.4, 0.04);
            }
            if (enraged) {
                if (tickCount % 20 == 0) addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 40, 0));
                if (tickCount % 8 == 0) {
                    sl.sendParticles(ParticleTypes.FLAME, getX(), getY() + 1.2, getZ(), 2, 0.3, 0.4, 0.3, 0.02);
                    sl.sendParticles(ParticleTypes.ANGRY_VILLAGER, getX(), getY() + 1.9, getZ(), 1, 0.2, 0.1, 0.2, 0.01);
                }
            }
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            if (target instanceof LivingEntity le && le.isBlocking()) {
                if (le instanceof Player p) {
                    p.disableShield(true);
                } else if (le instanceof VillagerSoldierEntity) {
                    le.stopUsingItem();
                    playSound(SoundEvents.SHIELD_BREAK, 1.0f, 0.9f);
                }
            }
            boolean ok;
            var attr = getAttribute(Attributes.ATTACK_DAMAGE);
            if (enraged && attr != null) {
                double base = attr.getBaseValue();
                try {
                    attr.setBaseValue(base + 2.5);
                    ok = super.doHurtTarget(target);
                } finally {
                    attr.setBaseValue(base);
                }
            } else {
                ok = super.doHurtTarget(target);
            }
            if (ok) {
                hitCount++;
                if (hitCount % 3 == 0 && level() instanceof ServerLevel sl) {
                    sl.sendParticles(ParticleTypes.SWEEP_ATTACK, target.getX(), target.getY() + 1.0,
                            target.getZ(), 1, 0, 0, 0, 0);
                    playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 1.0f, 0.9f);
                    for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class,
                            target.getBoundingBox().inflate(2.6),
                            en -> en != target && isNonUndeadEnemy(en, this))) {
                        if (e.distanceTo(target) <= 2.6) {
                            e.hurt(damageSources().mobAttack(this), 4.5f);
                        }
                    }
                }
            }
            return ok;
        }

        @Override
        public void addAdditionalSaveData(CompoundTag tag) {
            super.addAdditionalSaveData(tag);
            tag.putBoolean("VSEnraged", enraged);
            tag.putInt("VSHitCount", hitCount);
        }

        @Override
        public void readAdditionalSaveData(CompoundTag tag) {
            super.readAdditionalSaveData(tag);
            enraged = tag.getBoolean("VSEnraged");
            hitCount = tag.getInt("VSHitCount");
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.30f) spawnAtLocation(Items.IRON_INGOT);
        }
    }

    // ---------------- Zombie Halberdier ----------------
    public static class ZombieHalberdier extends Zombie {
        private int reachCooldown = 26;

        public ZombieHalberdier(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.TRIDENT, 0.2));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 30.0)
                    .add(Attributes.ATTACK_DAMAGE, 5.0)
                    .add(Attributes.MOVEMENT_SPEED, 0.24)
                    .add(Attributes.ARMOR, 6.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.25)
                    .add(Attributes.FOLLOW_RANGE, 44.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide) return;
            if (reachCooldown > 0) reachCooldown--;
            LivingEntity t = getTarget();
            if (t != null && t.isAlive() && reachCooldown <= 0) {
                double dist = distanceTo(t);
                if (dist >= 2.1 && dist <= 3.6 && getSensing().hasLineOfSight(t)) {
                    reachCooldown = 26;
                    swing(InteractionHand.MAIN_HAND);
                    if (level() instanceof ServerLevel sl) {
                        sl.sendParticles(ParticleTypes.CRIT,
                                (getX() + t.getX()) * 0.5, (getEyeY() + t.getEyeY()) * 0.5,
                                (getZ() + t.getZ()) * 0.5, 4, 0.15, 0.15, 0.15, 0.04);
                    }
                    doHurtTarget(t);
                }
            }
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            boolean wasMounted = target.isPassenger();
            boolean antiCav = wasMounted
                    || target instanceof net.minecraft.world.entity.animal.horse.AbstractHorse
                    || (target instanceof VillagerSoldierEntity vs && vs.getSoldierClass() == SoldierClass.CAVALRY);
            boolean ok;
            var attr = getAttribute(Attributes.ATTACK_DAMAGE);
            if (antiCav && attr != null) {
                double base = attr.getBaseValue();
                try {
                    attr.setBaseValue(base + 3.0);
                    ok = super.doHurtTarget(target);
                } finally {
                    attr.setBaseValue(base);
                }
            } else {
                ok = super.doHurtTarget(target);
            }
            if (ok && wasMounted && target.isPassenger() && random.nextFloat() < 0.5f) {
                target.stopRiding();
                Vec3 push = new Vec3(target.getX() - getX(), 0, target.getZ() - getZ());
                if (push.lengthSqr() > 1e-4) {
                    push = push.normalize().scale(0.55);
                    target.setDeltaMovement(target.getDeltaMovement().add(push.x, 0.25, push.z));
                }
                playSound(SoundEvents.SHIELD_BREAK, 1.0f, 0.85f);
            }
            return ok;
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            if (random.nextFloat() < 0.35f) spawnAtLocation(Items.COPPER_INGOT);
        }
    }

    // ---------------- Zombie Cinder ----------------
    public static class ZombieCinder extends Zombie {
        private int burstCooldown = 80;

        public ZombieCinder(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.GOLDEN_SWORD, 0.2));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 30.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.26)
                    .add(Attributes.ARMOR, 4.0)
                    .add(Attributes.FOLLOW_RANGE, 40.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        public boolean fireImmune() { return true; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (level().isClientSide || !(level() instanceof ServerLevel sl)) return;
            if (tickCount % 10 == 0) {
                sl.sendParticles(ParticleTypes.FLAME, getX(), getY() + 1.0, getZ(), 1, 0.3, 0.5, 0.3, 0.01);
                sl.sendParticles(ParticleTypes.SMOKE, getX(), getY() + 1.3, getZ(), 1, 0.25, 0.4, 0.25, 0.01);
            }
            if (burstCooldown > 0) burstCooldown--;
            if (burstCooldown <= 0) {
                List<LivingEntity> nearby = sl.getEntitiesOfClass(LivingEntity.class,
                        getBoundingBox().inflate(3.2),
                        en -> isNonUndeadEnemy(en, this) && distanceTo(en) <= 3.2);
                if (nearby.size() >= 2) {
                    burstCooldown = 160;
                    sl.sendParticles(ParticleTypes.FLAME, getX(), getY() + 0.9, getZ(), 24, 1.3, 0.5, 1.3, 0.08);
                    playSound(SoundEvents.BLAZE_SHOOT, 1.0f, 0.8f);
                    for (LivingEntity e : nearby) {
                        e.hurt(damageSources().mobAttack(this), 4.0f);
                        e.setSecondsOnFire(3);
                        Vec3 push = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ());
                        if (push.lengthSqr() > 1e-4) {
                            push = push.normalize().scale(0.45);
                            e.setDeltaMovement(e.getDeltaMovement().add(push.x, 0.22, push.z));
                        }
                    }
                }
            }
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            boolean ok = super.doHurtTarget(target);
            if (ok && target instanceof LivingEntity le) {
                le.setSecondsOnFire(4);
            }
            return ok;
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(new ItemStack(Items.COAL, 1 + random.nextInt(2)));
            if (random.nextFloat() < 0.30f) spawnAtLocation(Items.BLAZE_POWDER);
        }
    }

    // ---------------- Zombie Frostbitten ----------------
    public static class ZombieFrostbitten extends Zombie {
        public ZombieFrostbitten(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
            setItemSlot(EquipmentSlot.MAINHAND, worn(Items.IRON_SWORD, 0.2));
            for (EquipmentSlot slot : EquipmentSlot.values()) setDropChance(slot, 0.0f);
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Zombie.createAttributes()
                    .add(Attributes.MAX_HEALTH, 36.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.5)
                    .add(Attributes.MOVEMENT_SPEED, 0.22)
                    .add(Attributes.ARMOR, 7.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.35)
                    .add(Attributes.FOLLOW_RANGE, 40.0)
                    .add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0);
        }

        @Override
        protected boolean isSunSensitive() { return false; }

        @Override
        public boolean canFreeze() { return false; }

        @Override
        protected void populateDefaultEquipmentSlots(net.minecraft.util.RandomSource random, DifficultyInstance diff) {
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
            retarget(this, isPersistenceRequired() ? 64.0 : 28.0);
            if (!level().isClientSide && tickCount % 12 == 0 && level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.SNOWFLAKE, getX(), getY() + 1.2, getZ(), 2, 0.35, 0.5, 0.35, 0.02);
            }
        }

        @Override
        public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
            boolean ok = super.doHurtTarget(target);
            if (ok && target instanceof LivingEntity le) {
                le.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 70, 1));
                le.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 70, 0));
                playSound(SoundEvents.PLAYER_HURT_FREEZE, 0.9f, 1.0f);
            }
            return ok;
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            boolean ok = super.hurt(source, amount);
            if (ok && !level().isClientSide
                    && source.getDirectEntity() instanceof LivingEntity attacker
                    && attacker != this && distanceTo(attacker) <= 4.0) {
                attacker.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 35, 0));
                if (level() instanceof ServerLevel sl) {
                    sl.sendParticles(ParticleTypes.SNOWFLAKE, attacker.getX(), attacker.getY() + 1.1,
                            attacker.getZ(), 4, 0.3, 0.4, 0.3, 0.02);
                }
            }
            return ok;
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            if (random.nextFloat() < 0.50f) spawnAtLocation(Items.ROTTEN_FLESH);
            spawnAtLocation(new ItemStack(Items.SNOWBALL, 2 + random.nextInt(3)));
            if (random.nextFloat() < 0.30f) spawnAtLocation(Items.PACKED_ICE);
        }
    }
}
