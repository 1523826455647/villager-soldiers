package com.teo.villagersoldiers.world;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.block.ArrowSlitBlock;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
import com.teo.villagersoldiers.block.FortressGateBlock;
import com.teo.villagersoldiers.block.FortressLampBlock;
import com.teo.villagersoldiers.block.SupplyCrateBlockEntity;
import com.teo.villagersoldiers.block.WatchtowerBeaconBlock;
import com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.TickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.Set;

/**
 * Villager-faction Watchtower (11x11 tower + 15x15 courtyard, 22 blocks tall):
 * - Spawns naturally in wilderness (CELL=224, 55% roll) and as companion
 *   outposts around MEDIUM (1 NE) and LARGE (2 NE/SW) Fortress Villages.
 * - Houses 5 balanced garrison soldiers (Captain w/ hook rod, Soldier, Archer,
 *   Crossbowman, Healer), 54-slot supply crate, 2F barracks/barrel/reserve chest,
 *   2 armor stands, preloaded 3F ArrowTower (384 arrows), and rooftop
 *   WatchtowerBeaconBlock early-warning system.
 */
public final class WatchtowerStructure {
    private WatchtowerStructure() {}

    private static final int CELL = 224;
    private static final int TOWER_HALF = 8; // outer cheval ring

    public static final class State extends SavedData {
        final Set<String> processedCells = new HashSet<>();
        final List<String> towers = new ArrayList<>(); // TYPE,x,y,z,name

        static State load(CompoundTag tag) {
            State s = new State();
            for (Tag t : tag.getList("cells", Tag.TAG_STRING)) s.processedCells.add(t.getAsString());
            for (Tag t : tag.getList("towers", Tag.TAG_STRING)) s.towers.add(t.getAsString());
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            ListTag cells = new ListTag(), list = new ListTag();
            processedCells.forEach(c -> cells.add(StringTag.valueOf(c)));
            towers.forEach(v -> list.add(StringTag.valueOf(v)));
            tag.put("cells", cells);
            tag.put("towers", list);
            return tag;
        }

        static State get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage()
                    .computeIfAbsent(State::load, State::new, "villagersoldiers_watchtower");
        }
    }

    private record Placement(BlockPos pos, BlockState state) {}
    private record PendingCompanion(ServerLevel level, int x, int z, BlockPos fortCenter, String name) {}

    private static final class Job {
        final ServerLevel level;
        final BlockPos center;
        final int baseY;
        final long seed;
        final String type;
        final String name;
        final @Nullable BlockPos linkedFortress;
        final Queue<Placement> queue = new ArrayDeque<>();
        final List<BlockPos> forced = new ArrayList<>();
        BlockPos supplyPos, barrelPos, chestPos, barracksPos, arrowTowerPos, beaconPos;
        int minLight = -1;

        Job(ServerLevel level, BlockPos center, int baseY, long seed,
            String type, String name, @Nullable BlockPos linkedFortress) {
            this.level = level;
            this.center = center;
            this.baseY = baseY;
            this.seed = seed;
            this.type = type;
            this.name = name;
            this.linkedFortress = linkedFortress;
        }
    }

    private static Job active;
    private static final Queue<PendingCompanion> PENDING = new ArrayDeque<>();
    private static int tickCounter;

    public static void resetRuntime() {
        active = null;
        PENDING.clear();
        tickCounter = 0;
        WatchtowerBeaconBlockEntity.clearRuntime();
    }

    public static List<String> generatedTowers(ServerLevel level) {
        return new ArrayList<>(State.get(level).towers);
    }

    /** Queues companion outposts outside MEDIUM (1 NE) and LARGE (2 NE/SW) Fortress Villages. */
    public static void queueCompanionOutposts(ServerLevel level, FortressVillage.Size size, BlockPos fortCenter) {
        if (size == FortressVillage.Size.MEDIUM) {
            PENDING.add(new PendingCompanion(level, fortCenter.getX() + 74, fortCenter.getZ() - 74,
                    fortCenter, "NE Outpost"));
        } else if (size == FortressVillage.Size.LARGE) {
            PENDING.add(new PendingCompanion(level, fortCenter.getX() + 80, fortCenter.getZ() - 80,
                    fortCenter, "NE Outpost"));
            PENDING.add(new PendingCompanion(level, fortCenter.getX() - 80, fortCenter.getZ() + 80,
                    fortCenter, "SW Outpost"));
        }
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (active != null) {
            if (active.level.getServer() != server || !server.isRunning()) {
                active = null;
            } else {
                try {
                    stepJob();
                } catch (Throwable t) {
                    VillagerSoldiers.LOGGER.error("[Watchtower] stepJob failed", t);
                    for (BlockPos chunk : active.forced) {
                        active.level.setChunkForced(chunk.getX(), chunk.getZ(), false);
                    }
                    active = null;
                }
                return;
            }
        }
        if (!PENDING.isEmpty()) {
            PendingCompanion p = PENDING.poll();
            if (p != null && p.level.getServer() == server && server.isRunning()) {
                State st = State.get(p.level);
                if (!tooCloseToTower(st, p.x, p.z, 40.0)) {
                    ensureFootprintLoaded(p.level, p.x, p.z, 12);
                    int baseY = suitableBaseY(p.level, p.x, p.z, true);
                    if (baseY > p.level.getMinBuildHeight() + 5) {
                        startBuild(p.level, p.x, p.z, baseY, "OUTPOST", p.name, p.fortCenter);
                    }
                }
                return;
            }
        }
        if (++tickCounter % 40 != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            if (tryNatural((ServerLevel) player.level(), player.blockPosition())) return;
        }
    }

    private static String noiseBiomeAt(ServerLevel level, int x, int z) {
        return level.getUncachedNoiseBiome(x >> 2, 20, z >> 2)
                .unwrapKey().map(k -> k.location().getPath()).orElse("");
    }

    private record Candidate(int cellX, int cellZ, int x, int z) {}

    private static @Nullable Candidate candidate(ServerLevel level, int cellX, int cellZ) {
        long h = level.getSeed() ^ (cellX * 2654435761L) ^ (cellZ * 1597334677L) ^ 0x5754544F574552L;
        Random rnd = new Random(h);
        if (rnd.nextDouble() > 0.55) return null;
        BlockPos spawn = level.getSharedSpawnPos();
        for (int attempt = 0; attempt < 5; attempt++) {
            int sx = cellX * CELL + 32 + rnd.nextInt(CELL - 64);
            int sz = cellZ * CELL + 32 + rnd.nextInt(CELL - 64);
            if (Math.hypot(sx - spawn.getX(), sz - spawn.getZ()) < 96.0) continue;
            if (!FortressVillage.isSuitableBiome(noiseBiomeAt(level, sx, sz))) continue;
            return new Candidate(cellX, cellZ, sx, sz);
        }
        return null;
    }

    private static boolean tooCloseToTower(State state, int x, int z, double minDist) {
        double minSq = minDist * minDist;
        for (String entry : state.towers) {
            String[] parts = entry.split(",");
            if (parts.length < 4) continue;
            double dx = Integer.parseInt(parts[1]) - x;
            double dz = Integer.parseInt(parts[3]) - z;
            if (dx * dx + dz * dz < minSq) return true;
        }
        return false;
    }

    private static boolean tooCloseToFortress(ServerLevel level, int x, int z, double minDist) {
        double minSq = minDist * minDist;
        for (String entry : FortressVillage.generatedVillages(level)) {
            String[] parts = entry.split(",");
            if (parts.length < 4) continue;
            double dx = Integer.parseInt(parts[1]) - x;
            double dz = Integer.parseInt(parts[3]) - z;
            if (dx * dx + dz * dz < minSq) return true;
        }
        return false;
    }

    private static void ensureFootprintLoaded(ServerLevel level, int cx, int cz, int r) {
        for (int x = (cx - r) >> 4; x <= (cx + r) >> 4; x++) {
            for (int z = (cz - r) >> 4; z <= (cz + r) >> 4; z++) {
                level.getChunk(x, z);
            }
        }
    }

    private static int suitableBaseY(ServerLevel level, int cx, int cz, boolean relaxed) {
        int[] samples = new int[25];
        int idx = 0;
        for (int dx = -8; dx <= 8; dx += 4) {
            for (int dz = -8; dz <= 8; dz += 4) {
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx + dx, cz + dz);
                if (y <= level.getMinBuildHeight() + 4) return Integer.MIN_VALUE;
                samples[idx++] = y;
            }
        }
        Arrays.sort(samples);
        int p10 = samples[2];
        int p50 = samples[12];
        int p90 = samples[22];
        if (!relaxed && p90 - p10 > 8) return Integer.MIN_VALUE;
        return p50 - 1;
    }

    private static boolean tryNatural(ServerLevel level, BlockPos near) {
        State state = State.get(level);
        int pcx = Math.floorDiv(near.getX(), CELL);
        int pcz = Math.floorDiv(near.getZ(), CELL);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int cx = pcx + dx, cz = pcz + dz;
                String key = cx + "," + cz;
                if (state.processedCells.contains(key)) continue;
                Candidate c = candidate(level, cx, cz);
                if (c == null) {
                    state.processedCells.add(key);
                    state.setDirty();
                    continue;
                }
                if (Math.hypot(c.x - near.getX(), c.z - near.getZ()) > 112.0) continue;
                state.processedCells.add(key);
                state.setDirty();
                if (tooCloseToTower(state, c.x, c.z, 140.0) || tooCloseToFortress(level, c.x, c.z, 90.0)) continue;
                ensureFootprintLoaded(level, c.x, c.z, 12);
                int baseY = suitableBaseY(level, c.x, c.z, false);
                if (baseY <= level.getMinBuildHeight() + 5) continue;
                String name = "Watchtower (" + c.x + "," + c.z + ")";
                startBuild(level, c.x, c.z, baseY, "WILD", name, null);
                return true;
            }
        }
        return false;
    }

    public static void startBuild(ServerLevel level, int cx, int cz, int baseY,
                                  String type, String name, @Nullable BlockPos linkedFortress) {
        if (active != null) {
            Job prev = active;
            active = null;
            while (!prev.queue.isEmpty()) {
                Placement p = prev.queue.poll();
                prev.level.setBlock(p.pos, p.state, 2);
            }
            finish(prev);
            for (BlockPos chunk : prev.forced) {
                prev.level.setChunkForced(chunk.getX(), chunk.getZ(), false);
            }
        }
        long seed = level.getSeed() ^ (cx * 341873128712L) ^ (cz * 132897987541L) ^ 0x424541434F4EL;
        Job job = new Job(level, new BlockPos(cx, baseY + 1, cz), baseY, seed, type, name, linkedFortress);
        for (int x = (cx - 14) >> 4; x <= (cx + 14) >> 4; x++) {
            for (int z = (cz - 14) >> 4; z <= (cz + 14) >> 4; z++) {
                level.setChunkForced(x, z, true);
                job.forced.add(new BlockPos(x, 0, z));
            }
        }
        new Builder(job).build();
        active = job;
        VillagerSoldiers.LOGGER.info("[Watchtower] generating {} '{}' at {} ({} placements, minLight={})",
                type, name, job.center.toShortString(), job.queue.size(), job.minLight);
    }

    private static void stepJob() {
        Job job = active;
        int budget = 3500;
        while (budget-- > 0 && !job.queue.isEmpty()) {
            Placement p = job.queue.poll();
            job.level.setBlock(p.pos, p.state, 2);
        }
        if (!job.queue.isEmpty()) return;
        active = null;
        finish(job);
        for (BlockPos chunk : job.forced) {
            job.level.setChunkForced(chunk.getX(), chunk.getZ(), false);
        }
    }

    private static void finish(Job job) {
        ServerLevel level = job.level;
        Random rnd = new Random(job.seed);

        // 1F Supply Crate (54-slot military stock)
        if (job.supplyPos != null && level.getBlockEntity(job.supplyPos) instanceof SupplyCrateBlockEntity crate) {
            crate.setItem(0, new ItemStack(Items.BREAD, 24));
            crate.setItem(1, new ItemStack(Items.BAKED_POTATO, 16));
            crate.setItem(2, new ItemStack(Items.COOKED_BEEF, 8));
            crate.setItem(3, new ItemStack(Items.GOLDEN_APPLE, 2));
            crate.setItem(4, new ItemStack(Items.IRON_SWORD));
            crate.setItem(5, new ItemStack(Items.IRON_SWORD));
            crate.setItem(6, new ItemStack(Items.SHIELD));
            crate.setItem(7, new ItemStack(Items.SHIELD));
            crate.setItem(8, new ItemStack(VillagerSoldiers.HUNTER_LONGBOW.get()));
            crate.setItem(9, new ItemStack(Items.CROSSBOW));
            crate.setItem(10, new ItemStack(Items.ARROW, 64));
            crate.setItem(11, new ItemStack(Items.ARROW, 64));
            crate.setItem(12, new ItemStack(Items.IRON_HELMET));
            crate.setItem(13, new ItemStack(Items.IRON_CHESTPLATE));
            crate.setItem(14, new ItemStack(Items.IRON_BOOTS));
        }

        // 2F Food Barrel
        if (job.barrelPos != null && level.getBlockEntity(job.barrelPos) instanceof BarrelBlockEntity barrel) {
            barrel.setItem(0, new ItemStack(Items.BREAD, 16));
            barrel.setItem(1, new ItemStack(Items.COOKED_BEEF, 8));
            barrel.setItem(2, new ItemStack(Items.GOLDEN_CARROT, 6));
        }

        // 2F Captain's Reserve Chest
        if (job.chestPos != null && level.getBlockEntity(job.chestPos) instanceof ChestBlockEntity chest) {
            int slot = 0;
            chest.setItem(slot++, new ItemStack(rnd.nextBoolean() ? Items.COOKED_BEEF : Items.COOKED_PORKCHOP, 8 + rnd.nextInt(5)));
            chest.setItem(slot++, new ItemStack(Items.GOLDEN_CARROT, 4 + rnd.nextInt(5)));
            chest.setItem(slot++, new ItemStack(Items.GOLDEN_APPLE, 1 + rnd.nextInt(2)));
            chest.setItem(slot++, new ItemStack(Items.MILK_BUCKET));
            chest.setItem(slot++, new ItemStack(rnd.nextBoolean() ? Items.IRON_SWORD : Items.IRON_AXE));
            chest.setItem(slot++, new ItemStack(Items.ARROW, 64));
            chest.setItem(slot++, new ItemStack(VillagerSoldiers.FORTRESS_LAMP_ITEM.get(), 4));
            if (rnd.nextDouble() < 0.40) chest.setItem(slot++, new ItemStack(VillagerSoldiers.HUNTER_LONGBOW.get()));
            if (rnd.nextDouble() < 0.35) chest.setItem(slot++, new ItemStack(VillagerSoldiers.HOOK_ROD.get()));
            if (rnd.nextDouble() < 0.25) chest.setItem(slot++, new ItemStack(VillagerSoldiers.REPEATING_CROSSBOW.get()));
            if (rnd.nextDouble() < 0.50) chest.setItem(slot++, new ItemStack(VillagerSoldiers.XP_CRYSTAL.get(), 1 + rnd.nextInt(2)));
            if (rnd.nextDouble() < 0.60) chest.setItem(slot++, new ItemStack(
                    rnd.nextBoolean() ? VillagerSoldiers.CHEVAL_ITEM.get() : VillagerSoldiers.IRON_CHEVAL_ITEM.get(), 4));
        }

        // 3F Preloaded Arrow Tower (384 arrows)
        if (job.arrowTowerPos != null && level.getBlockEntity(job.arrowTowerPos) instanceof ArrowTowerBlockEntity tower) {
            tower.insertArrows(384);
        }

        // Rooftop Watchtower Beacon configuration
        if (job.beaconPos != null && level.getBlockEntity(job.beaconPos) instanceof WatchtowerBeaconBlockEntity be) {
            be.setTowerName(job.name);
            if (job.linkedFortress != null) {
                be.setLinkedFortress(job.linkedFortress);
            }
        }

        // Two weapon/armor display stands on 1F
        int cx = job.center.getX(), y = job.baseY + 1, cz = job.center.getZ();
        spawnArmorStand(level, cx + 3.5, y, cz + 0.5, 90f, true);
        spawnArmorStand(level, cx + 3.5, y, cz + 2.5, 90f, false);

        // 5-Soldier Balanced Garrison (Option 1A)
        BlockPos barracks = job.barracksPos;
        spawnSoldier(level, VillagerSoldiers.ELITE.get(), cx, y, cz + 7, 2,
                VillagerSoldierEntity.MODE_PATROL, barracks, true,
                Component.translatable("entity.villagersoldiers.watchtower_captain"));
        spawnSoldier(level, VillagerSoldiers.SOLDIER.get(), cx, y, cz + 2, 2,
                VillagerSoldierEntity.MODE_GUARD, barracks, false, null);
        spawnSoldier(level, VillagerSoldiers.ARCHER.get(), cx - 3, job.baseY + 11, cz + 3, 1,
                VillagerSoldierEntity.MODE_GUARD, barracks, false, null);
        spawnSoldier(level, VillagerSoldiers.CROSSBOWMAN.get(), cx + 3, job.baseY + 11, cz + 3, 1,
                VillagerSoldierEntity.MODE_GUARD, barracks, false, null);
        spawnSoldier(level, VillagerSoldiers.HEALER.get(), cx, job.baseY + 11, cz - 1, 1,
                VillagerSoldierEntity.MODE_GUARD, barracks, false, null);

        State state = State.get(level);
        state.towers.add(job.type + "," + cx + "," + y + "," + cz + "," + job.name.replace(",", " "));
        state.setDirty();
        VillagerSoldiers.LOGGER.info("[Watchtower] {} '{}' done at {} beacon={} minLight={} garrison=5",
                job.type, job.name, job.center.toShortString(),
                job.beaconPos != null ? job.beaconPos.toShortString() : "none", job.minLight);
    }

    private static void spawnArmorStand(ServerLevel level, double x, double y, double z, float yaw, boolean withSword) {
        ArmorStand stand = EntityType.ARMOR_STAND.create(level);
        if (stand == null) return;
        stand.moveTo(x, y, z, yaw, 0f);
        stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        stand.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        stand.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        stand.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        stand.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(withSword ? Items.IRON_SWORD : Items.BOW));
        stand.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        level.addFreshEntity(stand);
    }

    private static void spawnSoldier(ServerLevel level, EntityType<VillagerSoldierEntity> type,
                                     int x, int y, int z, int targetLevel, int mode,
                                     @Nullable BlockPos barracks, boolean giveHook,
                                     @Nullable Component customName) {
        VillagerSoldierEntity s = type.create(level);
        if (s == null) return;
        s.moveTo(x + 0.5, y, z + 0.5, 180f, 0f);
        s.finalizeSpawn(level, level.getCurrentDifficultyAt(new BlockPos(x, y, z)),
                MobSpawnType.EVENT, null, null);
        s.setMode(mode);
        s.setGuardPos(new BlockPos(x, y, z));
        if (barracks != null) s.bindBarracks(barracks);
        while (s.getLevel() < targetLevel) {
            s.addXp(s.xpForNextLevel());
        }
        if (giveHook) {
            boolean hasHook = false;
            for (int i = 0; i < s.getInventory().getContainerSize(); i++) {
                if (s.getInventory().getItem(i).is(VillagerSoldiers.HOOK_ROD.get())) {
                    hasHook = true;
                    break;
                }
            }
            if (!hasHook) {
                for (int i = 6; i < s.getInventory().getContainerSize(); i++) {
                    if (s.getInventory().getItem(i).isEmpty()) {
                        s.getInventory().setItem(i, new ItemStack(VillagerSoldiers.HOOK_ROD.get()));
                        break;
                    }
                }
            }
        }
        if (customName != null) {
            s.setCustomName(customName);
        }
        s.setPersistenceRequired();
        s.addTag("watchtower_soldier");
        level.addFreshEntity(s);
    }

    // -------------------------------------------------------------- commands
    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("watchtower")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("generate")
                        .executes(ctx -> {
                            BlockPos p = BlockPos.containing(ctx.getSource().getPosition());
                            return cmdGenerate(ctx.getSource(), p.getX(), p.getZ());
                        })
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                        .executes(ctx -> cmdGenerate(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "x"),
                                                IntegerArgumentType.getInteger(ctx, "z"))))))
                .then(Commands.literal("locate")
                        .executes(ctx -> cmdLocate(ctx.getSource())))
                .then(Commands.literal("status")
                        .executes(ctx -> cmdStatus(ctx.getSource())))
                .then(Commands.literal("reinforce")
                        .executes(ctx -> cmdReinforce(ctx.getSource())))
                .then(Commands.literal("alert")
                        .then(Commands.argument("level", StringArgumentType.word())
                                .executes(ctx -> cmdAlert(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "level"))))));
    }

    private static int cmdGenerate(CommandSourceStack src, int x, int z) {
        ServerLevel sl = src.getLevel();
        if (sl.dimension() != Level.OVERWORLD) {
            src.sendFailure(Component.literal("Watchtowers can only be generated in the Overworld."));
            return 0;
        }
        ensureFootprintLoaded(sl, x, z, 12);
        int baseY = suitableBaseY(sl, x, z, true);
        if (baseY <= sl.getMinBuildHeight() + 4) baseY = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        final int outY = baseY + 1;
        String name = "Watchtower (" + x + "," + z + ")";
        startBuild(sl, x, z, baseY, "CMD", name, null);
        src.sendSuccess(() -> Component.literal("Generating watchtower '" + name + "' at " + x + ", " + outY + ", " + z), true);
        return 1;
    }

    private static int cmdLocate(CommandSourceStack src) {
        ServerLevel sl = src.getLevel();
        BlockPos from = BlockPos.containing(src.getPosition());
        State state = State.get(sl);
        String best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (String entry : state.towers) {
            String[] p = entry.split(",", 5);
            if (p.length < 4) continue;
            int tx = Integer.parseInt(p[1]), ty = Integer.parseInt(p[2]), tz = Integer.parseInt(p[3]);
            double dSq = from.distSqr(new BlockPos(tx, ty, tz));
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = entry;
            }
        }
        if (best != null) {
            String[] p = best.split(",", 5);
            int dist = (int) Math.round(Math.sqrt(bestDistSq));
            String msg = "Nearest Watchtower: " + (p.length >= 5 ? p[4] : p[0])
                    + " at (" + p[1] + ", " + p[2] + ", " + p[3] + ") [" + dist + " blocks]";
            src.sendSuccess(() -> Component.literal(msg), false);
            return 1;
        }
        src.sendSuccess(() -> Component.literal("No Watchtowers generated yet."), false);
        return 0;
    }

    private static int cmdStatus(CommandSourceStack src) {
        ServerLevel sl = src.getLevel();
        State state = State.get(sl);
        List<BlockPos> loaded = WatchtowerBeaconBlockEntity.getLoadedBeacons(sl);
        StringBuilder sb = new StringBuilder("Watchtowers total=").append(state.towers.size())
                .append(" loadedBeacons=").append(loaded.size())
                .append(" pending=").append(PENDING.size());
        for (BlockPos bp : loaded) {
            if (sl.getBlockEntity(bp) instanceof WatchtowerBeaconBlockEntity be) {
                sb.append(" | ").append(be.getTowerName())
                        .append("@").append(bp.toShortString())
                        .append(" lvl=").append(be.getAlertLevel())
                        .append(" relay=").append(be.getRelayDepth())
                        .append(" threats=").append(be.getLastThreatCount())
                        .append(" reinforced=").append(be.getLastReinforceCount());
            }
        }
        String out = sb.toString();
        src.sendSuccess(() -> Component.literal(out), false);
        return 1;
    }

    private static int cmdReinforce(CommandSourceStack src) {
        ServerLevel sl = src.getLevel();
        BlockPos from = BlockPos.containing(src.getPosition());
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BlockPos bp : WatchtowerBeaconBlockEntity.getLoadedBeacons(sl)) {
            double dSq = bp.distSqr(from);
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = bp;
            }
        }
        if (best == null || !(sl.getBlockEntity(best) instanceof WatchtowerBeaconBlockEntity be)) {
            src.sendFailure(Component.literal("No loaded Watchtower beacon found."));
            return 0;
        }
        int called = be.callReinforcements(sl, sl.getGameTime(), 128.0, 10, null, true);
        String msg = "Watchtower '" + be.getTowerName() + "' rallied " + called + " patrol reinforcements.";
        src.sendSuccess(() -> Component.literal(msg), true);
        return Math.max(1, called);
    }

    private static int cmdAlert(CommandSourceStack src, String modeStr) {
        ServerLevel sl = src.getLevel();
        BlockPos from = BlockPos.containing(src.getPosition());
        int lvl = switch (modeStr.toLowerCase()) {
            case "idle" -> WatchtowerBeaconBlockEntity.LEVEL_IDLE;
            case "alert" -> WatchtowerBeaconBlockEntity.LEVEL_ALERT;
            case "critical" -> WatchtowerBeaconBlockEntity.LEVEL_CRITICAL;
            case "auto" -> -1;
            default -> -99;
        };
        if (lvl == -99) {
            src.sendFailure(Component.literal("Usage: /watchtower alert <idle|alert|critical|auto>"));
            return 0;
        }
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BlockPos bp : WatchtowerBeaconBlockEntity.getLoadedBeacons(sl)) {
            double dSq = bp.distSqr(from);
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = bp;
            }
        }
        if (best == null || !(sl.getBlockEntity(best) instanceof WatchtowerBeaconBlockEntity be)) {
            src.sendFailure(Component.literal("No loaded Watchtower beacon found."));
            return 0;
        }
        be.setForcedLevel(lvl);
        if (lvl == WatchtowerBeaconBlockEntity.LEVEL_CRITICAL) be.triggerRelayTickNow();
        String msg = "Watchtower '" + be.getTowerName() + "' alert set to " + modeStr.toLowerCase();
        src.sendSuccess(() -> Component.literal(msg), true);
        return 1;
    }

    // --------------------------------------------------------------- builder
    private static final class Builder {
        final Job job;
        final int cx, y, cz;
        final Map<Long, BlockState> grid = new HashMap<>();

        Builder(Job job) {
            this.job = job;
            this.cx = job.center.getX();
            this.y = job.baseY;
            this.cz = job.center.getZ();
        }

        private void set(int lx, int wy, int lz, BlockState state) {
            BlockPos p = new BlockPos(cx + lx, wy, cz + lz);
            grid.put(p.asLong(), state);
            job.queue.add(new Placement(p, state));
        }

        private void set(int lx, int wy, int lz, Block block) {
            set(lx, wy, lz, block.defaultBlockState());
        }

        private BlockState stair(Block b, Direction facing, Half half) {
            return b.defaultBlockState().setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, half);
        }

        private BlockState lamp(boolean hanging) {
            return VillagerSoldiers.FORTRESS_LAMP.get().defaultBlockState().setValue(FortressLampBlock.HANGING, hanging);
        }

        private BlockState arrowSlit(Direction facing) {
            return VillagerSoldiers.ARROW_SLIT.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, facing);
        }

        private BlockState slabTop(Block b) {
            return b.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
        }

        private BlockState slabBottom(Block b) {
            return b.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        }

        void build() {
            foundationAndSkirt();
            courtyard();
            floor1();
            floor2();
            floor3();
            rooftopPavilion();
            ensureMinLight();
        }

        void foundationAndSkirt() {
            ServerLevel sl = job.level;
            // Clear tower volume
            for (int lx = -9; lx <= 9; lx++) {
                for (int lz = -9; lz <= 9; lz++) {
                    for (int dy = 1; dy <= 24; dy++) {
                        set(lx, y + dy, lz, Blocks.AIR);
                    }
                }
            }
            // Foundation slab and skirt down to solid ground (max y-24)
            for (int lx = -9; lx <= 9; lx++) {
                for (int lz = -9; lz <= 9; lz++) {
                    int m = Math.max(Math.abs(lx), Math.abs(lz));
                    Block surface = m <= 5 ? Blocks.STONE_BRICKS
                            : (m <= 7 ? ((lx + lz) & 1) == 0 ? Blocks.COBBLESTONE : Blocks.STONE_BRICKS : Blocks.GRASS_BLOCK);
                    if (m <= 7) {
                        set(lx, y, lz, surface);
                    } else {
                        set(lx, y, lz, Blocks.GRASS_BLOCK);
                    }
                    int minFill = Math.max(sl.getMinBuildHeight() + 1, y - 24);
                    for (int fy = y - 1; fy >= minFill; fy--) {
                        BlockPos bp = new BlockPos(cx + lx, fy, cz + lz);
                        if (!sl.getBlockState(bp).isAir() && sl.getFluidState(bp).isEmpty()
                                && fy < y - 3) {
                            break;
                        }
                        set(lx, fy, lz, fy >= y - 2 ? Blocks.DIRT : Blocks.COBBLESTONE);
                    }
                }
            }
            // 4-block slope blend
            for (int lx = -12; lx <= 12; lx++) {
                for (int lz = -12; lz <= 12; lz++) {
                    int m = Math.max(Math.abs(lx), Math.abs(lz));
                    if (m <= 9) continue;
                    int sy = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx + lx, cz + lz) - 1;
                    int targetY = y + (int) Math.round((sy - y) * ((m - 9) / 3.0));
                    if (Math.abs(targetY - y) <= 4) {
                        set(lx, targetY, lz, Blocks.GRASS_BLOCK);
                        for (int dy = 1; dy <= 3; dy++) {
                            if (targetY + dy <= sy + 2) set(lx, targetY + dy, lz, Blocks.AIR);
                        }
                        for (int fy = targetY - 1; fy >= Math.min(targetY - 2, sy); fy--) {
                            set(lx, fy, lz, Blocks.DIRT);
                        }
                    }
                }
            }
            // Front cobblestone approach path
            for (int lz = 6; lz <= 9; lz++) {
                for (int lx = -1; lx <= 1; lx++) {
                    set(lx, y, lz, ((lx + lz) & 1) == 0 ? Blocks.COBBLESTONE : Blocks.STONE_BRICKS);
                }
            }
        }

        void courtyard() {
            // Low cobblestone perimeter wall (±7) with South gate opening
            for (int i = -7; i <= 7; i++) {
                for (int[] c : new int[][]{{i, -7}, {i, 7}, {-7, i}, {7, i}}) {
                    int lx = c[0], lz = c[1];
                    if (lz == 7 && Math.abs(lx) <= 1) continue;
                    boolean corner = Math.abs(lx) == 7 && Math.abs(lz) == 7;
                    set(lx, y + 1, lz, corner ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE_WALL);
                    if (corner) {
                        set(lx, y + 2, lz, Blocks.STONE_BRICK_WALL);
                        set(lx, y + 3, lz, lamp(false));
                    }
                }
            }
            // Outer cheval-de-frise defense ring (±8)
            Block woodCheval = VillagerSoldiers.CHEVAL.get();
            Block ironCheval = VillagerSoldiers.IRON_CHEVAL.get();
            for (int i = -8; i <= 8; i++) {
                for (int[] c : new int[][]{{i, -8}, {i, 8}, {-8, i}, {8, i}}) {
                    int lx = c[0], lz = c[1];
                    if (lz == 8 && Math.abs(lx) <= 2) continue;
                    if (Math.floorMod(lx + lz, 2) == 0) {
                        set(lx, y + 1, lz, Math.abs(lx) <= 2 || Math.abs(lz) <= 2 ? ironCheval : woodCheval);
                    }
                }
            }
            // Entry lanterns flanking path
            set(-2, y + 1, 7, Blocks.STONE_BRICK_WALL);
            set(-2, y + 2, 7, lamp(false));
            set(2, y + 1, 7, Blocks.STONE_BRICK_WALL);
            set(2, y + 2, 7, lamp(false));
        }

        void floor1() {
            Block wallBrick = VillagerSoldiers.WALL_BRICK.get();
            // Outer stone walls (±5, y+1..y+5)
            for (int h = 1; h <= 5; h++) {
                for (int i = -5; i <= 5; i++) {
                    for (int[] c : new int[][]{{i, -5}, {i, 5}, {-5, i}, {5, i}}) {
                        int lx = c[0], lz = c[1];
                        boolean corner = Math.abs(lx) == 5 && Math.abs(lz) == 5;
                        Block b = h == 1 ? Blocks.DEEPSLATE_BRICKS
                                : (corner ? Blocks.STONE_BRICKS : (h == 5 ? Blocks.CHISELED_STONE_BRICKS : wallBrick));
                        set(lx, y + h, lz, b);
                    }
                }
            }
            // South FortressGate (3 wide x 3 high)
            for (int lx = -1; lx <= 1; lx++) {
                FortressGateBlock.Side gSide = lx == -1 ? FortressGateBlock.Side.LEFT
                        : lx == 1 ? FortressGateBlock.Side.RIGHT : FortressGateBlock.Side.CENTER;
                for (int h = 1; h <= 3; h++) {
                    set(lx, y + h, 5, VillagerSoldiers.FORTRESS_GATE.get().defaultBlockState()
                            .setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH)
                            .setValue(FortressGateBlock.OPEN, false)
                            .setValue(FortressGateBlock.SIDE, gSide));
                }
            }
            // Arrow slits on N/W/E walls
            for (int h = 2; h <= 3; h++) {
                set(0, y + h, -5, arrowSlit(Direction.NORTH));
                set(-5, y + h, 0, arrowSlit(Direction.WEST));
                set(5, y + h, 0, arrowSlit(Direction.EAST));
            }
            // Exterior blue banners on gate flanks
            set(-2, y + 4, 6, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
            set(2, y + 4, 6, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
            set(-2, y + 4, -6, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH));
            set(2, y + 4, -6, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH));

            // 1F floor slab
            for (int lx = -4; lx <= 4; lx++) {
                for (int lz = -4; lz <= 4; lz++) {
                    set(lx, y, lz, ((lx + lz) & 1) == 0 ? Blocks.STONE_BRICKS : Blocks.ANDESITE);
                }
            }
            // 1F furnishings: SupplyCrate + Anvil + Grindstone
            job.supplyPos = new BlockPos(cx + 3, y + 1, cz - 2);
            set(3, y + 1, -2, VillagerSoldiers.SUPPLY_CRATE.get());
            set(1, y + 1, -3, Blocks.ANVIL);
            set(2, y + 1, -3, Blocks.GRINDSTONE);
            // Interior lamps
            set(0, y + 4, 0, lamp(true));
            set(2, y + 4, 2, lamp(true));
            set(-1, y + 4, -3, lamp(true));

            // Wide 2-block stair flight 1F -> 2F (x=-3..-2, rising North from z=+2 to z=-2)
            for (int step = 0; step < 5; step++) {
                int lz = 2 - step;
                int sy = y + 1 + step;
                for (int lx = -3; lx <= -2; lx++) {
                    for (int fy = y + 1; fy < sy; fy++) {
                        set(lx, fy, lz, Blocks.STONE_BRICKS);
                    }
                    set(lx, sy, lz, stair(Blocks.STONE_BRICK_STAIRS, Direction.NORTH, Half.BOTTOM));
                }
            }
        }

        void floor2() {
            // 2F floor at y+5 (stand at y+6), cutting stairwell opening x=-3..-2, z=-1..+2
            for (int lx = -4; lx <= 4; lx++) {
                for (int lz = -4; lz <= 4; lz++) {
                    if (lx >= -3 && lx <= -2 && lz == -2) {
                        continue;
                    } else if (lx >= -3 && lx <= -2 && lz >= -1 && lz <= 2) {
                        set(lx, y + 5, lz, Blocks.AIR);
                    } else {
                        set(lx, y + 5, lz, Blocks.SPRUCE_PLANKS);
                    }
                }
            }
            // Timber-framed walls (±4, y+6..y+9)
            for (int h = 6; h <= 9; h++) {
                for (int i = -4; i <= 4; i++) {
                    for (int[] c : new int[][]{{i, -4}, {i, 4}, {-4, i}, {4, i}}) {
                        int lx = c[0], lz = c[1];
                        boolean corner = Math.abs(lx) == 4 && Math.abs(lz) == 4;
                        boolean midPost = (Math.abs(lx) == 4 && lz == 0) || (Math.abs(lz) == 4 && lx == 0);
                        boolean window = (h == 7 || h == 8) && ((Math.abs(lx) == 4 && Math.abs(lz) == 2) || (Math.abs(lz) == 4 && Math.abs(lx) == 2));
                        if (corner || midPost) set(lx, y + h, lz, Blocks.OAK_LOG);
                        else if (window) set(lx, y + h, lz, Blocks.GLASS_PANE);
                        else set(lx, y + h, lz, h == 6 ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
                    }
                }
            }
            // Clear stairwell headroom
            for (int lx = -3; lx <= -2; lx++) {
                for (int lz = -2; lz <= 2; lz++) {
                    for (int h = 6; h <= 8; h++) set(lx, y + h, lz, Blocks.AIR);
                }
            }
            // Stair guardrail along x=-1
            for (int lz = -1; lz <= 2; lz++) {
                set(-1, y + 6, lz, Blocks.OAK_FENCE);
            }
            // External blue banners
            set(0, y + 8, 5, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
            set(0, y + 8, -5, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH));
            set(5, y + 8, 0, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.EAST));
            set(-5, y + 8, 0, Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST));

            // 2F furnishings: 3 blue beds, Barracks, Barrel, Reserve Chest, Hearth, Cartography Table
            for (int lx = -1; lx <= 1; lx++) {
                set(lx, y + 6, 1, Blocks.BLUE_BED.defaultBlockState()
                        .setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH)
                        .setValue(BedBlock.PART, BedPart.FOOT));
                set(lx, y + 6, 2, Blocks.BLUE_BED.defaultBlockState()
                        .setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH)
                        .setValue(BedBlock.PART, BedPart.HEAD));
            }
            job.barracksPos = new BlockPos(cx, y + 6, cz - 3);
            set(0, y + 6, -3, VillagerSoldiers.BARRACKS.get());
            job.barrelPos = new BlockPos(cx - 1, y + 6, cz - 3);
            set(-1, y + 6, -3, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
            job.chestPos = new BlockPos(cx + 1, y + 6, cz - 3);
            set(1, y + 6, -3, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH));
            // Safe campfire hearth + cartography table
            set(-3, y + 6, 3, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true));
            set(-2, y + 6, 3, Blocks.CARTOGRAPHY_TABLE);
            // 2F hanging lamps
            set(0, y + 9, 0, lamp(true));
            set(-2, y + 9, -2, lamp(true));
            set(1, y + 9, -2, lamp(true));

            // Wide 2-block stair flight 2F -> 3F (x=2..3, rising South from z=-2 to z=+2)
            for (int step = 0; step < 5; step++) {
                int lz = -2 + step;
                int sy = y + 6 + step;
                for (int lx = 2; lx <= 3; lx++) {
                    for (int fy = y + 6; fy < sy; fy++) {
                        set(lx, fy, lz, Blocks.STONE_BRICKS);
                    }
                    set(lx, sy, lz, stair(Blocks.STONE_BRICK_STAIRS, Direction.SOUTH, Half.BOTTOM));
                }
            }
        }

        void floor3() {
            // Inverted stone-brick corbel stairs supporting cantilevered 3F deck (y+9)
            for (int i = -5; i <= 5; i++) {
                set(i, y + 9, -5, stair(Blocks.STONE_BRICK_STAIRS, Direction.SOUTH, Half.TOP));
                set(i, y + 9, 5, stair(Blocks.STONE_BRICK_STAIRS, Direction.NORTH, Half.TOP));
                if (Math.abs(i) < 5) {
                    set(-5, y + 9, i, stair(Blocks.STONE_BRICK_STAIRS, Direction.EAST, Half.TOP));
                    set(5, y + 9, i, stair(Blocks.STONE_BRICK_STAIRS, Direction.WEST, Half.TOP));
                }
            }
            // Cantilevered 3F floor at y+10 (stand at y+11), leaving stairwell opening x=2..3, z=-2..+1
            for (int lx = -5; lx <= 5; lx++) {
                for (int lz = -5; lz <= 5; lz++) {
                    if (lx >= 2 && lx <= 3 && lz == 2) {
                        continue;
                    } else if (lx >= 2 && lx <= 3 && lz >= -2 && lz <= 1) {
                        set(lx, y + 10, lz, Blocks.AIR);
                    } else {
                        boolean border = Math.abs(lx) == 5 || Math.abs(lz) == 5;
                        set(lx, y + 10, lz, border ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
                    }
                }
            }
            // Clear stairwell headroom on 3F
            for (int lx = 2; lx <= 3; lx++) {
                for (int lz = -2; lz <= 2; lz++) {
                    for (int h = 11; h <= 13; h++) set(lx, y + h, lz, Blocks.AIR);
                }
            }
            // Guardrail along x=1 next to stairwell
            for (int lz = -2; lz <= 1; lz++) {
                set(1, y + 11, lz, Blocks.OAK_FENCE);
            }
            // Crenellated low battlements (keeps parapet at 1 block so archers shoot cleanly over)
            for (int i = -5; i <= 5; i++) {
                for (int[] c : new int[][]{{i, -5}, {i, 5}, {-5, i}, {5, i}}) {
                    int lx = c[0], lz = c[1];
                    boolean corner = Math.abs(lx) == 5 && Math.abs(lz) == 5;
                    if (corner) {
                        set(lx, y + 11, lz, Blocks.STONE_BRICKS);
                        set(lx, y + 12, lz, Blocks.DARK_OAK_FENCE);
                        set(lx, y + 13, lz, Blocks.DARK_OAK_FENCE);
                        set(lx, y + 14, lz, Blocks.DARK_OAK_FENCE);
                    } else if (Math.floorMod(lx + lz, 2) == 0) {
                        set(lx, y + 11, lz, Blocks.STONE_BRICKS);
                    } else {
                        set(lx, y + 11, lz, Blocks.STONE_BRICK_WALL);
                    }
                }
            }
            // Dark oak corner structural posts inside
            for (int sx : new int[]{-4, 4}) {
                for (int sz : new int[]{-4, 4}) {
                    for (int h = 11; h <= 14; h++) set(sx, y + h, sz, Blocks.DARK_OAK_LOG);
                }
            }
            // Preloaded 3F Arrow Tower on plinth (3, y+12, -3)
            set(3, y + 11, -3, Blocks.CHISELED_STONE_BRICKS);
            job.arrowTowerPos = new BlockPos(cx + 3, y + 12, cz - 3);
            set(3, y + 12, -3, VillagerSoldiers.ARROW_TOWER.get());
            // Hanging lamps on all 4 sides
            set(0, y + 13, -4, lamp(true));
            set(0, y + 13, 4, lamp(true));
            set(-4, y + 13, 0, lamp(true));
            set(4, y + 13, 0, lamp(true));

            // Steep hipped dark-oak roof (y+14..y+16)
            for (int layer = 0; layer < 3; layer++) {
                int rad = 6 - layer;
                int ry = y + 14 + layer;
                for (int i = -rad; i <= rad; i++) {
                    set(i, ry, -rad, stair(Blocks.DARK_OAK_STAIRS, Direction.SOUTH, Half.BOTTOM));
                    set(i, ry, rad, stair(Blocks.DARK_OAK_STAIRS, Direction.NORTH, Half.BOTTOM));
                    if (Math.abs(i) < rad) {
                        set(-rad, ry, i, stair(Blocks.DARK_OAK_STAIRS, Direction.EAST, Half.BOTTOM));
                        set(rad, ry, i, stair(Blocks.DARK_OAK_STAIRS, Direction.WEST, Half.BOTTOM));
                    }
                }
                if (rad > 2) {
                    for (int lx = -(rad - 1); lx <= rad - 1; lx++) {
                        for (int lz = -(rad - 1); lz <= rad - 1; lz++) {
                            if (Math.abs(lx) == rad - 1 || Math.abs(lz) == rad - 1) {
                                set(lx, ry, lz, Blocks.DARK_OAK_PLANKS);
                            }
                        }
                    }
                }
            }
        }

        void rooftopPavilion() {
            // Flat stone platform at y+16 (±3 filled, REDSTONE_LAMP at center under beacon)
            for (int lx = -3; lx <= 3; lx++) {
                for (int lz = -3; lz <= 3; lz++) {
                    set(lx, y + 16, lz, Blocks.STONE_BRICKS);
                }
            }
            set(0, y + 16, 0, Blocks.REDSTONE_LAMP);
            // 4 corner stone pillars (y+17..y+19) & stone railings
            for (int i = -2; i <= 2; i++) {
                for (int[] c : new int[][]{{i, -2}, {i, 2}, {-2, i}, {2, i}}) {
                    int lx = c[0], lz = c[1];
                    boolean corner = Math.abs(lx) == 2 && Math.abs(lz) == 2;
                    if (corner) {
                        set(lx, y + 17, lz, Blocks.STONE_BRICKS);
                        set(lx, y + 18, lz, Blocks.STONE_BRICKS);
                        set(lx, y + 19, lz, Blocks.STONE_BRICKS);
                    } else {
                        set(lx, y + 17, lz, Blocks.STONE_BRICK_WALL);
                    }
                }
            }
            // Watchtower Beacon right on top of the REDSTONE_LAMP!
            job.beaconPos = new BlockPos(cx, y + 17, cz);
            set(0, y + 17, 0, VillagerSoldiers.WATCHTOWER_BEACON.get().defaultBlockState()
                    .setValue(WatchtowerBeaconBlock.ALERT_LEVEL, 0));
            // Pavilion canopy roof with open center smoke chimney
            for (int lx = -2; lx <= 2; lx++) {
                for (int lz = -2; lz <= 2; lz++) {
                    if (lx == 0 && lz == 0) {
                        set(lx, y + 20, lz, Blocks.AIR);
                    } else if (Math.abs(lx) == 2 || Math.abs(lz) == 2) {
                        set(lx, y + 20, lz, slabTop(Blocks.STONE_BRICK_SLAB));
                    } else {
                        set(lx, y + 20, lz, Blocks.STONE_BRICKS);
                    }
                }
            }
            for (int lx = -1; lx <= 1; lx++) {
                for (int lz = -1; lz <= 1; lz++) {
                    if (lx == 0 && lz == 0) continue;
                    set(lx, y + 21, lz, slabBottom(Blocks.STONE_BRICK_SLAB));
                }
            }
            // Ceiling-hung alarm bell
            set(0, y + 19, -1, Blocks.BELL.defaultBlockState()
                    .setValue(BellBlock.ATTACHMENT, BellAttachType.CEILING)
                    .setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
        }

        private int lightOf(BlockState s) {
            Block b = s.getBlock();
            if (b == VillagerSoldiers.FORTRESS_LAMP.get() || b == Blocks.LANTERN
                    || b == Blocks.CAMPFIRE || b == VillagerSoldiers.WATCHTOWER_BEACON.get()) return 15;
            if (b == Blocks.TORCH || b == Blocks.WALL_TORCH) return 14;
            return 0;
        }

        void ensureMinLight() {
            Map<Long, Integer> light = new HashMap<>();
            ArrayDeque<BlockPos> bfs = new ArrayDeque<>();
            for (Map.Entry<Long, BlockState> e : grid.entrySet()) {
                int emit = lightOf(e.getValue());
                if (emit > 0) {
                    BlockPos p = BlockPos.of(e.getKey());
                    light.put(e.getKey(), emit);
                    bfs.add(p);
                }
            }
            int[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
            while (!bfs.isEmpty()) {
                BlockPos cur = bfs.poll();
                int lv = light.getOrDefault(cur.asLong(), 0);
                if (lv <= 1) continue;
                for (int[] d : dirs) {
                    BlockPos np = cur.offset(d[0], d[1], d[2]);
                    if (Math.abs(np.getX() - cx) > 9 || Math.abs(np.getZ() - cz) > 9
                            || np.getY() < y || np.getY() > y + 21) continue;
                    BlockState ns = grid.get(np.asLong());
                    if (ns != null && !ns.isAir() && ns.isSolidRender(job.level, np)
                            && lightOf(ns) == 0) continue;
                    int prev = light.getOrDefault(np.asLong(), 0);
                    if (lv - 1 > prev) {
                        light.put(np.asLong(), lv - 1);
                        bfs.add(np);
                    }
                }
            }
            int minFound = 15;
            for (int floorY : new int[]{y + 1, y + 6, y + 11}) {
                int rad = floorY == y + 1 ? 7 : (floorY == y + 6 ? 3 : 4);
                for (int lx = -rad; lx <= rad; lx++) {
                    for (int lz = -rad; lz <= rad; lz++) {
                        BlockPos bp = new BlockPos(cx + lx, floorY, cz + lz);
                        BlockState here = grid.get(bp.asLong());
                        if (here != null && !here.isAir()) continue;
                        int lv = light.getOrDefault(bp.asLong(), 0);
                        if (lv < 4) {
                            set(lx, floorY, lz, lamp(false));
                            light.put(bp.asLong(), 15);
                            lv = 15;
                        }
                        if (lv < minFound) minFound = lv;
                    }
                }
            }
            job.minLight = minFound;
        }
    }
}
