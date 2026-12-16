package com.teo.villagersoldiers.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * Wall brick (v2.8): reinforced masonry for village walls, 600 durability
 * in the block entity. Full cube for everyone (soldiers use gates).
 * Sappers bash it, golems smash it, bomber explosions chip 200 HP,
 * mason artisans repair it. Empty-hand right-click shows durability.
 */
public class WallBrickBlock extends BaseEntityBlock {
    public WallBrickBlock(Properties props) {
        super(props);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WallBrickBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, com.teo.villagersoldiers.VillagerSoldiers.WALL_BRICK_BE.get(),
                (lvl, pos, st, be) -> WallBrickBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level.isClientSide
                && level.getBlockEntity(pos) instanceof WallBrickBlockEntity wall) {
            player.displayClientMessage(Component.translatable(
                    "message.villagersoldiers.wall_health",
                    wall.health(), wall.maxHealth()), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
