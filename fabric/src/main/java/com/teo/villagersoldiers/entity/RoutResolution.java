package com.teo.villagersoldiers.entity;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rout resolution (v2.5.1, Fabric port): remnants that flee beyond the
 * soldiers' pursuit leash (64 blocks from the guard post, a deliberate
 * design cap) used to cross into unloaded chunks and freeze there forever,
 * so a won battle never counted as cleared (Lv.5 squad + arrow tower vs
 * the pillager legion stalled three times on a captain / ravager frozen at
 * the loaded boundary).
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
 *
 * Fabric differences from the Forge original: damage contact comes from
 * {@link ServerLivingEntityEvents#ALLOW_DAMAGE} (always returns true -
 * this class only observes), entity (re)join from
 * {@link ServerEntityEvents#ENTITY_LOAD}, and arrow-tower arrows are
 * recognised by scoreboard tag instead of Forge persistent NBT: a tower
 * arrow carries {@code VSTowerArrow} and/or {@code vs_tower_arrow}, plus
 * a position tag {@code vs_tower_pos_X_Y_Z} (integer block coordinates,
 * negatives written with an {@code m} prefix, e.g.
 * {@code vs_tower_pos_m12_64_30}) naming the tower it was shot from.
 */
public final class RoutResolution {
    private RoutResolution() {}

    /** Beyond the 64-block pursuit leash plus a margin: truly out of the fight. */
    static final double ROUT_RADIUS = 72.0;
    /** 20s without any combat contact before a far remnant counts as fled. */
    static final long ROUT_QUIET_TICKS = 400;
    /** Drop tracking after 5 quiet minutes inside the radius (battle is over). */
    static final long TRACK_EXPIRE_TICKS = 6000;
    /** Routed UUIDs are remembered for one game day. */
    static final long ROUTED_REMEMBER_TICKS = 24000;

    /** Scoreboard tags marking an arrow as shot by an arrow tower. */
    private static final String TOWER_ARROW_TAG_A = "VSTowerArrow";
    private static final String TOWER_ARROW_TAG_B = "vs_tower_arrow";
    /** Prefix of the tower-position tag: vs_tower_pos_X_Y_Z (m = minus). */
    private static final String TOWER_POS_TAG_PREFIX = "vs_tower_pos_";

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

    /** Wire up damage contact, entity load and the once-a-second sweep. */
    public static void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (amount > 0) onDamage(entity, source.getEntity(), source.getDirectEntity());
            return true; // observe only, never block damage
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> onJoin(entity, level));
        ServerTickEvents.END_SERVER_TICK.register(server -> onServerTick());
    }

    /**
     * Routed UUIDs, persisted: a remnant that fled into a chunk which then
     * unloaded was saved into that chunk's NBT, so discard() alone would
     * let it resurrect when the chunk reloads. Remembering its UUID for a
     * game day and discarding it on load closes that hole.
     */
    public static class RoutedData extends SavedData {
        final Map<UUID, Long> routed = new ConcurrentHashMap<>();

        static final SavedData.Factory<RoutedData> FACTORY = new SavedData.Factory<>(
                RoutedData::new, (tag, provider) -> load(tag), null);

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
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
            ListTag list = new ListTag();
            routed.forEach((u, t) -> list.add(StringTag.valueOf(u + "@" + t)));
            tag.put("Routed", list);
            return tag;
        }

        /** Forget entries older than one game day; returns true if any went. */
        boolean prune(long now) {
            return routed.entrySet()
                    .removeIf(e -> now - e.getValue() > ROUTED_REMEMBER_TICKS);
        }
    }

    private static RoutedData data(ServerLevel level) {
        return level.getDataStorage()
                .computeIfAbsent(RoutedData.FACTORY, "villagersoldiers_routed");
    }

    private static void rememberRouted(ServerLevel sl, UUID uuid) {
        RoutedData d = data(sl);
        long now = sl.getGameTime();
        d.routed.put(uuid, now);
        d.prune(now); // keep only the last game day
        d.setDirty();
    }

    /** Called from ENTITY_LOAD: routed remnants never come back. */
    public static void onJoin(Entity entity, ServerLevel level) {
        if (!(entity instanceof Mob) || entity instanceof VillagerSoldierEntity) return;
        RoutedData d = data(level);
        boolean changed = d.prune(level.getGameTime());
        if (d.routed.remove(entity.getUUID()) != null) {
            changed = true;
            entity.discard();
        }
        if (changed) d.setDirty();
    }

    /** Convenience overload matching the Forge signature. */
    public static void onJoin(Entity entity) {
        if (entity.level() instanceof ServerLevel sl) onJoin(entity, sl);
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
    private static void onDamage(LivingEntity victim, Entity attacker, Entity direct) {
        if (victim.level().isClientSide) return;
        if (victim instanceof Mob mob && victim instanceof Enemy
                && !(victim instanceof VillagerSoldierEntity)) {
            if (attacker instanceof VillagerSoldierEntity soldier) {
                engage(mob, anchorOf(soldier));
            } else if (direct instanceof AbstractArrow arrow && isTowerArrow(arrow)) {
                // Tower shots carry the tower position in a scoreboard tag;
                // without one, anchor at the point where the mob was hit.
                Vec3 anchor = towerPosOf(arrow);
                engage(mob, anchor != null ? anchor : mob.position());
            }
        }
        if (victim instanceof VillagerSoldierEntity soldier
                && attacker instanceof Mob mob && attacker instanceof Enemy) {
            engage(mob, anchorOf(soldier));
        }
    }

    private static boolean isTowerArrow(AbstractArrow arrow) {
        var tags = arrow.getTags();
        return tags.contains(TOWER_ARROW_TAG_A) || tags.contains(TOWER_ARROW_TAG_B);
    }

    /**
     * Parse {@code vs_tower_pos_X_Y_Z} (integer block coords, {@code m}
     * prefix for negatives) into the tower block's centre, or null when
     * the arrow carries no (valid) position tag.
     */
    private static Vec3 towerPosOf(AbstractArrow arrow) {
        for (String tag : arrow.getTags()) {
            if (!tag.startsWith(TOWER_POS_TAG_PREFIX)) continue;
            String[] parts = tag.substring(TOWER_POS_TAG_PREFIX.length()).split("_");
            if (parts.length != 3) continue;
            try {
                return new Vec3(parseCoord(parts[0]) + 0.5,
                        parseCoord(parts[1]) + 0.5,
                        parseCoord(parts[2]) + 0.5);
            } catch (NumberFormatException ignored) {
                // malformed tag: keep looking, fall back to mob position
            }
        }
        return null;
    }

    private static int parseCoord(String s) {
        return s.startsWith("m")
                ? -Integer.parseInt(s.substring(1))
                : Integer.parseInt(s);
    }

    private static void onServerTick() {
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
        for (Entity passenger : new ArrayList<>(mob.getPassengers())) {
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
