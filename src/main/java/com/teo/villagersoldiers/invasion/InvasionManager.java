package com.teo.villagersoldiers.invasion;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.entity.UndeadLegion;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Blood-moon invasion framework (v2.0 phase 1, single wave).
 * Every 7th game day at night the undead legion marches on the village;
 * warning is broadcast the day before. Also triggerable by war banner item
 * or /undeadinvasion command. Victory: whole wave dead -> undead core +
 * xp crystals. Defeat: defending soldiers wiped out -> legion retreats.
 */
public final class InvasionManager {
    private InvasionManager() {}

    public static class InvasionData extends SavedData {
        boolean active;
        int centerX, centerY, centerZ;
        int challenge;
        int soldiersAtStart;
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

    private static void broadcast(MinecraftServer server, Component msg) {
        server.getPlayerList().broadcastSystemMessage(msg, false);
    }

    /** Start an invasion centered on {@code center}. Returns false if one is already active. */
    public static boolean start(ServerLevel level, BlockPos center, int challenge) {
        InvasionData d = data(level);
        if (d.active) return false;
        int soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new net.minecraft.world.phys.AABB(center).inflate(80), e -> e.isAlive()).size();
        int villagers = level.getEntitiesOfClass(Villager.class,
                new net.minecraft.world.phys.AABB(center).inflate(80), e -> e.isAlive()).size();
        // Prosperity scaling + challenge scaling on top of the base wave.
        int infantry = 8 + Math.max(0, (soldiers + villagers - 7) / 3) + challenge * 2;
        int crossbow = 4 + challenge;
        int priests = 1 + challenge / 2;

        d.active = true;
        d.centerX = center.getX(); d.centerY = center.getY(); d.centerZ = center.getZ();
        d.challenge = challenge;
        d.soldiersAtStart = soldiers;
        d.startGameTime = level.getGameTime();
        d.wave.clear();

        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        for (int i = 0; i < infantry; i++) comp.add(VillagerSoldiers.ZOMBIE_INFANTRY.get());
        for (int i = 0; i < crossbow; i++) comp.add(VillagerSoldiers.SKELETON_CROSSBOWMAN.get());
        for (int i = 0; i < priests; i++) comp.add(VillagerSoldiers.WITCH_PRIEST.get());

        // Two-pronged approach: half the wave from one side, half from the opposite.
        double baseAngle = level.random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < comp.size(); i++) {
            double angle = baseAngle + (i % 2 == 0 ? 0 : Math.PI)
                    + (level.random.nextDouble() - 0.5) * 0.9;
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
        d.setDirty();
        broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_start",
                comp.size()));
        level.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 4.0f, 0.8f);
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
        int alive = 0;
        for (UUID u : d.wave) {
            Entity e = level.getEntity(u);
            if (e != null && e.isAlive()) alive++;
        }
        if (alive == 0) {
            finish(level, d, true);
            return;
        }
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        int soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new net.minecraft.world.phys.AABB(center).inflate(80), e -> e.isAlive()).size();
        if (d.soldiersAtStart > 0 && soldiers == 0 && elapsed > 200) {
            finish(level, d, false);
        } else if (elapsed > 12000) { // 10 min timeout: legion retreats, no reward
            finish(level, d, false);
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
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "invasion active=" + d.active + " wave_alive=" + aliveFinal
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
