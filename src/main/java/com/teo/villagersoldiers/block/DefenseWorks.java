package com.teo.villagersoldiers.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Shared lookup/damage/repair for durability defensive works (v2.8):
 * chevals de frise (wood 50 / iron 150 / diamond 450) and wall bricks
 * (600). Used by zombie sappers, stone golems, creeper bombers and
 * mason artisan repair. Supply crates and barracks are never works.
 */
public final class DefenseWorks {
    private DefenseWorks() {}

    public static boolean isWork(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity
                || level.getBlockEntity(pos) instanceof WallBrickBlockEntity
                || level.getBlockEntity(pos) instanceof PortcullisBlockEntity;
    }

    /** Nearest durability work within radius, or null. */
    public static BlockPos nearest(ServerLevel level, Vec3 from, double radius) {
        BlockPos best = null;
        double bestDist = radius * radius;
        for (GlobalPos gp : ChevalDeFriseBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(level.dimension())) continue;
            double d = Vec3.atCenterOf(gp.pos()).distanceToSqr(from);
            if (d < bestDist && level.getBlockEntity(gp.pos()) instanceof ChevalDeFriseBlockEntity) {
                bestDist = d; best = gp.pos();
            }
        }
        for (GlobalPos gp : WallBrickBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(level.dimension())) continue;
            double d = Vec3.atCenterOf(gp.pos()).distanceToSqr(from);
            if (d < bestDist && level.getBlockEntity(gp.pos()) instanceof WallBrickBlockEntity) {
                bestDist = d; best = gp.pos();
            }
        }
        for (GlobalPos gp : PortcullisBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(level.dimension())) continue;
            double d = Vec3.atCenterOf(gp.pos()).distanceToSqr(from);
            if (d < bestDist && level.getBlockEntity(gp.pos()) instanceof PortcullisBlockEntity) {
                bestDist = d; best = gp.pos();
            }
        }
        return best;
    }

    /** Most damaged work (lowest HP ratio) within radius, for artisans. */
    public static BlockPos mostDamaged(ServerLevel level, Vec3 from, double radius) {
        BlockPos best = null;
        double bestRatio = 1.0;
        for (GlobalPos gp : ChevalDeFriseBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(level.dimension())) continue;
            if (Vec3.atCenterOf(gp.pos()).distanceToSqr(from) > radius * radius) continue;
            if (level.getBlockEntity(gp.pos()) instanceof ChevalDeFriseBlockEntity c) {
                double ratio = (double) c.health() / c.maxHealth();
                if (ratio < bestRatio) { bestRatio = ratio; best = gp.pos(); }
            }
        }
        for (GlobalPos gp : WallBrickBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(level.dimension())) continue;
            if (Vec3.atCenterOf(gp.pos()).distanceToSqr(from) > radius * radius) continue;
            if (level.getBlockEntity(gp.pos()) instanceof WallBrickBlockEntity w) {
                double ratio = (double) w.health() / w.maxHealth();
                if (ratio < bestRatio) { bestRatio = ratio; best = gp.pos(); }
            }
        }
        for (GlobalPos gp : PortcullisBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(level.dimension())) continue;
            if (Vec3.atCenterOf(gp.pos()).distanceToSqr(from) > radius * radius) continue;
            if (level.getBlockEntity(gp.pos()) instanceof PortcullisBlockEntity g) {
                double ratio = (double) g.health() / g.maxHealth();
                if (ratio < bestRatio) { bestRatio = ratio; best = gp.pos(); }
            }
        }
        return best;
    }

    /** Damage a work; returns true if it broke (or is not a work). */
    public static boolean damage(ServerLevel level, BlockPos pos, float amount, Entity breaker) {
        if (level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity c)
            return c.damage(level, amount, breaker);
        if (level.getBlockEntity(pos) instanceof WallBrickBlockEntity w)
            return w.damage(level, amount, breaker);
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity g)
            return g.damage(level, amount, breaker);
        return true;
    }

    /** Repair a work; returns HP restored. */
    public static int repair(ServerLevel level, BlockPos pos, int amount) {
        if (level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity c)
            return c.repair(level, amount);
        if (level.getBlockEntity(pos) instanceof WallBrickBlockEntity w)
            return w.repair(level, amount);
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity g)
            return g.repair(level, amount);
        return 0;
    }

    public static int health(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity c) return c.health();
        if (level.getBlockEntity(pos) instanceof WallBrickBlockEntity w) return w.health();
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity g) return g.health();
        return 0;
    }

    public static int maxHealth(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity c) return c.maxHealth();
        if (level.getBlockEntity(pos) instanceof WallBrickBlockEntity w) return w.maxHealth();
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity g) return g.maxHealth();
        return 0;
    }
}
