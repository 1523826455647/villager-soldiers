package com.teo.villagersoldiers.world;

import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.event.ModEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Wild monster spawns (port of Forge v2.6 WildMonsterSpawner).
 *
 * Every 30s each overworld player rolls for a spawn 48-64 blocks away on
 * the surface, away from village structures:
 * - a single wandering undead (zombie infantry / skeleton crossbowman /
 *   spider scout) - 8% by day, 15% by night, 10 min lifetime;
 * - a team - 2% by day, 5% by night, 15 min lifetime: an undead patrol
 *   (infantry x4, skeleton crossbowmen x2, witch priest x1, 20% a zombie
 *   elite) or a pillager squad (pillagers x3, vindicators x2, 25% a
 *   pillager captain). Night teams lean undead. Players within 96 blocks
 *   are notified of a team.
 *
 * Lifetime tracking: Fabric has no Forge-style persistent-data NBT, so
 * expiry lives in a static UUID -> expiryGameTime map (lost on restart).
 * Spawned entities also carry the scoreboard tag {@link #WILD_TAG}
 * (which does persist); ModEvents' ENTITY_LOAD handler re-tracks tagged
 * entities after a restart with a fresh 10 min lifetime, so they still
 * move on instead of becoming permanent. Expired entities despawn once
 * no player is within 32 blocks. A cap on live wild monsters near a
 * player and a pause during invasions keep it from stacking up.
 */
public final class WildMonsterSpawner {
    private WildMonsterSpawner() {}

    private static final Logger LOGGER = LoggerFactory.getLogger("VillagerSoldiers");

    /** Scoreboard tag marking a temporary wild spawn (monsters and wild patrols). */
    public static final String WILD_TAG = "vs_wild";

    private static final int CHECK_INTERVAL = 600; // 30s
    private static final double SINGLE_CHANCE_DAY = 0.08;
    private static final double SINGLE_CHANCE_NIGHT = 0.15;
    private static final double TEAM_CHANCE_DAY = 0.02;
    private static final double TEAM_CHANCE_NIGHT = 0.05;
    private static final long SINGLE_LIFETIME = 12000; // 10 minutes
    private static final long TEAM_LIFETIME = 18000;   // 15 minutes
    /** Lifetime granted when re-tracking a tagged entity after a restart. */
    public static final long RETRACK_LIFETIME = 12000; // 10 minutes
    private static final int NEARBY_CAP = 14;

    /** UUID -> expiry game time. Static: lost on restart (see class doc). */
    private static final Map<UUID, Long> EXPIRY = new HashMap<>();
    private static int tickCounter = 0;

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(WildMonsterSpawner::onServerTick);
    }

    /** Track an entity for expiry despawn (also tags it so it survives restart re-tracking). */
    public static void track(Entity entity, long expiryGameTime) {
        entity.addTag(WILD_TAG);
        EXPIRY.put(entity.getUUID(), expiryGameTime);
    }

    /** Re-track after restart; no-op if already tracked. */
    public static void trackIfAbsent(Entity entity, long expiryGameTime) {
        EXPIRY.putIfAbsent(entity.getUUID(), expiryGameTime);
    }

    public static boolean isTracked(Entity entity) {
        return EXPIRY.containsKey(entity.getUUID());
    }

    private static void onServerTick(MinecraftServer server) {
        tickCounter++;
        if (tickCounter % 100 == 0) sweepExpired(server);
        if (tickCounter % CHECK_INTERVAL != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            maybeSpawn(player);
        }
    }

    private static void sweepExpired(MinecraftServer server) {
        if (EXPIRY.isEmpty()) return;
        Iterator<Map.Entry<UUID, Long>> it = EXPIRY.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> entry = it.next();
            Entity found = null;
            ServerLevel foundLevel = null;
            for (ServerLevel sl : server.getAllLevels()) {
                Entity e = sl.getEntity(entry.getKey());
                if (e != null) { found = e; foundLevel = sl; break; }
            }
            if (found == null) continue; // unloaded chunk: check again later
            if (!found.isAlive() || found.isRemoved()) { it.remove(); continue; }
            if (foundLevel.getGameTime() > entry.getValue()
                    && foundLevel.getNearestPlayer(found, 32) == null) {
                found.discard();
                it.remove();
            }
        }
    }

    private static void maybeSpawn(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel sl)) return;
        if (!sl.dimension().equals(Level.OVERWORLD)) return;
        if (sl.getDifficulty() == Difficulty.PEACEFUL) return;
        if (player.isSpectator() || !player.isAlive()) return;
        if (ModEvents.isInvasionActive()) return; // don't stack on an invasion
        // Surface only: skip players deep underground.
        int surfaceY = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                player.blockPosition().getX(), player.blockPosition().getZ());
        if (player.getY() < surfaceY - 12) return;
        int nearby = sl.getEntitiesOfClass(Monster.class,
                player.getBoundingBox().inflate(128),
                m -> m.isAlive() && isTracked(m)).size();
        if (nearby >= NEARBY_CAP) return;

        boolean night = !sl.isDay();
        double roll = sl.random.nextDouble();
        boolean team = roll < (night ? TEAM_CHANCE_NIGHT : TEAM_CHANCE_DAY);
        boolean single = !team && roll < (night ? TEAM_CHANCE_NIGHT + SINGLE_CHANCE_NIGHT
                : TEAM_CHANCE_DAY + SINGLE_CHANCE_DAY);
        if (!team && !single) return;

        BlockPos pos = findSpawnPos(sl, player);
        if (pos == null) return;
        if (team) {
            boolean undead = sl.random.nextDouble() < (night ? 0.65 : 0.5);
            spawnTeam(sl, pos, undead);
        } else {
            spawnSingle(sl, pos);
        }
    }

    private static BlockPos findSpawnPos(ServerLevel sl, ServerPlayer player) {
        for (int attempt = 0; attempt < 8; attempt++) {
            double angle = sl.random.nextDouble() * 2 * Math.PI;
            double dist = 48 + sl.random.nextDouble() * 16;
            int x = (int) (player.getX() + dist * Math.cos(angle));
            int z = (int) (player.getZ() + dist * Math.sin(angle));
            if (!sl.hasChunk(x >> 4, z >> 4)) continue;
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            // Wilderness only: not inside a village, not on water/void.
            // (getStructureWithPieceAt may return StructureStart.INVALID, not null.)
            StructureStart start = sl.structureManager()
                    .getStructureWithPieceAt(pos, StructureTags.VILLAGE);
            if (start != null && start.isValid()) continue;
            if (!sl.getBlockState(pos.below()).isSolid()) continue;
            if (!sl.getFluidState(pos).isEmpty() || !sl.getFluidState(pos.below()).isEmpty())
                continue;
            if (!sl.getEntitiesOfClass(Villager.class, new AABB(pos).inflate(24),
                    Villager::isAlive).isEmpty()) continue;
            return pos;
        }
        return null;
    }

    private static Mob spawnMob(ServerLevel sl, EntityType<? extends Mob> type,
                                BlockPos center, int index, int total, long lifetime) {
        double a = 2 * Math.PI * index / Math.max(1, total);
        int x = center.getX() + (int) Math.round(2.5 * Math.cos(a));
        int z = center.getZ() + (int) Math.round(2.5 * Math.sin(a));
        int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        Mob mob = type.create(sl);
        if (mob == null) return null;
        mob.moveTo(x + 0.5, y, z + 0.5, sl.random.nextFloat() * 360, 0);
        mob.finalizeSpawn(sl, sl.getCurrentDifficultyAt(mob.blockPosition()),
                MobSpawnType.EVENT, null);
        mob.setPersistenceRequired();
        track(mob, sl.getGameTime() + lifetime);
        sl.addFreshEntity(mob);
        return mob;
    }

    public static void spawnSingle(ServerLevel sl, BlockPos pos) {
        String biomeId = sl.getBiome(pos).unwrapKey().map(k -> k.location().getPath()).orElse("");
        EntityType<? extends Mob> type = null;
        boolean cold = biomeId.contains("snow") || biomeId.contains("taiga")
                || biomeId.contains("ice") || biomeId.contains("grove");
        boolean dry = biomeId.contains("desert") || biomeId.contains("savanna") || biomeId.contains("badlands");
        if (cold && sl.random.nextDouble() < 0.30) {
            type = Reg.ZOMBIE_FROSTBITTEN;
        } else if (dry && sl.random.nextDouble() < 0.30) {
            type = Reg.ZOMBIE_HURLER;
        }
        if (type == null) {
            double r = sl.random.nextDouble();
            type = r < 0.20 ? Reg.ZOMBIE_INFANTRY
                    : r < 0.30 ? Reg.ZOMBIE_SHIELDBEARER
                    : r < 0.40 ? Reg.ZOMBIE_HALBERDIER
                    : r < 0.50 ? Reg.ZOMBIE_SPRINTER
                    : r < 0.58 ? Reg.ZOMBIE_BERSERKER
                    : r < 0.65 ? Reg.ZOMBIE_PLAGUEBEARER
                    : r < 0.72 ? Reg.ZOMBIE_CINDER
                    : r < 0.86 ? Reg.SKELETON_CROSSBOWMAN
                    : Reg.SPIDER_SCOUT;
        }
        spawnMob(sl, type, pos, 0, 1, SINGLE_LIFETIME);
        LOGGER.info("Wild monster spawned at {}", pos);
    }

    public static void spawnTeam(ServerLevel sl, BlockPos pos, boolean undead) {
        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        if (undead) {
            for (int i = 0; i < 2; i++) comp.add(Reg.ZOMBIE_INFANTRY);
            comp.add(Reg.ZOMBIE_SHIELDBEARER);
            comp.add(Reg.ZOMBIE_HALBERDIER);
            for (int i = 0; i < 2; i++) comp.add(Reg.SKELETON_CROSSBOWMAN);
            comp.add(Reg.WITCH_PRIEST);
            if (sl.random.nextDouble() < 0.20) comp.add(Reg.ZOMBIE_ELITE);
            if (sl.random.nextDouble() < 0.25) comp.add(Reg.ZOMBIE_SAPPER);
            if (sl.random.nextDouble() < 0.15) comp.add(Reg.WITCH_MAGE);
            if (sl.random.nextDouble() < 0.35) comp.add(Reg.ZOMBIE_SPRINTER);
            if (sl.random.nextDouble() < 0.30) comp.add(Reg.ZOMBIE_BERSERKER);
            if (sl.random.nextDouble() < 0.30) comp.add(Reg.ZOMBIE_PLAGUEBEARER);
            if (sl.random.nextDouble() < 0.25) comp.add(Reg.ZOMBIE_BANNERMAN);
            if (sl.random.nextDouble() < 0.25) comp.add(Reg.ZOMBIE_HURLER);
            if (sl.random.nextDouble() < 0.20) comp.add(Reg.ZOMBIE_CINDER);
            if (sl.random.nextDouble() < 0.20) comp.add(Reg.ZOMBIE_FROSTBITTEN);
            if (sl.random.nextDouble() < 0.12) comp.add(Reg.ZOMBIE_JUGGERNAUT);
        } else {
            for (int i = 0; i < 3; i++) comp.add(EntityType.PILLAGER);
            for (int i = 0; i < 2; i++) comp.add(EntityType.VINDICATOR);
            if (sl.random.nextDouble() < 0.25) comp.add(Reg.PILLAGER_CAPTAIN);
        }
        for (int i = 0; i < comp.size(); i++) {
            spawnMob(sl, comp.get(i), pos, i, comp.size(), TEAM_LIFETIME);
        }
        Component msg = Component.translatable(undead
                ? "message.villagersoldiers.wild_undead_patrol"
                : "message.villagersoldiers.wild_pillager_squad");
        sl.players().stream()
                .filter(p -> p.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < 96 * 96)
                .forEach(p -> p.displayClientMessage(msg, false));
        LOGGER.info("Wild {} team spawned at {} ({} mobs)",
                undead ? "undead" : "pillager", pos, comp.size());
    }
}
