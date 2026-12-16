package com.teo.villagersoldiers.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * Magic book (v3.0.0): the priest's weapon. Always glints (enchantment
 * foil). Right-clicking a villager with it recruits a priest
 * (see ModEvents.recruitType); the priest's area heal and the Goddess's
 * three spears are innate class abilities cast through the book.
 */
public class MagicBookItem extends Item {
    public MagicBookItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true; // permanent magical glint
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.magic_book.desc"));
    }
}
