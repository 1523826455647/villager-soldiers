package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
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
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.npc.AbstractVillager;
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
 * Portcullis (upgraded v3.3): reinforced wrought-iron fortress gate.
 * Vertical stacks auto-detect TOP / MIDDLE / BOTTOM segments:
 * - Closed: bottom row shows forged iron spikes, upper rows riveted iron lattice.
 * - Open (raised): only the TOP row shows retracted teeth tucked into the arch;
 *   middle/bottom rows clear into slim side guide rails with zero collision.
 * Villagers, soldiers and soldier-ridden horses pass freely when closed;
 * players toggle the whole connected gate via right-click, redstone, or a
 * GateWinchBlock; monsters bash/bomb it via DefenseWorks (450 HP/segment).
 */
public class PortcullisBlock extends BaseEntityBlock {
    public enum Part implements StringRepresentable {
        TOP("top"), MIDDLE("middle"), BOTTOM("bottom");
        private final String name;
        Part(String name) { this.name = name; }
        @Override public String getSerializedName() { return name; }
    }

    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);
    public static final BlockPathTypes PATH_TYPE =
            BlockPathTypes.create("PORTCULLIS", 4.0F);

    private static final VoxelShape CLOSED_NS = Block.box(0, 0, 6, 16, 16, 10);
    private static final VoxelShape CLOSED_EW = Block.box(6, 0, 0, 10, 16, 16);
    private static final VoxelShape OPEN_TOP_NS = Block.box(0, 12, 6, 16, 16, 10);
    private static final VoxelShape OPEN_TOP_EW = Block.box(6, 12, 0, 10, 16, 16);
    private static final VoxelShape OPEN_RAIL_NS = Shapes.or(
            Block.box(0, 0, 6, 2, 16, 10), Block.box(14, 0, 6, 16, 16, 10));
    private static final VoxelShape OPEN_RAIL_EW = Shapes.or(
            Block.box(6, 0, 0, 10, 16, 2), Block.box(6, 0, 14, 10, 16, 16));

    public PortcullisBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(PART, Part.MIDDLE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HorizontalDirectionalBlock.FACING, OPEN, PART);
    }

    public static Part computePart(BlockGetter level, BlockPos pos) {
        boolean above = level.getBlockState(pos.above()).getBlock() instanceof PortcullisBlock;
        boolean below = level.getBlockState(pos.below()).getBlock() instanceof PortcullisBlock;
        if (!above) return Part.TOP;
        if (!below) return Part.BOTTOM;
        return Part.MIDDLE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(HorizontalDirectionalBlock.FACING, context.getHorizontalDirection().getOpposite())
                .setValue(PART, computePart(context.getLevel(), context.getClickedPos()));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighbor,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (dir == Direction.UP || dir == Direction.DOWN) {
            return state.setValue(PART, computePart(level, pos));
        }
        return super.updateShape(state, dir, neighbor, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PortcullisBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, VillagerSoldiers.PORTCULLIS_BE.get(),
                (lvl, pos, st, be) -> PortcullisBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    static boolean passesThrough(@Nullable Entity entity) {
        if (entity instanceof VillagerSoldierEntity) return true;
        if (entity instanceof AbstractVillager) return true;
        return entity instanceof AbstractHorse horse
                && horse.getControllingPassenger() instanceof VillagerSoldierEntity;
    }

    private VoxelShape outlineShape(BlockState state) {
        boolean ns = state.getValue(HorizontalDirectionalBlock.FACING).getAxis() == Direction.Axis.Z;
        if (!state.getValue(OPEN)) return ns ? CLOSED_NS : CLOSED_EW;
        if (state.getValue(PART) == Part.TOP) return ns ? OPEN_TOP_NS : OPEN_TOP_EW;
        return ns ? OPEN_RAIL_NS : OPEN_RAIL_EW;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return outlineShape(state);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (state.getValue(OPEN)) return Shapes.empty();
        Entity entity = context instanceof EntityCollisionContext ecc ? ecc.getEntity() : null;
        if (passesThrough(entity)) return Shapes.empty();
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
        if (level.isClientSide || block instanceof PortcullisBlock) return;
        boolean powered = level.hasNeighborSignal(pos);
        if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity gate) {
            if (powered != gate.lastPowered()) {
                gate.setLastPowered(powered);
                if (state.getValue(OPEN) != powered) {
                    toggleGate(level, pos, powered);
                    level.playSound(null, pos, powered ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                            SoundSource.BLOCKS, 0.9f, powered ? 0.8f : 0.6f);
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
                if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity gate)
                    player.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.portcullis_health",
                            gate.health(), gate.maxHealth()), true);
            } else {
                boolean open = !state.getValue(OPEN);
                toggleGate(level, pos, open);
                level.playSound(null, pos, open ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                        SoundSource.BLOCKS, 0.9f, open ? 0.8f : 0.6f);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Raise/lower every connected portcullis segment (one whole gate). */
    public static int toggleGate(Level level, BlockPos start, boolean open) {
        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start); seen.add(start);
        int changed = 0;
        while (!queue.isEmpty() && seen.size() <= 128) {
            BlockPos p = queue.poll();
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof PortcullisBlock)) continue;
            if (level.getBlockEntity(p) instanceof PortcullisBlockEntity be) {
                be.setLastPowered(level.hasNeighborSignal(p));
            }
            BlockState updated = s.setValue(OPEN, open).setValue(PART, computePart(level, p));
            if (updated != s) {
                level.setBlock(p, updated, 3);
                changed++;
            }
            for (Direction d : Direction.values()) {
                BlockPos n = p.relative(d);
                if (seen.add(n) && level.getBlockState(n).getBlock() instanceof PortcullisBlock)
                    queue.add(n);
            }
        }
        return changed;
    }
}
