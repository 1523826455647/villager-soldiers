package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.Reg;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Barracks marker block entity. Keeps a registry of loaded barracks
 * positions so soldiers can auto-bind to / rest at a nearby barracks
 * without scanning the world. Holds no other state, so nothing to persist.
 */
public class BarracksBlockEntity extends BlockEntity {
    public static final Set<GlobalPos> REGISTRY = ConcurrentHashMap.newKeySet();

    public BarracksBlockEntity(BlockPos pos, BlockState state) {
        super(Reg.BARRACKS_BE, pos, state);
    }

    @Override public void setLevel(net.minecraft.world.level.Level level) {
        super.setLevel(level);
        if (level != null && !level.isClientSide) REGISTRY.add(GlobalPos.of(level.dimension(), worldPosition));
    }

    @Override public void setRemoved() {
        if (level != null) REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        super.setRemoved();
    }
}
