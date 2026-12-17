package com.teo.villagersoldiers.menu;

import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.TridentItem;
import org.jetbrains.annotations.Nullable;

public class SoldierMenu extends AbstractContainerMenu {
    private final VillagerSoldierEntity soldier;

    public SoldierMenu(int id, Inventory playerInv, FriendlyByteBuf buf) {
        this(id, playerInv, (VillagerSoldierEntity) playerInv.player.level().getEntity(buf.readVarInt()));
    }

    public SoldierMenu(int id, Inventory playerInv, VillagerSoldierEntity soldier) {
        super(VillagerSoldiers.SOLDIER_MENU.get(), id);
        this.soldier = soldier;
        var inv = soldier.getInventory();
        // weapon slot 0
        addSlot(new Slot(inv, 0, 8, 18) {
            @Override public boolean mayPlace(ItemStack s) {
                return s.getItem() instanceof SwordItem || s.getItem() instanceof AxeItem
                        || s.getItem() instanceof ProjectileWeaponItem || s.getItem() instanceof TridentItem
                        || s.is(VillagerSoldiers.MAGIC_BOOK.get()) || s.is(VillagerSoldiers.HEALER_STAFF.get());
            }
        });
        // armor slots 1-4 (head, chest, legs, feet)
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < 4; i++) {
            final EquipmentSlot es = slots[i];
            addSlot(new Slot(inv, 1 + i, 8, 36 + i * 18) {
                @Override public boolean mayPlace(ItemStack s) {
                    return s.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == es;
                }
            });
        }
        // offhand slot 5 (shield)
        addSlot(new Slot(inv, 5, 26, 18) {
            @Override public boolean mayPlace(ItemStack s) {
                return s.is(net.minecraft.world.item.Items.SHIELD) || s.is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING);
            }
        });
        // backpack 6-14 (3x3) - food etc.
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++)
                addSlot(new Slot(inv, 6 + r * 3 + c, 44 + c * 18, 36 + r * 18));
        // player inventory
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 9; c++)
                addSlot(new Slot(playerInv, 9 + r * 9 + c, 8 + c * 18, 120 + r * 18));
        for (int c = 0; c < 9; c++)
            addSlot(new Slot(playerInv, c, 8 + c * 18, 178));
    }

    public VillagerSoldierEntity getSoldier() { return soldier; }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id >= 0 && id <= 2 && soldier != null) {
            soldier.setMode(id);
            return true;
        }
        return false;
    }

    @Override public boolean stillValid(Player player) {
        return soldier != null && soldier.isAlive() && player.distanceToSqr(soldier) < 64;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            result = stack.copy();
            int invEnd = VillagerSoldierEntity.INV_SIZE;
            if (index < invEnd) {
                if (!moveItemStackTo(stack, invEnd, slots.size(), true)) return ItemStack.EMPTY;
            } else {
                // try armor/weapon/backpack
                boolean moved = false;
                if (stack.getItem() instanceof ArmorItem a) {
                    int target = switch (a.getEquipmentSlot()) {
                        case HEAD -> 1; case CHEST -> 2; case LEGS -> 3; case FEET -> 4; default -> -1;
                    };
                    if (target > 0) moved = moveItemStackTo(stack, target, target + 1, false);
                }
                if (!moved && (stack.getItem() instanceof SwordItem || stack.getItem() instanceof AxeItem || stack.getItem() instanceof ProjectileWeaponItem || stack.getItem() instanceof TridentItem || stack.is(VillagerSoldiers.MAGIC_BOOK.get()) || stack.is(VillagerSoldiers.HEALER_STAFF.get())))
                    moved = moveItemStackTo(stack, 0, 1, false);
                if (!moved && stack.is(net.minecraft.world.item.Items.SHIELD)) moved = moveItemStackTo(stack, 5, 6, false);
                if (!moved) moved = moveItemStackTo(stack, 6, invEnd, false);
                if (!moved) return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) slot.set(ItemStack.EMPTY); else slot.setChanged();
        }
        return result;
    }
}
