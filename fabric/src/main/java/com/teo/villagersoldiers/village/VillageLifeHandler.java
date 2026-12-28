package com.teo.villagersoldiers.village;

import com.teo.villagersoldiers.block.SupplyCrateBlockEntity;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Village life systems (Fabric port of the Forge VillageLifeHandler):
 * 1) Militia: an adult villager attacked by a hostile mob grabs an iron
 *    hoe and fights back (low damage, buys time until soldiers arrive).
 *    Trading and profession behaviour are untouched; players / villagers /
 *    soldiers are never retaliated against, and a badly hurt villager
 *    (below 30% health) stops fighting and flees instead.
 * 2) Production: farmer / weaponsmith / toolsmith / armorer villagers near a
 *    supply crate periodically produce goods into the nearest crate within
 *    32 blocks. Output is paced by in-game time (per-day rates) and scales
 *    with villager level; production only happens during the day and a full
 *    crate pauses it (retried later).
 *
 * Fabric has no Forge-style per-entity persistent data, so production state
 * (next production game time + cycle counter) is kept in a static map keyed
 * by villager UUID. It is in-memory only: a server restart resets timers and
 * rotation cycles, which only shifts production phase, never loses goods.
 */
public final class VillageLifeHandler {

    private VillageLifeHandler() {
    }

    /** Registers the damage hook (militia trigger) and the server tick driver. */
    public static void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (amount > 0) onVillagerHurt(entity, source.getEntity());
            return true; // never block the damage itself
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Villager villager) TRACKED_VILLAGERS.add(villager);
        });
        ServerTickEvents.START_SERVER_TICK.register(srv -> suppressMilitiaPanic());
        ServerTickEvents.END_SERVER_TICK.register(VillageLifeHandler::onServerTick);
    }

    // ---------------- Militia ----------------
    private static class Militia {
        Villager villager;
        LivingEntity target;
        int ticksLeft;
        int attackCd;
        boolean equippedHoe;
    }

    private static final Map<UUID, Militia> MILITIA = new ConcurrentHashMap<>();
    private static final float MILITIA_DAMAGE = 1.5f;
    // Vanilla Villager base speed is 0.5 (vs. Soldier 0.30 * 1.15 = 0.345), so 0.55 -> 0.275.
    private static final double MILITIA_SPEED = 0.55;
    private static final int MILITIA_ATTACK_CD = 30; // 1.5s per swing (~1.0 DPS)
    private static final int MILITIA_TICKS = 400; // 20s of fight-back, refreshed by further hits

    private static void onVillagerHurt(LivingEntity hurt, Entity attackerEntity) {
        if (hurt.level().isClientSide) return;
        if (!(hurt instanceof Villager villager) || villager.isBaby()) return;
        if (!(attackerEntity instanceof LivingEntity attacker)) return;
        if (attacker instanceof Player || attacker instanceof Villager
                || attacker instanceof VillagerSoldierEntity) return;
        if (!(attacker instanceof Enemy)) return;
        startMilitia(villager, attacker);
    }

    /** Villagers seen since startup, for the proactive militia scan. */
    private static final java.util.Set<Villager> TRACKED_VILLAGERS =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private static void startMilitia(Villager villager, LivingEntity attacker) {
        boolean isNew = !MILITIA.containsKey(villager.getUUID());
        Militia m = MILITIA.computeIfAbsent(villager.getUUID(), k -> new Militia());
        m.villager = villager;
        m.target = attacker;
        m.ticksLeft = MILITIA_TICKS;
        if (isNew) m.attackCd = MILITIA_ATTACK_CD / 2;
        if (villager.getMainHandItem().isEmpty()) {
            villager.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_HOE));
            m.equippedHoe = true;
        }
    }

    /**
     * Proactive trigger: a hostile closing in on a villager (targeting it
     * within 10 blocks, or any hostile within 6) starts the militia fight
     * before the first hit lands. Waiting for the first hit alone lets the
     * villager brain panic-flee at full speed, so the monster often never
     * catches it and the hoe never swings (seen in Fabric server tests).
     */
    private static void scanMilitiaThreats() {
        TRACKED_VILLAGERS.removeIf(v -> !v.isAlive());
        for (Villager v : TRACKED_VILLAGERS) {
            if (v.isBaby() || MILITIA.containsKey(v.getUUID())) continue;
            if (v.getHealth() / v.getMaxHealth() < 0.30f) continue;
            Mob threat = null;
            double best = Double.MAX_VALUE;
            for (Mob mob : v.level().getEntitiesOfClass(Mob.class,
                    v.getBoundingBox().inflate(10),
                    e -> e.isAlive() && e instanceof Enemy
                            && !(e instanceof VillagerSoldierEntity))) {
                if (!v.hasLineOfSight(mob)) {
                    if (Math.abs(mob.getY() - v.getY()) >= 2.0) continue;
                    if (mob.getTarget() != v && !v.level().canSeeSky(mob.blockPosition().above())) {
                        var p = v.getNavigation().createPath(mob, 2);
                        if (p == null || !p.canReach()) continue;
                    }
                }
                double d = v.distanceToSqr(mob);
                if ((mob.getTarget() == v || d < 36) && d < best) {
                    best = d;
                    threat = mob;
                }
            }
            if (threat != null) startMilitia(v, threat);
        }
    }

    private static void endMilitia(Militia m) {
        // put the hoe away again (only if it is still the one we handed out)
        if (m.equippedHoe && m.villager.getMainHandItem().is(Items.IRON_HOE))
            m.villager.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    private static void clearMilitiaPanic(Villager v) {
        v.getBrain().eraseMemory(MemoryModuleType.HURT_BY);
        v.getBrain().eraseMemory(MemoryModuleType.HURT_BY_ENTITY);
        v.getBrain().eraseMemory(MemoryModuleType.NEAREST_HOSTILE);
        v.getBrain().eraseMemory(MemoryModuleType.IS_PANICKING);
        v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        if (v.getBrain().isActive(Activity.PANIC)) {
            v.getBrain().updateActivityFromSchedule(v.level().getDayTime(), v.level().getGameTime());
        }
    }

    private static void suppressMilitiaPanic() {
        for (Militia m : MILITIA.values()) {
            if (m.villager != null && m.villager.isAlive()) clearMilitiaPanic(m.villager);
        }
    }

    private static void tickMilitia() {
        Iterator<Militia> it = MILITIA.values().iterator();
        while (it.hasNext()) {
            Militia m = it.next();
            Villager v = m.villager;
            LivingEntity t = m.target;
            boolean done = v == null || !v.isAlive() || t == null || !t.isAlive()
                    || --m.ticksLeft <= 0 || v.distanceToSqr(t) > 32 * 32
                    || (Math.abs(t.getY() - v.getY()) >= 3.0 && !v.hasLineOfSight(t))
                    || v.getHealth() / v.getMaxHealth() < 0.30f; // badly hurt: flee instead
            if (done) {
                if (v != null && v.isAlive()) endMilitia(m);
                it.remove();
                continue;
            }
            // Suppress the villager brain's panic-flee while fighting back:
            // otherwise PANIC walk targets override the militia navigation
            // and the villager just runs away holding the hoe.
            clearMilitiaPanic(v);
            v.getLookControl().setLookAt(t, 30.0f, 30.0f);
            double dist = v.distanceTo(t);
            if (dist > 2.6) {
                v.getNavigation().moveTo(t, MILITIA_SPEED);
            } else {
                v.getNavigation().stop();
                if (--m.attackCd <= 0) {
                    m.attackCd = MILITIA_ATTACK_CD;
                    v.swing(InteractionHand.MAIN_HAND);
                    t.hurt(v.damageSources().mobAttack(v), MILITIA_DAMAGE);
                    Vec3 dir = t.position().subtract(v.position());
                    if (dir.lengthSqr() > 0.01) {
                        dir = dir.normalize().scale(0.35);
                        t.push(dir.x, 0.2, dir.z);
                    }
                }
            }
        }
    }

    // ---------------- Production ----------------
    /** Per-villager production state: [0] = next production game time, [1] = cycle counter. */
    private static final Map<UUID, long[]> PROD_STATE = new ConcurrentHashMap<>();

    private static int productionInterval(VillagerProfession prof) {
        if (prof == VillagerProfession.FARMER) return 3000;       // ~8 cycles/day
        if (prof == VillagerProfession.WEAPONSMITH) return 6000;  // 4 cycles/day
        if (prof == VillagerProfession.TOOLSMITH) return 9000;    // ~2.6 cycles/day
        if (prof == VillagerProfession.ARMORER) return 12000;     // 2 cycles/day
        return -1;
    }

    private static List<ItemStack> produce(VillagerProfession prof, int level, long cycle) {
        List<ItemStack> out = new ArrayList<>();
        if (prof == VillagerProfession.FARMER) {
            int amount = level >= 5 ? 3 : level >= 3 ? 2 : 1;    // 8-24 bread/day
            out.add(new ItemStack(Items.BREAD, amount));
        } else if (prof == VillagerProfession.WEAPONSMITH) {
            // v2.7: special weapons join the rotation (longbow, repeating crossbow, staff)
            if (cycle % 12 == 11) out.add(new ItemStack(com.teo.villagersoldiers.Reg.HEALER_STAFF));
            else if (cycle % 12 == 7) out.add(new ItemStack(com.teo.villagersoldiers.Reg.REPEATING_CROSSBOW));
            else if (cycle % 12 == 3) out.add(new ItemStack(com.teo.villagersoldiers.Reg.HUNTER_LONGBOW));
            else if (cycle % 4 == 3) out.add(new ItemStack(Items.IRON_SWORD)); // ~1 sword/day
            else out.add(new ItemStack(Items.ARROW, 4 + 2 * level));      // arrows otherwise
        } else if (prof == VillagerProfession.TOOLSMITH) {
            ItemStack[] rotation = {new ItemStack(Items.IRON_AXE),
                    new ItemStack(Items.SHIELD), new ItemStack(Items.IRON_PICKAXE)};
            out.add(rotation[(int) Math.floorMod(cycle, rotation.length)]);
        } else if (prof == VillagerProfession.ARMORER) {
            ItemStack[] rotation = {new ItemStack(Items.IRON_HELMET),
                    new ItemStack(Items.IRON_CHESTPLATE), new ItemStack(Items.IRON_LEGGINGS),
                    new ItemStack(Items.IRON_BOOTS)};
            out.add(rotation[(int) Math.floorMod(cycle, rotation.length)]);
        }
        return out;
    }

    private static boolean canFit(SupplyCrateBlockEntity crate, List<ItemStack> stacks) {
        // simulate insertion on copies of the crate contents
        List<ItemStack> sim = new ArrayList<>();
        for (int i = 0; i < crate.getContainerSize(); i++) sim.add(crate.getItem(i).copy());
        for (ItemStack stack : stacks) {
            int remaining = stack.getCount();
            for (ItemStack slot : sim) {
                if (remaining <= 0) break;
                if (!slot.isEmpty() && ItemStack.isSameItemSameComponents(slot, stack)
                        && slot.getCount() < slot.getMaxStackSize()) {
                    int add = Math.min(remaining, slot.getMaxStackSize() - slot.getCount());
                    slot.grow(add);
                    remaining -= add;
                }
            }
            for (int i = 0; i < sim.size() && remaining > 0; i++) {
                if (sim.get(i).isEmpty()) {
                    int add = Math.min(remaining, stack.getMaxStackSize());
                    sim.set(i, stack.copyWithCount(add));
                    remaining -= add;
                }
            }
            if (remaining > 0) return false;
        }
        return true;
    }

    private static void insert(SupplyCrateBlockEntity crate, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            int remaining = stack.getCount();
            for (int i = 0; i < crate.getContainerSize() && remaining > 0; i++) {
                ItemStack slot = crate.getItem(i);
                if (!slot.isEmpty() && ItemStack.isSameItemSameComponents(slot, stack)
                        && slot.getCount() < slot.getMaxStackSize()) {
                    int add = Math.min(remaining, slot.getMaxStackSize() - slot.getCount());
                    slot.grow(add);
                    remaining -= add;
                }
            }
            for (int i = 0; i < crate.getContainerSize() && remaining > 0; i++) {
                if (crate.getItem(i).isEmpty()) {
                    int add = Math.min(remaining, stack.getMaxStackSize());
                    crate.setItem(i, stack.copyWithCount(add));
                    remaining -= add;
                }
            }
        }
        crate.setChanged();
    }

    private static boolean allAcceptedGear(SupplyCrateBlockEntity crate, List<ItemStack> goods) {
        for (ItemStack s : goods) {
            if (!crate.canAcceptProducedItem(s)) return false;
        }
        return true;
    }

    private record CrateDist(BlockPos pos, SupplyCrateBlockEntity crate, double distSqr) {}

    private static void tickProduction(MinecraftServer server) {
        for (GlobalPos gp : SupplyCrateBlockEntity.REGISTRY) {
            ServerLevel level = server.getLevel(gp.dimension());
            if (level == null) continue;
            BlockPos cratePos = gp.pos();
            if (!(level.getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity)) continue;
            Vec3 center = Vec3.atCenterOf(cratePos);
            List<Villager> villagers = level.getEntitiesOfClass(Villager.class,
                    new AABB(cratePos).inflate(32),
                    v -> v.isAlive() && !v.isBaby()
                            && productionInterval(v.getVillagerData().getProfession()) > 0);
            for (Villager v : villagers) {
                // only the nearest crate triggers this villager's cycle
                boolean nearest = true;
                for (GlobalPos other : SupplyCrateBlockEntity.REGISTRY) {
                    if (other.equals(gp) || !other.dimension().equals(gp.dimension())) continue;
                    if (v.distanceToSqr(Vec3.atCenterOf(other.pos())) < v.distanceToSqr(center)) {
                        nearest = false;
                        break;
                    }
                }
                if (!nearest) continue;
                VillagerProfession prof = v.getVillagerData().getProfession();
                int interval = productionInterval(prof);
                long now = level.getGameTime();
                long[] state = PROD_STATE.get(v.getUUID());
                if (state == null) {
                    // first sighting: stagger the first cycle by half an interval
                    PROD_STATE.put(v.getUUID(), new long[]{now + interval / 2, 0});
                    continue;
                }
                if (now < state[0]) continue;
                if (!level.isDay()) { // work during the day only
                    state[0] = now + 400;
                    continue;
                }
                List<CrateDist> candidates = new ArrayList<>();
                for (GlobalPos cg : SupplyCrateBlockEntity.REGISTRY) {
                    if (!cg.dimension().equals(gp.dimension())) continue;
                    BlockPos cp = cg.pos();
                    double d = v.distanceToSqr(Vec3.atCenterOf(cp));
                    if (d <= 32.0 * 32.0 && level.hasChunkAt(cp)
                            && level.getBlockEntity(cp) instanceof SupplyCrateBlockEntity c) {
                        candidates.add(new CrateDist(cp, c, d));
                    }
                }
                if (candidates.isEmpty()) continue;
                candidates.sort(java.util.Comparator.comparingDouble(CrateDist::distSqr));
                List<ItemStack> goods = produce(prof, v.getVillagerData().getLevel(), state[1]);
                CrateDist chosen = null;
                boolean anyGearAccepted = false;
                for (CrateDist cd : candidates) {
                    boolean gearOk = allAcceptedGear(cd.crate, goods);
                    if (gearOk) anyGearAccepted = true;
                    if (gearOk && canFit(cd.crate, goods)) {
                        chosen = cd;
                        break;
                    }
                }
                if (chosen == null) {
                    if (!anyGearAccepted) {
                        state[1]++;
                    }
                    state[0] = now + 600;
                    continue;
                }
                insert(chosen.crate, goods);
                state[1]++; // advance rotation cycle
                state[0] = now + interval;
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                        v.getX(), v.getY() + 1.8, v.getZ(), 6, 0.3, 0.3, 0.3, 0.02);
                level.playSound(null, chosen.pos, SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.5f, 1.2f);
            }
        }
    }

    // ---------------- Tick driver ----------------
    private static int serverTicks = 0;

    // ---------------- Artisan repair (v2.8) ----------------
    /**
     * Mason villagers are the village artisans: they walk to the most
     * damaged cheval / wall brick within 24 blocks and repair it
     * (5 HP/s, faster for higher-level masons). They stop and keep
     * clear while enemies are within 8 blocks.
     */
    private static void tickArtisans(MinecraftServer server) {
        TRACKED_VILLAGERS.removeIf(v -> !v.isAlive());
        for (Villager v : TRACKED_VILLAGERS) {
            if (v.isBaby() || v.getVillagerData().getProfession() != VillagerProfession.MASON)
                continue;
            if (!(v.level() instanceof ServerLevel level)) continue;
            boolean danger = !level.getEntitiesOfClass(Mob.class, v.getBoundingBox().inflate(8),
                    e -> e.isAlive() && e instanceof Enemy
                            && !(e instanceof VillagerSoldierEntity)).isEmpty();
            if (danger) continue;
            // Repair a damaged tank first (v2.9).
            java.util.List<com.teo.villagersoldiers.entity.TankEntity> tanks =
                    level.getEntitiesOfClass(com.teo.villagersoldiers.entity.TankEntity.class,
                            v.getBoundingBox().inflate(24),
                            e -> e.isAlive() && e.getHealth() < e.getMaxHealth());
            if (!tanks.isEmpty()) {
                tanks.sort(java.util.Comparator.comparingDouble(v::distanceToSqr));
                com.teo.villagersoldiers.entity.TankEntity tank = tanks.get(0);
                if (v.distanceTo(tank) > 3.5) {
                    v.getNavigation().moveTo(tank, 0.9);
                    continue;
                }
                v.getNavigation().stop();
                v.getLookControl().setLookAt(tank, 30.0f, 30.0f);
                tank.heal(5 + v.getVillagerData().getLevel());
                v.swing(InteractionHand.MAIN_HAND);
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                        tank.getX(), tank.getY() + 1.2, tank.getZ(), 4, 0.4, 0.3, 0.4, 0.02);
                level.playSound(null, tank.blockPosition(), SoundEvents.ANVIL_USE,
                        SoundSource.NEUTRAL, 0.25f, 1.4f);
                continue;
            }
            BlockPos work = com.teo.villagersoldiers.block.DefenseWorks.mostDamaged(
                    level, v.position(), 24);
            if (work == null) continue;
            Vec3 center = Vec3.atCenterOf(work);
            if (v.position().distanceTo(center) > 3.0) {
                v.getNavigation().moveTo(center.x, work.getY(), center.z, 0.9);
                continue;
            }
            v.getNavigation().stop();
            v.getLookControl().setLookAt(center.x, center.y, center.z);
            int amount = 5 + v.getVillagerData().getLevel(); // 6-10 HP/s
            if (com.teo.villagersoldiers.block.DefenseWorks.repair(level, work, amount) > 0) {
                v.swing(InteractionHand.MAIN_HAND);
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                        center.x, center.y + 0.6, center.z, 4, 0.3, 0.3, 0.3, 0.02);
                level.playSound(null, work, SoundEvents.ANVIL_USE, SoundSource.NEUTRAL, 0.25f, 1.4f);
            }
        }
    }

    private static void onServerTick(MinecraftServer server) {
        tickMilitia();
        if (++serverTicks % 20 == 0) {
            scanMilitiaThreats();
            tickProduction(server);
            tickArtisans(server);
        }
    }
}
