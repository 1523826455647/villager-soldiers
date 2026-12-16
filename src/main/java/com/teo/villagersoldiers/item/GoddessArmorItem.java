package com.teo.villagersoldiers.item;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Goddess's Blessing armor set (v3.0.0): mitre / robe / leggings / boots,
 * total defense 12 (2 + 5 + 3 + 2). Wearing the full set extends the
 * priest's AoE heal radius from 16 to 20 blocks and reduces damage taken
 * from undead attackers by 25% (applied in VillagerSoldiers.onLivingHurt).
 * The material name carries the mod namespace so the armor layer textures
 * resolve to textures/models/armor/goddess_layer_1/2.png in this mod.
 */
public class GoddessArmorItem extends ArmorItem {

    public static final ArmorMaterial MATERIAL = new ArmorMaterial() {
        private final Map<Type, Integer> defense = new EnumMap<>(Map.of(
                Type.HELMET, 2, Type.CHESTPLATE, 5, Type.LEGGINGS, 3, Type.BOOTS, 2));
        private final Map<Type, Integer> durability = new EnumMap<>(Map.of(
                Type.HELMET, 165, Type.CHESTPLATE, 240, Type.LEGGINGS, 225, Type.BOOTS, 195));

        @Override public int getDurabilityForType(Type type) { return durability.get(type); }
        @Override public int getDefenseForType(Type type) { return defense.get(type); }
        @Override public int getEnchantmentValue() { return 15; }
        @Override public SoundEvent getEquipSound() { return SoundEvents.ARMOR_EQUIP_GOLD; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.of(Items.GOLD_INGOT); }
        @Override public String getName() { return VillagerSoldiers.MODID + ":goddess"; }
        @Override public float getToughness() { return 0.0f; }
        @Override public float getKnockbackResistance() { return 0.0f; }
    };

    public GoddessArmorItem(Type type, Properties properties) {
        super(MATERIAL, type, properties);
    }

    /** True when all four Goddess's Blessing pieces are worn. */
    public static boolean hasFullSet(LivingEntity entity) {
        return entity.getItemBySlot(EquipmentSlot.HEAD).is(VillagerSoldiers.GODDESS_MITRE.get())
                && entity.getItemBySlot(EquipmentSlot.CHEST).is(VillagerSoldiers.GODDESS_ROBE.get())
                && entity.getItemBySlot(EquipmentSlot.LEGS).is(VillagerSoldiers.GODDESS_LEGGINGS.get())
                && entity.getItemBySlot(EquipmentSlot.FEET).is(VillagerSoldiers.GODDESS_BOOTS.get());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.villagersoldiers.goddess_armor.desc"));
    }
}
