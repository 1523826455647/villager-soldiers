package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.Reg;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cheval de frise durability holder (wood 50 / iron 150). Monsters blocked
 * by a cheval bash it like zombies break wooden doors: each hit knocks
 * health off, the vanilla crack overlay shows the damage stage, and at
 * zero the cheval breaks into sticks (iron version also drops iron
 * nuggets). A registry of loaded cheval positions lets the bash goal find
 * nearby chevals without scanning blocks. One BE type serves both blocks.
 */
public class ChevalDeFriseBlockEntity extends BlockEntity {
    public static final Set<GlobalPos> REGISTRY = ConcurrentHashMap.newKeySet();
    /** Crack-overlay breaker id used when damage(int) has no breaker entity. */
    private static final int FAKE_BREAKER_ID = -0x5653;

    private int health = -1; // lazily initialised from the block's max health

    public ChevalDeFriseBlockEntity(BlockPos pos, BlockState state) {
        super(Reg.CHEVAL_BE, pos, state);
    }

    public boolean isIron() {
        return getBlockState().getBlock() instanceof ChevalDeFriseBlock cheval && cheval.isIron();
    }

    public int maxHealth() {
        return getBlockState().getBlock() instanceof ChevalDeFriseBlock cheval
                ? cheval.maxHealth()
                : ChevalDeFriseBlock.WOOD_HEALTH;
    }

    public int getMaxDurability() { return maxHealth(); }

    public int health() {
        if (health < 0) health = maxHealth();
        return health;
    }

    /** Contract API: remaining durability. */
    public int getDurability() { return health(); }

    /**
     * Contract API: apply bash damage. Returns true if the cheval was
     * destroyed (block removed, sticks/nuggets dropped). Server side only;
     * a no-op returning false on the client / without a level.
     */
    public boolean damage(int amount) {
        return level instanceof ServerLevel serverLevel
                && damage(serverLevel, (float) amount, null);
    }

    /** Float variant (attack-damage attribute values). */
    public boolean damage(float amount) {
        return level instanceof ServerLevel serverLevel
                && damage(serverLevel, amount, null);
    }

    /**
     * Forge-signature variant with the bashing entity (crack overlay is
     * keyed to it, like zombie door breaking). Returns true if broken.
     */
    public boolean damage(ServerLevel level, float amount, Entity breaker) {
        health = health() - Math.max(1, Math.round(amount));
        int tier = getBlockState().getBlock() instanceof ChevalDeFriseBlock cheval
                ? cheval.tier() : 0;
        boolean iron = tier >= 1;
        int breakerId = breaker != null ? breaker.getId() : FAKE_BREAKER_ID;
        if (health > 0) {
            int stage = Math.min(9, (int) ((1.0 - (double) health / maxHealth()) * 10));
            level.destroyBlockProgress(breakerId, worldPosition, stage);
            level.playSound(null, worldPosition,
                    iron ? SoundEvents.ZOMBIE_ATTACK_IRON_DOOR
                            : SoundEvents.ZOMBIE_ATTACK_WOODEN_DOOR,
                    SoundSource.HOSTILE, 1.0f, 0.9f + level.random.nextFloat() * 0.2f);
            level.levelEvent(2001, worldPosition, Block.getId(getBlockState()));
            setChanged();
            return false;
        }
        // Broken: clear crack overlay, remove block, drop sticks (+ nuggets).
        level.destroyBlockProgress(breakerId, worldPosition, -1);
        level.playSound(null, worldPosition,
                iron ? SoundEvents.ANVIL_BREAK
                        : SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR,
                SoundSource.HOSTILE, 1.0f, 1.0f);
        level.levelEvent(2001, worldPosition, Block.getId(getBlockState()));
        drop(level, new ItemStack(Items.STICK, 2 + level.random.nextInt(3)));
        if (tier == 1) drop(level, new ItemStack(Items.IRON_NUGGET, 2 + level.random.nextInt(3)));
        if (tier >= 2 && level.random.nextBoolean()) drop(level, new ItemStack(Items.DIAMOND));
        REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        level.removeBlock(worldPosition, false);
        return true;
    }

    /** Artisan repair (v2.8); returns HP actually restored. */
    public int repair(ServerLevel level, int amount) {
        int before = health();
        if (before >= maxHealth()) return 0;
        health = Math.min(maxHealth(), before + amount);
        int stage = health >= maxHealth() ? -1
                : Math.min(9, (int) ((1.0 - (double) health / maxHealth()) * 10));
        level.destroyBlockProgress(FAKE_BREAKER_ID, worldPosition, stage);
        setChanged();
        return health - before;
    }

    private void drop(ServerLevel level, ItemStack stack) {
        ItemEntity item = new ItemEntity(level,
                worldPosition.getX() + 0.5, worldPosition.getY() + 0.5,
                worldPosition.getZ() + 0.5, stack);
        item.setDefaultPickUpDelay();
        level.addFreshEntity(item);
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
        tag.putInt("Durability", health());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Health")) health = tag.getInt("Health");
        else if (tag.contains("Durability")) health = tag.getInt("Durability");
    }
}
