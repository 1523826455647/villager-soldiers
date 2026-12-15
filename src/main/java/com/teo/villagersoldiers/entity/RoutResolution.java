package com.teo.villagersoldiers.entity;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rout resolution (v2.5.1): remnants that flee beyond the soldiers' pursuit
 * leash (64 blocks from the guard post, a deliberate design cap) used to
 * cross into unloaded chunks and freeze there forever, so a won battle
 * never counted as cleared (Lv.5 squad + arrow tower vs the pillager
 * legion stalled three times on a captain / ravager frozen at the loaded
 * boundary).
 *
 * The guard-post cap stays. Instead the enemy side resolves: a hostile
 * that has actually fought the soldiers (hurt by a soldier / arrow tower,
 * hurt a soldier, or been a soldier's pursuit target) and then ends up
 * more than {@link #ROUT_RADIUS} blocks from the guard post it attacked,
 * with no combat contact for {@link #ROUT_QUIET_TICKS}, is judged routed:
 * it has fled the battlefield and is removed (smoke puff + action-bar
 * note for nearby players). No loot, no XP - it escaped, it did not die.
 *
 * The check runs on the server tick over the tracked set, not on the
 * mob's own tick, so a remnant frozen in a non-ticking chunk is still
 * resolved once the quiet timeout passes. Mobs still in contact (recent
 * damage either way, or a live soldier target in reach) are never routed,
 * and mobs that never engaged the soldiers are never tracked, so wild
 * patrols / spawns far from any village are untouched.
 */
public final class RoutResolution {
    private RoutResolution() {}

    /** Beyond the 64-block pursuit leash plus a margin: truly out of the fight. */
    static final double ROUT_RADIUS = 72.0;
    /** 20s without any combat contact before a far remnant counts as fled. */
    static final long ROUT_QUIET_TICKS = 400;
    /** Drop tracking after 5 quiet minutes inside the radius (battle is over). */
    static final long TRACK_EXPIRE_TICKS = 6000;

    private static final class Entry {
        final Mob mob;
        final Vec3 anchor; // guard post (or tower) the mob attacked
        long lastCombatTick;

        Entry(Mob mob, Vec3 anchor, long now) {
            this.mob = mob;
            this.anchor = anchor;
            this.lastCombatTick = now;
        }
    }

    private static final Map<UUID, Entry> TRACKED = new ConcurrentHashMap<>();
    private static int tickCounter = 0;

    /**
     * Routed UUIDs, persisted: a remnant that fled into a chunk which then
     * unloaded was saved into that chunk's NBT, so discard() alone would
     * let it resurrect when the chunk reloads. Remembering its UUID for a
     * game day and discarding it on join closes that hole.
     */
    public static class RoutedData extends SavedData {
        final Map<UUID, Long> routed = new ConcurrentHashMap<>();

        static RoutedData load(CompoundTag tag) {
            RoutedData d = new RoutedData();
            ListTag list = tag.getList("Routed", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                String[] parts = list.getString(i).split("@");
                try {
                    d.routed.put(UUID.fromString(parts[0]),
                            parts.length > 1 ? Long.parseLong(parts[1]) : 0L);
                } catch (Exception ignored) {}
            }
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            ListTag list = new ListTag();
            routed.forEach((u, t) -> list.add(StringTag.valueOf(u + "@" + t)));
            tag.put("Routed", list);
            return tag;
        }
    }

    private static RoutedData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                RoutedData::load, RoutedData::new, "villagersoldiers_routed");
    }

    private static void rememberRouted(ServerLevel sl, UUID uuid) {
        RoutedData d = data(sl);
        long now = sl.getGameTime();
        d.routed.put(uuid, now);
        d.routed.entrySet().removeIf(e -> now - e.getValue() > 24000); // 1 game day
        d.setDirty();
    }

    /** Called from EntityJoinLevelEvent: routed remnants never come back. */
    public static void onJoin(Entity entity) {
        if (!(entity.level() instanceof ServerLevel sl)) return;
        if (!(entity instanceof Mob) || entity instanceof VillagerSoldierEntity) return;
        RoutedData d = data(sl);
        if (d.routed.remove(entity.getUUID()) != null) {
            d.setDirty();
            entity.discard();
        }
    }

    /** Mark a hostile as engaged with the soldiers at {@code anchor}. */
    public static void engage(Mob enemy, Vec3 anchor) {
        if (enemy == null || anchor == null || enemy.level().isClientSide) return;
        if (!(enemy instanceof Enemy) || enemy instanceof VillagerSoldierEntity) return;
        if (!enemy.isAlive()) return;
        long now = enemy.level().getGameTime();
        Entry e = TRACKED.get(enemy.getUUID());
        if (e == null) TRACKED.put(enemy.getUUID(), new Entry(enemy, anchor, now));
        else e.lastCombatTick = now;
    }

    /** Guard/patrol soldiers anchor at their post; followers at the battle. */
    public static Vec3 anchorOf(VillagerSoldierEntity soldier) {
        int mode = soldier.getMode();
        return (mode == VillagerSoldierEntity.MODE_GUARD
                || mode == VillagerSoldierEntity.MODE_PATROL)
                ? Vec3.atCenterOf(soldier.getGuardPos())
                : soldier.position();
    }

    /** Combat contact either way refreshes the quiet timer. */
    public static void onLivingHurt(LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide) return;
        Entity attacker = event.getSource().getEntity();
        Entity direct = event.getSource().getDirectEntity();
        if (victim instanceof Mob mob && victim instanceof Enemy
                && !(victim instanceof VillagerSoldierEntity)) {
            if (attacker instanceof VillagerSoldierEntity soldier) {
                engage(mob, anchorOf(soldier));
            } else if (direct instanceof AbstractArrow arrow
                    && arrow.getPersistentData().getBoolean("VSTowerArrow")) {
                // Tower shots carry the tower position (v2.5.1); fall back to
                // the battlefield point where the mob was first hit.
                Vec3 anchor = arrow.getPersistentData().contains("VSTowerX")
                        ? new Vec3(arrow.getPersistentData().getDouble("VSTowerX"),
                                   arrow.getPersistentData().getDouble("VSTowerY"),
                                   arrow.getPersistentData().getDouble("VSTowerZ"))
                        : mob.position();
                engage(mob, anchor);
            }
        }
        if (victim instanceof VillagerSoldierEntity soldier
                && attacker instanceof Mob mob && attacker instanceof Enemy) {
            engage(mob, anchorOf(soldier));
        }
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (++tickCounter % 20 != 0) return; // once a second is plenty
        if (TRACKED.isEmpty()) return;
        Iterator<Entry> it = TRACKED.values().iterator();
        while (it.hasNext()) {
            Entry e = it.next();
            Mob mob = e.mob;
            if (mob.isRemoved() || !mob.isAlive()
                    || !(mob.level() instanceof ServerLevel sl)) {
                it.remove();
                continue;
            }
            long now = sl.getGameTime();
            long quiet = now - e.lastCombatTick;
            // Still in contact: a live soldier target within reach means the
            // fight is on, wherever the mob is standing.
            LivingEntity target = mob.getTarget();
            boolean inContact = target instanceof VillagerSoldierEntity
                    && target.isAlive() && mob.distanceToSqr(target) <= 48 * 48;
            if (inContact) {
                e.lastCombatTick = now;
                continue;
            }
            double distSqr = mob.position().distanceToSqr(e.anchor);
            if (distSqr > ROUT_RADIUS * ROUT_RADIUS && quiet >= ROUT_QUIET_TICKS) {
                rout(sl, mob);
                it.remove();
            } else if (quiet >= TRACK_EXPIRE_TICKS) {
                it.remove(); // long over; stop tracking
            }
        }
    }

    /** The remnant has fled the battlefield: remove it (and its rider/mount). */
    private static void rout(ServerLevel sl, Mob mob) {
        sl.sendParticles(ParticleTypes.SMOKE, mob.getX(), mob.getY() + 1.0, mob.getZ(),
                12, 0.4, 0.5, 0.4, 0.02);
        sl.players().stream()
                .filter(p -> p.distanceToSqr(mob.position()) < 96 * 96)
                .forEach(p -> p.displayClientMessage(Component.translatable(
                        "message.villagersoldiers.enemy_routed",
                        mob.getDisplayName()), true));
        // A routed ravager takes its rider with it (and vice versa).
        for (Entity passenger : mob.getPassengers()) {
            TRACKED.remove(passenger.getUUID());
            rememberRouted(sl, passenger.getUUID());
            passenger.discard();
        }
        Entity vehicle = mob.getVehicle();
        if (vehicle != null) {
            TRACKED.remove(vehicle.getUUID());
            rememberRouted(sl, vehicle.getUUID());
            vehicle.discard();
        }
        rememberRouted(sl, mob.getUUID());
        mob.discard();
    }
}
