package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Arrow tower (v2.3): a fixed defensive turret. Holds up to 6 stacks of
 * arrows (384), scans a full 40-block sphere in every direction (ground
 * and air -- phantoms, ghasts and other flying hostiles included) and
 * looses one arrow every 2 seconds at the nearest hostile monster with
 * 3D lead prediction. It never targets villagers, villager soldiers or
 * players, and it never fires fire arrows: plain arrows only, so houses
 * cannot catch fire. Ammo runners refill it from the supply crate.
 */
public class ArrowTowerBlockEntity extends BlockEntity implements Container, MenuProvider {
    public static final int SIZE = 6;               // 6 stacks = 384 arrows max
    public static final int MAX_ARROWS = SIZE * 64;
    public static final double RANGE = 40.0;        // full sphere, incl. air
    public static final int FIRE_INTERVAL = 40;     // 2 seconds per arrow
    /** Runners start refilling below this and keep topping up to full. */
    public static final int REFILL_TRIGGER = 128;
    public static final Set<GlobalPos> REGISTRY = ConcurrentHashMap.newKeySet();

    private final NonNullList<ItemStack> items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
    private int cooldown = 10;

    public ArrowTowerBlockEntity(BlockPos pos, BlockState state) {
        super(VillagerSoldiers.ARROW_TOWER_BE.get(), pos, state);
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide) REGISTRY.add(GlobalPos.of(level.dimension(), worldPosition));
    }
    @Override public void setRemoved() {
        if (level != null) REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        super.setRemoved();
    }

    public int arrowCount() {
        int n = 0;
        for (ItemStack s : items) if (s.getItem() instanceof ArrowItem) n += s.getCount();
        return n;
    }
    public boolean needsRefill() { return arrowCount() < REFILL_TRIGGER; }
    public boolean isFull() { return arrowCount() >= MAX_ARROWS; }

    /** Insert plain arrows; returns how many were accepted. */
    public int insertArrows(int count) {
        int moved = 0;
        for (int i = 0; i < SIZE && moved < count; i++) {
            ItemStack cur = items.get(i);
            if (!cur.isEmpty() && cur.is(Items.ARROW) && cur.getCount() < 64) {
                int add = Math.min(count - moved, 64 - cur.getCount());
                cur.grow(add); moved += add;
            }
        }
        for (int i = 0; i < SIZE && moved < count; i++) {
            if (items.get(i).isEmpty()) {
                int add = Math.min(count - moved, 64);
                items.set(i, new ItemStack(Items.ARROW, add));
                moved += add;
            }
        }
        if (moved > 0) setChanged();
        return moved;
    }

    private ItemStack consumeArrow() {
        for (int i = 0; i < SIZE; i++) {
            ItemStack s = items.get(i);
            if (!s.isEmpty() && s.getItem() instanceof ArrowItem) {
                ItemStack one = s.copy(); one.setCount(1);
                s.shrink(1);
                if (s.isEmpty()) items.set(i, ItemStack.EMPTY);
                setChanged();
                return one;
            }
        }
        return ItemStack.EMPTY;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ArrowTowerBlockEntity tower) {
        if (level.isClientSide) return;
        REGISTRY.add(GlobalPos.of(level.dimension(), pos));
        if (tower.cooldown > 0) { tower.cooldown--; return; }
        if (tower.arrowCount() <= 0) { tower.cooldown = 20; return; }
        Vec3 origin = Vec3.atCenterOf(pos).add(0, 0.9, 0); // muzzle above the tower block
        List<Mob> foes = level.getEntitiesOfClass(Mob.class,
                new AABB(pos).inflate(RANGE),
                e -> (e instanceof Enemy
                        || e instanceof net.minecraft.world.entity.monster.Monster
                        || e instanceof net.minecraft.world.entity.monster.Phantom
                        || e instanceof net.minecraft.world.entity.monster.Ghast)
                        && e.isAlive()
                        && e.position().distanceToSqr(origin) <= RANGE * RANGE);
        foes.sort((a, b) -> Double.compare(a.position().distanceToSqr(origin),
                b.position().distanceToSqr(origin)));
        Mob target = null;
        for (Mob foe : foes) {
            if (tower.hasLineOfSight(level, origin, foe.getEyePosition())) { target = foe; break; }
        }
        if (target == null) { tower.cooldown = 10; return; }
        tower.shoot(level, origin, target);
        tower.cooldown = FIRE_INTERVAL;
    }

    private boolean hasLineOfSight(Level level, Vec3 from, Vec3 to) {
        HitResult hit = level.clip(new ClipContext(from, to,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, null));
        // ignore only the tower block itself; a real block above the
        // muzzle legitimately blocks the shot (and saves the arrow)
        if (hit instanceof net.minecraft.world.phys.BlockHitResult blockHit
                && blockHit.getBlockPos().equals(worldPosition)) return true;
        return hit.getType() == HitResult.Type.MISS
                || hit.getLocation().distanceToSqr(to) < 1.0;
    }

    private void shoot(Level level, Vec3 origin, Mob target) {
        ItemStack ammo = consumeArrow();
        if (ammo.isEmpty()) return;
        AbstractArrow arrow;
        if (ammo.is(Items.SPECTRAL_ARROW)) {
            arrow = new SpectralArrow(level, origin.x, origin.y, origin.z);
        } else {
            Arrow plain = new Arrow(level, origin.x, origin.y, origin.z);
            if (ammo.getItem() instanceof net.minecraft.world.item.TippedArrowItem)
                plain.setEffectsFromItem(ammo);
            arrow = plain;
        }
        // 3D lead prediction: aim where the target will be when the arrow
        // arrives (flight time at ~3 blocks/tick, drag-aware), plus gravity
        // drop compensation. Works for ground and flying targets alike.
        double speed = 3.0;
        Vec3 targetPos = target.position().add(0, target.getBbHeight() * 0.6, 0);
        double dist = origin.distanceTo(targetPos);
        double flightTicks = dist / (speed * 0.92);
        Vec3 predicted = targetPos.add(target.getDeltaMovement().scale(flightTicks * 0.9));
        double dx = predicted.x - origin.x;
        double dy = predicted.y - origin.y;
        double dz = predicted.z - origin.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        // Numeric trajectory solve: simulate arrow gravity (0.05/tick^2)
        // and drag (0.99) and iterate the aim height until the simulated
        // arrow crosses the target's horizontal distance at target height.
        // Works at ground range and steep anti-air angles alike, where a
        // closed-form drop factor over/under-shoots.
        double aimDy = dy + 0.0125 * flightTicks * flightTicks;
        for (int i = 0; i < 4; i++) {
            double yAt = simulateArrowY(horiz, aimDy, speed);
            aimDy += (dy - yAt) / 0.8;
        }
        arrow.shoot(dx, aimDy, dz, (float) speed, 0.5f);
        // fixed 6 damage on hit regardless of range (enforced in
        // VillagerSoldiers.onLivingHurt via this tag; arrow speed decays
        // over 40 blocks, so base-damage scaling alone would under-deliver)
        arrow.setBaseDamage(2.4);
        arrow.getPersistentData().putBoolean("VSTowerArrow", true);
        // v2.5.1: tower position anchors rout resolution for fleeing remnants
        arrow.getPersistentData().putDouble("VSTowerX", worldPosition.getX() + 0.5);
        arrow.getPersistentData().putDouble("VSTowerY", worldPosition.getY() + 0.5);
        arrow.getPersistentData().putDouble("VSTowerZ", worldPosition.getZ() + 0.5);
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED; // consumed ammo stays consumed
        // never a fire arrow: houses must not catch fire
        arrow.setRemainingFireTicks(0);
        level.addFreshEntity(arrow);
        level.playSound(null, worldPosition, SoundEvents.ARROW_SHOOT, SoundSource.NEUTRAL, 1.0f, 0.9f);
    }

    /** Simulated arrow height when it has travelled {@code horiz} blocks. */
    private static double simulateArrowY(double horiz, double aimDy, double speed) {
        double len = Math.sqrt(horiz * horiz + aimDy * aimDy);
        double vx = speed * horiz / len;
        double vy = speed * aimDy / len;
        double x = 0, y = 0;
        for (int t = 0; t < 120; t++) {
            double prevX = x, prevY = y;
            x += vx; y += vy;
            vy -= 0.05; vx *= 0.99; vy *= 0.99;
            if (x >= horiz) {
                double f = vx == 0 ? 0 : (horiz - prevX) / Math.max(0.0001, x - prevX);
                return prevY + (y - prevY) * Math.min(1.0, Math.max(0.0, f));
            }
        }
        return y;
    }

    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        ContainerHelper.saveAllItems(tag, items);
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag);
        ContainerHelper.loadAllItems(tag, items);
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
    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        return stack.getItem() instanceof ArrowItem;
    }
    @Override public boolean stillValid(Player player) {
        return level != null && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5) <= 64.0;
    }
    @Override public void clearContent() { items.clear(); }

    @Override public Component getDisplayName() { return Component.translatable("block.villagersoldiers.arrow_tower"); }
    @Nullable @Override public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        return new com.teo.villagersoldiers.menu.ArrowTowerMenu(id, inv, this);
    }
}
