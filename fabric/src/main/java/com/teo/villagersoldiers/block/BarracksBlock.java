package com.teo.villagersoldiers.block;

import com.mojang.serialization.MapCodec;
import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * Barracks: marker block. Right-clicking binds all guard/patrol soldiers
 * within 32 blocks to it by setting their guard pos to the barracks
 * (per the Fabric interface contract; the soldier side handles night
 * rest/heal near its guard pos / a nearby barracks). Never a target for
 * creeper bombers (enforced on the monster side).
 */
public class BarracksBlock extends BaseEntityBlock {
    public static final MapCodec<BarracksBlock> CODEC = simpleCodec(BarracksBlock::new);
    /** Radius (blocks) searched for soldiers to bind on right-click. */
    public static final double BIND_RADIUS = 32.0;

    public BarracksBlock(Properties props) { super(props); }

    public BarracksBlock() {
        this(Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD));
    }

    @Override protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BarracksBlockEntity(pos, state);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        return createTickerHelper(type, Reg.BARRACKS_BE,
                (lvl, pos, st, be) -> BarracksBlockEntity.REGISTRY.add(GlobalPos.of(lvl.dimension(), pos)));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!level.isClientSide) {
            List<VillagerSoldierEntity> soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                    new AABB(pos).inflate(BIND_RADIUS),
                    s -> s.isAlive() && (s.getMode() == VillagerSoldierEntity.MODE_GUARD
                            || s.getMode() == VillagerSoldierEntity.MODE_PATROL));
            for (VillagerSoldierEntity s : soldiers) s.setGuardPos(pos.immutable());
            player.displayClientMessage(Component.translatable(
                    "message.villagersoldiers.barracks_bound", soldiers.size()), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
