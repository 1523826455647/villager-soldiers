package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.menu.ArrowTowerMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Arrow tower: a fixed defensive turret. Holds up to 6 stacks of arrows
 * (384, arrows only), scans a full 40-block sphere in every direction
 * (ground and air -- phantoms, ghasts, vexes and other flying hostiles
 * included) and looses one arrow every 1 second (20 ticks) at the nearest
 * hostile monster with 3D lead prediction, ~6 damage per hit. Ignores its
 * own turret/gatehouse masonry envelope and permeable fortifications (arrow
 * slits, gates, portcullises, chevals, lamps) so enemies directly beneath
 * gates or on parapets are reliably hit while distant terrain/buildings
 * still block shots. Never targets villagers, soldiers or players, and
 * never fires fire arrows. Ammo runners refill it from the supply crate.
 */
public class ArrowTowerBlockEntity extends BlockEntity implements Container, MenuProvider {
    public static final int SIZE = 6;               // 6 stacks = 384 arrows max
    public static final int MAX_ARROWS = SIZE * 64;
    public static final double RANGE = 40.0;        // full sphere, incl. air
    public static final int FIRE_INTERVAL = 20;     // 1 second per arrow
    /** Runners start refilling below this and keep topping up to full. */
    public static final int REFILL_TRIGGER = 128;
    /** Scoreboard tag on tower arrows (Forge used persistent NBT; Fabric
     *  has none, so an event handler can enforce exact damage via this). */
    public static final String TOWER_ARROW_TAG = "vs_tower_arrow";
    public static final Set<GlobalPos> REGISTRY = ConcurrentHashMap.newKeySet();

    private final NonNullList<ItemStack> items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
    private int cooldown = 10;

    public ArrowTowerBlockEntity(BlockPos pos, BlockState state) {
        super(Reg.ARROW_TOWER_BE, pos, state);
    }

    @Override public void setLevel(net.minecraft.world.level.Level level) {
        super.setLevel(level);
        if (level != null && !level.isClientSide) REGISTRY.add(GlobalPos.of(level.dimension(), worldPosition));
    }

    @Override public void setRemoved() {
        if (level != null) REGISTRY.remove(GlobalPos.of(level.dimension(), worldPosition));
        super.setRemoved();
    }

    /** Contract API: total arrows currently stored (0..384). */
    public int getArrowCount() {
        int n = 0;
        for (ItemStack s : items) if (s.getItem() instanceof ArrowItem) n += s.getCount();
        return n;
    }

    /** Forge-name alias of {@link #getArrowCount()}. */
    public int arrowCount() { return getArrowCount(); }

    public boolean needsRefill() { return getArrowCount() < REFILL_TRIGGER; }
    public boolean isFull() { return getArrowCount() >= MAX_ARROWS; }

    /** Contract API: insert plain arrows; returns how many were accepted. */
    public int addArrows(int count) {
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

    /** Forge-name alias of {@link #addArrows(int)}. */
    public int insertArrows(int count) { return addArrows(count); }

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
        if (tower.getArrowCount() <= 0) { tower.cooldown = 20; return; }
        Vec3 origin = Vec3.atCenterOf(pos).add(0, 0.9, 0); // muzzle above the tower block
        // Enemy covers Monster/Phantom/Ghast/Vex/Slime/illagers and our
        // undead (all vanilla-monster subclasses); villagers, soldiers and
        // players are never Enemy, so there is no friendly targeting.
        List<Mob> foes = level.getEntitiesOfClass(Mob.class,
                new AABB(pos).inflate(RANGE),
                e -> e instanceof Enemy
                        && e.isAlive()
                        && e.position().distanceToSqr(origin) <= RANGE * RANGE);
        foes.sort((a, b) -> Double.compare(a.position().distanceToSqr(origin),
                b.position().distanceToSqr(origin)));
        Mob target = null;
        Vec3 fireOrigin = null;
        for (Mob foe : foes) {
            Vec3 candidate = tower.findFiringOrigin(level, origin, foe);
            if (candidate != null) { target = foe; fireOrigin = candidate; break; }
        }
        if (target == null) { tower.cooldown = 5; return; }
        tower.shoot(level, fireOrigin, target);
        tower.cooldown = FIRE_INTERVAL;
    }

    private boolean isOwnOrPermeableBlock(Level level, BlockPos bp, Mob target) {
        if (bp.equals(worldPosition)) return true;
        Block b = level.getBlockState(bp).getBlock();
        if (b instanceof ArrowSlitBlock || b instanceof PortcullisBlock
                || b instanceof FortressGateBlock || b instanceof ChevalDeFriseBlock
                || b instanceof FortressLampBlock) {
            return true;
        }
        return Math.abs(bp.getX() - worldPosition.getX()) <= 3
                && Math.abs(bp.getZ() - worldPosition.getZ()) <= 3
                && bp.getY() >= worldPosition.getY() - 10
                && bp.getY() <= worldPosition.getY() + 3
                && bp.getY() > target.blockPosition().getY();
    }

    private static boolean isPointInsideSolid(Level level, Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        VoxelShape shape = level.getBlockState(bp).getCollisionShape(level, bp);
        if (shape.isEmpty()) return false;
        for (AABB box : shape.toAabbs()) {
            if (box.move(bp).contains(p)) return true;
        }
        return false;
    }

    @Nullable
    private Vec3 findFiringOrigin(Level level, Vec3 baseOrigin, Mob target) {
        Vec3 aim = target.position().add(0, target.getBbHeight() * 0.6, 0);
        Vec3 delta = aim.subtract(baseOrigin);
        double totalDist = delta.length();
        if (totalDist < 0.05) return baseOrigin;
        Vec3 dir = delta.scale(1.0 / totalDist);
        double maxAdvanceSq = Math.max(0.0, totalDist - 0.3) * Math.max(0.0, totalDist - 0.3);
        Vec3 cur = baseOrigin;
        for (int iter = 0; iter < 20; iter++) {
            HitResult hit = level.clip(new ClipContext(cur, aim,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (hit.getType() == HitResult.Type.MISS
                    || hit.getLocation().distanceToSqr(aim) < 1.0) {
                while (isPointInsideSolid(level, cur)) {
                    BlockPos cbp = BlockPos.containing(cur);
                    if (!isOwnOrPermeableBlock(level, cbp, target)) return null;
                    cur = cur.add(dir.scale(0.2));
                    if (cur.distanceToSqr(baseOrigin) >= maxAdvanceSq) return null;
                }
                return cur;
            }
            if (hit instanceof BlockHitResult bhr) {
                if (!isOwnOrPermeableBlock(level, bhr.getBlockPos(), target)) return null;
                cur = bhr.getLocation().add(dir.scale(0.15));
                if (cur.distanceToSqr(baseOrigin) >= maxAdvanceSq) return null;
                while (isPointInsideSolid(level, cur)) {
                    BlockPos cbp = BlockPos.containing(cur);
                    if (!isOwnOrPermeableBlock(level, cbp, target)) return null;
                    cur = cur.add(dir.scale(0.2));
                    if (cur.distanceToSqr(baseOrigin) >= maxAdvanceSq) return null;
                }
            } else {
                return null;
            }
        }
        return null;
    }

    private void shoot(Level level, Vec3 fireOrigin, Mob target) {
        ItemStack ammo = consumeArrow();
        if (ammo.isEmpty()) return;
        // 3D lead prediction: aim where the target will be when the arrow
        // arrives (flight time at ~3 blocks/tick, drag-aware), plus gravity
        // drop compensation. Works for ground and flying targets alike.
        double speed = 3.0;
        Vec3 targetPos = target.position().add(0, target.getBbHeight() * 0.6, 0);
        double dist = fireOrigin.distanceTo(targetPos);
        double flightTicks = dist / (speed * 0.92);
        Vec3 predicted = targetPos.add(target.getDeltaMovement().scale(flightTicks * 0.9));
        double dx = predicted.x - fireOrigin.x;
        double dy = predicted.y - fireOrigin.y;
        double dz = predicted.z - fireOrigin.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double aimDy;
        if (horiz < 0.5) {
            aimDy = dy;
        } else {
            // Numeric trajectory solve: simulate arrow gravity (0.05/tick^2)
            // and drag (0.99) and iterate the aim height until the simulated
            // arrow crosses the target's horizontal distance at target height.
            // Works at ground range and steep anti-air angles alike, where a
            // closed-form drop factor over/under-shoots.
            aimDy = dy + 0.0125 * flightTicks * flightTicks;
            for (int i = 0; i < 4; i++) {
                double yAt = simulateArrowY(horiz, aimDy, speed);
                aimDy += (dy - yAt) / 0.8;
            }
        }
        // Guard early gravity-arc / lead-prediction clipping against own eaves/corbels
        Vec3 launchVec = new Vec3(dx, aimDy, dz);
        double launchLen = launchVec.length();
        if (launchLen > 0.01) {
            Vec3 v0 = launchVec.scale(speed / launchLen);
            Vec3 v1 = new Vec3(v0.x * 0.99, (v0.y - 0.05) * 0.99, v0.z * 0.99);
            for (int step = 0; step < 6; step++) {
                Vec3 p1 = fireOrigin.add(v0);
                Vec3 p2 = p1.add(v1);
                HitResult h1 = level.clip(new ClipContext(fireOrigin, p1,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
                HitResult h2 = (h1.getType() == HitResult.Type.MISS)
                        ? level.clip(new ClipContext(p1, p2,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
                        : h1;
                if (h2 instanceof BlockHitResult bhr && h2.getType() != HitResult.Type.MISS
                        && isOwnOrPermeableBlock(level, bhr.getBlockPos(), target)) {
                    Vec3 nextOrigin = bhr.getLocation().add(v0.normalize().scale(0.25));
                    if (nextOrigin.distanceToSqr(targetPos) < fireOrigin.distanceToSqr(targetPos)
                            && !isPointInsideSolid(level, nextOrigin)) {
                        fireOrigin = nextOrigin;
                        continue;
                    }
                }
                break;
            }
        }
        // 1.21.1 arrow ctors take the pickup stack (tipped/spectral effects
        // ride in its components) and the firing weapon (none here).
        AbstractArrow arrow = ammo.is(Items.SPECTRAL_ARROW)
                ? new SpectralArrow(level, fireOrigin.x, fireOrigin.y, fireOrigin.z, ammo, null)
                : new Arrow(level, fireOrigin.x, fireOrigin.y, fireOrigin.z, ammo, null);
        dx = predicted.x - fireOrigin.x;
        dy = predicted.y - fireOrigin.y;
        dz = predicted.z - fireOrigin.z;
        horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz >= 0.5) {
            flightTicks = fireOrigin.distanceTo(targetPos) / (speed * 0.92);
            aimDy = dy + 0.0125 * flightTicks * flightTicks;
            for (int i = 0; i < 4; i++) {
                double yAt = simulateArrowY(horiz, aimDy, speed);
                aimDy += (dy - yAt) / 0.8;
            }
        } else {
            aimDy = dy;
        }
        arrow.shoot(dx, aimDy, dz, (float) speed, 0.5f);
        // ~6 damage on hit: hit damage is ceil(velocity * baseDamage), and
        // velocity is ~3.0 at the muzzle decaying to ~2.6 at 40 blocks, so
        // base 2.0 lands at 6 across the range. (Forge forced exactly 6
        // via an event + persistent-NBT tag; Fabric has no persistent NBT,
        // so the arrow is scoreboard-tagged for an optional event hook.)
        arrow.setBaseDamage(2.0);
        arrow.addTag(TOWER_ARROW_TAG);
        arrow.addTag("VSTowerArrow");
        // Rout anchor: tower position encoded in a tag (negatives as m12).
        arrow.addTag("vs_tower_pos_" + enc(worldPosition.getX())
                + "_" + enc(worldPosition.getY()) + "_" + enc(worldPosition.getZ()));
        arrow.setCritArrow(false);
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED; // consumed ammo stays consumed
        // never a fire arrow: houses must not catch fire
        arrow.setRemainingFireTicks(0);
        level.addFreshEntity(arrow);
        level.playSound(null, worldPosition, SoundEvents.ARROW_SHOOT, SoundSource.NEUTRAL, 1.0f, 0.9f);
    }

    /** Simulated arrow height when it has travelled {@code horiz} blocks. */
    private static String enc(int v) { return v < 0 ? "m" + (-v) : Integer.toString(v); }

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

    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        return stack.getItem() instanceof ArrowItem;
    }

    @Override public boolean stillValid(Player player) {
        return level != null && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5) <= 64.0;
    }

    @Override public void clearContent() { items.clear(); }

    @Override public Component getDisplayName() {
        return Component.translatable("block.villagersoldiers.arrow_tower");
    }

    @Override public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        return new ArrowTowerMenu(id, inv, this);
    }
}
