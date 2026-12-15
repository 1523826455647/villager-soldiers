package com.teo.villagersoldiers.item;

import com.teo.villagersoldiers.event.ModEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/**
 * War banner: plant it (right-click a block) to challenge the undead
 * legion immediately; difficulty grows per use. Consumed on success.
 * The invasion itself lives in {@link ModEvents#startBannerInvasion}.
 */
public class WarBannerItem extends Item {
    public WarBannerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide) return InteractionResult.SUCCESS;
        ServerLevel level = (ServerLevel) context.getLevel();
        boolean ok = ModEvents.startBannerInvasion(level, context.getClickedPos().above());
        if (ok) {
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
