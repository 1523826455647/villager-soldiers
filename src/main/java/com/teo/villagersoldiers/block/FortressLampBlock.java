package com.teo.villagersoldiers.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Fortress Brazier Lamp (v3.3): medieval wrought-iron caged lamp emitting
 * full light level 15. Supports standing and hanging states, rainproof,
 * with warm flame particles for streetlamps, battlements and gatehouses.
 */
public class FortressLampBlock extends Block {
    public static final BooleanProperty HANGING = BlockStateProperties.HANGING;
    private static final VoxelShape STANDING_SHAPE = Block.box(3, 0, 3, 13, 14, 13);
    private static final VoxelShape HANGING_SHAPE = Block.box(3, 1, 3, 13, 16, 13);

    public FortressLampBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(HANGING, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HANGING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() == Direction.DOWN) {
            return defaultBlockState().setValue(HANGING, true);
        }
        Level lvl = context.getLevel();
        BlockPos pos = context.getClickedPos();
        boolean supportBelow = !lvl.getBlockState(pos.below()).isAir();
        boolean supportAbove = !lvl.getBlockState(pos.above()).isAir();
        return defaultBlockState().setValue(HANGING, !supportBelow && supportAbove);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(HANGING) ? HANGING_SHAPE : STANDING_SHAPE;
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (random.nextInt(4) == 0) {
            double x = pos.getX() + 0.5 + (random.nextDouble() - 0.5) * 0.25;
            double y = pos.getY() + (state.getValue(HANGING) ? 0.55 : 0.65);
            double z = pos.getZ() + 0.5 + (random.nextDouble() - 0.5) * 0.25;
            level.addParticle(ParticleTypes.FLAME, x, y, z, 0.0, 0.01, 0.0);
            if (random.nextInt(3) == 0) {
                level.addParticle(ParticleTypes.SMOKE, x, y + 0.15, z, 0.0, 0.02, 0.0);
            }
        }
    }
}
