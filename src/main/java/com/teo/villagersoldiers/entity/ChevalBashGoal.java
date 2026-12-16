package com.teo.villagersoldiers.entity;

import com.teo.villagersoldiers.block.ChevalDeFriseBlock;
import com.teo.villagersoldiers.block.ChevalDeFriseBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * Bash a cheval de frise that blocks the way to the target (v2.6), the
 * way zombies break wooden doors. Injected into ground monsters on join.
 *
 * Trigger conditions keep it from hijacking normal combat:
 * - the mob has a living target more than ~3 blocks away (not in melee);
 * - the mob has been stuck (barely moved for ~2s), so if pathfinding
 *   finds a gap in the line it walks through instead of bashing;
 * - a cheval stands between the mob and its target within reach;
 * - ranged mobs with line of sight keep shooting instead of bashing.
 *
 * Each hit (1s interval, arm swing) deals the mob's attack damage to the
 * cheval's durability; several monsters bashing the same cheval break it
 * proportionally faster.
 */
public class ChevalBashGoal extends Goal {
    private final Mob mob;
    private BlockPos chevalPos;
    private int hitCooldown;
    private int checkCooldown;
    private Vec3 samplePos;
    private int sampleTick;
    private int stuckSamples;
    private Vec3 lastTargetPos;
    private int lastTargetTick = -1000;

    public ChevalBashGoal(Mob mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private LivingEntity target() {
        LivingEntity t = mob.getTarget();
        return t != null && t.isAlive() ? t : null;
    }

    private boolean rangedAndCanShoot(LivingEntity target) {
        boolean ranged = mob instanceof AbstractSkeleton || mob instanceof Pillager
                || mob instanceof Witch || mob instanceof Evoker;
        return ranged && mob.distanceToSqr(target) < 24 * 24
                && mob.getSensing().hasLineOfSight(target);
    }

    /** Track whether the mob is stuck in place while chasing its target. */
    private boolean updateStuck() {
        if (mob.tickCount - sampleTick < 20) return stuckSamples >= 2;
        Vec3 now = mob.position();
        if (samplePos != null && now.distanceToSqr(samplePos) < 0.36) {
            stuckSamples = Math.min(stuckSamples + 1, 4);
        } else {
            stuckSamples = 0;
        }
        samplePos = now;
        sampleTick = mob.tickCount;
        return stuckSamples >= 2;
    }

    private BlockPos findBlockingCheval(LivingEntity target) {
        if (!(mob.level() instanceof ServerLevel sl)) return null;
        Vec3 toTarget = target.position().subtract(mob.position());
        double targetDist = toTarget.length();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        java.util.Set<GlobalPos> works = new java.util.HashSet<>(ChevalDeFriseBlockEntity.REGISTRY);
        works.addAll(com.teo.villagersoldiers.block.WallBrickBlockEntity.REGISTRY);
        for (GlobalPos gp : works) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            BlockPos pos = gp.pos();
            Vec3 center = Vec3.atCenterOf(pos);
            double dist = mob.position().distanceTo(center);
            if (dist > 4.5 || dist >= bestDist) continue;
            // The cheval must lie between the mob and its target.
            Vec3 toCheval = center.subtract(mob.position());
            if (toCheval.dot(toTarget) <= 0) continue;
            if (center.distanceTo(target.position()) >= targetDist) continue;
            if (!com.teo.villagersoldiers.block.DefenseWorks.isWork(sl, pos)) continue;
            best = pos;
            bestDist = dist;
        }
        return best;
    }

    @Override
    public boolean canUse() {
        if (mob.level().isClientSide) return false;
        // Sample stuck-ness continuously: brief target loss (line of sight
        // flickering behind the cheval line) must not reset the detection.
        boolean stuck = updateStuck();
        LivingEntity target = target();
        if (target == null || mob.distanceToSqr(target) <= 9) return false;
        lastTargetPos = target.position();
        lastTargetTick = mob.tickCount;
        if (rangedAndCanShoot(target)) return false;
        if (!stuck) return false;
        if (--checkCooldown > 0) return false;
        checkCooldown = 10;
        chevalPos = findBlockingCheval(target);
        return chevalPos != null;
    }

    @Override
    public boolean canContinueToUse() {
        if (chevalPos == null) return false;
        if (!(mob.level() instanceof ServerLevel sl)
                || !com.teo.villagersoldiers.block.DefenseWorks.isWork(sl, chevalPos))
            return false;
        LivingEntity target = target();
        if (target != null) {
            if (mob.distanceToSqr(target) <= 6.25) return false;
            lastTargetPos = target.position();
            lastTargetTick = mob.tickCount;
        } else if (mob.tickCount - lastTargetTick > 100) {
            return false; // target truly gone: stop bashing
        }
        if (lastTargetPos == null) return false;
        // Target slipped to our side of the cheval: go fight it instead.
        Vec3 toTarget = lastTargetPos.subtract(mob.position());
        Vec3 toCheval = Vec3.atCenterOf(chevalPos).subtract(mob.position());
        return toCheval.dot(toTarget) > 0;
    }

    @Override
    public void start() {
        hitCooldown = 0;
    }

    @Override
    public void stop() {
        chevalPos = null;
        stuckSamples = 0;
        samplePos = null;
    }

    @Override
    public void tick() {
        if (chevalPos == null || !(mob.level() instanceof ServerLevel sl)) return;
        Vec3 center = Vec3.atCenterOf(chevalPos);
        mob.getLookControl().setLookAt(center.x, center.y, center.z);
        double dist = mob.position().distanceTo(center);
        if (dist > 2.6) {
            // Crowded out by other monsters: shuffle up to the stakes.
            mob.getNavigation().moveTo(center.x, chevalPos.getY(), center.z, 1.0);
            return;
        }
        mob.getNavigation().stop();
        if (--hitCooldown > 0) return;
        hitCooldown = 20; // one bash per second, like door breaking
        mob.swing(InteractionHand.MAIN_HAND);
        double attack = mob.getAttributeValue(Attributes.ATTACK_DAMAGE);
        com.teo.villagersoldiers.block.DefenseWorks.damage(
                sl, chevalPos, (float) Math.max(2.0, attack), mob);
    }
}
