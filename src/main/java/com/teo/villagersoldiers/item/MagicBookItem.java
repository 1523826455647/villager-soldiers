package com.teo.villagersoldiers.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Magic book (v3.0.0): the priest's weapon. Always glints (enchantment
 * foil). Right-click a villager with it to recruit a priest; the book is
 * consumed, like the other recruit items.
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
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.magic_book.desc"));
    }
}
