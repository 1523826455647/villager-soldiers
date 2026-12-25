package com.teo.villagersoldiers.entity;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Custom grappling hook projectile for {@link com.teo.villagersoldiers.item.HookRodItem}.
 * Safe for both players and mobs (unlike vanilla FishingHook which assumes a Player owner).
 * Pulls struck players or mobs toward the thrower, supports frontal shield blocking,
 * and enforces per-target anti-chain-pull immunity for villager soldiers.
 */
public class HookProjectileEntity extends ThrowableProjectile {
    private static final EntityDataAccessor<Integer> DATA_OWNER_ID =
            SynchedEntityData.defineId(HookProjectileEntity.class, EntityDataSerializers.INT);

    public static final long PULL_IMMUNITY_TICKS = 100L; // 5s anti-chain-pull protection
    private static final Map<UUID, Long> PULL_IMMUNITY_UNTIL = new ConcurrentHashMap<>();

    private int life = 0;

    public HookProjectileEntity(EntityType<? extends HookProjectileEntity> type, Level level) {
        super(type, level);
    }

    public HookProjectileEntity(Level level, LivingEntity owner) {
        super(VillagerSoldiers.HOOK_PROJECTILE.get(), owner, level);
        this.entityData.set(DATA_OWNER_ID, owner.getId());
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(DATA_OWNER_ID, -1);
    }

    @Override
    public void setOwner(@Nullable Entity owner) {
        super.setOwner(owner);
        this.entityData.set(DATA_OWNER_ID, owner != null ? owner.getId() : -1);
    }

    public @Nullable Entity getOwnerEntity() {
        Entity owner = getOwner();
        if (owner != null) return owner;
        int id = this.entityData.get(DATA_OWNER_ID);
        return id >= 0 ? level().getEntity(id) : null;
    }

    public static boolean isPullImmune(LivingEntity target) {
        Long until = PULL_IMMUNITY_UNTIL.get(target.getUUID());
        if (until == null) return false;
        long now = target.level().getGameTime();
        if (now >= until) {
            PULL_IMMUNITY_UNTIL.remove(target.getUUID());
            return false;
        }
        return true;
    }

    public static void markPullImmune(LivingEntity target, long durationTicks) {
        long now = target.level().getGameTime();
        if (PULL_IMMUNITY_UNTIL.size() > 256) {
            PULL_IMMUNITY_UNTIL.entrySet().removeIf(e -> now >= e.getValue());
        }
        PULL_IMMUNITY_UNTIL.put(target.getUUID(), now + durationTicks);
    }

    public static boolean isHeavyTarget(LivingEntity target) {
        return target instanceof Ravager
                || target instanceof EnderDragon
                || target instanceof WitherBoss
                || target instanceof Warden
                || target instanceof UndeadLegion.LichKing
                || target instanceof UndeadLegion.StoneGolem
                || target instanceof TankEntity;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) return;
        Entity owner = getOwner();
        if (++life > 40 || owner == null || !owner.isAlive()
                || distanceToSqr(owner) > 22.0 * 22.0) {
            discard();
        }
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        if (!super.canHitEntity(entity)) return false;
        Entity owner = getOwner();
        if (entity == owner || (owner != null && entity == owner.getVehicle())) return false;
        if (owner instanceof VillagerSoldierEntity soldier) {
            if (entity instanceof Villager || entity instanceof VillagerSoldierEntity
                    || entity instanceof IronGolem || entity instanceof TankEntity) {
                return false;
            }
            if (entity instanceof Player p && !soldier.isHostileTo(p)) return false;
        }
        return true;
    }

    private boolean isBlockedByShield(LivingEntity target) {
        if (!target.isBlocking()) return false;
        Vec3 look = target.getViewVector(1.0f);
        Vec3 toHook = position().subtract(target.position());
        Vec3 horizLook = new Vec3(look.x, 0.0, look.z);
        Vec3 horizTo = new Vec3(toHook.x, 0.0, toHook.z);
        if (horizLook.lengthSqr() < 1e-6 || horizTo.lengthSqr() < 1e-6) return false;
        return horizLook.normalize().dot(horizTo.normalize()) > 0.25;
    }

    @Override
    protected void onHitEntity(EntityHitResult result) {
        super.onHitEntity(result);
        if (level().isClientSide) return;
        if (!(result.getEntity() instanceof LivingEntity target) || !target.isAlive()) {
            discard();
            return;
        }
        if (!(getOwner() instanceof LivingEntity owner) || !owner.isAlive()) {
            discard();
            return;
        }
        if (target instanceof Player p && (p.isCreative() || p.isSpectator())) {
            discard();
            return;
        }
        if (isBlockedByShield(target)) {
            level().playSound(null, target.blockPosition(), SoundEvents.SHIELD_BLOCK,
                    SoundSource.NEUTRAL, 0.9f, 1.0f);
            if (level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.CRIT, getX(), getY(), getZ(), 8, 0.2, 0.2, 0.2, 0.15);
            }
            discard();
            return;
        }
        if (owner instanceof VillagerSoldierEntity && isPullImmune(target)) {
            level().playSound(null, target.blockPosition(), SoundEvents.CHAIN_HIT,
                    SoundSource.NEUTRAL, 0.6f, 1.3f);
            discard();
            return;
        }

        Vec3 delta = owner.position().subtract(target.position());
        double horizDist = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        double strength = Math.min(1.45, Math.max(0.75, horizDist * 0.13));
        if (isHeavyTarget(target)) strength *= 0.25;
        double vx = horizDist > 1e-4 ? (delta.x / horizDist) * strength : 0.0;
        double vz = horizDist > 1e-4 ? (delta.z / horizDist) * strength : 0.0;
        double vy = delta.y > 1.0 ? Math.min(0.62, 0.34 + delta.y * 0.06) : 0.34;
        if (isHeavyTarget(target)) vy *= 0.35;

        // Deal chip damage BEFORE setting pull velocity so vanilla knockback doesn't override the pull.
        target.hurt(owner instanceof Player p
                ? damageSources().playerAttack(p)
                : damageSources().mobAttack(owner), 1.0f);

        target.setDeltaMovement(vx, vy, vz);
        target.hurtMarked = true; // sync pull velocity to ServerPlayer clients
        target.hasImpulse = true;

        if (owner instanceof VillagerSoldierEntity) {
            markPullImmune(target, PULL_IMMUNITY_TICKS);
        }

        if (level() instanceof ServerLevel sl) {
            Vec3 from = target.position().add(0.0, target.getBbHeight() * 0.55, 0.0);
            Vec3 to = owner.position().add(0.0, owner.getBbHeight() * 0.65, 0.0);
            int steps = Math.max(4, (int) (from.distanceTo(to) * 2.0));
            for (int i = 0; i <= steps; i++) {
                Vec3 pt = from.lerp(to, (double) i / steps);
                sl.sendParticles(ParticleTypes.CRIT, pt.x, pt.y, pt.z, 1, 0.02, 0.02, 0.02, 0.0);
            }
        }
        level().playSound(null, owner.blockPosition(), SoundEvents.FISHING_BOBBER_RETRIEVE,
                SoundSource.NEUTRAL, 0.9f, 1.0f);
        level().playSound(null, target.blockPosition(), SoundEvents.CHAIN_BREAK,
                SoundSource.NEUTRAL, 0.7f, 1.2f);
        discard();
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        super.onHitBlock(result);
        if (!level().isClientSide) {
            level().playSound(null, blockPosition(), SoundEvents.CHAIN_HIT,
                    SoundSource.NEUTRAL, 0.5f, 1.2f);
            discard();
        }
    }
}
