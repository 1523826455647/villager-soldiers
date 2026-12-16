package com.teo.villagersoldiers.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/**
 * Tank (v2.9 easter egg): HP500 armored defender. Main cannon range 48,
 * one shell every 4 seconds, area damage that never breaks blocks and
 * never hurts friendlies (only hostile monsters). Weak to creeper
 * bombers (explosion x3) and stone golems (x2.5); mason artisans can
 * repair it. Moderate speed; holds its guard post.
 */
public class TankEntity extends PathfinderMob {
    private BlockPos guardPos;
    private int cannonCooldown = 40;
    private int retargetCooldown;

    public TankEntity(EntityType<? extends TankEntity> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        this.xpReward = 0;
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 500.0)
                .add(Attributes.ARMOR, 18.0)
                .add(Attributes.ARMOR_TOUGHNESS, 12.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.MOVEMENT_SPEED, 0.18)
                .add(Attributes.FOLLOW_RANGE, 64.0)
                .add(Attributes.ATTACK_DAMAGE, 0.0);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypeTags.IS_DROWNING))
            return false;
        // Weaknesses: bomber blasts and stone-golem smashes crack the armor.
        if (source.getEntity() instanceof UndeadLegion.CreeperBomber
                && source.is(DamageTypeTags.IS_EXPLOSION))
            amount *= 8.0f;
        else if (source.getEntity() instanceof UndeadLegion.StoneGolem)
            amount *= 2.5f;
        return super.hurt(source, amount);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) return;
        if (guardPos == null) guardPos = blockPosition();
        if (cannonCooldown > 0) cannonCooldown--;
        if (--retargetCooldown > 0 && getTarget() != null && getTarget().isAlive()) {
            faceAndFire(getTarget());
            return;
        }
        retargetCooldown = 10;
        LivingEntity best = null;
        double bestDist = 48.0 * 48.0;
        AABB box = getBoundingBox().inflate(48.0);
        List<LivingEntity> foes = level().getEntitiesOfClass(LivingEntity.class, box,
                e -> (e instanceof Enemy || e instanceof UndeadLegion.StoneGolem)
                        && e.isAlive() && e != this);
        foes.sort(Comparator.comparingDouble(this::distanceToSqr));
        for (LivingEntity foe : foes) {
            double d = distanceToSqr(foe);
            if (d < bestDist && hasLineOfSight(foe)) { best = foe; bestDist = d; break; }
        }
        setTarget(best);
        if (best != null) {
            faceAndFire(best);
        } else if (distanceToSqr(Vec3.atCenterOf(guardPos)) > 16.0) {
            getNavigation().moveTo(guardPos.getX() + 0.5, guardPos.getY(),
                    guardPos.getZ() + 0.5, 1.0);
        }
    }

    private void faceAndFire(LivingEntity target) {
        double dist = distanceTo(target);
        getLookControl().setLookAt(target, 30.0f, 30.0f);
        setYRot((float) Math.toDegrees(Math.atan2(
                -(target.getX() - getX()), target.getZ() - getZ())));
        yBodyRot = getYRot();
        if (dist > 28.0) {
            getNavigation().moveTo(target, 1.0);
        } else {
            getNavigation().stop();
        }
        if (dist <= 48.0 && cannonCooldown <= 0 && hasLineOfSight(target)
                && level() instanceof ServerLevel sl) {
            cannonCooldown = 80; // one shell every 4 seconds
            Vec3 muzzle = position().add(0, 1.6, 0)
                    .add(Vec3.directionFromRotation(0, getYRot()).scale(1.8));
            Vec3 impact = target.position().add(0, 0.8, 0);
            // Tracer + muzzle flash + impact burst; no block damage.
            for (int i = 0; i <= 16; i++) {
                Vec3 p = muzzle.lerp(impact, i / 16.0);
                sl.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
            sl.sendParticles(ParticleTypes.EXPLOSION, impact.x, impact.y, impact.z,
                    3, 0.6, 0.6, 0.6, 0);
            sl.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z,
                    8, 0.2, 0.2, 0.2, 0.05);
            sl.playSound(null, blockPosition(), SoundEvents.GENERIC_EXPLODE.value(),
                    SoundSource.HOSTILE, 1.2f, 0.7f);
            sl.playSound(null, target.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(),
                    SoundSource.HOSTILE, 0.9f, 1.1f);
            // Area damage to hostiles only: friendlies never hurt.
            AABB blast = new AABB(impact, impact).inflate(3.5);
            for (LivingEntity foe : sl.getEntitiesOfClass(LivingEntity.class, blast,
                    e -> (e instanceof Enemy || e instanceof UndeadLegion.StoneGolem)
                            && e.isAlive())) {
                double d = foe.position().distanceTo(impact);
                float dmg = (float) Math.max(6.0, 20.0 - d * 4.0);
                foe.hurt(damageSources().explosion(this, this), dmg);
            }
        }
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (guardPos != null) {
            tag.putInt("GuardX", guardPos.getX());
            tag.putInt("GuardY", guardPos.getY());
            tag.putInt("GuardZ", guardPos.getZ());
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("GuardX"))
            guardPos = new BlockPos(tag.getInt("GuardX"), tag.getInt("GuardY"), tag.getInt("GuardZ"));
    }
}
