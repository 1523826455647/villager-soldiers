package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.Reg;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wall brick (v2.8) durability holder: 600 HP of reinforced masonry.
 * Zombie sappers bash it, stone golems smash it, and a creeper bomber
 * explosion only knocks 200 HP off (three bombers to breach). Mason
 * villagers (artisans) repair it. Crack overlay shows damage stage.
 */
public class WallBrickBlockEntity extends BlockEntity {
    public static final Set<GlobalPos> REGISTRY = ConcurrentHashMap.newKeySet();
    public static final int MAX_HEALTH = 600;

    private int health = -1;

    public WallBrickBlockEntity(BlockPos pos, BlockState state) {
        super(Reg.WALL_BRICK_BE, pos, state);
    }

    public int maxHealth() { return MAX_HEALTH; }

    public int health() {
        if (health < 0) health = MAX_HEALTH;
        return health;
    }

    /** Apply damage; returns true if the brick broke. */
    public boolean damage(ServerLevel level, float amount, Entity breaker) {
        health = health() - Math.max(1, Math.round(amount));
        if (health > 0) {
            int stage = Math.min(9, (int) ((1.0 - (double) health / MAX_HEALTH) * 10));
            if (breaker != null) level.destroyBlockProgress(breaker.getId(), worldPosition, stage);
            level.playSound(null, worldPosition, SoundEvents.ZOMBIE_ATTACK_IRON_DOOR,
                    SoundSource.HOSTILE, 1.0f, 0.7f + level.random.nextFloat() * 0.2f);
            level.levelEvent(2001, worldPosition,
                    net.minecraft.world.level.block.Block.getId(getBlockState()));
            setChanged();
            return false;
        }
        if (breaker != null) level.destroyBlockProgress(breaker.getId(), worldPosition, -1);
        level.playSound(null, worldPosition, SoundEvents.STONE_BREAK,
                SoundSource.HOSTILE, 1.2f, 0.8f);
        level.levelEvent(2001, worldPosition,
                net.minecraft.world.level.block.Block.getId(getBlockState()));
        REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        level.removeBlock(worldPosition, false);
        return true;
    }

    /** Artisan repair; returns HP actually restored. */
    public int repair(ServerLevel level, int amount) {
        int before = health();
        if (before >= MAX_HEALTH) return 0;
        health = Math.min(MAX_HEALTH, before + amount);
        int stage = health >= MAX_HEALTH ? -1
                : Math.min(9, (int) ((1.0 - (double) health / MAX_HEALTH) * 10));
        // Clear/refresh crack overlay (id 0 = no specific breaker).
        level.destroyBlockProgress(0, worldPosition, stage);
        setChanged();
        return health - before;
    }

    @Override
    public void setLevel(net.minecraft.world.level.Level level) {
        super.setLevel(level);
        if (level != null && !level.isClientSide)
            REGISTRY.add(GlobalPos.of(level.dimension(), worldPosition));
    }

    @Override
    public void setRemoved() {
        if (level != null) REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        super.setRemoved();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Health", health());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Health")) health = tag.getInt("Health");
    }
}
