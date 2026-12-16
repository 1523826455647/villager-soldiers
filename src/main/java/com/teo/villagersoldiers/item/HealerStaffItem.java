package com.teo.villagersoldiers.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Healer staff (v2.7): wooden staff topped with a golden apple. Always
 * glints (enchantment foil); when the healer casts a heal with it, golden
 * sparkles burst around the staff and the healed ally.
 */
public class HealerStaffItem extends Item {
    public HealerStaffItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true; // permanent magical glint
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.healer_staff.desc"));
    }
}
