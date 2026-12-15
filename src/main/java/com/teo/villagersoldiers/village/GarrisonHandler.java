package com.teo.villagersoldiers.village;

import com.teo.villagersoldiers.VillagerSoldiers;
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
import java.util.Set;

/**
 * Natural garrisons + wilderness patrols (v2.5.1).
 *
 * Village garrison: the first time a natural village (village structure)
 * loads with villagers in it, a garrison spawns at the village center -
 * swordsmen x3, archers x2, patrol x1, healer x1 for a medium village,
 * scaled by villager count (small 2/1/1/1, large 5/3/2/1). Recorded in
 * SavedData per village structure start, so it happens exactly once:
 * dead garrison soldiers are never replaced. Worlds upgraded from older
 * versions where the player already stationed >=3 soldiers at a village
 * are marked done without spawning duplicates.
 *
 * Wilderness patrol: a low-probability random event (0.5% per player
 * every 30s, roughly once per ~100 minutes per player) spawns a 5-man
 * patrol squad on the surface 48-64 blocks from a player, away from
 * villages. They patrol their spawn point and move on (despawn) after
 * 15 minutes once no player is nearby, so they don't accumulate.
 */
public final class GarrisonHandler {
    private GarrisonHandler() {}

    private static final int CHECK_DELAY_TICKS = 100; // let village chunks settle
    private static final double WILD_PATROL_CHANCE = 0.005; // per player per 30s
    private static final long WILD_PATROL_LIFETIME = 18000; // 15 minutes

    private record Pending(ServerLevel level, String key, BlockPos center,
                           BoundingBox box, long dueTick) {}

    private static final List<Pending> PENDING = new ArrayList<>();
    private static final Set<String> QUEUED = new HashSet<>();
    private static int tickCounter = 0;

    public static class GarrisonData extends SavedData {
        final Set<String> done = new HashSet<>();

        static GarrisonData load(CompoundTag tag) {
            GarrisonData d = new GarrisonData();
            ListTag list = tag.getList("Done", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) d.done.add(list.getString(i));
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            ListTag list = new ListTag();
            done.forEach(k -> list.add(StringTag.valueOf(k)));
            tag.put("Done", list);
            return tag;
        }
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
        if (QUEUED.contains(key) || data(sl).done.contains(key)) return;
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
    }

    private static void spawnGarrison(Pending p) {
        ServerLevel sl = p.level();
        GarrisonData d = data(sl);
        if (d.done.contains(p.key())) return;
        AABB area = new AABB(p.box().minX(), p.box().minY() - 8, p.box().minZ(),
                p.box().maxX(), p.box().maxY() + 16, p.box().maxZ()).inflate(16);
        int villagers = sl.getEntitiesOfClass(Villager.class, area,
                v -> v.isAlive() && !v.isBaby()).size();
        if (villagers < 3) return; // zombie/abandoned village: retry on later joins
        int existing = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(p.center()).inflate(48), VillagerSoldierEntity::isAlive).size();
        d.done.add(p.key());
        d.setDirty();
        if (existing >= 3) return; // player already guards this village (upgraded world)
        // Scale with village size; medium is the standard 3/2/1/1.
        int swords, archers, patrols, healers = 1;
        if (villagers < 8)      { swords = 2; archers = 1; patrols = 1; }
        else if (villagers <= 15) { swords = 3; archers = 2; patrols = 1; }
        else                    { swords = 5; archers = 3; patrols = 2; }
        List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad = new ArrayList<>();
        for (int i = 0; i < swords; i++) squad.add(VillagerSoldiers.SOLDIER);
        for (int i = 0; i < archers; i++) squad.add(VillagerSoldiers.ARCHER);
        for (int i = 0; i < patrols; i++) squad.add(VillagerSoldiers.PATROL);
        for (int i = 0; i < healers; i++) squad.add(VillagerSoldiers.HEALER);
        spawnSquad(sl, squad, p.center(), false);
        VillagerSoldiers.LOGGER.info("Village garrison spawned at {} ({} villagers, {} soldiers)",
                p.center(), villagers, squad.size());
    }

    /** Spawn a squad in a ring around {@code center}, guarding that point. */
    private static void spawnSquad(ServerLevel sl,
            List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad,
            BlockPos center, boolean wildPatrol) {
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
            if (wildPatrol) soldier.getPersistentData().putLong("VSWildPatrolUntil",
                    sl.getGameTime() + WILD_PATROL_LIFETIME);
            sl.addFreshEntity(soldier);
        }
    }

    private static void maybeWildPatrol(TickEvent.ServerTickEvent event) {
        var server = event.getServer();
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.level() instanceof ServerLevel sl)) continue;
            if (!sl.dimension().equals(Level.OVERWORLD) || !sl.isDay()) continue;
            if (sl.random.nextDouble() >= WILD_PATROL_CHANCE) continue;
            double angle = sl.random.nextDouble() * 2 * Math.PI;
            double dist = 48 + sl.random.nextDouble() * 16;
            int x = (int) (player.getX() + dist * Math.cos(angle));
            int z = (int) (player.getZ() + dist * Math.sin(angle));
            if (!sl.hasChunk(x >> 4, z >> 4)) continue;
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            // wilderness only: not in a village, not on water/void
            if (sl.structureManager().getStructureWithPieceAt(pos, StructureTags.VILLAGE) != null)
                continue;
            if (!sl.getBlockState(pos.below()).isSolid()) continue;
            if (!sl.getEntitiesOfClass(Villager.class, new AABB(pos).inflate(48),
                    Villager::isAlive).isEmpty()) continue;
            List<RegistryObject<EntityType<VillagerSoldierEntity>>> squad =
                    List.of(VillagerSoldiers.PATROL, VillagerSoldiers.PATROL,
                            VillagerSoldiers.PATROL, VillagerSoldiers.PATROL,
                            VillagerSoldiers.PATROL);
            spawnSquad(sl, squad, pos, true);
            VillagerSoldiers.LOGGER.info("Wilderness patrol spawned at {}", pos);
            break; // at most one patrol per check, server-wide
        }
    }
}
