package com.teo.villagersoldiers.block;

import com.mojang.serialization.MapCodec;
import com.teo.villagersoldiers.Reg;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Arrow tower block: right-click to open its 6-slot arrow store
 * (384 arrows max) and load arrows by hand; ammo runners refill it from
 * the supply crate. It is a defensive work, so creeper bombers may blow
 * it up -- protect it or place it high. (The supply crate and barracks
 * remain absolutely excluded from bomber destruction.)
 */
public class ArrowTowerBlock extends BaseEntityBlock {
    public static final MapCodec<ArrowTowerBlock> CODEC = simpleCodec(ArrowTowerBlock::new);

    public ArrowTowerBlock(Properties props) { super(props); }

    public ArrowTowerBlock() {
        this(Properties.of().mapColor(MapColor.WOOD).strength(3.0f).sound(SoundType.WOOD));
    }

    @Override protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ArrowTowerBlockEntity(pos, state);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, Reg.ARROW_TOWER_BE, ArrowTowerBlockEntity::serverTick);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof MenuProvider provider) {
            player.openMenu(provider);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock())) {
            if (level.getBlockEntity(pos) instanceof ArrowTowerBlockEntity tower) {
                Containers.dropContents(level, pos, tower);
                level.updateNeighbourForOutputSignal(pos, this);
            }
            super.onRemove(state, level, pos, newState, isMoving);
        }
    }
}
