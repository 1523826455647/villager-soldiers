package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

/**
 * Heavy Ironclad Fortress Gate (v3.3): multi-block timber-and-iron fortress
 * double gate (350 HP per segment, DefenseWorks-compatible, artisan-repairable).
 * Used as the main gate of small outposts and the inner barbican gate of large
 * citadels. Automatically swings outer wings inward when opened; villagers,
 * soldiers and soldier horses pass freely even when closed.
 */
public class FortressGateBlock extends BaseEntityBlock {
    public enum Side implements StringRepresentable {
        LEFT("left"), CENTER("center"), RIGHT("right");
        private final String name;
        Side(String name) { this.name = name; }
        @Override public String getSerializedName() { return name; }
    }

    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final EnumProperty<Side> SIDE = EnumProperty.create("side", Side.class);
    public static final BlockPathTypes PATH_TYPE =
            BlockPathTypes.create("FORTRESS_GATE", 4.0F);

    private static final VoxelShape CLOSED_NS = Block.box(0, 0, 5, 16, 16, 11);
    private static final VoxelShape CLOSED_EW = Block.box(5, 0, 0, 11, 16, 16);
    private static final VoxelShape OPEN_CENTER_NS = Block.box(0, 14, 6, 16, 16, 10);
    private static final VoxelShape OPEN_CENTER_EW = Block.box(6, 14, 0, 10, 16, 16);
    private static final VoxelShape OPEN_WING_W = Block.box(0, 0, 0, 4, 16, 16);
    private static final VoxelShape OPEN_WING_E = Block.box(12, 0, 0, 16, 16, 16);
    private static final VoxelShape OPEN_WING_N = Block.box(0, 0, 0, 16, 16, 4);
    private static final VoxelShape OPEN_WING_S = Block.box(0, 0, 12, 16, 16, 16);

    public FortressGateBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(SIDE, Side.CENTER));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HorizontalDirectionalBlock.FACING, OPEN, SIDE);
    }

    public static Side computeSide(BlockGetter level, BlockPos pos, Direction facing) {
        Direction leftDir = facing.getCounterClockWise();
        Direction rightDir = facing.getClockWise();
        boolean hasLeft = level.getBlockState(pos.relative(leftDir)).getBlock() instanceof FortressGateBlock;
        boolean hasRight = level.getBlockState(pos.relative(rightDir)).getBlock() instanceof FortressGateBlock;
        if (!hasLeft && hasRight) return Side.LEFT;
        if (hasLeft && !hasRight) return Side.RIGHT;
        return Side.CENTER;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        return defaultBlockState()
                .setValue(HorizontalDirectionalBlock.FACING, facing)
                .setValue(SIDE, computeSide(context.getLevel(), context.getClickedPos(), facing));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighbor,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (dir.getAxis().isHorizontal()) {
            return state.setValue(SIDE, computeSide(level, pos, state.getValue(HorizontalDirectionalBlock.FACING)));
        }
        return super.updateShape(state, dir, neighbor, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FortressGateBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, VillagerSoldiers.FORTRESS_GATE_BE.get(),
                (lvl, pos, st, be) -> FortressGateBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    private VoxelShape outlineShape(BlockState state) {
        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
        boolean ns = facing.getAxis() == Direction.Axis.Z;
        if (!state.getValue(OPEN)) return ns ? CLOSED_NS : CLOSED_EW;
        Side side = state.getValue(SIDE);
        if (side == Side.CENTER) return ns ? OPEN_CENTER_NS : OPEN_CENTER_EW;
        // Match model y-rotation (north=0, east=90, south=180, west=270)
        return switch (facing) {
            case NORTH -> side == Side.LEFT ? OPEN_WING_W : OPEN_WING_E;
            case SOUTH -> side == Side.LEFT ? OPEN_WING_E : OPEN_WING_W;
            case EAST -> side == Side.LEFT ? OPEN_WING_N : OPEN_WING_S;
            default -> side == Side.LEFT ? OPEN_WING_S : OPEN_WING_N;
        };
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return outlineShape(state);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (state.getValue(OPEN)) return Shapes.empty();
        Entity entity = context instanceof EntityCollisionContext ecc ? ecc.getEntity() : null;
        if (PortcullisBlock.passesThrough(entity)) return Shapes.empty();
        boolean ns = state.getValue(HorizontalDirectionalBlock.FACING).getAxis() == Direction.Axis.Z;
        return ns ? CLOSED_NS : CLOSED_EW;
    }

    @Override
    public BlockPathTypes getBlockPathType(BlockState state, BlockGetter level, BlockPos pos,
                                           @Nullable net.minecraft.world.entity.Mob entity) {
        return state.getValue(OPEN) ? BlockPathTypes.OPEN : PATH_TYPE;
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
                                BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (level.isClientSide || block instanceof FortressGateBlock) return;
        boolean powered = level.hasNeighborSignal(pos);
        if (level.getBlockEntity(pos) instanceof FortressGateBlockEntity gate) {
            if (powered != gate.lastPowered()) {
                gate.setLastPowered(powered);
                if (state.getValue(OPEN) != powered) {
                    toggleGate(level, pos, powered);
                    level.playSound(null, pos, powered ? SoundEvents.WOODEN_DOOR_OPEN : SoundEvents.WOODEN_DOOR_CLOSE,
                            SoundSource.BLOCKS, 1.0f, 0.7f);
                }
            }
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                if (level.getBlockEntity(pos) instanceof FortressGateBlockEntity gate)
                    player.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.fortress_gate_health",
                            gate.health(), gate.maxHealth()), true);
            } else {
                boolean open = !state.getValue(OPEN);
                toggleGate(level, pos, open);
                level.playSound(null, pos, open ? SoundEvents.WOODEN_DOOR_OPEN : SoundEvents.WOODEN_DOOR_CLOSE,
                        SoundSource.BLOCKS, 1.0f, 0.7f);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Swing open/close every connected fortress gate segment. */
    public static int toggleGate(Level level, BlockPos start, boolean open) {
        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start); seen.add(start);
        int changed = 0;
        while (!queue.isEmpty() && seen.size() <= 128) {
            BlockPos p = queue.poll();
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof FortressGateBlock)) continue;
            if (level.getBlockEntity(p) instanceof FortressGateBlockEntity be) {
                be.setLastPowered(level.hasNeighborSignal(p));
            }
            Direction f = s.getValue(HorizontalDirectionalBlock.FACING);
            BlockState updated = s.setValue(OPEN, open).setValue(SIDE, computeSide(level, p, f));
            if (updated != s) {
                level.setBlock(p, updated, 3);
                changed++;
            }
            for (Direction d : Direction.values()) {
                BlockPos n = p.relative(d);
                if (seen.add(n) && level.getBlockState(n).getBlock() instanceof FortressGateBlock)
                    queue.add(n);
            }
        }
        return changed;
    }
}
