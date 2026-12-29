package com.teo.villagersoldiers.world;

import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.invasion.InvasionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Wild monster spawns (v2.6): the countryside is not empty between raids.
 *
 * Every 30s each overworld player rolls for a spawn 48-64 blocks away on
 * the surface, away from village structures:
 * - a single wandering undead (zombie infantry / skeleton crossbowman /
 *   spider scout) - 8% by day, 15% by night;
 * - a team - 2% by day, 5% by night: an undead patrol (infantry x4,
 *   skeleton crossbowmen x2, witch priest x1, 20% a zombie elite) or a
 *   pillager squad (pillagers x3, vindicators x2, 25% a pillager
 *   captain). Night teams lean undead.
 *
 * Spawned monsters carry a lifetime (single 10 min, team 15 min); once
 * it expires and no player is within 32 blocks they move on (despawn),
 * so they never accumulate. A cap on live wild monsters near a player
 * and a pause during blood-moon invasions keep it from stacking up.
 */
public final class WildMonsterSpawner {
    private WildMonsterSpawner() {}

    public static final String UNTIL_TAG = "VS_WildMonsterUntil";
    private static final int CHECK_INTERVAL = 600; // 30s
    private static final double SINGLE_CHANCE_DAY = 0.08;
    private static final double SINGLE_CHANCE_NIGHT = 0.15;
    private static final double TEAM_CHANCE_DAY = 0.02;
    private static final double TEAM_CHANCE_NIGHT = 0.05;
    private static final long SINGLE_LIFETIME = 12000; // 10 minutes
    private static final long TEAM_LIFETIME = 18000;   // 15 minutes
    private static final int NEARBY_CAP = 14;

    private static int tickCounter = 0;

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        tickCounter++;
        if (tickCounter % 100 == 0) sweepExpired(event);
        if (tickCounter % CHECK_INTERVAL != 0) return;
        var server = event.getServer();
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            maybeSpawn(player);
        }
    }

    private static void sweepExpired(TickEvent.ServerTickEvent event) {
        var server = event.getServer();
        if (server == null) return;
        for (ServerLevel sl : server.getAllLevels()) {
            long now = sl.getGameTime();
            List<Entity> expired = new ArrayList<>();
            for (Entity e : sl.getEntities().getAll()) {
                if (!(e instanceof Monster)) continue;
                long until = e.getPersistentData().getLong(UNTIL_TAG);
                if (until > 0 && now > until && sl.getNearestPlayer(e, 32) == null) {
                    expired.add(e);
                }
            }
            expired.forEach(Entity::discard);
        }
    }

    private static void maybeSpawn(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel sl)) return;
        if (!sl.dimension().equals(Level.OVERWORLD)) return;
        if (sl.getDifficulty() == Difficulty.PEACEFUL) return;
        if (player.isSpectator() || !player.isAlive()) return;
        if (InvasionManager.isActive(sl)) return; // don't stack on a blood moon
        // Surface only: skip players deep underground.
        int surfaceY = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                player.blockPosition().getX(), player.blockPosition().getZ());
        if (player.getY() < surfaceY - 12) return;
        int nearby = sl.getEntitiesOfClass(Monster.class,
                player.getBoundingBox().inflate(128),
                m -> m.isAlive() && m.getPersistentData().getLong(UNTIL_TAG) > 0).size();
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
            if (sl.structureManager().getStructureWithPieceAt(pos, StructureTags.VILLAGE) != null)
                continue;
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
                MobSpawnType.EVENT, null, null);
        mob.setPersistenceRequired();
        mob.getPersistentData().putLong(UNTIL_TAG, sl.getGameTime() + lifetime);
        sl.addFreshEntity(mob);
        return mob;
    }

    static void spawnSingle(ServerLevel sl, BlockPos pos) {
        String biomeId = sl.getBiome(pos).unwrapKey().map(k -> k.location().getPath()).orElse("");
        EntityType<? extends Mob> type = null;
        boolean cold = biomeId.contains("snow") || biomeId.contains("taiga")
                || biomeId.contains("ice") || biomeId.contains("grove");
        boolean dry = biomeId.contains("desert") || biomeId.contains("savanna") || biomeId.contains("badlands");
        if (cold && sl.random.nextDouble() < 0.30) {
            type = VillagerSoldiers.ZOMBIE_FROSTBITTEN.get();
        } else if (dry && sl.random.nextDouble() < 0.30) {
            type = VillagerSoldiers.ZOMBIE_HURLER.get();
        }
        if (type == null) {
            double r = sl.random.nextDouble();
            type = r < 0.20 ? VillagerSoldiers.ZOMBIE_INFANTRY.get()
                    : r < 0.30 ? VillagerSoldiers.ZOMBIE_SHIELDBEARER.get()
                    : r < 0.40 ? VillagerSoldiers.ZOMBIE_HALBERDIER.get()
                    : r < 0.50 ? VillagerSoldiers.ZOMBIE_SPRINTER.get()
                    : r < 0.58 ? VillagerSoldiers.ZOMBIE_BERSERKER.get()
                    : r < 0.65 ? VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get()
                    : r < 0.72 ? VillagerSoldiers.ZOMBIE_CINDER.get()
                    : r < 0.86 ? VillagerSoldiers.SKELETON_CROSSBOWMAN.get()
                    : VillagerSoldiers.SPIDER_SCOUT.get();
        }
        spawnMob(sl, type, pos, 0, 1, SINGLE_LIFETIME);
        VillagerSoldiers.LOGGER.info("Wild monster spawned at {}", pos);
    }

    static void spawnTeam(ServerLevel sl, BlockPos pos, boolean undead) {
        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        if (undead) {
            for (int i = 0; i < 2; i++) comp.add(VillagerSoldiers.ZOMBIE_INFANTRY.get());
            comp.add(VillagerSoldiers.ZOMBIE_SHIELDBEARER.get());
            comp.add(VillagerSoldiers.ZOMBIE_HALBERDIER.get());
            for (int i = 0; i < 2; i++) comp.add(VillagerSoldiers.SKELETON_CROSSBOWMAN.get());
            comp.add(VillagerSoldiers.WITCH_PRIEST.get());
            if (sl.random.nextDouble() < 0.20) comp.add(VillagerSoldiers.ZOMBIE_ELITE.get());
            if (sl.random.nextDouble() < 0.25) comp.add(VillagerSoldiers.ZOMBIE_SAPPER.get());
            if (sl.random.nextDouble() < 0.15) comp.add(VillagerSoldiers.WITCH_MAGE.get());
            if (sl.random.nextDouble() < 0.35) comp.add(VillagerSoldiers.ZOMBIE_SPRINTER.get());
            if (sl.random.nextDouble() < 0.30) comp.add(VillagerSoldiers.ZOMBIE_BERSERKER.get());
            if (sl.random.nextDouble() < 0.30) comp.add(VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get());
            if (sl.random.nextDouble() < 0.25) comp.add(VillagerSoldiers.ZOMBIE_BANNERMAN.get());
            if (sl.random.nextDouble() < 0.25) comp.add(VillagerSoldiers.ZOMBIE_HURLER.get());
            if (sl.random.nextDouble() < 0.20) comp.add(VillagerSoldiers.ZOMBIE_CINDER.get());
            if (sl.random.nextDouble() < 0.20) comp.add(VillagerSoldiers.ZOMBIE_FROSTBITTEN.get());
            if (sl.random.nextDouble() < 0.12) comp.add(VillagerSoldiers.ZOMBIE_JUGGERNAUT.get());
        } else {
            for (int i = 0; i < 3; i++) comp.add(EntityType.PILLAGER);
            for (int i = 0; i < 2; i++) comp.add(EntityType.VINDICATOR);
            if (sl.random.nextDouble() < 0.25) comp.add(VillagerSoldiers.PILLAGER_CAPTAIN.get());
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
        VillagerSoldiers.LOGGER.info("Wild {} team spawned at {} ({} mobs)",
                undead ? "undead" : "pillager", pos, comp.size());
    }

}
