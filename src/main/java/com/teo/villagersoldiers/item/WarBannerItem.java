package com.teo.villagersoldiers.item;

import com.teo.villagersoldiers.invasion.InvasionManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/** War banner: plant it to challenge the undead legion immediately (difficulty grows per use). */
public class WarBannerItem extends Item {
    public WarBannerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide) return InteractionResult.SUCCESS;
        ServerLevel level = (ServerLevel) context.getLevel();
        var data = InvasionManager.data(level);
        int challenge = data.challengeCount;
        boolean ok = InvasionManager.start(level, context.getClickedPos().above(), challenge);
        if (ok) {
            data.challengeCount++;
            data.setDirty();
            if (context.getPlayer() != null && !context.getPlayer().getAbilities().instabuild)
                context.getItemInHand().shrink(1);
            return InteractionResult.CONSUME;
        }
        if (context.getPlayer() != null)
            context.getPlayer().displayClientMessage(
                    Component.translatable("message.villagersoldiers.invasion_active"), true);
        return InteractionResult.FAIL;
    }
}
