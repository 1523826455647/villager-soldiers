package com.teo.villagersoldiers.menu;

import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;

/**
 * Arrow tower GUI: 6 arrow-only slots (384 arrows max) + player inventory.
 * The client constructor uses a dummy container; slot contents sync from
 * the server menu as usual (no extra open-screen data needed).
 */
public class ArrowTowerMenu extends AbstractContainerMenu {
    private final Container tower;

    /** Client side. */
    public ArrowTowerMenu(int id, Inventory playerInv) {
        this(id, playerInv, new SimpleContainer(ArrowTowerBlockEntity.SIZE));
    }

    /** Server side (tower = the ArrowTowerBlockEntity). */
    public ArrowTowerMenu(int id, Inventory playerInv, Container tower) {
        super(Reg.ARROW_TOWER_MENU, id);
        this.tower = tower;
        for (int i = 0; i < ArrowTowerBlockEntity.SIZE; i++) {
            addSlot(new Slot(tower, i, 34 + i * 18, 20) {
                @Override public boolean mayPlace(ItemStack s) {
                    return s.getItem() instanceof ArrowItem;
                }
            });
        }
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 9; c++)
                addSlot(new Slot(playerInv, 9 + r * 9 + c, 8 + c * 18, 56 + r * 18));
        for (int c = 0; c < 9; c++)
            addSlot(new Slot(playerInv, c, 8 + c * 18, 114));
    }

    public Container getTower() { return tower; }
    public Container getContainer() { return tower; }

    @Override public boolean stillValid(Player player) { return tower.stillValid(player); }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        if (index < 0 || index >= slots.size()) return result;
        Slot slot = slots.get(index);
        if (slot.hasItem()) {
            ItemStack stack = slot.getItem();
            result = stack.copy();
            int towerEnd = ArrowTowerBlockEntity.SIZE;
            if (index < towerEnd) {
                if (!moveItemStackTo(stack, towerEnd, slots.size(), true)) return ItemStack.EMPTY;
            } else {
                if (!(stack.getItem() instanceof ArrowItem)) return ItemStack.EMPTY;
                if (!moveItemStackTo(stack, 0, towerEnd, false)) return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) slot.set(ItemStack.EMPTY); else slot.setChanged();
        }
        return result;
    }
}
