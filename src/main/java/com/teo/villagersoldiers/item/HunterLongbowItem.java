package com.teo.villagersoldiers.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Hunter longbow (v2.7): villager archer's signature weapon. Longer limbs
 * wrapped in green vine with gold tips. In an archer's hands it shoots
 * farther (32 blocks) and faster (arrow velocity 2.2 vs 1.6) at the same
 * damage; players can draw it like a normal bow.
 */
public class HunterLongbowItem extends BowItem {
    public HunterLongbowItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.hunter_longbow.desc"));
    }
}
