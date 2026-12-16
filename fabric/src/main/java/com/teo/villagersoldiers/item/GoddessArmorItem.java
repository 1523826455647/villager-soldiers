package com.teo.villagersoldiers.item;

import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * Goddess's Blessing armor piece (v3.0.0), worn by default by the priest.
 * The four pieces total 12 defense (mitre 2 / robe 5 / leggings 3 /
 * boots 2, see the material in Reg). Wearing the full set extends the
 * priest's area-heal radius from 16 to 20 blocks and cuts damage taken
 * from undead attackers by 25% (the reduction is applied in
 * VillagerSoldierEntity.hurt, so it covers soldiers wearing the set).
 */
public class GoddessArmorItem extends ArmorItem {
    public GoddessArmorItem(Holder<ArmorMaterial> material, Type type, Properties properties) {
        super(material, type, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.goddess_set.desc"));
    }
}
