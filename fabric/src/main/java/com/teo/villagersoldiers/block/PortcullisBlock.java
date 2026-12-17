package com.teo.villagersoldiers.block;

import com.mojang.serialization.MapCodec;
import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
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
import net.minecraft.world.level.pathfinder.PathComputationType;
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
 * Portcullis (v3.2.2): the fortress gate block. A stack of these forms one
 * gate; right-clicking any segment raises/lowers the whole connected gate.
 * Closed, villagers, soldiers and their horses pass through (the garrison
 * works the gate), players and monsters are blocked, and monsters bash it
 * down through DefenseWorks (450 durability per segment, artisan-repairable).
 * Sneak + empty-hand right-click reports durability instead of toggling.
 */
public class PortcullisBlock extends BaseEntityBlock {
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    private static final VoxelShape CLOSED_NS = Block.box(0, 0, 6, 16, 16, 10);
    private static final VoxelShape CLOSED_EW = Block.box(6, 0, 0, 10, 16, 16);
    private static final VoxelShape OPEN_NS = Block.box(0, 12, 6, 16, 16, 10);
    private static final VoxelShape OPEN_EW = Block.box(6, 12, 0, 10, 16, 16);

    public static final MapCodec<PortcullisBlock> CODEC = simpleCodec(PortcullisBlock::new);

    public PortcullisBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH)
                .setValue(OPEN, false));
    }

    @Override protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HorizontalDirectionalBlock.FACING, OPEN);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,
                context.getHorizontalDirection().getOpposite());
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
        return createTickerHelper(type, Reg.PORTCULLIS_BE,
                (lvl, pos, st, be) -> PortcullisBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    static boolean passesThrough(@Nullable Entity entity) {
        if (entity instanceof VillagerSoldierEntity) return true;
        if (entity instanceof AbstractVillager) return true;
        return entity instanceof AbstractHorse horse
                && horse.getControllingPassenger() instanceof VillagerSoldierEntity;
    }

    private VoxelShape shape(BlockState state) {
        boolean ns = state.getValue(HorizontalDirectionalBlock.FACING).getAxis() == Direction.Axis.Z;
        return state.getValue(OPEN) ? (ns ? OPEN_NS : OPEN_EW) : (ns ? CLOSED_NS : CLOSED_EW);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shape(state);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (state.getValue(OPEN)) return Shapes.empty();
        Entity entity = context instanceof EntityCollisionContext ecc ? ecc.getEntity() : null;
        if (passesThrough(entity)) return Shapes.empty();
        return shape(state);
    }

    @Override
    public boolean isPathfindable(BlockState state, PathComputationType type) {
        // Passable to pathfinding (Forge: malus-4 path type); friendlies
        // walk through, monsters are stopped by collision and bash it.
        return true;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                if (level.getBlockEntity(pos) instanceof PortcullisBlockEntity gate)
                    player.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.portcullis_health",
                            gate.health(), gate.maxHealth()), true);
            } else {
                toggleGate(level, pos, !state.getValue(OPEN));
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.IRON_DOOR_OPEN,
                        net.minecraft.sounds.SoundSource.BLOCKS, 0.8f, 0.7f);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Raise/lower every connected portcullis segment (one whole gate). */
    static void toggleGate(Level level, BlockPos start, boolean open) {
        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start); seen.add(start);
        while (!queue.isEmpty() && seen.size() <= 128) {
            BlockPos p = queue.poll();
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof PortcullisBlock)) continue;
            if (s.getValue(OPEN) != open) level.setBlock(p, s.setValue(OPEN, open), 3);
            for (Direction d : Direction.values()) {
                BlockPos n = p.relative(d);
                if (seen.add(n) && level.getBlockState(n).getBlock() instanceof PortcullisBlock)
                    queue.add(n);
            }
        }
    }
}
