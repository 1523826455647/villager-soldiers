package com.teo.villagersoldiers.invasion;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.entity.TankEntity;
import com.teo.villagersoldiers.entity.UndeadLegion;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.world.FortressVillage;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Blood-moon invasion (four escalating waves with fortress-aware perimeter
 * spawning, Blood Moon empowerment buffs, sunburn immunity, boss bar UI,
 * straggler glowing, and strict tag-based wave tracking).
 */
public final class InvasionManager {
    private InvasionManager() {}

    public static final int TOTAL_WAVES = 4;
    public static final int REST_TICKS = 300; // 15s between waves
    public static final int MAX_SPIDER_SCOUTS = 10;

    private static final ServerBossEvent BLOOD_MOON_BAR = new ServerBossEvent(
            Component.translatable("bossbar.villagersoldiers.blood_moon_wave", 1, TOTAL_WAVES, 0),
            BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
    private static MinecraftServer bossBarServer;

    static {
        BLOOD_MOON_BAR.setDarkenScreen(true);
    }

    public static class InvasionData extends SavedData {
        boolean active;
        int centerX, centerY, centerZ;
        int challenge;
        int soldiersAtStart;
        int villagersAtStart;
        int waveIndex;          // 0..3 current wave
        int waveInitialCount;   // total spawned in current wave (for boss bar progress)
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
            d.waveInitialCount = tag.contains("WaveInitialCount", Tag.TAG_INT)
                    ? Math.max(1, tag.getInt("WaveInitialCount"))
                    : Math.max(1, d.wave.size());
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
            tag.putInt("WaveInitialCount", waveInitialCount);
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

    private static int halfSpanForSize(String sizeName) {
        return switch (sizeName) {
            case "SMALL" -> 28;
            case "MEDIUM" -> 40;
            case "LARGE" -> 52;
            default -> -1;
        };
    }

    /** If center is inside or near a generated Fortress Village, returns [halfSpan, fx, fy, fz]; else null. */
    private static int[] findNearbyFortress(ServerLevel level, BlockPos center, int extraMargin) {
        int[] best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (String entry : FortressVillage.generatedVillages(level)) {
            String[] parts = entry.split(",");
            if (parts.length != 4) continue;
            int halfSpan = halfSpanForSize(parts[0]);
            if (halfSpan < 0) continue;
            int fx, fy, fz;
            try {
                fx = Integer.parseInt(parts[1]);
                fy = Integer.parseInt(parts[2]);
                fz = Integer.parseInt(parts[3]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            double dx = fx - center.getX();
            double dz = fz - center.getZ();
            double dSq = dx * dx + dz * dz;
            double maxDist = halfSpan + extraMargin;
            if (dSq <= maxDist * maxDist && dSq < bestDistSq) {
                bestDistSq = dSq;
                best = new int[]{halfSpan, fx, fy, fz};
            }
        }
        return best;
    }

    /** Spawn ring [minDist, maxDist, isSquare] around center (strictly outside fortress walls, moat & outer chevals). */
    private static int[] resolvePerimeter(ServerLevel level, BlockPos center) {
        int[] fort = findNearbyFortress(level, center, 24);
        if (fort != null) {
            int halfSpan = fort[0];
            if (halfSpan <= 30) {
                return new int[]{halfSpan + 8, halfSpan + 16, 1};
            } else if (halfSpan <= 44) {
                return new int[]{halfSpan + 14, halfSpan + 22, 1};
            } else {
                return new int[]{halfSpan + 15, halfSpan + 23, 1};
            }
        }
        return new int[]{30, 42, 0};
    }

    /** Finds safe solid non-fluid ground along targetAngle outside the fortress/circle perimeter. */
    private static BlockPos findSafeSpawnPos(ServerLevel level, BlockPos center, double targetAngle, int[] ring) {
        int minR = ring[0], maxR = ring[1];
        boolean square = ring.length > 2 && ring[2] != 0;
        double initCos = Math.cos(targetAngle), initSin = Math.sin(targetAngle);
        double initScale = square ? 1.0 / Math.max(Math.abs(initCos), Math.abs(initSin)) : 1.0;
        int lastX = center.getX() + (int) Math.round(initCos * initScale * minR);
        int lastZ = center.getZ() + (int) Math.round(initSin * initScale * minR);
        int lastY = center.getY();
        for (int attempt = 0; attempt < 18; attempt++) {
            double jitter = attempt == 0 ? 0.0 : (level.random.nextDouble() - 0.5) * (0.25 + attempt * 0.06);
            double angle = targetAngle + jitter;
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double scale = square ? 1.0 / Math.max(Math.abs(cos), Math.abs(sin)) : 1.0;
            double dist = minR + level.random.nextDouble() * Math.max(1.0, (maxR + (attempt >= 8 ? 6 : 0)) - minR);
            int x = center.getX() + (int) Math.round(cos * scale * dist);
            int z = center.getZ() + (int) Math.round(sin * scale * dist);
            level.getChunk(x >> 4, z >> 4);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            lastX = x; lastZ = z; lastY = y;
            if (y <= level.getMinBuildHeight() + 4 || Math.abs(y - center.getY()) > 18) continue;
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.getBlockState(pos.below()).isSolid()) continue;
            if (level.getBlockState(pos.below()).is(Blocks.LAVA)) continue;
            if (!level.getFluidState(pos).isEmpty() || !level.getFluidState(pos.below()).isEmpty()) continue;
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) continue;
            if (!level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()) continue;
            return pos;
        }
        for (int attempt = 0; attempt < 12; attempt++) {
            double spread = attempt >= 6 ? Math.PI * 2.0 : Math.PI * 0.9;
            double angle = targetAngle + (level.random.nextDouble() - 0.5) * spread;
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double scale = square ? 1.0 / Math.max(Math.abs(cos), Math.abs(sin)) : 1.0;
            double dist = minR + level.random.nextDouble() * Math.max(1.0, (maxR + 6) - minR);
            int x = center.getX() + (int) Math.round(cos * scale * dist);
            int z = center.getZ() + (int) Math.round(sin * scale * dist);
            level.getChunk(x >> 4, z >> 4);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            lastX = x; lastZ = z; lastY = y;
            if (y <= level.getMinBuildHeight() + 4 || Math.abs(y - center.getY()) > 32) continue;
            BlockPos pos = new BlockPos(x, y, z);
            if (level.getBlockState(pos.below()).isSolid()
                    && !level.getBlockState(pos.below()).is(Blocks.LAVA)
                    && level.getFluidState(pos).isEmpty()
                    && level.getFluidState(pos.below()).isEmpty()) {
                return pos;
            }
        }
        return new BlockPos(lastX, Math.max(center.getY(), lastY), lastZ);
    }

    private static void empowerBloodMoon(Mob mob, int waveIndex, int challenge) {
        AttributeInstance hpAttr = mob.getAttribute(Attributes.MAX_HEALTH);
        if (hpAttr != null) {
            double scaled = Math.round(hpAttr.getBaseValue() * (1.0 + 0.15 * waveIndex + 0.15 * challenge));
            hpAttr.setBaseValue(Math.max(1.0, scaled));
            mob.setHealth(mob.getMaxHealth());
        }
        AttributeInstance dmgAttr = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (dmgAttr != null) {
            dmgAttr.setBaseValue(dmgAttr.getBaseValue() + 0.5 * waveIndex + 0.8 * challenge);
        }
        AttributeInstance spdAttr = mob.getAttribute(Attributes.MOVEMENT_SPEED);
        if (spdAttr != null) {
            double mult = 1.0 + Math.min(0.18, 0.05 * waveIndex + 0.02 * challenge);
            spdAttr.setBaseValue(spdAttr.getBaseValue() * mult);
        }
        if (waveIndex >= 2) {
            AttributeInstance kbAttr = mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) {
                kbAttr.setBaseValue(Math.min(0.85, kbAttr.getBaseValue() + 0.15 + 0.05 * challenge));
            }
        }
        AttributeInstance followAttr = mob.getAttribute(Attributes.FOLLOW_RANGE);
        if (followAttr != null) {
            followAttr.setBaseValue(Math.max(followAttr.getBaseValue(), 110.0));
        }
    }

    /** Composition of one wave, scaled by defender strength and challenge tier. */
    static List<EntityType<? extends Mob>> waveComposition(InvasionData d, int wave) {
        int defenders = Math.max(0, d.soldiersAtStart) + Math.max(0, d.villagersAtStart) / 2;
        int tier = Math.min(8, defenders / 6);
        int ch = d.challenge;
        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        switch (wave) {
            case 0 -> { // vanguard assault
                add(comp, VillagerSoldiers.ZOMBIE_SPRINTER.get(), 4 + tier / 2 + ch);
                add(comp, VillagerSoldiers.SPIDER_SCOUT.get(), Math.min(MAX_SPIDER_SCOUTS, 4 + tier / 2 + ch));
                add(comp, VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(), 2 + tier / 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_HALBERDIER.get(), 2 + tier / 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_HURLER.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BERSERKER.get(), 1 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BANNERMAN.get(), 1 + tier / 5);
            }
            case 1 -> { // iron phalanx
                add(comp, VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(), 4 + tier / 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_HALBERDIER.get(), 3 + tier / 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_BERSERKER.get(), 3 + tier / 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get(), 2 + tier / 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_HURLER.get(), 3 + tier / 3 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_BANNERMAN.get(), 1 + tier / 4 + ch / 2);
                add(comp, VillagerSoldiers.SKELETON_CROSSBOWMAN.get(), 4 + tier / 2 + ch);
                add(comp, VillagerSoldiers.WITCH_PRIEST.get(), 2 + tier / 4 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_INFANTRY.get(), 2 + tier / 3);
            }
            case 2 -> { // siege & cataclysm
                add(comp, VillagerSoldiers.ZOMBIE_JUGGERNAUT.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.CREEPER_BOMBER.get(), 3 + tier / 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_SAPPER.get(), 3 + tier / 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_CINDER.get(), 2 + tier / 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_FROSTBITTEN.get(), 2 + tier / 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get(), 3 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BERSERKER.get(), 3 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.SKELETON_RIDER.get(), 3 + tier / 2 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BANNERMAN.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.WITCH_MAGE.get(), 1 + tier / 5 + ch / 2);
            }
            default -> { // blood moon reckoning
                add(comp, VillagerSoldiers.LICH_KING.get(), 1 + (ch >= 3 ? 1 : 0));
                add(comp, VillagerSoldiers.ZOMBIE_ELITE.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_JUGGERNAUT.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(), 3 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BERSERKER.get(), 3 + tier / 2 + ch);
                add(comp, VillagerSoldiers.ZOMBIE_CINDER.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_FROSTBITTEN.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_HALBERDIER.get(), 2 + tier / 3 + ch / 2);
                add(comp, VillagerSoldiers.ZOMBIE_BANNERMAN.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.SKELETON_CROSSBOWMAN.get(), 3 + tier / 3 + ch);
                add(comp, VillagerSoldiers.SKELETON_RIDER.get(), 2 + tier / 4 + ch / 2);
                add(comp, VillagerSoldiers.WITCH_PRIEST.get(), 2 + ch / 2);
                add(comp, VillagerSoldiers.WITCH_MAGE.get(), 1 + tier / 4 + ch / 2);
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
        int[] ring = resolvePerimeter(level, center);
        int minR = ring[0], maxR = ring[1];
        List<EntityType<? extends Mob>> comp = waveComposition(d, d.waveIndex);
        d.wave.clear();
        double baseAngle = level.random.nextDouble() * Math.PI * 2;
        int mainColumnEnd = (int) Math.ceil(comp.size() * 0.6);
        for (int i = 0; i < comp.size(); i++) {
            EntityType<? extends Mob> type = comp.get(i);
            double angle;
            if (d.waveIndex == 0) {
                angle = baseAngle + i * (Math.PI * 2 / Math.max(1, comp.size()));
            } else if (d.waveIndex == 1) {
                angle = baseAngle + (i % 2 == 0 ? 0 : Math.PI)
                        + (level.random.nextDouble() - 0.5) * 0.85;
            } else if (d.waveIndex == 2) {
                if (i < mainColumnEnd) {
                    angle = baseAngle + (level.random.nextDouble() - 0.5) * 0.9;
                } else {
                    double wing = (i % 2 == 0 ? 1.25 : -1.25);
                    angle = baseAngle + wing + (level.random.nextDouble() - 0.5) * 0.5;
                }
            } else {
                if (type == VillagerSoldiers.LICH_KING.get()
                        || type == VillagerSoldiers.ZOMBIE_JUGGERNAUT.get()) {
                    angle = baseAngle + (level.random.nextDouble() - 0.5) * 0.6;
                } else {
                    int prong = i % 3;
                    angle = baseAngle + prong * (Math.PI * 2 / 3.0)
                            + (level.random.nextDouble() - 0.5) * 0.65;
                }
            }
            BlockPos pos = findSafeSpawnPos(level, center, angle, ring);
            Mob mob = type.create(level);
            if (mob == null) continue;
            double dx = center.getX() + 0.5 - (pos.getX() + 0.5);
            double dz = center.getZ() + 0.5 - (pos.getZ() + 0.5);
            float faceCenterYaw = (float) (Math.atan2(-dx, dz) * 180.0 / Math.PI);
            mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, faceCenterYaw, 0);
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()),
                    MobSpawnType.EVENT, null, null);
            mob.setPersistenceRequired();
            mob.addTag(UndeadLegion.INVASION_TAG);
            if (mob.getVehicle() instanceof Mob mount) {
                mount.setPersistenceRequired();
            }
            empowerBloodMoon(mob, d.waveIndex, d.challenge);
            level.addFreshEntity(mob);
            mob.getNavigation().moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 1.15);
            d.wave.add(mob.getUUID());
        }
        d.waveInitialCount = Math.max(1, d.wave.size());
        d.restUntil = 0;
        d.setDirty();
        VillagerSoldiers.LOGGER.info("[Invasion] Wave {}/{} spawned {} mobs at {} (ring {}-{}, ch={})",
                d.waveIndex + 1, TOTAL_WAVES, d.wave.size(), center, minR, maxR, d.challenge);
        broadcast(level.getServer(), Component.translatable(
                "message.villagersoldiers.invasion_wave", d.waveIndex + 1, TOTAL_WAVES, d.wave.size()));
        level.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE,
                4.0f, 0.8f + d.waveIndex * 0.1f);
        updateBossBar(level, d, d.wave.size());
    }

    /** Start an invasion centered on {@code center}. Returns false if one is already active. */
    public static boolean start(ServerLevel level, BlockPos center, int challenge) {
        InvasionData d = data(level);
        if (d.active) return false;
        int[] fort = findNearbyFortress(level, center, 12);
        if (fort != null) {
            center = new BlockPos(fort[1], fort[2], fort[3]);
        }
        d.soldiersAtStart = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(center).inflate(96), e -> e.isAlive()).size();
        d.villagersAtStart = level.getEntitiesOfClass(Villager.class,
                new AABB(center).inflate(96), e -> e.isAlive()).size();
        d.active = true;
        d.centerX = center.getX(); d.centerY = center.getY(); d.centerZ = center.getZ();
        d.challenge = challenge;
        d.waveIndex = 0;
        d.waveInitialCount = 1;
        d.startGameTime = level.getGameTime();
        bossBarServer = level.getServer();
        broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_start"));
        spawnWave(level, d);
        return true;
    }

    private static Set<Mob> collectActiveMobs(ServerLevel level, InvasionData d, BlockPos center) {
        Set<Mob> activeMobs = new LinkedHashSet<>();
        for (UUID u : d.wave) {
            Entity e = level.getEntity(u);
            if (e instanceof Mob m && m.isAlive()) activeMobs.add(m);
        }
        for (Mob m : level.getEntitiesOfClass(Mob.class, new AABB(center).inflate(128),
                mob -> mob.isAlive()
                        && mob.getTags().contains(UndeadLegion.INVASION_TAG)
                        && !(mob instanceof VillagerSoldierEntity)
                        && !(mob instanceof TankEntity))) {
            activeMobs.add(m);
        }
        return activeMobs;
    }

    private static void clearBossBar() {
        BLOOD_MOON_BAR.removeAllPlayers();
        bossBarServer = null;
    }

    private static void updateBossBar(ServerLevel level, InvasionData d, int aliveCount) {
        if (!d.active) {
            clearBossBar();
            return;
        }
        MinecraftServer server = level.getServer();
        if (bossBarServer != server) {
            BLOOD_MOON_BAR.removeAllPlayers();
            bossBarServer = server;
        }
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        for (ServerPlayer sp : level.players()) {
            double dSq = sp.distanceToSqr(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
            if (dSq <= 160.0 * 160.0) {
                BLOOD_MOON_BAR.addPlayer(sp);
            } else if (dSq > 176.0 * 176.0) {
                BLOOD_MOON_BAR.removePlayer(sp);
            }
        }
        for (ServerPlayer tracked : new ArrayList<>(BLOOD_MOON_BAR.getPlayers())) {
            if (tracked.level() != level) {
                BLOOD_MOON_BAR.removePlayer(tracked);
            }
        }
        if (d.restUntil > 0) {
            long ticksLeft = Math.max(0L, d.restUntil - level.getGameTime());
            long secsLeft = (ticksLeft + 19L) / 20L;
            BLOOD_MOON_BAR.setName(Component.translatable(
                    "bossbar.villagersoldiers.blood_moon_rest",
                    Math.min(TOTAL_WAVES, d.waveIndex + 2), TOTAL_WAVES, secsLeft));
            float p = 1.0f - Math.max(0.0f, Math.min(1.0f, (float) ticksLeft / REST_TICKS));
            BLOOD_MOON_BAR.setProgress(p);
        } else {
            BLOOD_MOON_BAR.setName(Component.translatable(
                    "bossbar.villagersoldiers.blood_moon_wave",
                    d.waveIndex + 1, TOTAL_WAVES, aliveCount));
            float p = Math.max(0.0f, Math.min(1.0f, (float) aliveCount / Math.max(1, d.waveInitialCount)));
            BLOOD_MOON_BAR.setProgress(p);
        }
    }

    private static void finish(ServerLevel level, InvasionData d, boolean victory) {
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        if (victory) {
            spawnReward(level, center, new ItemStack(VillagerSoldiers.UNDEAD_CORE.get(), 1 + d.challenge));
            spawnReward(level, center, new ItemStack(VillagerSoldiers.XP_CRYSTAL.get(), 3 + d.challenge * 2));
            broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_victory"));
            level.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.NEUTRAL, 4.0f, 1.2f);
        } else {
            for (Mob m : collectActiveMobs(level, d, center)) {
                m.discard();
            }
            broadcast(level.getServer(), Component.translatable("message.villagersoldiers.invasion_defeat"));
        }
        d.active = false;
        d.wave.clear();
        d.waveInitialCount = 0;
        d.restUntil = 0;
        d.setDirty();
        clearBossBar();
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
        // Blood-moon night: invasion begins with automatic escalation per cycle.
        if (day % 7 == 0 && day > 0 && tod >= 12800 && tod < 22500
                && d.lastInvasionDay != day && !d.active) {
            BlockPos center = findVillageCenter(level);
            if (center != null) {
                d.lastInvasionDay = day;
                d.setDirty();
                int autoChallenge = Math.min(5, (int) (day / 7) - 1);
                start(level, center, autoChallenge);
            }
        }

        if (!d.active) {
            if (!BLOOD_MOON_BAR.getPlayers().isEmpty()) clearBossBar();
            return;
        }
        long elapsed = level.getGameTime() - d.startGameTime;
        BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
        int soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(center).inflate(96), e -> e.isAlive()).size();
        if (d.soldiersAtStart > 0 && soldiers == 0 && elapsed > 200) {
            finish(level, d, false);
            return;
        }
        if (elapsed > 24000) { // 20 min timeout: legion retreats, no reward
            finish(level, d, false);
            return;
        }

        if (d.restUntil > 0) { // resting between waves
            updateBossBar(level, d, 0);
            if (level.getGameTime() >= d.restUntil) {
                d.waveIndex++;
                spawnWave(level, d);
            }
            return;
        }

        Set<Mob> activeMobs = collectActiveMobs(level, d, center);
        int alive = activeMobs.size();
        updateBossBar(level, d, alive);
        if (alive > 0) {
            int[] ring = null;
            for (Mob m : activeMobs) {
                // Rescue mobs trapped deep underground or drifted too far away
                double dSq = m.distanceToSqr(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
                if (m.getY() < center.getY() - 26 || dSq > 135.0 * 135.0) {
                    if (ring == null) ring = resolvePerimeter(level, center);
                    BlockPos rescued = findSafeSpawnPos(level, center,
                            level.random.nextDouble() * Math.PI * 2, ring);
                    m.moveTo(rescued.getX() + 0.5, rescued.getY(), rescued.getZ() + 0.5, m.getYRot(), m.getXRot());
                    if (m.getVehicle() instanceof Mob mount) {
                        mount.moveTo(rescued.getX() + 0.5, rescued.getY(), rescued.getZ() + 0.5, mount.getYRot(), mount.getXRot());
                    }
                    m.getNavigation().moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 1.15);
                }
                // Relentless march toward defenders or village center
                if (m.getTarget() == null || !m.getTarget().isAlive()) {
                    List<VillagerSoldierEntity> nearSoldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                            m.getBoundingBox().inflate(110), e -> e.isAlive());
                    if (!nearSoldiers.isEmpty()) {
                        nearSoldiers.sort(Comparator.comparingDouble(m::distanceToSqr));
                        m.setTarget(nearSoldiers.get(0));
                    } else {
                        List<Villager> nearVillagers = level.getEntitiesOfClass(Villager.class,
                                m.getBoundingBox().inflate(110), e -> e.isAlive());
                        if (!nearVillagers.isEmpty()) {
                            nearVillagers.sort(Comparator.comparingDouble(m::distanceToSqr));
                            m.setTarget(nearVillagers.get(0));
                        } else {
                            Player p = level.getNearestPlayer(m, 110.0);
                            if (p != null && !p.isCreative() && !p.isSpectator()) {
                                m.setTarget(p);
                            }
                        }
                    }
                    if (m.getTarget() == null || dSq > 14.0 * 14.0) {
                        m.getNavigation().moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 1.15);
                    }
                }
                // Highlight last 3 stragglers so waves are always easy to finish
                if (alive <= 3) {
                    m.addEffect(new MobEffectInstance(MobEffects.GLOWING, 60, 0, false, false));
                }
            }
            return;
        }
        // Wave cleared.
        if (d.waveIndex >= TOTAL_WAVES - 1) {
            finish(level, d, true);
        } else {
            d.restUntil = level.getGameTime() + REST_TICKS;
            d.wave.clear();
            d.setDirty();
            broadcast(server, Component.translatable("message.villagersoldiers.invasion_rest",
                    d.waveIndex + 1, REST_TICKS / 20));
            updateBossBar(level, d, 0);
        }
    }

    private static BlockPos findVillageCenter(ServerLevel level) {
        List<ServerPlayer> players = level.players().stream()
                .filter(p -> p.isAlive() && !p.isSpectator()).toList();
        if (players.isEmpty()) {
            players = level.players().stream().filter(Entity::isAlive).toList();
        }
        if (!players.isEmpty()) {
            // Priority 1: nearest generated Fortress Village within 160 blocks of any online player
            BlockPos bestFort = null;
            double bestFortSq = 160.0 * 160.0;
            for (String entry : FortressVillage.generatedVillages(level)) {
                String[] parts = entry.split(",");
                if (parts.length != 4) continue;
                int fx, fy, fz;
                try {
                    fx = Integer.parseInt(parts[1]);
                    fy = Integer.parseInt(parts[2]);
                    fz = Integer.parseInt(parts[3]);
                } catch (NumberFormatException ignored) {
                    continue;
                }
                for (ServerPlayer p : players) {
                    double dx = fx - p.getX(), dz = fz - p.getZ();
                    double dSq = dx * dx + dz * dz;
                    if (dSq <= bestFortSq) {
                        bestFortSq = dSq;
                        bestFort = new BlockPos(fx, fy, fz);
                    }
                }
            }
            if (bestFort != null) return bestFort;

            // Priority 2: centroid of soldiers near the closest alive soldier within 128 blocks of a player
            VillagerSoldierEntity bestSoldier = null;
            double bestSoldierSq = 128.0 * 128.0;
            for (ServerPlayer p : players) {
                for (VillagerSoldierEntity s : level.getEntitiesOfClass(VillagerSoldierEntity.class,
                        p.getBoundingBox().inflate(128.0), e -> e.isAlive())) {
                    double dSq = s.distanceToSqr(p);
                    if (dSq <= bestSoldierSq) {
                        bestSoldierSq = dSq;
                        bestSoldier = s;
                    }
                }
            }
            if (bestSoldier != null) {
                List<VillagerSoldierEntity> group = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                        bestSoldier.getBoundingBox().inflate(64.0), e -> e.isAlive());
                if (!group.isEmpty()) {
                    double sx = 0, sy = 0, sz = 0;
                    for (VillagerSoldierEntity s : group) {
                        sx += s.getX(); sy += s.getY(); sz += s.getZ();
                    }
                    return BlockPos.containing(sx / group.size(), sy / group.size(), sz / group.size());
                }
                return bestSoldier.getGuardPos();
            }

            // Priority 3: closest villager within 128 blocks of a player
            Villager bestVillager = null;
            double bestVillagerSq = 128.0 * 128.0;
            for (ServerPlayer p : players) {
                for (Villager v : level.getEntitiesOfClass(Villager.class,
                        p.getBoundingBox().inflate(128.0), e -> e.isAlive())) {
                    double dSq = v.distanceToSqr(p);
                    if (dSq <= bestVillagerSq) {
                        bestVillagerSq = dSq;
                        bestVillager = v;
                    }
                }
            }
            if (bestVillager != null) return bestVillager.blockPosition();

            // Priority 4: first online player
            return players.get(0).blockPosition();
        }

        // Priority 5: no players online (e.g. headless tests)
        for (Entity e : level.getAllEntities()) {
            if (e instanceof VillagerSoldierEntity soldier && soldier.isAlive())
                return soldier.getGuardPos();
        }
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
                    BlockPos center = new BlockPos(d.centerX, d.centerY, d.centerZ);
                    int aliveFinal = d.active ? collectActiveMobs(level, d, center).size() : 0;
                    long restLeft = d.restUntil > 0
                            ? Math.max(0, (d.restUntil - level.getGameTime()) / 20) : 0;
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "invasion active=" + d.active + " wave=" + (d.waveIndex + 1) + "/" + TOTAL_WAVES
                                    + " wave_alive=" + aliveFinal + " wave_total=" + d.waveInitialCount
                                    + " rest_seconds_left=" + restLeft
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
