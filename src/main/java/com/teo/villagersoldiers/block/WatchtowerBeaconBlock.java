package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Watchtower Beacon block: 3-tier early-warning radar brazier emitting
 * long-distance smoke columns, bell/horn alerts, tactical glowing marks,
 * allied alarm wake-ups, chain relays to nearby watchtowers, companion
 * fortress gate auto-close, and redstone output (0 / 8 / 15).
 */
public class WatchtowerBeaconBlock extends BaseEntityBlock {
    public static final IntegerProperty ALERT_LEVEL = IntegerProperty.create("alert_level", 0, 2);
    private static final VoxelShape SHAPE = Block.box(1, 0, 1, 15, 14, 15);

    public WatchtowerBeaconBlock() {
        this(Properties.of()
                .mapColor(MapColor.DEEPSLATE)
                .strength(4.0f, 12.0f)
                .sound(SoundType.METAL)
                .lightLevel(s -> switch (s.getValue(ALERT_LEVEL)) {
                    case 2 -> 15;
                    case 1 -> 14;
                    default -> 12;
                })
                .noOcclusion());
    }

    public WatchtowerBeaconBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(ALERT_LEVEL, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ALERT_LEVEL);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WatchtowerBeaconBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, VillagerSoldiers.WATCHTOWER_BEACON_BE.get(),
                WatchtowerBeaconBlockEntity::serverTick);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && stack.hasCustomHoverName()
                && level.getBlockEntity(pos) instanceof WatchtowerBeaconBlockEntity be) {
            be.setTowerName(stack.getHoverName().getString());
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!level.isClientSide && level instanceof ServerLevel sl
                && level.getBlockEntity(pos) instanceof WatchtowerBeaconBlockEntity be) {
            ItemStack held = player.getItemInHand(hand);
            if (held.is(Items.NAME_TAG) && held.hasCustomHoverName()) {
                be.setTowerName(held.getHoverName().getString());
                if (!player.isCreative()) held.shrink(1);
                player.displayClientMessage(Component.translatable(
                        "message.villagersoldiers.watchtower_renamed", be.getTowerName()), true);
                sl.playSound(null, pos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.7f, 1.2f);
                return InteractionResult.CONSUME;
            }
            if (player.isShiftKeyDown()) {
                be.cycleMode(player);
            } else {
                be.inspectAndRing(sl, player);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public boolean isSignalSource(BlockState state) {
        return true;
    }

    @Override
    public int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return signalForLevel(state.getValue(ALERT_LEVEL));
    }

    @Override
    public int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return signalForLevel(state.getValue(ALERT_LEVEL));
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    @Override
    public int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        return signalForLevel(state.getValue(ALERT_LEVEL));
    }

    public static int signalForLevel(int alertLevel) {
        return switch (alertLevel) {
            case 2 -> 15;
            case 1 -> 8;
            default -> 0;
        };
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock())) {
            if (level instanceof ServerLevel sl) {
                WatchtowerBeaconBlockEntity.unregister(sl, pos);
                sl.updateNeighborsAt(pos, this);
                sl.updateNeighborsAt(pos.below(), this);
            }
            super.onRemove(state, level, pos, newState, isMoving);
        }
    }
}
