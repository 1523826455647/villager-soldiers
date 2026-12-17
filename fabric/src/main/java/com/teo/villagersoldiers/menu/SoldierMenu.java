package com.teo.villagersoldiers.menu;

import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;

import java.util.function.IntSupplier;

/**
 * Soldier GUI menu (Fabric 1.21.1 port of the Forge SoldierMenu).
 *
 * Soldier inventory layout (15 slots, per INTERFACE.md):
 *   0 weapon, 1-4 armor (head/chest/legs/feet), 5 offhand, 6-14 backpack (3x3),
 * followed by the player inventory (27) and hotbar (9).
 *
 * Mode buttons: clickMenuButton ids 0..3 = guard / follow / stay / patrol
 * (the Forge version only accepted 0..2; patrol is wired up here).
 *
 * Level / XP / HP / mode are synced to the client through DataSlots so the
 * screen does not depend on the entity's own synced data being present.
 */
public class SoldierMenu extends AbstractContainerMenu {
    static EquipmentSlot equipmentSlotFor(ItemStack stack) {
        if (stack.getItem() instanceof net.minecraft.world.item.ArmorItem armor) return armor.getType().getSlot();
        if (stack.is(net.minecraft.world.item.Items.CARVED_PUMPKIN)
                || stack.getItem() instanceof net.minecraft.world.item.BlockItem bi
                && bi.getBlock() instanceof net.minecraft.world.level.block.AbstractSkullBlock) return EquipmentSlot.HEAD;
        return EquipmentSlot.MAINHAND;
    }
    /** Soldier-side slot count: weapon + 4 armor + offhand + 9 backpack. */
    public static final int SOLDIER_SLOTS = 15;
    public static final int MAX_LEVEL = 20;

    private final VillagerSoldierEntity soldier;

    // Client-side mirrors, filled by DataSlot.set() from the server.
    private final int[] syncedLevel = new int[1];
    private final int[] syncedXp = new int[1];
    private final int[] syncedHealth = new int[1];
    private final int[] syncedMaxHealth = new int[1];
    private final int[] syncedMode = new int[1];

    /** Client constructor: data is the soldier's entity id (ExtendedScreenHandlerType). */
    public SoldierMenu(int id, Inventory playerInv, Integer entityId) {
        this(id, playerInv, resolve(playerInv, entityId));
    }

    private static VillagerSoldierEntity resolve(Inventory playerInv, Integer entityId) {
        if (entityId != null
                && playerInv.player.level().getEntity(entityId) instanceof VillagerSoldierEntity s) {
            return s;
        }
        return null;
    }

    /** Server constructor (also used on the client once the entity is resolved). */
    public SoldierMenu(int id, Inventory playerInv, VillagerSoldierEntity soldier) {
        super(Reg.SOLDIER_MENU, id);
        this.soldier = soldier;

        // On the client the real soldier inventory is not synced to the entity,
        // so back the slots with a dummy container; slot contents arrive via
        // normal menu slot sync. On the server use the soldier's own inventory.
        Container inv = (soldier != null && !playerInv.player.level().isClientSide)
                ? soldier.getInventory()
                : new SimpleContainer(SOLDIER_SLOTS);

        // Weapon slot 0.
        addSlot(new Slot(inv, 0, 8, 18) {
            @Override public boolean mayPlace(ItemStack stack) {
                return isWeapon(stack);
            }
        });
        // Armor slots 1-4 (head, chest, legs, feet).
        EquipmentSlot[] armorSlots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < 4; i++) {
            final EquipmentSlot es = armorSlots[i];
            addSlot(new Slot(inv, 1 + i, 8, 36 + i * 18) {
                @Override public boolean mayPlace(ItemStack stack) {
                    return equipmentSlotFor(stack) == es;
                }
            });
        }
        // Offhand slot 5 (shield / totem).
        addSlot(new Slot(inv, 5, 26, 18) {
            @Override public boolean mayPlace(ItemStack stack) {
                return stack.is(Items.SHIELD) || stack.is(Items.TOTEM_OF_UNDYING);
            }
        });
        // Backpack 6-14 (3x3): food, arrows, loot, anything.
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                addSlot(new Slot(inv, 6 + r * 3 + c, 44 + c * 18, 36 + r * 18));
            }
        }
        // Player inventory + hotbar.
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                addSlot(new Slot(playerInv, 9 + r * 9 + c, 8 + c * 18, 120 + r * 18));
            }
        }
        for (int c = 0; c < 9; c++) {
            addSlot(new Slot(playerInv, c, 8 + c * 18, 178));
        }

        // Seed the client mirrors from the entity if we have one (values may
        // already be synced); the DataSlots below overwrite them authoritatively.
        if (soldier != null) {
            syncedLevel[0] = soldier.getSoldierLevel();
            syncedXp[0] = soldier.getXp();
            syncedHealth[0] = (int) Math.ceil(soldier.getHealth());
            syncedMaxHealth[0] = (int) soldier.getMaxHealth();
            syncedMode[0] = soldier.getMode();
        }
        addSyncSlot(syncedLevel, () -> soldier.getSoldierLevel());
        addSyncSlot(syncedXp, () -> soldier.getXp());
        addSyncSlot(syncedHealth, () -> (int) Math.ceil(soldier.getHealth()));
        addSyncSlot(syncedMaxHealth, () -> (int) soldier.getMaxHealth());
        addSyncSlot(syncedMode, () -> soldier.getMode());
    }

    /**
     * A DataSlot whose server value is read live from the soldier and whose
     * client value is whatever the server last sent.
     */
    private void addSyncSlot(int[] holder, IntSupplier serverValue) {
        addDataSlot(new DataSlot() {
            @Override public int get() {
                return (soldier != null && !soldier.level().isClientSide)
                        ? serverValue.getAsInt() : holder[0];
            }
            @Override public void set(int value) {
                holder[0] = value;
            }
        });
    }

    private static boolean isWeapon(ItemStack stack) {
        return stack.getItem() instanceof SwordItem
                || stack.getItem() instanceof AxeItem
                || stack.getItem() instanceof ProjectileWeaponItem
                || stack.getItem() instanceof TridentItem
                || stack.getItem() instanceof MaceItem
                || stack.is(com.teo.villagersoldiers.Reg.MAGIC_BOOK)
                || stack.is(com.teo.villagersoldiers.Reg.HEALER_STAFF);
    }

    public VillagerSoldierEntity getSoldier() {
        return soldier;
    }

    // --- Synced stats for the screen (server reads live, client reads mirrors) ---

    public int getSoldierLevel() {
        return (soldier != null && !soldier.level().isClientSide)
                ? soldier.getSoldierLevel() : syncedLevel[0];
    }

    public int getXp() {
        return (soldier != null && !soldier.level().isClientSide)
                ? soldier.getXp() : syncedXp[0];
    }

    /** XP needed for the next level (30 for Lv.1->2, x1.35 per level; MAX_LEVEL cap). */
    public int getXpForNextLevel() {
        int lvl = Math.max(1, getSoldierLevel());
        if (lvl >= MAX_LEVEL) return Integer.MAX_VALUE;
        return (int) Math.round(30 * Math.pow(1.35, lvl - 1));
    }

    public int getHealth() {
        return (soldier != null && !soldier.level().isClientSide)
                ? (int) Math.ceil(soldier.getHealth()) : syncedHealth[0];
    }

    public int getMaxHealth() {
        return (soldier != null && !soldier.level().isClientSide)
                ? (int) soldier.getMaxHealth() : syncedMaxHealth[0];
    }

    public int getMode() {
        int mode = (soldier != null && !soldier.level().isClientSide)
                ? soldier.getMode() : syncedMode[0];
        return Math.max(0, Math.min(3, mode));
    }

    /** Mode buttons: 0 guard, 1 follow, 2 stay, 3 patrol. */
    @Override
    public boolean clickMenuButton(Player player, int buttonId) {
        if (buttonId >= 0 && buttonId <= 3 && soldier != null && soldier.isAlive()) {
            soldier.setMode(buttonId);
            return true;
        }
        return false;
    }

    @Override
    public boolean stillValid(Player player) {
        return soldier != null && soldier.isAlive() && player.distanceToSqr(soldier) < 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot == null || !slot.hasItem()) return result;
        ItemStack stack = slot.getItem();
        result = stack.copy();
        if (index < SOLDIER_SLOTS) {
            // Soldier -> player inventory.
            if (!moveItemStackTo(stack, SOLDIER_SLOTS, slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else {
            // Player -> soldier: armor to its armor slot, weapon to slot 0,
            // shield/totem to offhand, everything else to the backpack.
            boolean moved = false;
            int armorTarget = switch (equipmentSlotFor(stack)) {
                case HEAD -> 1;
                case CHEST -> 2;
                case LEGS -> 3;
                case FEET -> 4;
                default -> -1;
            };
            if (armorTarget > 0) moved = moveItemStackTo(stack, armorTarget, armorTarget + 1, false);
            if (!moved && isWeapon(stack)) moved = moveItemStackTo(stack, 0, 1, false);
            if (!moved && (stack.is(Items.SHIELD) || stack.is(Items.TOTEM_OF_UNDYING))) {
                moved = moveItemStackTo(stack, 5, 6, false);
            }
            if (!moved) moved = moveItemStackTo(stack, 6, SOLDIER_SLOTS, false);
            if (!moved) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.set(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return result;
    }
}
