package com.teo.villagersoldiers.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Gate Winch (v3.3): mechanical windlass mounted beside gate arches or inside
 * gatehouse shooting galleries. Right-clicking (or redstone power) raises or
 * lowers all Portcullis and FortressGate structures within 10 blocks and syncs
 * paired winches in the same gatehouse.
 */
public class GateWinchBlock extends HorizontalDirectionalBlock {
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    private static final VoxelShape SHAPE = Block.box(1, 0, 1, 15, 14, 15);
    private static final int RADIUS = 10;

    public GateWinchBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(POWERED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, POWERED);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        boolean powered = context.getLevel().hasNeighborSignal(context.getClickedPos());
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection().getOpposite())
                .setValue(OPEN, powered)
                .setValue(POWERED, powered);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!level.isClientSide) {
            boolean open = !state.getValue(OPEN);
            operateGates(level, pos, open);
            player.displayClientMessage(Component.translatable(
                    open ? "message.villagersoldiers.gate_winch_open"
                         : "message.villagersoldiers.gate_winch_close"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
                                BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (level.isClientSide) return;
        boolean powered = level.hasNeighborSignal(pos);
        if (powered != state.getValue(POWERED)) {
            level.setBlock(pos, state.setValue(POWERED, powered).setValue(OPEN, powered), 3);
            operateGates(level, pos, powered);
        }
    }

    public static void operateGates(Level level, BlockPos origin, boolean open) {
        level.playSound(null, origin, open ? SoundEvents.PISTON_EXTEND : SoundEvents.PISTON_CONTRACT,
                SoundSource.BLOCKS, 1.0f, 0.7f);
        level.playSound(null, origin, SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 1.0f, 0.8f);
        for (BlockPos p : BlockPos.betweenClosed(
                origin.offset(-RADIUS, -RADIUS, -RADIUS),
                origin.offset(RADIUS, RADIUS, RADIUS))) {
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof PortcullisBlock && s.getValue(PortcullisBlock.OPEN) != open) {
                PortcullisBlock.toggleGate(level, p.immutable(), open);
            } else if (s.getBlock() instanceof FortressGateBlock && s.getValue(FortressGateBlock.OPEN) != open) {
                FortressGateBlock.toggleGate(level, p.immutable(), open);
            } else if (s.getBlock() instanceof GateWinchBlock && s.getValue(OPEN) != open) {
                level.setBlock(p.immutable(), s.setValue(OPEN, open), 3);
            }
        }
    }
}
