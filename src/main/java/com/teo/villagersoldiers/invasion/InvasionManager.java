package com.teo.villagersoldiers.invasion;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Blood-moon invasion (v2.2: four waves).
 * Wave 1 scout: spider scouts (capped at 8) + a few infantry.
 * Wave 2 main: infantry + crossbowmen + witch priest, two-pronged.
 * Wave 3 siege: creeper bombers + skeleton riders + infantry escort.
 * Wave 4 decisive: lich king boss + zombie elite(s) leading a mixed legion.
 * 30s rest between waves for eating / resupplying from the supply crate.
 * Scale grows with soldier + villager count and challenge level.
 * Victory: all four waves dead -> undead core + xp crystals.
 * Defeat: defending soldiers wiped out (or 20 min timeout) -> legion retreats.
 */
public final class InvasionManager {
    private InvasionManager() {}

    public static final int TOTAL_WAVES = 4;
    public static final int REST_TICKS = 600; // 30s between waves
    public static final int MAX_SPIDER_SCOUTS = 8;

    public static class InvasionData extends SavedData {
        boolean active;
        int centerX, centerY, centerZ;
        int challenge;
        int soldiersAtStart;
        int villagersAtStart;
        int waveIndex;          // 0..3 current wave
        long restUntil;         // game time when next wave spawns (0 = fighting)
        long startGameTime;
        long lastInvasionDay = -1;
        long warnedDay = -1;
        public int challengeCount;
        final List<UUID> wave = new ArrayList<>();

        static InvasionData load(CompoundTag tag) {
            InvasionData d = new InvasionData();
            d.active = tag.getBoolean("Active");
            d.centerX = tag.getInt("CX"); d.centerY = tag.getInt("CY"); d.centerZ = tag.getInt("CZ");
            d.challenge = tag.getInt("Challenge");
            d.soldiersAtStart = tag.getInt("SoldiersAtStart");
            d.villagersAtStart = tag.getInt("VillagersAtStart");
            d.waveIndex = tag.getInt("WaveIndex");
            d.restUntil = tag.getLong("RestUntil");
            d.startGameTime = tag.getLong("StartGameTime");
            d.lastInvasionDay = tag.getLong("LastDay");
            d.warnedDay = tag.getLong("WarnedDay");
            d.challengeCount = tag.getInt("ChallengeCount");
            ListTag list = tag.getList("Wave", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                try { d.wave.add(UUID.fromString(list.getString(i))); } catch (Exception ignored) {}
            }
            return d;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            tag.putBoolean("Active", active);
            tag.putInt("CX", centerX); tag.putInt("CY", centerY); tag.putInt("CZ", centerZ);
            tag.putInt("Challenge", challenge);
            tag.putInt("SoldiersAtStart", soldiersAtStart);
            tag.putInt("VillagersAtStart", villagersAtStart);
            tag.putInt("WaveIndex", waveIndex);
            tag.putLong("RestUntil", restUntil);
            tag.putLong("StartGameTime", startGameTime);
            tag.putLong("LastDay", lastInvasionDay);
            tag.putLong("WarnedDay", warnedDay);
            tag.putInt("ChallengeCount", challengeCount);
            ListTag list = new ListTag();
            for (UUID u : wave) list.add(StringTag.valueOf(u.toString()));
            tag.put("Wave", list);
            return tag;
        }
    }

    public static InvasionData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                InvasionData::load, InvasionData::new, "villagersoldiers_invasion");
    }

    public static boolean isActive(ServerLevel level) {
        return data(level).active;
    }

    private static void broadcast(MinecraftServer server, Component msg) {
        server.getPlayerList().broadcastSystemMessage(msg, false);
    }

    /** Composition of one wave, scaled by prosperity (soldiers+villagers) and challenge. */
    static List<EntityType<? extends Mob>> waveComposition(InvasionData d, int wave) {
        int extra = Math.max(0, (d.soldiersAtStart + d.villagersAtStart - 7) / 3);
        int ch = d.challenge;
        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        switch (wave) {
            case 0 -> { // scout
                int spiders = Math.min(MAX_SPIDER_SCOUTS, 4 + extra / 2 + ch);
                add(comp, VillagerSoldiers.SPIDER_SCOUT.get(), spiders);
                add(comp, VillagerSoldiers.ZOMBIE_SPRINTER.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_INFANTRY.get(), 2 + ch);
            }
            case 1 -> { // main, two-pronged
                add(comp, VillagerSoldiers.ZOMBIE_INFANTRY.get(), 4 + extra + ch);
                add(comp, VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_HALBERDIER.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BANNERMAN.get(), 1);
                add(comp, VillagerSoldiers.ZOMBIE_HURLER.get(), 1 + ch / 2);
                add(comp, VillagerSoldiers.SKELETON_CROSSBOWMAN.get(), 3 + ch);
                add(comp, VillagerSoldiers.WITCH_PRIEST.get(), 1 + ch / 2);
            }
            case 2 -> { // siege
                add(comp, VillagerSoldiers.CREEPER_BOMBER.get(), 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_SAPPER.get(), 2 + ch); // v2.8 sappers bash works
                add(comp, VillagerSoldiers.ZOMBIE_JUGGERNAUT.get(), 1 + ch / 3);
                add(comp, VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BERSERKER.get(), 1 + ch / 2);
                add(comp, VillagerSoldiers.SKELETON_RIDER.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_INFANTRY.get(), 2 + extra / 2 + ch);
            }
            default -> { // decisive: lich king + zombie elite lead the legion
                add(comp, VillagerSoldiers.LICH_KING.get(), 1);
                add(comp, VillagerSoldiers.ZOMBIE_ELITE.get(), 1 + ch / 3);
                add(comp, VillagerSoldiers.ZOMBIE_JUGGERNAUT.get(), 1);
                add(comp, VillagerSoldiers.ZOMBIE_BANNERMAN.get(), 1);
                add(comp, VillagerSoldiers.ZOMBIE_BERSERKER.get(), 1 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_CINDER.get(), 1 + ch / 3);
                add(comp, VillagerSoldiers.ZOMBIE_FROSTBITTEN.get(), 1 + ch / 3);
                add(comp, VillagerSoldiers.ZOMBIE_INFANTRY.get(), 2 + extra + ch);
                if (ch >= 1) add(comp, VillagerSoldiers.SKELETON_CROSSBOWMAN.get(), ch);
                if (ch >= 1) add(comp, VillagerSoldiers.SKELETON_RIDER.get(), ch / 2);
                add(comp, VillagerSoldiers.SPIDER_SCOUT.get(),
                        Math.min(MAX_SPIDER_SCOUTS, 2 + ch));
                add(comp, VillagerSoldiers.WITCH_MAGE.get(), 1); // v2.8 golem summoner
            }
        }
        return comp;
    }

    private static void add(List<EntityType<? extends Mob>> comp,
                            EntityType<? extends Mob> type, int count) {
        for (int i = 0; i < count; i++) comp.add(type);
    }

    private static void spawnWave(ServerLevel level, InvasionData d) {
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        List<EntityType<? extends Mob>> comp = waveComposition(d, d.waveIndex);
        d.wave.clear();
        double baseAngle = level.random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < comp.size(); i++) {
            double angle;
            if (d.waveIndex == 0) {
                angle = baseAngle + i * (Math.PI * 2 / Math.max(1, comp.size())); // all around
            } else if (d.waveIndex == 2) {
                angle = baseAngle + (level.random.nextDouble() - 0.5) * 0.8; // siege column
            } else {
                angle = baseAngle + (i % 2 == 0 ? 0 : Math.PI)
                        + (level.random.nextDouble() - 0.5) * 0.9; // two-pronged
            }
            double radius = 28 + level.random.nextDouble() * 8;
            int x = center.getX() + (int) Math.round(Math.cos(angle) * radius);
            int z = center.getZ() + (int) Math.round(Math.sin(angle) * radius);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            Mob mob = comp.get(i).create(level);
            if (mob == null) continue;
            mob.moveTo(x + 0.5, y, z + 0.5, level.random.nextFloat() * 360, 0);
            mob.setPersistenceRequired();
            level.addFreshEntity(mob);
            d.wave.add(mob.getUUID());
        }
        d.restUntil = 0;
        d.setDirty();
        broadcast(level.getServer(), Component.translatable(
                "message.villagersoldiers.invasion_wave", d.waveIndex + 1, TOTAL_WAVES, comp.size()));
        level.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE,
                4.0f, 0.8f + d.waveIndex * 0.1f);
    }

    /** Start an invasion centered on {@code center}. Returns false if one is already active. */
    public static boolean start(ServerLevel level, BlockPos center, int challenge) {
        InvasionData d = data(level);
        if (d.active) return false;
        d.soldiersAtStart = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(center).inflate(80), e -> e.isAlive()).size();
        d.villagersAtStart = level.getEntitiesOfClass(Villager.class,
                new AABB(center).inflate(80), e -> e.isAlive()).size();
        d.active = true;
        d.centerX = center.getX(); d.centerY = center.getY(); d.centerZ = center.getZ();
        d.challenge = challenge;
        d.waveIndex = 0;
        d.startGameTime = level.getGameTime();
        broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_start"));
        spawnWave(level, d);
        return true;
    }

    private static void finish(ServerLevel level, InvasionData d, boolean victory) {
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        if (victory) {
            spawnReward(level, center, new ItemStack(VillagerSoldiers.UNDEAD_CORE.get(), 1 + d.challenge));
            spawnReward(level, center, new ItemStack(VillagerSoldiers.XP_CRYSTAL.get(), 2 + d.challenge * 2));
            broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_victory"));
            level.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.NEUTRAL, 4.0f, 1.2f);
        } else {
            for (UUID u : d.wave) {
                Entity e = level.getEntity(u);
                if (e != null && e.isAlive()) e.discard(); // legion retreats
            }
            broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_defeat"));
        }
        d.active = false;
        d.wave.clear();
        d.restUntil = 0;
        d.setDirty();
    }

    private static void spawnReward(ServerLevel level, BlockPos center, ItemStack stack) {
        ItemEntity item = new ItemEntity(level, center.getX() + 0.5, center.getY() + 1.0,
                center.getZ() + 0.5, stack);
        item.setDefaultPickUpDelay();
        level.addFreshEntity(item);
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        if (level.getGameTime() % 20 != 0) return;
        InvasionData d = data(level);
        long dayTime = level.getDayTime();
        long day = dayTime / 24000L;
        long tod = dayTime % 24000L;

        // Warning the day before a blood moon (every 7th day).
        if ((day + 1) % 7 == 0 && tod < 12000 && d.warnedDay != day && !d.active) {
            d.warnedDay = day;
            d.setDirty();
            broadcast(server, Component.translatable("message.villagersoldiers.blood_moon_warning"));
        }
        // Blood-moon night: invasion begins.
        if (day % 7 == 0 && day > 0 && tod >= 13000 && tod < 20000
                && d.lastInvasionDay != day && !d.active) {
            BlockPos center = findVillageCenter(level);
            if (center != null) {
                d.lastInvasionDay = day;
                d.setDirty();
                start(level, center, 0);
            }
        }

        if (!d.active) return;
        long elapsed = level.getGameTime() - d.startGameTime;
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        int soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(center).inflate(80), e -> e.isAlive()).size();
        if (d.soldiersAtStart > 0 && soldiers == 0 && elapsed > 200) {
            finish(level, d, false);
            return;
        }
        if (elapsed > 24000) { // 20 min timeout: legion retreats, no reward
            finish(level, d, false);
            return;
        }

        if (d.restUntil > 0) { // resting between waves
            if (level.getGameTime() >= d.restUntil) {
                d.waveIndex++;
                spawnWave(level, d);
            }
            return;
        }

        int alive = 0;
        for (UUID u : d.wave) {
            Entity e = level.getEntity(u);
            if (e != null && e.isAlive()) alive++;
        }
        // Summons (zombie elite / lich king reinforcements) also hold the wave.
        if (alive == 0) {
            alive = level.getEntitiesOfClass(Mob.class, new AABB(center).inflate(96),
                    m -> m.isAlive() && m.getType().getDescriptionId()
                            .startsWith("entity.villagersoldiers.")
                            && !(m instanceof VillagerSoldierEntity)).size();
        }
        if (alive > 0) return;
        // Wave cleared.
        if (d.waveIndex >= TOTAL_WAVES - 1) {
            finish(level, d, true);
        } else {
            d.restUntil = level.getGameTime() + REST_TICKS;
            d.wave.clear();
            d.setDirty();
            broadcast(server, Component.translatable("message.villagersoldiers.invasion_rest",
                    d.waveIndex + 1, REST_TICKS / 20));
        }
    }

    private static BlockPos findVillageCenter(ServerLevel level) {
        for (Entity e : level.getAllEntities()) {
            if (e instanceof VillagerSoldierEntity soldier && soldier.isAlive())
                return soldier.getGuardPos();
        }
        if (!level.players().isEmpty()) return level.players().get(0).blockPosition();
        return null;
    }

    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("undeadinvasion")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("start")
                        .executes(ctx -> startCmd(ctx.getSource(), 0))
                        .then(Commands.argument("challenge", IntegerArgumentType.integer(0, 10))
                                .executes(ctx -> startCmd(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "challenge")))))
                .then(Commands.literal("status").executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    InvasionData d = data(level);
                    int alive = 0;
                    for (UUID u : d.wave) {
                        Entity e = level.getEntity(u);
                        if (e != null && e.isAlive()) alive++;
                    }
                    int aliveFinal = alive;
                    long restLeft = d.restUntil > 0
                            ? Math.max(0, (d.restUntil - level.getGameTime()) / 20) : 0;
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "invasion active=" + d.active + " wave=" + (d.waveIndex + 1) + "/" + TOTAL_WAVES
                                    + " wave_alive=" + aliveFinal + " rest_seconds_left=" + restLeft
                                    + " challenge=" + d.challenge
                                    + " center=" + d.centerX + "," + d.centerY + "," + d.centerZ), false);
                    return 1;
                }))
                .then(Commands.literal("stop").executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    InvasionData d = data(level);
                    if (d.active) finish(level, d, false);
                    return 1;
                })));
    }

    private static int startCmd(CommandSourceStack source, int challenge) {
        ServerLevel level = source.getLevel();
        Vec3 pos = source.getPosition();
        BlockPos center = BlockPos.containing(pos);
        boolean ok = start(level, center, challenge);
        source.sendSuccess(() -> Component.literal(ok
                ? "undead invasion started at " + center.toShortString()
                : "an invasion is already active"), true);
        return ok ? 1 : 0;
    }
}
