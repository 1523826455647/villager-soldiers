package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.Reg;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 54-slot supply crate storage. Keeps a registry of loaded crate positions
 * so soldiers can find one within 64 blocks without scanning the world.
 */
public class SupplyCrateBlockEntity extends BlockEntity implements Container, MenuProvider {
    public static final int SIZE = 54;
    /** Max slots automatic production may use for unstackable gear (leaves 2/3 for food/arrows/ore/loot). */
    public static final int MAX_PRODUCED_GEAR_SLOTS = SIZE / 3;
    /** Max copies of any one unstackable armor/weapon/tool piece per crate from auto-production. */
    public static final int MAX_SAME_PRODUCED_GEAR = 2;
    public static final Set<GlobalPos> REGISTRY = ConcurrentHashMap.newKeySet();
    private final NonNullList<ItemStack> items = NonNullList.withSize(SIZE, ItemStack.EMPTY);

    public SupplyCrateBlockEntity(BlockPos pos, BlockState state) {
        super(Reg.SUPPLY_CRATE_BE, pos, state);
    }

    public boolean canAcceptProducedItem(ItemStack stack) {
        if (stack.isEmpty() || stack.getMaxStackSize() > 1) return true;
        int gearSlots = 0;
        int sameCount = 0;
        for (int i = 0; i < SIZE; i++) {
            ItemStack s = items.get(i);
            if (s.isEmpty()) continue;
            if (s.getMaxStackSize() == 1) gearSlots++;
            if (s.is(stack.getItem())) sameCount++;
        }
        return gearSlots < MAX_PRODUCED_GEAR_SLOTS && sameCount < MAX_SAME_PRODUCED_GEAR;
    }

    @Override public void setLevel(net.minecraft.world.level.Level level) {
        super.setLevel(level);
        if (level != null && !level.isClientSide) REGISTRY.add(GlobalPos.of(level.dimension(), worldPosition));
    }

    @Override public void setRemoved() {
        if (level != null) REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        super.setRemoved();
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        ContainerHelper.saveAllItems(tag, items, registries);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        ContainerHelper.loadAllItems(tag, items, registries);
    }

    @Override public int getContainerSize() { return SIZE; }
    @Override public boolean isEmpty() { for (ItemStack s : items) if (!s.isEmpty()) return false; return true; }
    @Override public ItemStack getItem(int slot) { return items.get(slot); }

    @Override public ItemStack removeItem(int slot, int amount) {
        ItemStack r = ContainerHelper.removeItem(items, slot, amount);
        if (!r.isEmpty()) setChanged();
        return r;
    }

    @Override public ItemStack removeItemNoUpdate(int slot) { return ContainerHelper.takeItem(items, slot); }

    @Override public void setItem(int slot, ItemStack stack) {
        items.set(slot, stack);
        if (stack.getCount() > getMaxStackSize()) stack.setCount(getMaxStackSize());
        setChanged();
    }

    @Override public boolean stillValid(Player player) {
        return level != null && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5) <= 64.0;
    }

    @Override public void clearContent() { items.clear(); }

    @Override public Component getDisplayName() {
        return Component.translatable("block.villagersoldiers.supply_crate");
    }

    @Override public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        return ChestMenu.sixRows(id, inv, this);
    }
}
