package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Barracks (v2.1): soldiers bound to a barracks return to it at night to
 * rest and recover health. Right-clicking binds all guard/patrol soldiers
 * within 32 blocks; soldiers also auto-bind to a nearby barracks.
 */
public class BarracksBlock extends BaseEntityBlock {
    public BarracksBlock(Properties props) { super(props); }

    @Nullable @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BarracksBlockEntity(pos, state);
    }
    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Nullable @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, com.teo.villagersoldiers.VillagerSoldiers.BARRACKS_BE.get(),
                (lvl, pos, st, be) -> BarracksBlockEntity.REGISTRY.add(net.minecraft.core.GlobalPos.of(lvl.dimension(), pos)));
    }

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!level.isClientSide) {
            List<VillagerSoldierEntity> soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                    new AABB(pos).inflate(32),
                    s -> s.isAlive() && (s.getMode() == VillagerSoldierEntity.MODE_GUARD
                            || s.getMode() == VillagerSoldierEntity.MODE_PATROL));
            for (VillagerSoldierEntity s : soldiers) s.bindBarracks(pos);
            player.displayClientMessage(Component.translatable(
                    "message.villagersoldiers.barracks_bound", soldiers.size()), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
