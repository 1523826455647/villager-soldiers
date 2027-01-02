package com.teo.villagersoldiers.village;

import com.teo.villagersoldiers.SoldierClass;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.block.BarracksBlockEntity;
import com.teo.villagersoldiers.invasion.InvasionManager;
import com.teo.villagersoldiers.world.FortressVillage;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.monster.Enemy;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.registries.RegistryObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Natural garrisons + wilderness patrols (v2.5.1).
 *
 * Village garrison: the first time a natural village (village structure)
 * loads with villagers in it, a garrison spawns at the village center -
 * swordsmen x3, archers x2, patrol x1, healer x1 for a medium village,
 * scaled by villager count (small 2/1/1/1, large 5/3/2/1). Recorded in
 * SavedData per village structure start, so it happens exactly once.
 * Replenishment (v3.1.0): ONLY villages/bases WITH a barracks block
 * auto-replenish - one missing class every 2 minutes, daytime, no
 * invasion/combat, spawning at the barracks. No barracks = no
 * replenishment. Barracks-bound soldiers count toward the composition.
 * A barracks away from any recorded village forms a base garrison
 * (medium 3/2/1/1). Worlds upgraded from older
 * versions where the player already stationed >=3 soldiers at a village
 * are marked done without spawning duplicates.
 *
 * Wilderness patrol: every 30s each overworld player rolls (12% by day,
 * 6% by night) to spawn a 5-man patrol squad on the surface 40-64 blocks
 * away, outside villages (capped at 12 nearby wild patrol soldiers).
 * They patrol their spawn point, answer Watchtower reinforcement calls,
 * and move on (despawn) after 15 minutes once no player is nearby.
 */
public final class GarrisonHandler {
    private GarrisonHandler() {}

    private static final int CHECK_DELAY_TICKS = 100; // let village chunks settle
    private static final double WILD_PATROL_CHANCE_DAY = 0.12;   // per player per 30s
    private static final double WILD_PATROL_CHANCE_NIGHT = 0.06; // per player per 30s
    private static final int WILD_PATROL_NEARBY_CAP = 12;
    private static final long WILD_PATROL_LIFETIME = 18000; // 15 minutes

    private record Pending(ServerLevel level, String key, BlockPos center,
                           BoundingBox box, long dueTick) {}

    private static final List<Pending> PENDING = new ArrayList<>();
    private static final Set<String> QUEUED = new HashSet<>();
    private static int tickCounter = 0;

    /** One garrison: center + target composition + last replenish time. */
    static final class Record {
        BlockPos center; int swords, archers, patrols, healers; long last;
        Record(BlockPos c, int s, int a, int p, int h, long last) {
            center = c; swords = s; archers = a; patrols = p; healers = h; this.last = last;
        }
        int total() { return swords + archers + patrols + healers; }
    }

    public static class GarrisonData extends SavedData {
        final Set<String> done = new HashSet<>();
        final Map<String, Record> records = new HashMap<>();

        static GarrisonData load(CompoundTag tag) {
            GarrisonData d = new GarrisonData();
            ListTag list = tag.getList("Done", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) d.done.add(list.getString(i));
            ListTag recs = tag.getList("Records", Tag.TAG_COMPOUND);
            for (int i = 0; i < recs.size(); i++) {
                CompoundTag r = recs.getCompound(i);
                d.records.put(r.getString("Key"), new Record(BlockPos.of(r.getLong("Center")),
                        r.getInt("S"), r.getInt("A"), r.getInt("P"), r.getInt("H"), r.getLong("Last")));
            }
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            ListTag list = new ListTag();
            done.forEach(k -> list.add(StringTag.valueOf(k)));
            tag.put("Done", list);
            ListTag recs = new ListTag();
            records.forEach((k, r) -> {
                CompoundTag c = new CompoundTag();
                c.putString("Key", k); c.putLong("Center", r.center.asLong());
                c.putInt("S", r.swords); c.putInt("A", r.archers);
                c.putInt("P", r.patrols); c.putInt("H", r.healers); c.putLong("Last", r.last);
                recs.add(c);
            });
            tag.put("Records", recs);
            return tag;
        }
    }

    static String garrisonTag(String key) {
        return "vsg_" + key.replaceAll("[^A-Za-z0-9]", "_").replace("-", "m");
    }

    private static GarrisonData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                GarrisonData::load, GarrisonData::new, "villagersoldiers_garrison");
    }

    /** Called from EntityJoinLevelEvent (server side only). */
    public static void onJoin(Entity entity) {
        if (!(entity instanceof Villager villager)) return;
        if (!(villager.level() instanceof ServerLevel sl)) return;
        if (!sl.dimension().equals(Level.OVERWORLD)) return;
        StructureStart start = sl.structureManager()
                .getStructureWithPieceAt(villager.blockPosition(), StructureTags.VILLAGE);
        if (start == null || !start.isValid()) return;
        String key = sl.dimension().location() + "|" + start.getChunkPos().x
                + "," + start.getChunkPos().z;
        if (QUEUED.contains(key) || data(sl).records.containsKey(key)) return; // done w/o record: queue to adopt
        BoundingBox box = start.getBoundingBox();
        BlockPos center = new BlockPos((box.minX() + box.maxX()) / 2,
                (box.minY() + box.maxY()) / 2, (box.minZ() + box.maxZ()) / 2);
        QUEUED.add(key);
        PENDING.add(new Pending(sl, key, center, box, sl.getGameTime() + CHECK_DELAY_TICKS));
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        tickCounter++;
        if (!PENDING.isEmpty()) {
            List<Pending> due = new ArrayList<>();
            PENDING.removeIf(p -> {
                if (p.level().getGameTime() >= p.dueTick()) { due.add(p); return true; }
                return false;
            });
            for (Pending p : due) {
                QUEUED.remove(p.key());
                spawnGarrison(p);
            }
        }
        if (tickCounter % 600 == 0) maybeWildPatrol(event);
        if (tickCounter % 200 == 0 && event.getServer() != null)
            replenish(event.getServer().overworld());
    }

    private static void spawnGarrison(Pending p) {
        ServerLevel sl = p.level();
        GarrisonData d = data(sl);
        if (d.records.containsKey(p.key())) return;
        boolean adoptOnly = d.done.contains(p.key()); // pre-3.1.0 village: adopt, don't respawn squad
        AABB area = new AABB(p.box().minX(), p.box().minY() - 8, p.box().minZ(),
                p.box().maxX(), p.box().maxY() + 16, p.box().maxZ()).inflate(16);
        int villagers = sl.getEntitiesOfClass(Villager.class, area,
                v -> v.isAlive() && !v.isBaby()).size();
        if (villagers < 3) return; // zombie/abandoned village: retry on later joins
        var existingList = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(p.center()).inflate(48), VillagerSoldierEntity::isAlive);
        int existing = existingList.size();
        d.done.add(p.key());
        // Scale with village size; medium is the standard 3/2/1/1.
        int swords, archers, patrols, healers = 1;
        if (villagers < 8)      { swords = 2; archers = 1; patrols = 1; }
        else if (villagers <= 15) { swords = 3; archers = 2; patrols = 1; }
        else                    { swords = 5; archers = 3; patrols = 2; }
        Record rec = new Record(p.center(), swords, archers, patrols, healers, sl.getGameTime());
        if (!adoptOnly && existing >= 3) { d.setDirty(); return; } // player guards it; no record
        d.records.put(p.key(), rec);
        d.setDirty();
        if (adoptOnly) {
            // Tag existing matching soldiers as this garrison; if the village
            // already fields a full-strength force of any classes, cap the
            // composition at what was adopted so we never pile on extras.
            int[] adopted = adoptExisting(existingList, rec, p.key());
            if (existing >= rec.total()) {
                rec.swords = adopted[0]; rec.archers = adopted[1];
                rec.patrols = adopted[2]; rec.healers = adopted[3];
                d.setDirty();
            }
            return;
        }
        List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad = new ArrayList<>();
        for (int i = 0; i < swords; i++) squad.add(VillagerSoldiers.SOLDIER);
        for (int i = 0; i < archers; i++) squad.add(VillagerSoldiers.ARCHER);
        for (int i = 0; i < patrols; i++) squad.add(VillagerSoldiers.PATROL);
        for (int i = 0; i < healers; i++) squad.add(VillagerSoldiers.HEALER);
        spawnSquad(sl, squad, p.center(), false, p.key());
        VillagerSoldiers.LOGGER.info("Village garrison spawned at {} ({} villagers, {} soldiers)",
                p.center(), villagers, squad.size());
    }

    /** Spawn a squad in a ring around {@code center}, guarding that point. */
    private static void spawnSquad(ServerLevel sl,
            List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad,
            BlockPos center, boolean wildPatrol) {
        spawnSquad(sl, squad, center, wildPatrol, null);
    }

    private static void spawnSquad(ServerLevel sl,
            List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad,
            BlockPos center, boolean wildPatrol, String garrisonKey) {
        for (int i = 0; i < squad.size(); i++) {
            double a = 2 * Math.PI * i / squad.size();
            int x = center.getX() + (int) Math.round(3 * Math.cos(a));
            int z = center.getZ() + (int) Math.round(3 * Math.sin(a));
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            VillagerSoldierEntity soldier = squad.get(i).get().create(sl);
            if (soldier == null) continue;
            soldier.moveTo(x + 0.5, y, z + 0.5, sl.random.nextFloat() * 360, 0);
            soldier.finalizeSpawn(sl, sl.getCurrentDifficultyAt(soldier.blockPosition()),
                    MobSpawnType.EVENT, null, null);
            // finalizeSpawn sets guard to spawn point; garrison guards the center
            soldier.setGuardPos(center);
            if (garrisonKey != null) soldier.addTag(garrisonTag(garrisonKey));
            if (wildPatrol) {
                soldier.addTag("wild_patrol");
                soldier.getPersistentData().putLong("VSWildPatrolUntil",
                        sl.getGameTime() + WILD_PATROL_LIFETIME);
            }
            sl.addFreshEntity(soldier);
        }
    }

    private static int[] adoptExisting(List<VillagerSoldierEntity> existing, Record rec, String key) {
        int[] adopted = new int[4];
        int[] caps = {rec.swords, rec.archers, rec.patrols, rec.healers};
        for (VillagerSoldierEntity s : existing) {
            int idx = switch (s.getSoldierClass()) {
                case SOLDIER -> 0; case ARCHER -> 1; case PATROL -> 2; case HEALER -> 3;
                default -> -1;
            };
            if (idx >= 0 && adopted[idx] < caps[idx]) { s.addTag(garrisonTag(key)); adopted[idx]++; }
        }
        return adopted;
    }

    private static final long REPLENISH_INTERVAL = 2400; // 1 soldier / 2 minutes / garrison

    /** Barracks-gated replenishment. Also registers standalone barracks
     *  bases (not near a recorded village) as medium garrisons. */
    private static void replenish(ServerLevel sl) {
        if (!sl.isDay() || InvasionManager.isActive(sl)) return;
        GarrisonData d = data(sl);
        // register fortress villages with size-scaled core composition (v3.2.3)
        for (String v : FortressVillage.generatedVillages(sl)) {
            String[] parts = v.split(",");
            if (parts.length < 4) continue;
            String key = "fortress|" + v;
            int[] core;
            try { core = FortressVillage.Size.valueOf(parts[0]).coreComposition(); }
            catch (IllegalArgumentException ex) { continue; }
            BlockPos center = new BlockPos(Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            // supersede any standalone-base record created for this fortress's barracks
            d.records.entrySet().removeIf(en -> en.getKey().startsWith("base|")
                    && en.getValue().center.distSqr(center) <= 64 * 64);
            Record existing = d.records.get(key);
            if (existing == null) {
                d.records.put(key, new Record(center, core[0], core[1], core[2], core[3],
                        sl.getGameTime()));
                d.setDirty();
            } else if (existing.swords != core[0] || existing.archers != core[1]
                    || existing.patrols != core[2] || existing.healers != core[3]) {
                existing.swords = core[0]; existing.archers = core[1];
                existing.patrols = core[2]; existing.healers = core[3];
                d.setDirty();
            }
        }
        // register base barracks
        for (GlobalPos gp : BarracksBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            boolean covered = false;
            for (Record r : d.records.values())
                if (r.center.distSqr(gp.pos()) <= 64 * 64) { covered = true; break; }
            if (covered) continue;
            String key = "base|" + gp.pos().getX() + "," + gp.pos().getY() + "," + gp.pos().getZ();
            if (!d.records.containsKey(key)) {
                d.records.put(key, new Record(gp.pos(), 3, 2, 1, 1, sl.getGameTime() - REPLENISH_INTERVAL + 600)); // 30s grace to bind existing
                d.setDirty();
            }
        }
        long now = sl.getGameTime();
        for (var e : new ArrayList<>(d.records.entrySet())) {
            Record rec = e.getValue();
            if (rec.last <= now && now - rec.last < REPLENISH_INTERVAL) continue; // last>now: clock rollback, due
            // barracks gate: no barracks near center = no replenishment
            BlockPos barracks = null; double bestB = 64 * 64;
            for (GlobalPos gp : BarracksBlockEntity.REGISTRY) {
                if (!gp.dimension().equals(sl.dimension())) continue;
                double dist = rec.center.distSqr(gp.pos());
                if (dist < bestB && sl.getBlockEntity(gp.pos()) instanceof BarracksBlockEntity) {
                    bestB = dist; barracks = gp.pos();
                }
            }
            if (barracks == null) continue;
            // all chunks around center loaded, else unloaded garrison looks dead
            boolean loaded = true;
            for (int dx = -48; dx <= 48 && loaded; dx += 16)
                for (int dz = -48; dz <= 48; dz += 16)
                    if (!sl.hasChunk((rec.center.getX() + dx) >> 4, (rec.center.getZ() + dz) >> 4)) { loaded = false; break; }
            if (!loaded) continue;
            AABB area = new AABB(rec.center).inflate(64);
            if (sl.getEntitiesOfClass(Villager.class, area, v -> v.isAlive() && !v.isBaby()).size() < 1
                    && !e.getKey().startsWith("base|") && !e.getKey().startsWith("fortress|")) continue; // dead village
            if (!sl.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, new AABB(rec.center).inflate(48),
                    m -> m.isAlive() && m instanceof Enemy && !(m instanceof VillagerSoldierEntity)).isEmpty())
                continue; // combat nearby
            // count tagged garrison + barracks-bound soldiers by class
            String tag = garrisonTag(e.getKey());
            int[] have = new int[4];
            for (VillagerSoldierEntity s : sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    new AABB(rec.center).inflate(96), VillagerSoldierEntity::isAlive)) {
                if (!s.getTags().contains(tag) && !s.getTags().contains("fortress_garrison")
                        && !barracks.equals(s.getBarracksPos())
                        && s.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(barracks)) > 256) continue; // bound or near barracks counts
                switch (s.getSoldierClass()) {
                    case SOLDIER -> have[0]++; case ARCHER -> have[1]++;
                    case PATROL -> have[2]++; case HEALER -> have[3]++;
                    default -> {}
                }
            }
            int[] want = {rec.swords, rec.archers, rec.patrols, rec.healers};
            RegistryObject<EntityType<VillagerSoldierEntity>> type = null;
            if (have[0] < want[0]) type = VillagerSoldiers.SOLDIER;
            else if (have[1] < want[1]) type = VillagerSoldiers.ARCHER;
            else if (have[2] < want[2]) type = VillagerSoldiers.PATROL;
            else if (have[3] < want[3]) type = VillagerSoldiers.HEALER;
            if (type == null) continue; // full strength
            int x = barracks.getX() + sl.random.nextInt(5) - 2;
            int z = barracks.getZ() + sl.random.nextInt(5) - 2;
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            VillagerSoldierEntity soldier = type.get().create(sl);
            if (soldier == null) continue;
            soldier.moveTo(x + 0.5, y, z + 0.5, sl.random.nextFloat() * 360, 0);
            soldier.finalizeSpawn(sl, sl.getCurrentDifficultyAt(soldier.blockPosition()),
                    MobSpawnType.EVENT, null, null);
            soldier.setGuardPos(rec.center);
            soldier.bindBarracks(barracks);
            soldier.addTag(tag);
            if (e.getKey().startsWith("fortress|")) soldier.addTag("fortress_garrison");
            sl.addFreshEntity(soldier);
            rec.last = now;
            d.setDirty();
            VillagerSoldiers.LOGGER.info("Garrison replenished {} at barracks {} ({})",
                    soldier.getSoldierClass().id, barracks, e.getKey());
        }
    }

    private static void maybeWildPatrol(TickEvent.ServerTickEvent event) {
        var server = event.getServer();
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.level() instanceof ServerLevel sl)) continue;
            if (!sl.dimension().equals(Level.OVERWORLD)) continue;
            if (!player.isAlive() || player.isSpectator()) continue;
            int nearby = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    player.getBoundingBox().inflate(160),
                    s -> s.isAlive() && s.getTags().contains("wild_patrol")).size();
            if (nearby >= WILD_PATROL_NEARBY_CAP) continue;
            double chance = sl.isDay() ? WILD_PATROL_CHANCE_DAY : WILD_PATROL_CHANCE_NIGHT;
            if (sl.random.nextDouble() >= chance) continue;
            BlockPos pos = null;
            for (int attempt = 0; attempt < 8; attempt++) {
                double angle = sl.random.nextDouble() * 2 * Math.PI;
                double dist = 40 + sl.random.nextDouble() * 24;
                int x = (int) (player.getX() + dist * Math.cos(angle));
                int z = (int) (player.getZ() + dist * Math.sin(angle));
                if (!sl.hasChunk(x >> 4, z >> 4)) continue;
                int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                BlockPos cand = new BlockPos(x, y, z);
                if (sl.structureManager().getStructureWithPieceAt(cand, StructureTags.VILLAGE) != null)
                    continue;
                if (!sl.getBlockState(cand.below()).isSolid()) continue;
                if (!sl.getFluidState(cand).isEmpty() || !sl.getFluidState(cand.below()).isEmpty()) continue;
                if (!sl.getBlockState(cand).getCollisionShape(sl, cand).isEmpty()
                        || !sl.getBlockState(cand.above()).getCollisionShape(sl, cand.above()).isEmpty()) continue;
                if (!sl.getEntitiesOfClass(Villager.class, new AABB(cand).inflate(32),
                        Villager::isAlive).isEmpty()) continue;
                pos = cand;
                break;
            }
            if (pos == null) continue;
            List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad =
                    List.of(VillagerSoldiers.PATROL, VillagerSoldiers.PATROL,
                            VillagerSoldiers.PATROL, VillagerSoldiers.PATROL,
                            VillagerSoldiers.PATROL);
            spawnSquad(sl, squad, pos, true);
            for (ServerPlayer sp : sl.players()) {
                if (sp.blockPosition().closerThan(pos, 96)) {
                    sp.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                            "message.villagersoldiers.wild_villager_patrol"));
                }
            }
            VillagerSoldiers.LOGGER.info("Wilderness patrol spawned at {}", pos);
            break; // at most one patrol per check, server-wide
        }
    }
}
