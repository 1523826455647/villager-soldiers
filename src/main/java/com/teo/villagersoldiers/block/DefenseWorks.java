package com.teo.villagersoldiers.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * Shared lookup/damage/repair for durability defensive works (v3.3):
 * chevals de frise (wood 50 / iron 150 / diamond 450), wall bricks (600),
 * portcullises (450), heavy ironclad fortress gates (350), and arrow slit
 * masonry (450). Used by ground monsters (ChevalBashGoal), zombie sappers,
 * stone golems, creeper bombers and artisan repair. Supply crates and
 * barracks are never defensive works.
 */
public final class DefenseWorks {
    private DefenseWorks() {}

    public static boolean isWork(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity
                || level.getBlockEntity(pos) instanceof WallBrickBlockEntity
                || level.getBlockEntity(pos) instanceof PortcullisBlockEntity
                || level.getBlockEntity(pos) instanceof FortressGateBlockEntity
                || level.getBlockEntity(pos) instanceof ArrowSlitBlockEntity;
    }

    /** True if the defensive work currently blocks hostile movement (closed gates / solid works). */
    public static boolean isBlockingWork(ServerLevel level, BlockPos pos) {
        if (!isWork(level, pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof PortcullisBlock && state.getValue(PortcullisBlock.OPEN)) return false;
        if (state.getBlock() instanceof FortressGateBlock && state.getValue(FortressGateBlock.OPEN)) return false;
        return true;
    }

    /** Snapshot of all registered durability defense works across all registries. */
    public static Set<GlobalPos> allRegistered() {
        Set<GlobalPos> all = new HashSet<>(ChevalDeFriseBlockEntity.REGISTRY);
        all.addAll(WallBrickBlockEntity.REGISTRY);
        all.addAll(PortcullisBlockEntity.REGISTRY);
        all.addAll(FortressGateBlockEntity.REGISTRY);
        all.addAll(ArrowSlitBlockEntity.REGISTRY);
        return all;
    }

    /** Nearest blocking durability work within radius, or null. */
    public static BlockPos nearest(ServerLevel level, Vec3 from, double radius) {
        BlockPos best = null;
        double bestDist = radius * radius;
        for (GlobalPos gp : allRegistered()) {
            if (!gp.dimension().equals(level.dimension())) continue;
            double d = Vec3.atCenterOf(gp.pos()).distanceToSqr(from);
            if (d < bestDist && isBlockingWork(level, gp.pos())) {
                bestDist = d; best = gp.pos();
            }
        }
        return best;
    }

    /** Most damaged work (lowest HP ratio) within radius, for artisans. */
    public static BlockPos mostDamaged(ServerLevel level, Vec3 from, double radius) {
        BlockPos best = null;
        double bestRatio = 1.0;
        double r2 = radius * radius;
        for (GlobalPos gp : allRegistered()) {
            if (!gp.dimension().equals(level.dimension())) continue;
            if (Vec3.atCenterOf(gp.pos()).distanceToSqr(from) > r2) continue;
            int max = maxHealth(level, gp.pos());
            if (max <= 0) continue;
            double ratio = (double) health(level, gp.pos()) / max;
            if (ratio < bestRatio) { bestRatio = ratio; best = gp.pos(); }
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
        if (level.getBlockEntity(pos) instanceof FortressGateBlockEntity fg)
            return fg.damage(level, amount, breaker);
        if (level.getBlockEntity(pos) instanceof ArrowSlitBlockEntity as)
            return as.damage(level, amount, breaker);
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
        if (level.getBlockEntity(pos) instanceof FortressGateBlockEntity fg)
            return fg.repair(level, amount);
        if (level.getBlockEntity(pos) instanceof ArrowSlitBlockEntity as)
            return as.repair(level, amount);
        return 0;
    }

    public static int health(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity c) return c.health();
        if (level.getBlockEntity(pos) instanceof WallBrickBlockEntity w) return w.health();
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity g) return g.health();
        if (level.getBlockEntity(pos) instanceof FortressGateBlockEntity fg) return fg.health();
        if (level.getBlockEntity(pos) instanceof ArrowSlitBlockEntity as) return as.health();
        return 0;
    }

    public static int maxHealth(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ChevalDeFriseBlockEntity c) return c.maxHealth();
        if (level.getBlockEntity(pos) instanceof WallBrickBlockEntity w) return w.maxHealth();
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity g) return g.maxHealth();
        if (level.getBlockEntity(pos) instanceof FortressGateBlockEntity fg) return fg.maxHealth();
        if (level.getBlockEntity(pos) instanceof ArrowSlitBlockEntity as) return as.maxHealth();
        return 0;
    }
}
