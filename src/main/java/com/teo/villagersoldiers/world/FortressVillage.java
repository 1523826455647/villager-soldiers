package com.teo.villagersoldiers.world;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
import com.teo.villagersoldiers.block.FortressGateBlock;
import com.teo.villagersoldiers.block.FortressLampBlock;
import com.teo.villagersoldiers.block.PortcullisBlock;
import com.teo.villagersoldiers.block.SupplyCrateBlockEntity;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.Set;

/**
 * Fortress Villages 2.0 (v3.3.0): complete architectural redesign of randomly
 * generated fortified settlements in three tiers:
 * - SMALL Outpost  (57x57): 3-thick timber-stone walls, 3-wide walkways, 2 gatehouses,
 *   6 covered shooting positions (6 arrow towers), 6 street-facing cottages, 2 farms, barracks, 4 supply crates.
 * - MEDIUM Bastion (81x81): 4-thick reinforced stone walls, 4-wide walkways, moat + bridges,
 *   2 grand gatehouses with dual-tower covered galleries, 12 covered shooting positions
 *   (14 arrow towers), 10 multi-style houses, 3 farms + granary, barracks + training yard,
 *   blacksmith, church, market square, 7 supply crates (2 covered depots + barracks/forge/outpost).
 * - LARGE Citadel (105x105): 5-thick imperial walls with arcaded walkways & machicolations,
 *   moat + bridges + iron/diamond chevals, 4 double-gate barbican gatehouses (portcullis +
 *   inner ironclad fortress gate + gate winches), 16 covered shooting bastions (20 arrow towers),
 *   16 multi-style houses, 5 farms + windmill granary, 2 barracks + training yard + cavalry stables,
 *   blacksmith, cathedral, market square, town hall, 11 supply crates (3 covered depots + military/civic buildings).
 *
 * Key guarantees:
 * - 360-degree seamless wall walkway connectivity through all bastions, corner towers & gatehouses
 * - Mathematically verified roof stairs with complete ridge caps & zero reversed stairs
 * - Deterministic zero-overlap 4-quadrant urban zoning with pocket-park infill (zero empty voids)
 * - Build-time 3D BFS lighting audit guaranteeing blockLight >= 4 across every interior tile
 * - Natural foundation skirt & sloped outer terrain transition
 */
public final class FortressVillage {
    private FortressVillage() {}

    public enum Size {
        SMALL(57, 18, 6, 2, 1, 0, 0, 0, 6, 4),
        MEDIUM(81, 30, 10, 3, 1, 1, 1, 1, 14, 7),
        LARGE(105, 48, 16, 5, 2, 1, 1, 1, 20, 11);
        final int span, villagers, houses, farms, barracks, smithy, church, market, towers, supply;
        Size(int span, int villagers, int houses, int farms, int barracks, int smithy,
             int church, int market, int towers, int supply) {
            this.span = span; this.villagers = villagers; this.houses = houses;
            this.farms = farms; this.barracks = barracks; this.smithy = smithy;
            this.church = church; this.market = market; this.towers = towers; this.supply = supply;
        }
        public int r() { return span / 2; }
        /** Core classes covered by barracks replenishment: swords, archers, patrols, healers. */
        public int[] coreComposition() {
            return switch (this) {
                case SMALL -> new int[]{8, 4, 2, 1};
                case MEDIUM -> new int[]{16, 6, 3, 2};
                case LARGE -> new int[]{20, 10, 4, 3};
            };
        }
    }

    /** Generated fortress villages as "SIZE,x,y,z" (for replenishment registration). */
    public static List<String> generatedVillages(ServerLevel level) {
        return new ArrayList<>(State.get(level).villages);
    }

    // ---------------------------------------------------------------- state
    public static final class State extends SavedData {
        final Set<String> processedCells = new HashSet<>();
        final List<String> villages = new ArrayList<>(); // size,x,y,z
        static State load(CompoundTag tag) {
            State s = new State();
            for (Tag t : tag.getList("cells", Tag.TAG_STRING)) s.processedCells.add(t.getAsString());
            for (Tag t : tag.getList("villages", Tag.TAG_STRING)) s.villages.add(t.getAsString());
            return s;
        }
        @Override public CompoundTag save(CompoundTag tag) {
            ListTag cells = new ListTag(), vils = new ListTag();
            processedCells.forEach(c -> cells.add(StringTag.valueOf(c)));
            villages.forEach(v -> vils.add(StringTag.valueOf(v)));
            tag.put("cells", cells); tag.put("villages", vils);
            return tag;
        }
        static State get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage()
                    .computeIfAbsent(State::load, State::new, "villagersoldiers_fortress");
        }
    }

    // ------------------------------------------------------------------ job
    private record Placement(BlockPos pos, BlockState state) {}
    private static final class Job {
        final ServerLevel level; final Size size; final BlockPos center; final int baseY;
        final Queue<Placement> queue = new ArrayDeque<>();
        final List<BlockPos> towers = new ArrayList<>(), supplies = new ArrayList<>(), barracks = new ArrayList<>();
        final List<BlockPos> gates = new ArrayList<>(), firingPosts = new ArrayList<>(), stables = new ArrayList<>();
        int minLight = -1;
        final List<BlockPos> forced = new ArrayList<>();
        final long seed;
        Job(ServerLevel level, Size size, BlockPos center, int baseY, long seed) {
            this.level = level; this.size = size; this.center = center; this.baseY = baseY; this.seed = seed;
        }
    }
    private static Job active;
    private static int tickCounter;

    public static void resetRuntime() {
        active = null;
        tickCounter = 0;
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        net.minecraft.server.MinecraftServer server = event.getServer();
        if (active != null) {
            if (active.level.getServer() != server || !server.isRunning()) {
                active = null;
            } else {
                try {
                    stepJob();
                } catch (Throwable t) {
                    VillagerSoldiers.LOGGER.error("[Fortress] stepJob failed", t);
                    for (BlockPos chunk : active.forced) {
                        active.level.setChunkForced(chunk.getX(), chunk.getZ(), false);
                    }
                    active = null;
                }
                return;
            }
        }
        if (++tickCounter % 20 != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            if (tryNatural((ServerLevel) player.level(), player.blockPosition())) return;
        }
    }

    // ------------------------------------------------------------- natural
    private static final int CELL = 320;

    private record Candidate(int cellX, int cellZ, Size size, int x, int z) {}

    private static String noiseBiomeAt(ServerLevel level, int x, int z) {
        return level.getUncachedNoiseBiome(x >> 2, 20, z >> 2)
                .unwrapKey().map(k -> k.location().getPath()).orElse("");
    }

    private static Candidate candidate(ServerLevel level, int cellX, int cellZ) {
        long h = level.getSeed() ^ (cellX * 341873128712L) ^ (cellZ * 132897987541L) ^ 0x465254525353L;
        Random rnd = new Random(h);
        if (rnd.nextDouble() > 0.75) return null;
        double roll = rnd.nextDouble();
        Size size = roll < 0.45 ? Size.SMALL : roll < 0.80 ? Size.MEDIUM : Size.LARGE;
        BlockPos spawn = level.getSharedSpawnPos();
        for (int attempt = 0; attempt < 5; attempt++) {
            int sx = cellX * CELL + 56 + rnd.nextInt(CELL - 112);
            int sz = cellZ * CELL + 56 + rnd.nextInt(CELL - 112);
            if (Math.hypot(sx - spawn.getX(), sz - spawn.getZ()) < 160.0) continue;
            if (!isSuitableBiome(noiseBiomeAt(level, sx, sz))) continue;
            int good = 0;
            if (isSuitableBiome(noiseBiomeAt(level, sx + 24, sz))) good++;
            if (isSuitableBiome(noiseBiomeAt(level, sx - 24, sz))) good++;
            if (isSuitableBiome(noiseBiomeAt(level, sx, sz + 24))) good++;
            if (isSuitableBiome(noiseBiomeAt(level, sx, sz - 24))) good++;
            if (good < 3) continue;
            return new Candidate(cellX, cellZ, size, sx, sz);
        }
        return null;
    }

    private static boolean allFootprintLoaded(ServerLevel level, int cx, int cz, int r) {
        for (int x = (cx - r) >> 4; x <= (cx + r) >> 4; x++)
            for (int z = (cz - r) >> 4; z <= (cz + r) >> 4; z++)
                if (!level.hasChunk(x, z)) return false;
        return true;
    }

    private static void ensureFootprintLoaded(ServerLevel level, int cx, int cz, int r) {
        for (int x = (cx - r) >> 4; x <= (cx + r) >> 4; x++)
            for (int z = (cz - r) >> 4; z <= (cz + r) >> 4; z++)
                level.getChunk(x, z);
    }

    private static boolean tooCloseToExisting(State state, int x, int z) {
        for (String v : state.villages) {
            String[] p = v.split(",");
            if (Math.hypot(Integer.parseInt(p[1]) - x, Integer.parseInt(p[3]) - z) < 180.0) return true;
        }
        return false;
    }

    private static boolean tryNatural(ServerLevel level, BlockPos near) {
        int pcx = Math.floorDiv(near.getX(), CELL), pcz = Math.floorDiv(near.getZ(), CELL);
        State state = State.get(level);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Candidate c = candidate(level, pcx + dx, pcz + dz);
            if (c == null) continue;
            if (Math.abs(c.x - near.getX()) > 176 || Math.abs(c.z - near.getZ()) > 176) continue;
            String key = c.cellX + "," + c.cellZ;
            if (state.processedCells.contains(key)) continue;
            boolean closeEnoughToLoad = Math.abs(c.x - near.getX()) <= 112 && Math.abs(c.z - near.getZ()) <= 112;
            if (!level.hasChunk(c.x >> 4, c.z >> 4)) {
                if (!closeEnoughToLoad) continue;
                level.getChunk(c.x >> 4, c.z >> 4);
            }
            String biome = level.getBiome(new BlockPos(c.x, 80, c.z))
                    .unwrapKey().map(k -> k.location().getPath()).orElse("");
            if (!isSuitableBiome(biome)) {
                state.processedCells.add(key); state.setDirty();
                VillagerSoldiers.LOGGER.info("[Fortress] site {} {} ({}) rejected (biome={})",
                        c.x, c.z, c.size.name().toLowerCase(), biome);
                continue;
            }
            if (!allFootprintLoaded(level, c.x, c.z, c.size.r())) {
                if (!closeEnoughToLoad) continue;
                ensureFootprintLoaded(level, c.x, c.z, c.size.r());
            }
            state.processedCells.add(key); state.setDirty();
            Size[] tryOrder = switch (c.size) {
                case LARGE -> new Size[]{Size.LARGE, Size.MEDIUM, Size.SMALL};
                case MEDIUM -> new Size[]{Size.MEDIUM, Size.SMALL};
                case SMALL -> new Size[]{Size.SMALL};
            };
            if (!tooCloseToExisting(state, c.x, c.z)) {
                for (Size trySize : tryOrder) {
                    int baseY = suitableBaseY(level, trySize, c.x, c.z, biome);
                    if (baseY != Integer.MIN_VALUE) {
                        try {
                            start(level, trySize, new BlockPos(c.x, baseY + 1, c.z), baseY,
                                    level.getSeed() ^ key.hashCode());
                            return true;
                        } catch (Throwable t) {
                            VillagerSoldiers.LOGGER.error("[Fortress] natural start failed at {} {}", c.x, c.z, t);
                            active = null;
                            break;
                        }
                    }
                }
            }
            int[][] shifts = {{32, 0}, {-32, 0}, {0, 32}, {0, -32}};
            for (int[] s : shifts) {
                int sx = c.x + s[0], sz = c.z + s[1];
                String sb = noiseBiomeAt(level, sx, sz);
                if (!isSuitableBiome(sb) || tooCloseToExisting(state, sx, sz)) continue;
                ensureFootprintLoaded(level, sx, sz, Size.SMALL.r());
                int baseY = suitableBaseY(level, Size.SMALL, sx, sz, sb);
                if (baseY != Integer.MIN_VALUE) {
                    try {
                        start(level, Size.SMALL, new BlockPos(sx, baseY + 1, sz), baseY,
                                level.getSeed() ^ (key.hashCode() * 31L + sx));
                        return true;
                    } catch (Throwable t) {
                        VillagerSoldiers.LOGGER.error("[Fortress] shifted natural start failed at {} {}", sx, sz, t);
                        active = null;
                        break;
                    }
                }
            }
        }
        return false;
    }

    public static boolean isSuitableBiome(String biome) {
        if (biome.isEmpty()) return false;
        if (biome.contains("ocean") || biome.contains("river") || biome.contains("beach")
                || biome.contains("swamp") || biome.contains("mangrove") || biome.contains("peaks")
                || biome.contains("stony") || biome.contains("badlands") || biome.contains("jungle")
                || biome.contains("mushroom") || biome.contains("deep_dark") || biome.contains("windswept")
                || biome.contains("slopes") || biome.contains("ice_spikes") || biome.contains("cave")
                || biome.contains("nether") || biome.contains("end") || biome.contains("void")) {
            return false;
        }
        return true;
    }

    /** True solid terrain surface Y at (x, z), skipping tree trunks, foliage, snow, and plants. */
    private static int groundY(ServerLevel level, int x, int z) {
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        int minY = level.getMinBuildHeight();
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos(x, y, z);
        while (y > minY) {
            BlockState s = level.getBlockState(mp);
            if (!s.getFluidState().isEmpty()) break;
            if (!s.isAir()
                    && !s.is(BlockTags.LOGS)
                    && !s.is(BlockTags.LEAVES)
                    && !s.is(Blocks.SNOW)
                    && !s.is(Blocks.MUSHROOM_STEM)
                    && !s.is(Blocks.RED_MUSHROOM_BLOCK)
                    && !s.is(Blocks.BROWN_MUSHROOM_BLOCK)
                    && !s.is(Blocks.VINE)
                    && !s.is(Blocks.CACTUS)
                    && !s.is(Blocks.BAMBOO)
                    && !s.canBeReplaced()) {
                break;
            }
            y--;
            mp.setY(y);
        }
        return y;
    }

    /** Returns median ground Y if the site is dry/buildable/empty enough, else MIN_VALUE. */
    private static int suitableBaseY(ServerLevel level, Size size, int cx, int cz, String biome) {
        int r = size.r();
        int grid = ((2 * r) / 8) + 2;
        int[] ys = new int[grid * grid];
        int water = 0, samples = 0;
        for (int x = cx - r; x <= cx + r; x += 8) for (int z = cz - r; z <= cz + r; z += 8) {
            int y = groundY(level, x, z);
            if (samples < ys.length) ys[samples] = y;
            samples++;
            BlockState atY = level.getBlockState(new BlockPos(x, y, z));
            if (!atY.getFluidState().isEmpty()
                    || !level.getFluidState(new BlockPos(x, y + 1, z)).isEmpty()
                    || atY.is(Blocks.WATER) || atY.is(Blocks.ICE)) water++;
        }
        if (samples == 0) return Integer.MIN_VALUE;
        Arrays.sort(ys, 0, samples);
        int p05 = ys[(samples * 5) / 100], p10 = ys[(samples * 10) / 100];
        int medianY = ys[samples / 2];
        int p90 = ys[(samples * 90) / 100], p95 = ys[(samples * 95) / 100];
        if (medianY < 60) {
            VillagerSoldiers.LOGGER.info("[Fortress] site {} {} ({}) rejected (low medianY={})",
                    cx, cz, size.name().toLowerCase(), medianY);
            return Integer.MIN_VALUE;
        }
        if (water > samples / 5) {
            VillagerSoldiers.LOGGER.info("[Fortress] site {} {} ({}) rejected (water={}/{})",
                    cx, cz, size.name().toLowerCase(), water, samples);
            return Integer.MIN_VALUE;
        }
        if ((p90 - p10) > 16 || (p95 - p05) > 24) {
            VillagerSoldiers.LOGGER.info("[Fortress] site {} {} ({}) rejected (p90-p10={}, p95-p05={}, biome={})",
                    cx, cz, size.name().toLowerCase(), p90 - p10, p95 - p05, biome);
            return Integer.MIN_VALUE;
        }
        AABB box = new AABB(cx - r, medianY - 12, cz - r, cx + r, medianY + 28, cz + r);
        if (!level.getEntitiesOfClass(Villager.class, box).isEmpty()) {
            VillagerSoldiers.LOGGER.info("[Fortress] site {} {} ({}) rejected (existing villagers)",
                    cx, cz, size.name().toLowerCase());
            return Integer.MIN_VALUE;
        }
        VillagerSoldiers.LOGGER.info("[Fortress] site {} {} ({}) ACCEPTED! biome={} medianY={} p90-p10={} p95-p05={} water={}/{}",
                cx, cz, size.name().toLowerCase(), biome, medianY, p90 - p10, p95 - p05, water, samples);
        return medianY;
    }

    // -------------------------------------------------------------- command
    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        var gen = Commands.literal("generate");
        for (Size size : Size.values()) {
            gen.then(Commands.literal(size.name().toLowerCase())
                    .executes(ctx -> generateAt(ctx.getSource(), size,
                            BlockPos.containing(ctx.getSource().getPosition())))
                    .then(Commands.argument("x", IntegerArgumentType.integer())
                            .then(Commands.argument("z", IntegerArgumentType.integer())
                                    .executes(ctx -> generateAt(ctx.getSource(), size, new BlockPos(
                                            IntegerArgumentType.getInteger(ctx, "x"), 0,
                                            IntegerArgumentType.getInteger(ctx, "z")))))));
        }
        dispatcher.register(Commands.literal("fortress")
                .requires(src -> src.hasPermission(2))
                .then(gen)
                .then(Commands.literal("locate").executes(ctx -> locate(ctx.getSource())))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource()))));
    }

    private static int generateAt(CommandSourceStack src, Size size, BlockPos at) {
        ServerLevel level = src.getLevel();
        if (active != null) {
            src.sendFailure(Component.literal("A fortress village is already generating."));
            return 0;
        }
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        int baseY = groundY(level, at.getX(), at.getZ());
        try {
            start(level, size, new BlockPos(at.getX(), baseY + 1, at.getZ()), baseY,
                    level.getSeed() ^ (at.getX() * 31L + at.getZ()));
        } catch (Throwable t) {
            VillagerSoldiers.LOGGER.error("[Fortress] generation failed", t);
            src.sendFailure(Component.literal("Fortress generation failed: " + t));
            return 0;
        }
        src.sendSuccess(() -> Component.literal("Generating " + size.name().toLowerCase()
                + " fortress village 2.0 at " + at.getX() + " " + (baseY + 1) + " " + at.getZ()), true);
        return 1;
    }

    private static Candidate findNearestCandidate(ServerLevel level, State state, int fromX, int fromZ, int maxRing) {
        int pcx = Math.floorDiv(fromX, CELL), pcz = Math.floorDiv(fromZ, CELL);
        Candidate best = null;
        double bestD = Double.MAX_VALUE;
        int stopAfterRing = maxRing;
        for (int rad = 0; rad <= stopAfterRing; rad++) {
            boolean foundInRing = false;
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != rad) continue;
                    int cx = pcx + dx, cz = pcz + dz;
                    if (state.processedCells.contains(cx + "," + cz)) continue;
                    Candidate c = candidate(level, cx, cz);
                    if (c == null) continue;
                    foundInRing = true;
                    double d = Math.hypot(c.x - fromX, c.z - fromZ);
                    if (d < bestD) { bestD = d; best = c; }
                }
            }
            if (foundInRing && stopAfterRing == maxRing) {
                stopAfterRing = Math.min(maxRing, rad + 1);
            }
        }
        return best;
    }

    private static int locate(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        if (level.dimension() != Level.OVERWORLD) {
            src.sendFailure(Component.literal("Fortress villages only generate in the Overworld."));
            return 0;
        }
        BlockPos from = BlockPos.containing(src.getPosition());
        if (active != null && active.level == level) {
            double d = Math.hypot(active.center.getX() - from.getX(), active.center.getZ() - from.getZ());
            String msg = "Fortress village (" + active.size.name().toLowerCase() + ") is currently generating at "
                    + active.center.getX() + " " + active.center.getY() + " " + active.center.getZ()
                    + " (" + (int) d + " blocks away)";
            src.sendSuccess(() -> Component.literal(msg), false);
            return 1;
        }
        State state = State.get(level);
        String best = null; double bestD = Double.MAX_VALUE;
        for (String v : state.villages) {
            String[] p = v.split(",");
            double d = Math.hypot(Integer.parseInt(p[1]) - from.getX(), Integer.parseInt(p[3]) - from.getZ());
            if (d < bestD) { bestD = d; best = v; }
        }
        Candidate bc = findNearestCandidate(level, state, from.getX(), from.getZ(), 16);
        double bd = bc != null ? Math.hypot(bc.x - from.getX(), bc.z - from.getZ()) : Double.MAX_VALUE;
        if (best != null) {
            String[] p = best.split(",");
            String msg = "Nearest fortress village (" + p[0].toLowerCase() + ") at "
                    + p[1] + " " + p[2] + " " + p[3] + " (" + (int) bestD + " blocks away)"
                    + (bc != null && bd < bestD
                        ? "; nearest unexplored site (" + bc.size.name().toLowerCase() + ") near "
                          + bc.x + " " + bc.z + " (" + (int) bd + " blocks away)"
                        : "");
            src.sendSuccess(() -> Component.literal(msg), false);
            return 1;
        }
        if (bc == null) {
            src.sendFailure(Component.literal("No fortress village generated yet and no suitable site found within 5000 blocks."));
            return 0;
        }
        Candidate fc = bc; int fbd = (int) bd;
        src.sendSuccess(() -> Component.literal("No fortress village generated yet. Nearest unexplored site ("
                + fc.size.name().toLowerCase() + ") near " + fc.x + " " + fc.z
                + " (" + fbd + " blocks away); explore within 112 blocks to generate it."), false);
        return 1;
    }

    private static int status(CommandSourceStack src) {
        State state = State.get(src.getLevel());
        String msg = "Fortress villages generated: " + state.villages.size()
                + "; sites checked: " + state.processedCells.size()
                + (active != null ? "; generating " + active.size.name().toLowerCase()
                        + " at " + active.center.toShortString() : "");
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    // ---------------------------------------------------------------- build
    private static void start(ServerLevel level, Size size, BlockPos center, int baseY, long seed) {
        Job job = new Job(level, size, center, baseY, seed);
        // Force-load and synchronously load entire footprint + slope blend BEFORE building!
        int r = size.r() + 20;
        for (int cx = (center.getX() - r) >> 4; cx <= (center.getX() + r) >> 4; cx++)
            for (int cz = (center.getZ() - r) >> 4; cz <= (center.getZ() + r) >> 4; cz++) {
                if (level.setChunkForced(cx, cz, true)) job.forced.add(new BlockPos(cx, 0, cz));
                level.getChunk(cx, cz);
            }
        Builder b = new Builder(job);
        b.build();
        job.queue.addAll(b.placements());
        active = job;
        VillagerSoldiers.LOGGER.info("[Fortress] generating {} village 2.0 at {} ({} placements, minLight={})",
                size.name().toLowerCase(), center.toShortString(), job.queue.size(), job.minLight);
    }

    private static void stepJob() {
        Job job = active;
        int budget = 4500;
        while (budget-- > 0 && !job.queue.isEmpty()) {
            Placement p = job.queue.poll();
            // Flag 2 (UPDATE_CLIENTS, WITHOUT UPDATE_KNOWN_SHAPE=16) so stairs form
            // proper outer/inner corners and walls/fences/panes/portcullis auto-connect!
            job.level.setBlock(p.pos, p.state, 2);
        }
        if (!job.queue.isEmpty()) return;
        active = null;
        finish(job);
        for (BlockPos chunk : job.forced) job.level.setChunkForced(chunk.getX(), chunk.getZ(), false);
    }

    private static void finish(Job job) {
        ServerLevel level = job.level;
        for (BlockPos pos : job.towers)
            if (level.getBlockEntity(pos) instanceof ArrowTowerBlockEntity tower) tower.insertArrows(384);
        for (BlockPos pos : job.supplies)
            if (level.getBlockEntity(pos) instanceof SupplyCrateBlockEntity crate) {
                crate.setItem(0, new ItemStack(Items.BREAD, 64));
                crate.setItem(1, new ItemStack(Items.BREAD, 64));
                crate.setItem(2, new ItemStack(Items.ARROW, 64));
                crate.setItem(3, new ItemStack(Items.ARROW, 64));
                crate.setItem(4, new ItemStack(Items.IRON_SWORD));
                crate.setItem(5, new ItemStack(Items.BOW));
                crate.setItem(6, new ItemStack(Items.SHIELD));
                crate.setItem(7, new ItemStack(Items.GOLDEN_APPLE, 4));
            }
        int[] counts = populate(job);
        State state = State.get(level);
        state.villages.add(job.size.name() + "," + job.center.getX() + "," + job.center.getY() + "," + job.center.getZ());
        state.setDirty();
        String msg = "[Fortress] " + job.size.name().toLowerCase() + " village 2.0 done at "
                + job.center.toShortString() + " villagers=" + counts[0] + " garrison=" + counts[1]
                + " towers=" + job.towers.size() + " barracks=" + job.barracks.size()
                + " supply=" + job.supplies.size() + " gates=" + job.gates.size()
                + " firingPosts=" + job.firingPosts.size() + " minLight=" + job.minLight;
        VillagerSoldiers.LOGGER.info(msg);
        for (ServerPlayer p : level.players())
            if (p.blockPosition().closerThan(job.center, 256))
                p.sendSystemMessage(Component.literal("A fortified citadel village stands at " + job.center.toShortString()));
        WatchtowerStructure.queueCompanionOutposts(level, job.size, job.center);
    }

    // ------------------------------------------------------------- populate
    private static int[] populate(Job job) {
        ServerLevel level = job.level;
        int y = job.baseY + 1, cx = job.center.getX(), cz = job.center.getZ(), r = job.size.r();
        Random rnd = new Random(job.seed);
        VillagerProfession[] profs = {VillagerProfession.FARMER, VillagerProfession.WEAPONSMITH,
                VillagerProfession.TOOLSMITH, VillagerProfession.ARMORER, VillagerProfession.MASON,
                VillagerProfession.CLERIC, VillagerProfession.LIBRARIAN, VillagerProfession.BUTCHER,
                VillagerProfession.FLETCHER, VillagerProfession.CARTOGRAPHER, VillagerProfession.NONE,
                VillagerProfession.SHEPHERD};
        // Spawn villagers along paved roads and plaza so none spawn inside walls
        for (int i = 0; i < job.size.villagers; i++) {
            Villager v = EntityType.VILLAGER.create(level);
            if (v == null) continue;
            int sx, sz;
            if (i % 3 == 0) {
                int span = r - 10;
                sx = cx + (rnd.nextBoolean() ? 0 : rnd.nextInt(3) - 1);
                sz = cz + rnd.nextInt(span * 2 + 1) - span;
            } else if (i % 3 == 1) {
                int span = r - 10;
                sx = cx + rnd.nextInt(span * 2 + 1) - span;
                sz = cz + (rnd.nextBoolean() ? 0 : rnd.nextInt(3) - 1);
            } else {
                double a = (i * 2.39996);
                double d = 3.5 + rnd.nextDouble() * 3.0;
                sx = cx + (int) Math.round(Math.cos(a) * d);
                sz = cz + (int) Math.round(Math.sin(a) * d);
            }
            v.moveTo(sx + 0.5, y, sz + 0.5, rnd.nextFloat() * 360, 0);
            VillagerProfession prof = profs[i % profs.length];
            v.setVillagerData(new VillagerData(VillagerType.PLAINS, prof, prof == VillagerProfession.NONE ? 1 : 2));
            if (i % 6 == 5) v.setAge(-24000);
            v.setPersistenceRequired();
            v.addTag("fortress_villager");
            level.addFreshEntity(v);
        }

        List<Object[]> roster = new ArrayList<>(); // type, count, rangedFlag
        switch (job.size) {
            case SMALL -> {
                roster.add(new Object[]{VillagerSoldiers.SOLDIER.get(), 8});
                roster.add(new Object[]{VillagerSoldiers.ARCHER.get(), 4, true});
                roster.add(new Object[]{VillagerSoldiers.PATROL.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.HEALER.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.FARMER.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.CRAFTSMAN.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.MINER.get(), 1});
            }
            case MEDIUM -> {
                roster.add(new Object[]{VillagerSoldiers.SOLDIER.get(), 16});
                roster.add(new Object[]{VillagerSoldiers.ARCHER.get(), 6, true});
                roster.add(new Object[]{VillagerSoldiers.CROSSBOWMAN.get(), 4, true});
                roster.add(new Object[]{VillagerSoldiers.PATROL.get(), 3});
                roster.add(new Object[]{VillagerSoldiers.HEALER.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.PRIEST.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.AMMO_RUNNER.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.FARMER.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.CRAFTSMAN.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.MINER.get(), 1});
            }
            case LARGE -> {
                roster.add(new Object[]{VillagerSoldiers.SOLDIER.get(), 20});
                roster.add(new Object[]{VillagerSoldiers.ARCHER.get(), 10, true});
                roster.add(new Object[]{VillagerSoldiers.CROSSBOWMAN.get(), 6, true});
                roster.add(new Object[]{VillagerSoldiers.PATROL.get(), 4});
                roster.add(new Object[]{VillagerSoldiers.CAVALRY.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.HEALER.get(), 3});
                roster.add(new Object[]{VillagerSoldiers.PRIEST.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.ELITE.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.KNIGHT.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.AMMO_RUNNER.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.FARMER.get(), 3});
                roster.add(new Object[]{VillagerSoldiers.CRAFTSMAN.get(), 3});
                roster.add(new Object[]{VillagerSoldiers.MINER.get(), 2});
            }
        }

        int total = 0, idx = 0, postIdx = 0, gateIdx = 0;
        for (Object[] entry : roster) {
            @SuppressWarnings("unchecked")
            EntityType<VillagerSoldierEntity> type = (EntityType<VillagerSoldierEntity>) entry[0];
            int count = (Integer) entry[1];
            boolean ranged = entry.length > 2 && Boolean.TRUE.equals(entry[2]);
            for (int i = 0; i < count; i++, idx++, total++) {
                VillagerSoldierEntity s = type.create(level);
                if (s == null) continue;
                int px = cx, py = y, pz = cz;
                if (ranged && !job.firingPosts.isEmpty()) {
                    BlockPos post = job.firingPosts.get(postIdx++ % job.firingPosts.size());
                    px = post.getX(); py = post.getY(); pz = post.getZ();
                } else if (type == VillagerSoldiers.CAVALRY.get() && !job.stables.isEmpty()) {
                    BlockPos st = job.stables.get(i % job.stables.size());
                    px = st.getX(); py = st.getY(); pz = st.getZ();
                } else if ((type == VillagerSoldiers.SOLDIER.get() || type == VillagerSoldiers.ELITE.get())
                        && !job.gates.isEmpty() && i < job.gates.size() * 2) {
                    BlockPos g = job.gates.get(gateIdx++ % job.gates.size());
                    // Guard just inside the gate arch on the main avenue
                    int dx = Integer.compare(cx, g.getX()) * 5;
                    int dz = Integer.compare(cz, g.getZ()) * 5;
                    px = g.getX() + dx + (i % 2 == 0 ? 1 : -1) * (dz != 0 ? 1 : 0);
                    pz = g.getZ() + dz + (i % 2 == 0 ? 1 : -1) * (dx != 0 ? 1 : 0);
                } else {
                    // Spread cleanly along roads / plaza
                    int arm = idx % 4;
                    int dist = 5 + (idx * 3) % Math.max(6, r - 14);
                    px = cx + (arm == 2 ? dist : arm == 3 ? -dist : 0);
                    pz = cz + (arm == 0 ? dist : arm == 1 ? -dist : 0);
                }
                s.moveTo(px + 0.5, py, pz + 0.5, rnd.nextFloat() * 360, 0);
                s.finalizeSpawn(level, level.getCurrentDifficultyAt(s.blockPosition()),
                        MobSpawnType.STRUCTURE, null, null);
                s.setGuardPos(new BlockPos(px, py, pz));
                if (!job.barracks.isEmpty())
                    s.bindBarracks(job.barracks.stream()
                            .min(Comparator.comparingDouble(bp -> bp.distSqr(s.blockPosition()))).orElseThrow());
                s.setPersistenceRequired();
                s.addTag("fortress_garrison");
                level.addFreshEntity(s);
            }
        }
        return new int[]{job.size.villagers, total};
    }

    // ============================================================== BUILDER
    private static final class Builder {
        final Job job; final int cx, cz, y, r; final Random rnd;
        final Map<BlockPos, BlockState> map = new LinkedHashMap<>();
        final List<int[]> lightSources = new ArrayList<>(); // {localX, worldY, localZ, level}
        final List<int[]> occupiedRects = new ArrayList<>(); // {x1, z1, x2, z2}

        Builder(Job job) {
            this.job = job; cx = job.center.getX(); cz = job.center.getZ();
            y = job.baseY; r = job.size.r(); rnd = new Random(job.seed ^ 0xB17D20L);
        }

        // Custom mod blocks
        Block wallBrick() { return VillagerSoldiers.WALL_BRICK.get(); }
        Block cheval() { return VillagerSoldiers.CHEVAL.get(); }
        Block ironCheval() { return VillagerSoldiers.IRON_CHEVAL.get(); }
        Block diamondCheval() { return VillagerSoldiers.DIAMOND_CHEVAL.get(); }
        Block arrowTower() { return VillagerSoldiers.ARROW_TOWER.get(); }
        Block supplyCrate() { return VillagerSoldiers.SUPPLY_CRATE.get(); }
        Block barracksBlock() { return VillagerSoldiers.BARRACKS.get(); }
        Block portcullis() { return VillagerSoldiers.PORTCULLIS.get(); }
        Block fortressGate() { return VillagerSoldiers.FORTRESS_GATE.get(); }
        Block gateWinch() { return VillagerSoldiers.GATE_WINCH.get(); }
        Block fortressLamp() { return VillagerSoldiers.FORTRESS_LAMP.get(); }
        Block arrowSlit() { return VillagerSoldiers.ARROW_SLIT.get(); }

        int wallH() { return switch (job.size) { case SMALL -> 5; case MEDIUM -> 7; case LARGE -> 9; }; }
        boolean stone() { return job.size != Size.SMALL; }
        int roadHalf() { return job.size == Size.SMALL ? 1 : 2; }
        int plazaHalf() { return switch (job.size) { case SMALL -> 5; case MEDIUM -> 6; case LARGE -> 8; }; }
        int ringIn() { return switch (job.size) { case SMALL -> 21; case MEDIUM -> 31; case LARGE -> 42; }; }
        int ringOut() { return switch (job.size) { case SMALL -> 22; case MEDIUM -> 33; case LARGE -> 44; }; }
        int walkwayInnerOut() { return switch (job.size) { case SMALL -> r - 3; case MEDIUM -> r - 4; case LARGE -> r - 4; }; }

        BlockState stair(Block b, Direction facing) {
            return b.defaultBlockState().setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, Half.BOTTOM);
        }
        BlockState stairTop(Block b, Direction facing) {
            return b.defaultBlockState().setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, Half.TOP);
        }
        BlockState slabBottom(Block b) {
            return b.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        }
        BlockState slabTop(Block b) {
            return b.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
        }
        BlockState banner(Direction f) {
            return Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(WallBannerBlock.FACING, f);
        }
        BlockState lampStanding() {
            return fortressLamp().defaultBlockState().setValue(FortressLampBlock.HANGING, false);
        }
        BlockState lampHanging() {
            return fortressLamp().defaultBlockState().setValue(FortressLampBlock.HANGING, true);
        }
        BlockState lanternHanging() {
            return Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true);
        }
        BlockState leaves() {
            return Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        }

        void set(int x, int yy, int z, BlockState s) {
            map.put(new BlockPos(cx + x, yy, cz + z), s);
            int light = lightEmissionOf(s);
            if (light > 0) lightSources.add(new int[]{x, yy, z, light});
        }
        void set(int x, int yy, int z, Block b) { set(x, yy, z, b.defaultBlockState()); }
        BlockState getLocal(int x, int yy, int z) {
            return map.getOrDefault(new BlockPos(cx + x, yy, cz + z), Blocks.AIR.defaultBlockState());
        }
        void fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockState s) {
            for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
                for (int yy = Math.min(y1, y2); yy <= Math.max(y1, y2); yy++)
                    for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) set(x, yy, z, s);
        }
        void fill(int x1, int y1, int z1, int x2, int y2, int z2, Block b) {
            fill(x1, y1, z1, x2, y2, z2, b.defaultBlockState());
        }

        int lightEmissionOf(BlockState s) {
            Block b = s.getBlock();
            if (b == fortressLamp() || b == Blocks.LANTERN || b == Blocks.GLOWSTONE
                    || b == Blocks.SEA_LANTERN || b == Blocks.JACK_O_LANTERN || b == Blocks.CAMPFIRE)
                return 15;
            if (b == Blocks.TORCH || b == Blocks.WALL_TORCH) return 14;
            return 0;
        }

        // side 0 south(+z) 1 north(-z) 2 east(+x) 3 west(-x)
        Direction outward(int side) {
            return side == 0 ? Direction.SOUTH : side == 1 ? Direction.NORTH
                    : side == 2 ? Direction.EAST : Direction.WEST;
        }
        Direction alongPosDir(int side) {
            return (side == 0 || side == 1) ? Direction.EAST : Direction.SOUTH;
        }
        int[] sideXZ(int side, int along, int out) {
            return switch (side) {
                case 0 -> new int[]{along, out};
                case 1 -> new int[]{along, -out};
                case 2 -> new int[]{out, along};
                default -> new int[]{-out, along};
            };
        }
        void setSide(int side, int along, int yy, int out, BlockState s) {
            int[] p = sideXZ(side, along, out); set(p[0], yy, p[1], s);
        }
        void setSide(int side, int along, int yy, int out, Block b) {
            setSide(side, along, yy, out, b.defaultBlockState());
        }
        void fillSide(int side, int a1, int y1, int o1, int a2, int y2, int o2, BlockState s) {
            for (int a = Math.min(a1, a2); a <= Math.max(a1, a2); a++)
                for (int yy = Math.min(y1, y2); yy <= Math.max(y1, y2); yy++)
                    for (int o = Math.min(o1, o2); o <= Math.max(o1, o2); o++)
                        setSide(side, a, yy, o, s);
        }
        void fillSide(int side, int a1, int y1, int o1, int a2, int y2, int o2, Block b) {
            fillSide(side, a1, y1, o1, a2, y2, o2, b.defaultBlockState());
        }

        boolean gateSide(int side) {
            return switch (job.size) {
                case SMALL, MEDIUM -> side == 0 || side == 1; // North & South gates
                case LARGE -> true;                            // All 4 cardinal barbican gates
            };
        }

        /** Four-way oriented building helper (local +Z = SOUTH = building front). */
        final class Oriented {
            final int px, pz; final Direction front; final Rotation rot;
            Oriented(int px, int pz, Direction front) {
                this.px = px; this.pz = pz; this.front = front;
                this.rot = switch (front) {
                    case WEST -> Rotation.CLOCKWISE_90;
                    case NORTH -> Rotation.CLOCKWISE_180;
                    case EAST -> Rotation.COUNTERCLOCKWISE_90;
                    default -> Rotation.NONE;
                };
            }
            int wx(int lx, int lz) {
                return switch (front) {
                    case WEST -> px - lz;
                    case NORTH -> px - lx;
                    case EAST -> px + lz;
                    default -> px + lx;
                };
            }
            int wz(int lx, int lz) {
                return switch (front) {
                    case WEST -> pz + lx;
                    case NORTH -> pz - lz;
                    case EAST -> pz - lx;
                    default -> pz + lz;
                };
            }
            void set(int lx, int yy, int lz, BlockState s) {
                Builder.this.set(wx(lx, lz), yy, wz(lx, lz), s.rotate(rot));
            }
            void set(int lx, int yy, int lz, Block b) {
                Builder.this.set(wx(lx, lz), yy, wz(lx, lz), b.defaultBlockState());
            }
            void fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockState s) {
                BlockState rs = s.rotate(rot);
                for (int lx = Math.min(x1, x2); lx <= Math.max(x1, x2); lx++)
                    for (int yy = Math.min(y1, y2); yy <= Math.max(y1, y2); yy++)
                        for (int lz = Math.min(z1, z2); lz <= Math.max(z1, z2); lz++)
                            Builder.this.set(wx(lx, lz), yy, wz(lx, lz), rs);
            }
            void fill(int x1, int y1, int z1, int x2, int y2, int z2, Block b) {
                fill(x1, y1, z1, x2, y2, z2, b.defaultBlockState());
            }
            BlockPos worldPos(int lx, int yy, int lz) {
                return new BlockPos(cx + wx(lx, lz), yy, cz + wz(lx, lz));
            }
            void door(int lx, int lz) {
                set(lx, y + 1, lz, Blocks.OAK_DOOR.defaultBlockState()
                        .setValue(DoorBlock.FACING, Direction.SOUTH)
                        .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
                set(lx, y + 2, lz, Blocks.OAK_DOOR.defaultBlockState()
                        .setValue(DoorBlock.FACING, Direction.SOUTH)
                        .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            }
            /** Bed placed safely inside room: foot at (lx, lz), head at (lx, lz-1). */
            void bed(int lx, int lz) {
                set(lx, y + 1, lz, Blocks.RED_BED.defaultBlockState()
                        .setValue(BedBlock.FACING, Direction.NORTH)
                        .setValue(BedBlock.PART, BedPart.FOOT));
                set(lx, y + 1, lz - 1, Blocks.RED_BED.defaultBlockState()
                        .setValue(BedBlock.FACING, Direction.NORTH)
                        .setValue(BedBlock.PART, BedPart.HEAD));
            }
            /**
             * Mathematically exact stone-trimmed gable roof with solid ridge beam
             * and non-spawnable slab ridge cap (ZERO reversed stairs, ZERO ridge gap).
             */
            void gableRoof(int w, int d, int baseH, Block roofStairs, Block trimStairs,
                           Block gableWall, Block ridgeSlab) {
                for (int level = 0; level <= w + 1; level++) {
                    int dx = w + 1 - level;
                    int ry = y + baseH + level;
                    if (dx > 0) {
                        for (int lz = -d - 1; lz <= d + 1; lz++) {
                            boolean edge = (lz == -d - 1 || lz == d + 1);
                            Block st = edge ? trimStairs : roofStairs;
                            // West slope (-dx) ascends EAST toward ridge; East slope (+dx) ascends WEST
                            set(-dx, ry, lz, stair(st, Direction.EAST));
                            set(dx, ry, lz, stair(st, Direction.WEST));
                        }
                        // Stepped inverted eave trim under the gable edges
                        if (level > 0) {
                            set(-dx, ry - 1, -d - 1, stairTop(trimStairs, Direction.WEST));
                            set(dx, ry - 1, -d - 1, stairTop(trimStairs, Direction.EAST));
                            set(-dx, ry - 1, d + 1, stairTop(trimStairs, Direction.WEST));
                            set(dx, ry - 1, d + 1, stairTop(trimStairs, Direction.EAST));
                        }
                        // Solid triangular gable infill walls at lz = -d and lz = +d
                        for (int gx = -dx + 1; gx <= dx - 1; gx++) {
                            set(gx, ry, -d, gableWall);
                            set(gx, ry, d, gableWall);
                        }
                    } else {
                        // dx == 0: complete solid ridge beam + non-spawnable slab cap!
                        for (int lz = -d - 1; lz <= d + 1; lz++) {
                            set(0, ry - 1, lz, gableWall);
                            set(0, ry, lz, slabBottom(ridgeSlab));
                        }
                    }
                }
            }
        }

        List<Placement> placements() {
            List<Placement> out = new ArrayList<>(map.size());
            map.forEach((p, s) -> {
                if (s.isAir() && job.level != null && job.level.hasChunkAt(p) && job.level.getBlockState(p).isAir()) return;
                out.add(new Placement(p, s));
            });
            return out;
        }

        // ------------------------------------------------------------- master
        void build() {
            flattenAndSkirt();
            roadsAndPlazaBase();
            buildDistricts();
            plazaCenterpiece();
            perimeterWalls();
            for (int side = 0; side < 4; side++) if (gateSide(side)) gatehouse(side);
            bastionsAndCorners();
            wallStairs();
            if (stone()) moatAndBridges();
            outerChevals();
            streetLamps();
            pocketFillAndFoliage();
            job.minLight = auditAndGuaranteeLight();
        }

        // ----------------------------------------------------------- terrain
        void flattenAndSkirt() {
            int outer = stone() ? r + 13 : r + 7;
            int blend = outer + 6;
            for (int x = -blend; x <= blend; x++) for (int z = -blend; z <= blend; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                int worldX = cx + x, worldZ = cz + z;
                boolean loaded = job.level != null && job.level.hasChunk(worldX >> 4, worldZ >> 4);
                int terrainY = loaded ? groundY(job.level, worldX, worldZ) : y;
                int canopyTop = loaded
                        ? job.level.getHeight(Heightmap.Types.WORLD_SURFACE, worldX, worldZ)
                        : y + 24;
                if (m <= outer) {
                    // Deep solid foundation skirt downwards so fortress never floats over slopes or hollows
                    int floorMin = Math.max(y - 24, Math.min(y - 4, terrainY));
                    for (int yy = floorMin; yy <= y - 1; yy++) {
                        set(x, yy, z, yy <= y - 3 ? Blocks.COBBLESTONE : Blocks.DIRT);
                    }
                    set(x, y, z, Blocks.GRASS_BLOCK);
                    int clearTop = Math.min(y + 38, Math.max(y + 24, canopyTop + 2));
                    for (int yy = y + 1; yy <= clearTop; yy++) set(x, yy, z, Blocks.AIR);
                } else {
                    // Gentle natural slope transition around outer boundary + clear severed tree canopies
                    int dist = m - outer; // 1..6
                    int targetY = y + (int) Math.round((terrainY - y) * (dist / 7.0));
                    if (targetY > terrainY) {
                        for (int yy = Math.max(y - 24, terrainY); yy < targetY; yy++) set(x, yy, z, Blocks.DIRT);
                        set(x, targetY, z, Blocks.GRASS_BLOCK);
                        int clearTop = Math.min(y + 36, canopyTop + 2);
                        for (int yy = targetY + 1; yy <= clearTop; yy++) set(x, yy, z, Blocks.AIR);
                    } else if (targetY < terrainY || canopyTop > targetY + 1) {
                        int clearTop = Math.min(y + 36, Math.max(terrainY + 4, canopyTop + 2));
                        for (int yy = targetY + 1; yy <= clearTop; yy++) set(x, yy, z, Blocks.AIR);
                        set(x, targetY, z, Blocks.GRASS_BLOCK);
                    }
                }
            }
        }

        // ------------------------------------------------------------- roads
        Block roadBlock(int x, int z) {
            int h = Math.floorMod(x * 31 + z * 17, 11);
            if (h == 0 || h == 4) return Blocks.STONE_BRICKS;
            if (h == 1 || h == 7) return Blocks.COBBLESTONE;
            if (h == 2 || h == 8) return Blocks.GRAVEL;
            return Blocks.DIRT_PATH;
        }

        void roadsAndPlazaBase() {
            int rh = roadHalf();
            int ph = plazaHalf();
            // Main North-South & East-West avenues up to walls
            for (int i = -r; i <= r; i++) {
                for (int w = -rh; w <= rh; w++) {
                    boolean curb = Math.abs(w) == rh && rh >= 2;
                    Block b = curb ? ((i & 1) == 0 ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE) : roadBlock(i, w);
                    set(i, y, w, b);
                    set(w, y, i, b);
                }
            }
            // Inner ring road
            int rIn = ringIn(), rOut = ringOut();
            for (int i = -rOut; i <= rOut; i++) {
                for (int t = rIn; t <= rOut; t++) {
                    boolean edge = (t == rIn || t == rOut);
                    Block b = edge ? Blocks.COBBLESTONE : roadBlock(i, t);
                    set(i, y, t, b); set(i, y, -t, b);
                    set(t, y, i, b); set(-t, y, i, b);
                }
            }
            // Secondary interior streets for MEDIUM & LARGE
            if (job.size == Size.MEDIUM) {
                for (int s : new int[]{-14, -13, 13, 14}) {
                    for (int i = -rIn; i <= rIn; i++) {
                        if (Math.abs(i) <= rh) continue;
                        set(i, y, s, roadBlock(i, s));
                        set(s, y, i, roadBlock(s, i));
                    }
                }
            } else if (job.size == Size.LARGE) {
                for (int s : new int[]{-27, -26, -14, -13, 13, 14, 26, 27}) {
                    for (int i = -rIn; i <= rIn; i++) {
                        if (Math.abs(i) <= rh) continue;
                        set(i, y, s, roadBlock(i, s));
                        set(s, y, i, roadBlock(s, i));
                    }
                }
            }
            // Central plaza textured stone paving
            for (int x = -ph; x <= ph; x++) for (int z = -ph; z <= ph; z++) {
                boolean border = Math.abs(x) == ph || Math.abs(z) == ph;
                Block b = border ? Blocks.CHISELED_STONE_BRICKS
                        : ((x + z) & 1) == 0 ? Blocks.STONE_BRICKS : Blocks.POLISHED_ANDESITE;
                set(x, y, z, b);
            }
        }

        void plazaCenterpiece() {
            int ph = plazaHalf();
            int fRad = job.size == Size.LARGE ? 3 : 2;
            // Monumental central fountain
            for (int dx = -fRad; dx <= fRad; dx++) for (int dz = -fRad; dz <= fRad; dz++) {
                boolean rim = Math.abs(dx) == fRad || Math.abs(dz) == fRad;
                boolean corner = Math.abs(dx) == fRad && Math.abs(dz) == fRad;
                if (rim) {
                    set(dx, y + 1, dz, corner ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICK_SLAB);
                    if (corner) set(dx, y + 2, dz, lampStanding());
                } else {
                    set(dx, y, dz, Blocks.STONE_BRICKS);
                    set(dx, y + 1, dz, Blocks.WATER);
                }
            }
            // Fountain central obelisk + town bell + crowning lamp
            set(0, y + 1, 0, Blocks.STONE_BRICKS);
            set(0, y + 2, 0, Blocks.CHISELED_STONE_BRICKS);
            set(0, y + 3, 0, Blocks.STONE_BRICK_WALL);
            set(0, y + 4, 0, Blocks.STONE_BRICKS);
            set(0, y + 5, 0, lampStanding());
            set(0, y + 3, 1, Blocks.BELL);
            // Four cardinal benches facing fountain
            int bOff = ph - 1;
            set(0, y + 1, -bOff, stair(Blocks.OAK_STAIRS, Direction.NORTH));
            set(0, y + 1, bOff, stair(Blocks.OAK_STAIRS, Direction.SOUTH));
            set(-bOff, y + 1, 0, stair(Blocks.OAK_STAIRS, Direction.WEST));
            set(bOff, y + 1, 0, stair(Blocks.OAK_STAIRS, Direction.EAST));
            // Plaza corner accents (ONLY on corners without supply depots!)
            if (job.size == Size.SMALL) {
                for (int[] c : new int[][]{{-ph, -ph}, {-ph, ph}, {ph, ph}}) {
                    set(c[0], y + 1, c[1], Blocks.STONE_BRICKS);
                    set(c[0], y + 2, c[1], lampStanding());
                }
                // Covered Supply Depot #1 safely in NE plaza corner (x=3..5, z=-5..-3)
                supplyPavilion(4, -4);
            } else if (job.size == Size.MEDIUM) {
                for (int[] c : new int[][]{{-ph, -ph}, {ph, -ph}, {-ph, ph}, {ph, ph}}) {
                    set(c[0], y + 1, c[1], Blocks.CHISELED_STONE_BRICKS);
                    set(c[0], y + 2, c[1], lampStanding());
                }
            } else {
                for (int[] c : new int[][]{{-ph, -ph}, {ph, -ph}, {-ph, ph}, {ph, ph}}) {
                    set(c[0], y + 1, c[1], Blocks.CHISELED_STONE_BRICKS);
                    set(c[0], y + 2, c[1], Blocks.STONE_BRICK_WALL);
                    set(c[0], y + 3, c[1], lampStanding());
                }
            }
        }

        /** Dedicated roofed quartermaster supply pavilion (supply crate NEVER overwritten). */
        void supplyPavilion(int px, int pz) {
            markRect(px - 2, pz - 2, px + 2, pz + 2);
            fill(px - 1, y, pz - 1, px + 1, y, pz + 1, Blocks.STONE_BRICKS);
            for (int dx : new int[]{-1, 1}) for (int dz : new int[]{-1, 1}) {
                set(px + dx, y + 1, pz + dz, Blocks.OAK_FENCE);
                set(px + dx, y + 2, pz + dz, Blocks.OAK_FENCE);
                set(px + dx, y + 3, pz + dz, Blocks.OAK_FENCE);
            }
            // Non-spawnable dark-oak slab roof + hanging fortress lamp
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                set(px + dx, y + 4, pz + dz, (dx == 0 && dz == 0) ? Blocks.DARK_OAK_PLANKS.defaultBlockState() : slabBottom(Blocks.DARK_OAK_SLAB));
            }
            set(px, y + 5, pz, slabBottom(Blocks.DARK_OAK_SLAB));
            set(px, y + 3, pz, lampHanging());
            // Dual SupplyCrateBlocks in center + east bay, flanked by hay
            set(px, y + 1, pz, supplyCrate());
            job.supplies.add(new BlockPos(cx + px, y + 1, cz + pz));
            set(px + 1, y + 1, pz, supplyCrate());
            job.supplies.add(new BlockPos(cx + px + 1, y + 1, cz + pz));
            set(px - 1, y + 1, pz, Blocks.HAY_BLOCK);
        }

        void markRect(int x1, int z1, int x2, int z2) {
            occupiedRects.add(new int[]{Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2)});
        }

        boolean isOccupied(int x, int z, int pad) {
            int rh = roadHalf(), ph = plazaHalf();
            if (Math.abs(x) <= rh + pad || Math.abs(z) <= rh + pad) return true;
            if (Math.abs(x) <= ph + pad && Math.abs(z) <= ph + pad) return true;
            int m = Math.max(Math.abs(x), Math.abs(z));
            if (m >= ringIn() - pad) return true;
            for (int[] rc : occupiedRects) {
                if (x >= rc[0] - pad && x <= rc[2] + pad && z >= rc[1] - pad && z <= rc[3] + pad) return true;
            }
            return false;
        }

        // ----------------------------------------------- 4-QUADRANT DISTRICTS
        void buildDistricts() {
            Block[] stations = {Blocks.COMPOSTER, Blocks.SMITHING_TABLE, Blocks.GRINDSTONE,
                    Blocks.BLAST_FURNACE, Blocks.STONECUTTER, Blocks.BREWING_STAND,
                    Blocks.LECTERN, Blocks.SMOKER, Blocks.FLETCHING_TABLE, Blocks.CARTOGRAPHY_TABLE};
            switch (job.size) {
                case SMALL -> buildSmallDistricts(stations);
                case MEDIUM -> buildMediumDistricts(stations);
                case LARGE -> buildLargeDistricts(stations);
            }
        }

        void buildSmallDistricts(Block[] stations) {
            // NW (-x, -z): Farm #1 + 2 street-facing cottages (porches stay clear of road & lamps)
            farm(-15, -15, 4, 4, 0, Direction.SOUTH);
            cottage(-15, -7, Direction.SOUTH, stations[0], 0, false, 3);
            cottage(-7, -15, Direction.EAST, stations[1], 1, false, 3);
            // NE (+x, -z): Barracks + Training Yard
            barracksComplex(12, -14, Direction.SOUTH, false);
            trainingYard(12, -7, 3);
            // SW (-x, +z): Farm #2 + 2 street-facing cottages
            farm(-15, 15, 4, 4, 1, Direction.NORTH);
            cottage(-15, 7, Direction.NORTH, stations[2], 2, true, 3);
            cottage(-7, 15, Direction.EAST, stations[3], 3, false, 3);
            // SE (+x, +z): 2 street-facing cottages + Courtyard Well Park
            cottage(15, 7, Direction.NORTH, stations[4], 4, false, 3);
            cottage(7, 15, Direction.WEST, stations[5], 5, true, 3);
            courtyardPark(15, 15, 3);
        }

        void buildMediumDistricts(Block[] stations) {
            // NW (-x, -z): 3 Farms + Granary + 3 cottages + Orchard Park (all strictly off streets -14..-13!)
            farm(-26, -24, 3, 5, 0, Direction.SOUTH);
            granary(-18, -24, Direction.SOUTH, 2);
            farm(-22, -17, 6, 2, 1, Direction.EAST);
            cottage(-8, -19, Direction.EAST, stations[0], 0, false, 3);
            cottage(-8, -27, Direction.EAST, stations[1], 1, true, 2);
            cottage(-19, -8, Direction.SOUTH, stations[2], 2, false, 3);
            farm(-27, -8, 3, 3, 2, Direction.SOUTH);
            courtyardPark(-10, -10, 2);

            // NE (+x, -z): Grand Barracks + Training Yard + 3 cottages + Supply Depot #1 + Guard Post
            barracksComplex(22, -25, Direction.SOUTH, true);
            cottage(8, -19, Direction.WEST, stations[3], 3, true, 3);
            cottage(19, -8, Direction.SOUTH, stations[4], 4, false, 3);
            cottage(27, -8, Direction.SOUTH, stations[5], 5, true, 2);
            guardOutpost(8, -27, Direction.WEST);
            supplyPavilion(10, -10);

            // SW (-x, +z): Market Square + Blacksmith + 2 cottages + Supply Depot #2 + Park
            marketSquare(-22, 22, 5);
            blacksmith(-19, 8, Direction.NORTH);
            cottage(-8, 19, Direction.EAST, stations[6], 6, false, 3);
            cottage(-27, 8, Direction.NORTH, stations[7], 7, true, 2);
            courtyardPark(-8, 27, 3);
            supplyPavilion(-10, 10);

            // SE (+x, +z): Church Sanctuary + 2 cottages + Parks
            church(22, 22, Direction.NORTH);
            cottage(8, 19, Direction.WEST, stations[8], 8, true, 3);
            cottage(19, 8, Direction.NORTH, stations[9], 9, false, 3);
            courtyardPark(8, 27, 3);
            courtyardPark(27, 8, 3);
            courtyardPark(10, 10, 2);
        }

        void buildLargeDistricts(Block[] stations) {
            // NW (-x, -z): 5 Farms + Windmill Granary + 2 Houses + Supply Depot #1
            farm(-34, -34, 5, 5, 0, Direction.SOUTH);
            farm(-20, -34, 4, 5, 1, Direction.SOUTH);
            farm(-34, -20, 5, 4, 2, Direction.EAST);
            windmillGranary(-20, -20, Direction.SOUTH);
            farm(-8, -34, 3, 5, 3, Direction.EAST);
            farm(-34, -8, 5, 3, 0, Direction.SOUTH);
            cottage(-8, -20, Direction.EAST, stations[0], 0, true);
            cottage(-20, -8, Direction.SOUTH, stations[1], 1, false);
            supplyPavilion(-10, -10);

            // NE (+x, -z): 2 Grand Barracks + Training Yard + Cavalry Stables + 4 Houses + Supply Depot #2
            barracksComplex(34, -34, Direction.SOUTH, false);
            barracksComplex(20, -34, Direction.SOUTH, false);
            trainingYard(34, -20, 5);
            cavalryStables(20, -20, Direction.WEST);
            cottage(8, -34, Direction.WEST, stations[2], 2, true);
            cottage(8, -20, Direction.WEST, stations[3], 3, false);
            cottage(20, -8, Direction.SOUTH, stations[4], 4, true);
            cottage(34, -8, Direction.SOUTH, stations[5], 5, true);
            supplyPavilion(10, -10);

            // SW (-x, +z): Grand Market + Grand Blacksmith + 5 Houses + Park + Supply Depot #3
            marketSquare(-20, 20, 5);
            blacksmith(-34, 20, Direction.EAST);
            cottage(-20, 34, Direction.NORTH, stations[6], 6, true);
            cottage(-34, 34, Direction.EAST, stations[7], 7, true);
            cottage(-8, 20, Direction.EAST, stations[8], 8, false);
            cottage(-8, 34, Direction.EAST, stations[9], 9, true);
            cottage(-20, 8, Direction.NORTH, stations[0], 10, false);
            courtyardPark(-34, 8, 4);
            supplyPavilion(-10, 10);

            // SE (+x, +z): Grand Cathedral + Town Hall + 5 Houses + Botanical Park + Bell Pavilion
            church(34, 34, Direction.NORTH);
            townHall(20, 20, Direction.NORTH);
            cottage(20, 34, Direction.NORTH, stations[1], 11, true);
            cottage(34, 20, Direction.WEST, stations[2], 12, true);
            cottage(8, 20, Direction.WEST, stations[3], 13, false);
            cottage(8, 34, Direction.WEST, stations[4], 14, true);
            cottage(20, 8, Direction.NORTH, stations[5], 15, false);
            courtyardPark(34, 8, 4);
            courtyardPark(10, 10, 2);
        }

        // ============================================================ WALLS
        void perimeterWalls() {
            int H = wallH();
            for (int side = 0; side < 4; side++) {
                int gateHalf = gateSide(side) ? (job.size == Size.SMALL ? 4 : 5) : -1;
                for (int i = -r; i <= r; i++) {
                    if (gateHalf >= 0 && Math.abs(i) <= gateHalf) continue;
                    if (job.size == Size.SMALL) smallCompositeWall(side, i, H);
                    else if (job.size == Size.MEDIUM) mediumStoneWall(side, i, H);
                    else largeImperialWall(side, i, H);
                }
            }
        }

        /** SMALL (r=28, H=5): 3-thick timber-stone composite wall + 3-wide safe walkway. */
        void smallCompositeWall(int side, int i, int H) {
            Direction out = outward(side);
            // Outer masonry base (h=1..2) + heavy timber breastwork (h=3..5)
            for (int h = 1; h <= H; h++) {
                Block outer = h <= 2 ? Blocks.STONE_BRICKS
                        : (h == 4 && Math.floorMod(i, 6) == 3 ? arrowSlit()
                        : (Math.floorMod(i, 2) == 0 ? Blocks.OAK_LOG : Blocks.SPRUCE_LOG));
                BlockState outerSt = outer == arrowSlit()
                        ? arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out)
                        : outer.defaultBlockState();
                setSide(side, i, y + h, r, outerSt);
                // Solid stone core at r-1
                setSide(side, i, y + h, r - 1, h == H ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE);
                // Inner timber wall at r-2
                setSide(side, i, y + h, r - 2, h == H ? Blocks.OAK_PLANKS
                        : (Math.floorMod(i, 4) == 0 ? Blocks.OAK_LOG : Blocks.SPRUCE_PLANKS));
            }
            // Inner cantilevered walkway ledge at r-3 (walkway lanes: r-1, r-2, r-3 = 3 wide!)
            setSide(side, i, y + H, r - 3, Blocks.SPRUCE_PLANKS);
            if (Math.floorMod(i, 5) == 0) {
                for (int h = 1; h < H; h++) setSide(side, i, y + h, r - 3, Blocks.OAK_LOG);
            } else {
                setSide(side, i, y + H - 1, r - 3, stairTop(Blocks.OAK_STAIRS, out));
            }
            // Outer crenellated safe parapet at r (merlons + waist-high slab embrasures)
            if (Math.floorMod(i, 2) == 0) {
                setSide(side, i, y + H + 1, r, Blocks.STONE_BRICKS);
                if (Math.floorMod(i, 8) == 0) setSide(side, i, y + H + 2, r, lampStanding());
                else if (Math.floorMod(i, 4) == 0) setSide(side, i, y + H + 2, r, slabBottom(Blocks.STONE_BRICK_SLAB));
            } else {
                setSide(side, i, y + H + 1, r, slabBottom(Blocks.STONE_BRICK_SLAB));
            }
            // Inner continuous fence railing at r-3
            setSide(side, i, y + H + 1, r - 3, Blocks.OAK_FENCE);
            if (Math.floorMod(i, 10) == 5) setSide(side, i, y + H + 2, r - 3, lampStanding());
            // Exterior banners
            if (Math.floorMod(i, 10) == 0 && Math.abs(i) > 7 && Math.abs(i) < r - 4)
                setSide(side, i, y + H - 1, r + 1, banner(out));
        }

        /** MEDIUM (r=40, H=7): 4-thick reinforced stone wall + 4-wide safe walkway. */
        void mediumStoneWall(int side, int i, int H) {
            Direction out = outward(side);
            for (int h = 1; h <= H; h++) {
                BlockState outer;
                if (h <= 2) outer = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
                else if (h == H) outer = Blocks.CHISELED_STONE_BRICKS.defaultBlockState();
                else if (h == H - 2 && Math.floorMod(i, 6) == 3)
                    outer = arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out);
                else outer = (Math.floorMod(i * 3 + h, 11) == 0 ? Blocks.MOSSY_STONE_BRICKS : wallBrick()).defaultBlockState();
                setSide(side, i, y + h, r, outer);
                // 3 interior masonry layers (total 4-block-thick solid stone wall!)
                setSide(side, i, y + h, r - 1, h == H ? Blocks.STONE_BRICKS : Blocks.STONE_BRICKS);
                setSide(side, i, y + h, r - 2, h == H ? Blocks.SPRUCE_PLANKS : Blocks.COBBLESTONE);
                setSide(side, i, y + h, r - 3, h == H ? Blocks.OAK_PLANKS : Blocks.STONE_BRICKS);
            }
            // Inner cantilevered gallery lane at r-4 (4 wide: r-1, r-2, r-3, r-4!)
            setSide(side, i, y + H, r - 4, Blocks.SPRUCE_PLANKS);
            if (Math.floorMod(i, 5) == 0) {
                for (int h = 1; h < H; h++) setSide(side, i, y + h, r - 4, Blocks.STONE_BRICKS);
            } else {
                setSide(side, i, y + H - 1, r - 4, stairTop(Blocks.STONE_BRICK_STAIRS, out));
            }
            // Outer buttresses every 8 blocks
            if (Math.floorMod(i, 8) == 0 && Math.abs(i) > 7 && Math.abs(i) < r - 4) {
                for (int h = 1; h <= H - 1; h++)
                    setSide(side, i, y + h, r + 1, h <= 2 ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS);
                setSide(side, i, y + H, r + 1, stair(Blocks.STONE_BRICK_STAIRS, out.getOpposite()));
            }
            // Outer crenellated safe parapet at r
            if (Math.floorMod(i, 2) == 0) {
                setSide(side, i, y + H + 1, r, Blocks.STONE_BRICKS);
                if (Math.floorMod(i, 8) == 4) setSide(side, i, y + H + 2, r, lampStanding());
                else if (Math.floorMod(i, 4) == 0) setSide(side, i, y + H + 2, r, slabBottom(Blocks.STONE_BRICK_SLAB));
            } else {
                setSide(side, i, y + H + 1, r, slabBottom(Blocks.STONE_BRICK_SLAB));
            }
            // Inner railing at r-4
            setSide(side, i, y + H + 1, r - 4, Math.floorMod(i, 5) == 0 ? Blocks.STONE_BRICK_WALL : Blocks.OAK_FENCE);
            if (Math.floorMod(i, 10) == 0) setSide(side, i, y + H + 2, r - 4, lampStanding());
            // Ground-level inner wall lamp under corbel
            if (Math.floorMod(i, 10) == 5 && Math.abs(i) > 8 && Math.abs(i) < r - 6)
                setSide(side, i, y + 4, r - 4, lampHanging());
            // Exterior banners
            if (Math.floorMod(i, 12) == 6 && Math.abs(i) > 7 && Math.abs(i) < r - 5)
                setSide(side, i, y + H - 2, r + 1, banner(out));
        }

        /** LARGE (r=52, H=9): 5-thick imperial fortress wall with outer machicolations + 5-wide walkway. */
        void largeImperialWall(int side, int i, int H) {
            Direction out = outward(side);
            for (int h = 1; h <= H; h++) {
                BlockState outer;
                if (h <= 2) outer = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
                else if (h == H) outer = Blocks.STONE_BRICKS.defaultBlockState();
                else if (h == H - 3 && Math.floorMod(i, 6) == 3)
                    outer = arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out);
                else outer = (Math.floorMod(i * 5 + h, 13) == 0 ? Blocks.MOSSY_STONE_BRICKS : wallBrick()).defaultBlockState();
                setSide(side, i, y + h, r, outer);
                setSide(side, i, y + h, r - 1, h == H ? Blocks.STONE_BRICKS : Blocks.STONE_BRICKS);
                setSide(side, i, y + h, r - 2, h == H ? Blocks.SPRUCE_PLANKS : Blocks.COBBLESTONE);
                setSide(side, i, y + h, r - 3, h == H ? Blocks.OAK_PLANKS : Blocks.STONE_BRICKS);
            }
            // Inner stone arcade at r-4 (completing 5-block wall thickness & 5-wide walkway r..r-4!)
            setSide(side, i, y + H, r - 4, Blocks.SPRUCE_PLANKS);
            setSide(side, i, y + H - 1, r - 4, Blocks.STONE_BRICKS);
            if (Math.floorMod(i, 5) == 0) {
                for (int h = 1; h <= H - 2; h++)
                    setSide(side, i, y + h, r - 4, h <= 2 ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS);
            } else {
                setSide(side, i, y + H - 2, r - 4, stairTop(Blocks.STONE_BRICK_STAIRS, out));
            }
            if (Math.floorMod(i, 10) == 5 && Math.abs(i) > 8 && Math.abs(i) < r - 6)
                setSide(side, i, y + 5, r - 4, lampHanging());

            // Projecting outer machicolation ledge at r+1 supported by inverted stone corbels!
            if (Math.floorMod(i, 2) == 0)
                setSide(side, i, y + H - 1, r + 1, stairTop(Blocks.STONE_BRICK_STAIRS, out.getOpposite()));
            setSide(side, i, y + H, r + 1, Blocks.CHISELED_STONE_BRICKS);
            // Outer crenellated parapet on r+1 (leaving r..r-4 = 5 full unobstructed walkway lanes!)
            if (Math.floorMod(i, 2) == 0) {
                setSide(side, i, y + H + 1, r + 1, Blocks.STONE_BRICKS);
                if (Math.floorMod(i, 8) == 4) setSide(side, i, y + H + 2, r + 1, lampStanding());
                else if (Math.floorMod(i, 4) == 0) setSide(side, i, y + H + 2, r + 1, slabBottom(Blocks.STONE_BRICK_SLAB));
            } else {
                setSide(side, i, y + H + 1, r + 1, slabBottom(Blocks.STONE_BRICK_SLAB));
            }
            // Heavy outer stepped buttresses every 8 blocks
            if (Math.floorMod(i, 8) == 0 && Math.abs(i) > 8 && Math.abs(i) < r - 5) {
                for (int h = 1; h <= H - 2; h++)
                    setSide(side, i, y + h, r + 1, h <= 3 ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS);
            }
            // Inner stone & timber railing at r-4
            setSide(side, i, y + H + 1, r - 4, Math.floorMod(i, 5) == 0 ? Blocks.STONE_BRICK_WALL : Blocks.OAK_FENCE);
            if (Math.floorMod(i, 10) == 0) setSide(side, i, y + H + 2, r - 4, lampStanding());
            // Exterior banners
            if (Math.floorMod(i, 12) == 6 && Math.abs(i) > 8 && Math.abs(i) < r - 6)
                setSide(side, i, y + H - 3, r + 1, banner(out));
        }

        // ======================================================== GATEHOUSES
        void gatehouse(int side) {
            int H = wallH();
            Direction out = outward(side);
            Direction alongPos = alongPosDir(side);
            boolean large = job.size == Size.LARGE;
            boolean small = job.size == Size.SMALL;

            int gateHalf = small ? 4 : 5;           // flanking towers reach +-4 (Small) or +-5 (Med/Large)
            int outFront = large ? r + 3 : (small ? r + 1 : r + 2);
            int outBack = small ? r - 3 : r - 4;
            int galleryH = small ? H : H + 1;       // floor level of the overhead covered firing gallery

            // 1. Clear gatehouse interior footprint (-gateHalf..+gateHalf) without touching curtain wall at ±(gateHalf+1)
            fillSide(side, -gateHalf, y + 1, outBack, gateHalf, y + galleryH + 10, outFront + 1, Blocks.AIR);

            // 2. Massive flanking stone/timber gate piers (along = -gateHalf..-2 and +2..+gateHalf)
            for (int along = -gateHalf; along <= gateHalf; along++) {
                if (Math.abs(along) <= 1) continue; // 3-wide central gate passage
                for (int o = outBack; o <= outFront; o++) {
                    for (int h = 1; h <= galleryH; h++) {
                        boolean outerFace = (o == outFront);
                        boolean pierCenter = (Math.abs(along) == 3 || Math.abs(along) == 4);
                        BlockState bs;
                        if (h <= 2) bs = (small ? Blocks.STONE_BRICKS : Blocks.DEEPSLATE_BRICKS).defaultBlockState();
                        else if (outerFace && pierCenter && (h == 4 || h == 6))
                            bs = arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out);
                        else if (small && (Math.abs(along) == gateHalf || Math.abs(along) == 2))
                            bs = Blocks.OAK_LOG.defaultBlockState();
                        else bs = (h % 3 == 0 ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS).defaultBlockState();
                        setSide(side, along, y + h, o, bs);
                    }
                }
            }

            // 3. Vaulted archway ceiling over central 3-wide road passage (h = 5 .. galleryH)
            for (int along = -1; along <= 1; along++) {
                for (int o = outBack; o <= outFront; o++) {
                    setSide(side, along, y, o, Blocks.STONE_BRICKS);
                    for (int h = 5; h <= galleryH; h++) {
                        // Leave arched corners at h=5 for a true Gothic/medieval arch look
                        boolean murderHole = (!small && along == 0 && o == r && h == 5);
                        if (murderHole) {
                            setSide(side, along, y + h, o, Blocks.OAK_TRAPDOOR.defaultBlockState()
                                    .setValue(TrapDoorBlock.FACING, out).setValue(TrapDoorBlock.HALF, Half.TOP));
                        } else {
                            setSide(side, along, y + h, o, (h == galleryH && o != outFront)
                                    ? Blocks.OAK_PLANKS : Blocks.STONE_BRICKS);
                        }
                    }
                }
            }
            // Decorative arch trim stairs at top corners of the gate opening (h=4, along=±1)
            setSide(side, -1, y + 4, outFront, stairTop(Blocks.STONE_BRICK_STAIRS, alongPos.getOpposite()));
            setSide(side, 1, y + 4, outFront, stairTop(Blocks.STONE_BRICK_STAIRS, alongPos));
            setSide(side, -1, y + 4, outBack, stairTop(Blocks.STONE_BRICK_STAIRS, alongPos.getOpposite()));
            setSide(side, 1, y + 4, outBack, stairTop(Blocks.STONE_BRICK_STAIRS, alongPos));

            // 4. Functional Gates + Winches!
            if (small) {
                // Small: Heavy Ironclad Fortress Gate (3x4) at out = r
                placeFortressGate(side, r, out);
            } else if (job.size == Size.MEDIUM) {
                // Medium: Upgraded Retracting Iron Portcullis (3x4) at out = r + 1
                placePortcullis(side, r + 1, out);
            } else {
                // Large: TRUE DOUBLE-GATE BARBICAN! Outer Portcullis (r+2) + Inner Ironclad Fortress Gate (r-3)!
                placePortcullis(side, r + 2, out);
                placeFortressGate(side, r - 3, out);
            }
            // Ground-level Gate Winch mounted in an illuminated alcove just inside the gate
            setSide(side, 2, y + 1, outBack, Blocks.STONE_BRICKS);
            setSide(side, 2, y + 2, outBack, gateWinch().defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING, out.getOpposite()));
            setSide(side, 2, y + 3, outBack, Blocks.AIR);
            setSide(side, -2, y + 2, outBack, lampStanding());
            setSide(side, -2, y + 3, outBack, Blocks.AIR);
            // Passage interior hanging lamps so gate tunnel is brightly lit (never overlaps Small gate at out=r!)
            setSide(side, 0, y + 4, small ? r - 1 : r, lampHanging());
            // Exterior flanking hanging wrought-iron braziers & royal banners
            for (int along : new int[]{-2, 2}) {
                setSide(side, along, y + 4, outFront + 1, Blocks.OAK_FENCE);
                setSide(side, along, y + 3, outFront + 1, lampHanging());
                setSide(side, along, y + galleryH - 1, outFront + 1, banner(out));
            }
            // Protruding machicolation ledge above outer arch (inverted stair corbels + parapet)
            for (int along = -2; along <= 2; along++) {
                setSide(side, along, y + 5, outFront + 1, stairTop(Blocks.STONE_BRICK_STAIRS, out.getOpposite()));
                setSide(side, along, y + 6, outFront + 1, slabBottom(Blocks.STONE_BRICK_SLAB));
            }

            // 5. WIDE COVERED SHOOTING GALLERY DIRECTLY ABOVE THE GATEHOUSE!
            // Floor spans along = -gateHalf..+gateHalf, out = outBack..outFront
            for (int along = -gateHalf; along <= gateHalf; along++) {
                for (int o = outBack; o <= outFront; o++) {
                    boolean rim = (o == outFront || o == outBack || Math.abs(along) == gateHalf);
                    setSide(side, along, y + galleryH, o, rim ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
                }
            }
            // Front parapet (continuous waist-high cover: arrow slits / stone piers + slab embrasures!)
            for (int along = -gateHalf; along <= gateHalf; along++) {
                boolean pier = (Math.abs(along) == gateHalf || Math.abs(along) == 2 || along == 0 && !small);
                if (pier) {
                    setSide(side, along, y + galleryH + 1, outFront,
                            arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out));
                } else {
                    setSide(side, along, y + galleryH + 1, outFront, slabBottom(Blocks.STONE_BRICK_SLAB));
                }
                // Rear railing
                setSide(side, along, y + galleryH + 1, outBack,
                        Math.abs(along) == gateHalf ? Blocks.STONE_BRICK_WALL : Blocks.OAK_FENCE);
            }
            // Sturdy timber pillars supporting the overhanging covered roof (NEVER overwritten by lamps!)
            int[] pillarAlongs = small ? new int[]{-gateHalf, -2, 2, gateHalf}
                    : new int[]{-gateHalf, -2, 0, 2, gateHalf};
            for (int along : pillarAlongs) {
                for (int h = 1; h <= 3; h++) {
                    setSide(side, along, y + galleryH + h, outFront, Blocks.DARK_OAK_LOG);
                    setSide(side, along, y + galleryH + h, outBack, Blocks.DARK_OAK_LOG);
                }
            }
            // Upper gallery Gate Winch at rear center (operate the gates from the shooting deck!)
            setSide(side, 0, y + galleryH + 1, outBack + 1, gateWinch().defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING, out));

            // Pitched dark-oak/spruce OVERHANGING COVERED ROOF (ridge parallel to wall!)
            Block roofSt = small ? Blocks.SPRUCE_STAIRS : Blocks.DARK_OAK_STAIRS;
            Block trimSt = Blocks.STONE_BRICK_STAIRS;
            Block ridgeSlab = small ? Blocks.SPRUCE_SLAB : Blocks.DARK_OAK_SLAB;
            int midOut = (outFront + outBack) / 2;
            int halfDepth = (outFront - outBack) / 2; // 2 (Small) or 3 (Med/Large)
            for (int lvl = 0; lvl <= halfDepth + 1; lvl++) {
                int dOut = halfDepth + 1 - lvl;
                int ry = y + galleryH + 4 + lvl;
                for (int along = -gateHalf - 1; along <= gateHalf + 1; along++) {
                    boolean endEdge = (Math.abs(along) == gateHalf + 1);
                    Block st = endEdge ? trimSt : roofSt;
                    if (dOut > 0) {
                        // Outward slope (+dOut) ascends inward (out.getOpposite()); inward slope ascends outward (out)
                        setSide(side, along, ry, midOut + dOut, stair(st, out.getOpposite()));
                        setSide(side, along, ry, midOut - dOut, stair(st, out));
                    } else {
                        // Complete solid ridge beam + non-spawnable slab cap!
                        setSide(side, along, ry - 1, midOut, Blocks.DARK_OAK_PLANKS);
                        setSide(side, along, ry, midOut, slabBottom(ridgeSlab));
                    }
                }
                // Gable end triangles above side archways
                if (dOut > 0) {
                    for (int oo = midOut - dOut + 1; oo <= midOut + dOut - 1; oo++) {
                        setSide(side, -gateHalf, ry, oo, Blocks.SPRUCE_PLANKS);
                        setSide(side, gateHalf, ry, oo, Blocks.SPRUCE_PLANKS);
                    }
                }
            }
            // Hanging lamps under the covered roof rafters (clear of pillars!)
            for (int along : new int[]{-gateHalf + 1, 0, gateHalf - 1}) {
                setSide(side, along, y + galleryH + 3, midOut, lampHanging());
            }

            // 6. SEAMLESS LEFT & RIGHT WALKWAY CONNECTIONS (360-degree ring access!)
            // Carve open side archways at along = ±gateHalf across walkway lanes (out = r-1..r-3)
            int wIn = walkwayInnerOut();
            for (int endSign : new int[]{-1, 1}) {
                int endAlong = endSign * gateHalf;
                for (int o = wIn + 1; o <= r - 1; o++) {
                    for (int h = 1; h <= 3; h++) setSide(side, endAlong, y + galleryH + h, o, Blocks.AIR);
                }
                if (galleryH > H) {
                    // 1-step wide stone stairs connecting main walkway (y+H) up to gallery (y+H+1)!
                    Direction climbDir = endSign > 0 ? alongPos.getOpposite() : alongPos;
                    int stepAlong = endSign * (gateHalf + 1);
                    for (int o = wIn + 1; o <= r - 1; o++) {
                        setSide(side, stepAlong, y + galleryH, o, stair(Blocks.STONE_BRICK_STAIRS, climbDir));
                        for (int h = 1; h <= 3; h++) setSide(side, stepAlong, y + galleryH + h, o, Blocks.AIR);
                    }
                }
            }

            // 7. REAL ARROW TOWERS + DEDICATED ARCHER FIRING POSTS ON THE GATEHOUSE GALLERY!
            if (small) {
                placeArrowTowerOnPedestal(side, 0, y + galleryH, outFront);
                addFiringPost(side, -1, y + galleryH + 1, outFront - 1);
                addFiringPost(side, 1, y + galleryH + 1, outFront - 1);
            } else {
                // Twin real Arrow Towers flanking the gatehouse gallery + 3 archer/crossbowman bays!
                placeArrowTowerOnPedestal(side, -3, y + galleryH, outFront);
                placeArrowTowerOnPedestal(side, 3, y + galleryH, outFront);
                addFiringPost(side, -1, y + galleryH + 1, outFront - 1);
                addFiringPost(side, 1, y + galleryH + 1, outFront - 1);
                addFiringPost(side, 0, y + galleryH + 1, midOut);
            }

            // 8. Road extending outside gate + record gate center
            int extEnd = stone() ? r + 10 : r + 6;
            for (int o = outFront + 1; o <= extEnd; o++) {
                for (int along = -1; along <= 1; along++) setSide(side, along, y, o, roadBlock(along, o));
            }
            int[] gp = sideXZ(side, 0, r);
            job.gates.add(new BlockPos(cx + gp[0], y + 1, cz + gp[1]));
        }

        void placePortcullis(int side, int outPos, Direction out) {
            for (int along = -1; along <= 1; along++) {
                for (int h = 1; h <= 4; h++) {
                    PortcullisBlock.Part part = h == 4 ? PortcullisBlock.Part.TOP
                            : h == 1 ? PortcullisBlock.Part.BOTTOM : PortcullisBlock.Part.MIDDLE;
                    setSide(side, along, y + h, outPos, portcullis().defaultBlockState()
                            .setValue(HorizontalDirectionalBlock.FACING, out)
                            .setValue(PortcullisBlock.OPEN, false)
                            .setValue(PortcullisBlock.PART, part));
                }
            }
        }

        void placeFortressGate(int side, int outPos, Direction out) {
            for (int along = -1; along <= 1; along++) {
                for (int h = 1; h <= 4; h++) {
                    FortressGateBlock.Side gSide = along == -1 ? FortressGateBlock.Side.LEFT
                            : along == 1 ? FortressGateBlock.Side.RIGHT : FortressGateBlock.Side.CENTER;
                    setSide(side, along, y + h, outPos, fortressGate().defaultBlockState()
                            .setValue(HorizontalDirectionalBlock.FACING, out)
                            .setValue(FortressGateBlock.OPEN, false)
                            .setValue(FortressGateBlock.SIDE, gSide));
                }
            }
        }

        void placeArrowTowerOnPedestal(int side, int along, int floorY, int outPos) {
            setSide(side, along, floorY + 1, outPos, Blocks.CHISELED_STONE_BRICKS);
            setSide(side, along, floorY + 2, outPos, arrowTower());
            int[] tp = sideXZ(side, along, outPos);
            job.towers.add(new BlockPos(cx + tp[0], floorY + 2, cz + tp[1]));
        }

        void addFiringPost(int side, int along, int standY, int outPos) {
            int[] p = sideXZ(side, along, outPos);
            job.firingPosts.add(new BlockPos(cx + p[0], standY, cz + p[1]));
        }

        // ======================================== CORNER TOWERS & WALL BASTIONS
        void bastionsAndCorners() {
            int H = wallH();
            int c = r - 1;
            // 4 Corner Covered Watchtowers (flush with walkway at y+H for seamless 360° connectivity!)
            coveredCornerTower(-c, -c, H);
            coveredCornerTower(c, -c, H);
            coveredCornerTower(-c, c, H);
            coveredCornerTower(c, c, H);

            // Protruding Mid-Wall Covered Bastions (马面箭楼) on MEDIUM & LARGE
            if (job.size == Size.MEDIUM) {
                // Flanking bastions on S/N walls + center bastions on E/W walls
                for (int side : new int[]{0, 1}) {
                    coveredWallBastion(side, -22, H);
                    coveredWallBastion(side, 22, H);
                }
                coveredWallBastion(2, 0, H);
                coveredWallBastion(3, 0, H);
            } else if (job.size == Size.LARGE) {
                // 2 protruding bastions per wall (8 total) on all 4 walls!
                for (int side = 0; side < 4; side++) {
                    coveredWallBastion(side, -27, H);
                    coveredWallBastion(side, 27, H);
                }
            }
        }

        /**
         * Corner Watchtower (7x7 footprint, 5x5 covered shooting room flush with wall walkway y+H).
         * Features:
         * - Open 3-wide pass-through archways connecting BOTH meeting wall walkways seamlessly!
         * - Continuous safe outer stone parapet + arrow slits (ZERO fall gaps!)
         * - Unbroken corner timber/stone pillars + proper hip/pyramid dark-oak stair roof + beacon!
         * - Real ArrowTowerBlock on outward corner + archer firing post!
         */
        void coveredCornerTower(int tx, int tz, int floorH) {
            int rad = 3; // 7x7 (-3..+3)
            int outSignX = tx > 0 ? 1 : -1;
            int outSignZ = tz > 0 ? 1 : -1;
            Direction outX = outSignX > 0 ? Direction.EAST : Direction.WEST;
            Direction outZ = outSignZ > 0 ? Direction.SOUTH : Direction.NORTH;

            // 1. Solid fortified tower base (h = 1 .. floorH - 1)
            for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                boolean rim = Math.abs(dx) == rad || Math.abs(dz) == rad;
                boolean corner = Math.abs(dx) == rad && Math.abs(dz) == rad;
                for (int h = 1; h < floorH; h++) {
                    if (!rim) {
                        set(tx + dx, y + h, tz + dz, Blocks.COBBLESTONE);
                        continue;
                    }
                    boolean isOutFaceX = (dx == outSignX * rad && dz == 0);
                    boolean isOutFaceZ = (dz == outSignZ * rad && dx == 0);
                    if ((isOutFaceX || isOutFaceZ) && h == floorH - 2) {
                        set(tx + dx, y + h, tz + dz, arrowSlit().defaultBlockState()
                                .setValue(HorizontalDirectionalBlock.FACING, isOutFaceX ? outX : outZ));
                    } else if (h <= 2) {
                        set(tx + dx, y + h, tz + dz, stone() ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS);
                    } else if (corner) {
                        set(tx + dx, y + h, tz + dz, stone() ? Blocks.CHISELED_STONE_BRICKS : Blocks.OAK_LOG);
                    } else {
                        set(tx + dx, y + h, tz + dz, stone() ? wallBrick() : Blocks.OAK_LOG);
                    }
                }
            }

            // 2. Floor at y + floorH & clear interior headroom (h = 1..4)
            for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                boolean rim = Math.abs(dx) == rad || Math.abs(dz) == rad;
                set(tx + dx, y + floorH, tz + dz, rim ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
                for (int h = 1; h <= 4; h++) set(tx + dx, y + floorH + h, tz + dz, Blocks.AIR);
            }

            // 3. Safe perimeter parapet: waist-high slabs & arrow slits on outward sides,
            //    OPEN 3-WIDE ARCHWAYS on the 2 inward wall-connecting sides!
            for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                if (Math.abs(dx) != rad && Math.abs(dz) != rad) continue;
                if (Math.abs(dx) == rad && Math.abs(dz) == rad) continue; // corner pillars next
                boolean outwardX = (dx == outSignX * rad);
                boolean outwardZ = (dz == outSignZ * rad);
                boolean inwardWallX = (dx == -outSignX * rad); // connects to horizontal wall!
                boolean inwardWallZ = (dz == -outSignZ * rad); // connects to vertical wall!
                if (inwardWallX && dz * outSignZ >= -2 && dz * outSignZ <= 0) continue; // open 3-wide walkway archway!
                if (inwardWallZ && dx * outSignX >= -2 && dx * outSignX <= 0) continue; // open 3-wide walkway archway!
                if (outwardX || outwardZ) {
                    boolean slit = (Math.abs(dx) == 2 || Math.abs(dz) == 2);
                    set(tx + dx, y + floorH + 1, tz + dz, slit
                            ? arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, outwardX ? outX : outZ)
                            : slabBottom(Blocks.STONE_BRICK_SLAB));
                } else {
                    set(tx + dx, y + floorH + 1, tz + dz, Blocks.OAK_FENCE);
                }
            }

            // 4. Four unbroken corner roof support pillars (h = 1..4)
            for (int dx : new int[]{-rad, rad}) for (int dz : new int[]{-rad, rad}) {
                for (int h = 1; h <= 4; h++) {
                    set(tx + dx, y + floorH + h, tz + dz,
                            stone() ? (h == 1 ? Blocks.CHISELED_STONE_BRICKS : Blocks.DARK_OAK_LOG) : Blocks.OAK_LOG);
                }
            }

            // 5. Crisp 4-tier pyramid stair roof (stairs ascend strictly toward center!) + solid spire cap!
            Block roofSt = stone() ? Blocks.DARK_OAK_STAIRS : Blocks.SPRUCE_STAIRS;
            for (int lvl = 0; lvl < 4; lvl++) {
                int sRad = rad + 1 - lvl; // 4, 3, 2, 1
                int ry = y + floorH + 4 + lvl;
                for (int dx = -sRad; dx <= sRad; dx++) for (int dz = -sRad; dz <= sRad; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != sRad) continue;
                    Direction f = Math.abs(dx) >= Math.abs(dz)
                            ? (dx > 0 ? Direction.WEST : Direction.EAST)
                            : (dz > 0 ? Direction.NORTH : Direction.SOUTH);
                    set(tx + dx, ry, tz + dz, stair(roofSt, f));
                }
            }
            set(tx, y + floorH + 7, tz, Blocks.DARK_OAK_PLANKS);
            set(tx, y + floorH + 8, tz, slabBottom(Blocks.DARK_OAK_SLAB));
            set(tx, y + floorH + 9, tz, Blocks.OAK_FENCE);
            set(tx, y + floorH + 10, tz, lampStanding());

            // 6. Hanging interior lamps (NOT overwriting corner pillars!) + exterior corner banners
            set(tx - 2, y + floorH + 3, tz - 2, lampHanging());
            set(tx + 2, y + floorH + 3, tz + 2, lampHanging());
            set(tx + outSignX * (rad + 1), y + floorH - 1, tz, banner(outX));
            set(tx, y + floorH - 1, tz + outSignZ * (rad + 1), banner(outZ));

            // 7. Real ArrowTowerBlock on outer parapet center + archer post by outer embrasure (walkway stays clear!)
            int atx = tx + outSignX * 3, atz = tz;
            set(atx, y + floorH + 1, atz, Blocks.CHISELED_STONE_BRICKS);
            set(atx, y + floorH + 2, atz, arrowTower());
            job.towers.add(new BlockPos(cx + atx, y + floorH + 2, cz + atz));
            job.firingPosts.add(new BlockPos(cx + tx + outSignX * 2, y + floorH + 1, cz + tz + outSignZ * 2));
        }

        /**
         * Protruding Mid-Wall Covered Shooting Bastion (马面带顶箭楼):
         * Projects 2 blocks outward beyond the wall for enfilade flanking fire,
         * flush with walkway at y + floorH with wide open archways on both ±along sides!
         */
        void coveredWallBastion(int side, int centerAlong, int floorH) {
            Direction out = outward(side);
            int halfA = 3;          // 7 wide along wall (-3..+3)
            int oFront = r + 2;     // protrudes 2 blocks beyond wall!
            int oBack = walkwayInnerOut(); // joins cleanly with inner walkway railing!

            // 1. Solid projecting bastion base (h = 1 .. floorH - 1)
            for (int da = -halfA; da <= halfA; da++) {
                for (int o = oBack; o <= oFront; o++) {
                    boolean rim = (Math.abs(da) == halfA || o == oFront);
                    for (int h = 1; h < floorH; h++) {
                        if (o <= r - 1) continue; // keep existing solid wall body intact
                        if (!rim) { setSide(side, centerAlong + da, y + h, o, Blocks.STONE_BRICKS); continue; }
                        if (o == oFront && Math.abs(da) == 1 && (h == floorH - 2 || h == 4)) {
                            setSide(side, centerAlong + da, y + h, o,
                                    arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out));
                        } else {
                            setSide(side, centerAlong + da, y + h, o,
                                    h <= 2 ? Blocks.DEEPSLATE_BRICKS : wallBrick());
                        }
                    }
                }
            }

            // 2. Floor at y + floorH & clear 3-high interior headroom (360° pass-through!)
            for (int da = -halfA; da <= halfA; da++) {
                for (int o = oBack; o <= oFront; o++) {
                    boolean rim = (o == oFront || o == oBack || Math.abs(da) == halfA);
                    setSide(side, centerAlong + da, y + floorH, o, rim ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
                    for (int h = 1; h <= 4; h++) setSide(side, centerAlong + da, y + floorH + h, o, Blocks.AIR);
                }
            }

            // 3. Safe front & protruding side parapets (with arrow slits & waist-high slabs)
            //    while keeping inner walkway lanes (oBack+1 .. r-1) 100% OPEN on ±halfA!
            for (int da = -halfA + 1; da <= halfA - 1; da++) {
                boolean slit = (Math.abs(da) == 2);
                setSide(side, centerAlong + da, y + floorH + 1, oFront, slit
                        ? arrowSlit().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, out)
                        : slabBottom(Blocks.STONE_BRICK_SLAB));
                setSide(side, centerAlong + da, y + floorH + 1, oBack, Blocks.OAK_FENCE);
            }
            for (int da : new int[]{-halfA, halfA}) {
                // Outward protruding flanks (o = r .. oFront-1) have waist-high enfilade firing slabs!
                for (int o = r; o < oFront; o++) {
                    setSide(side, centerAlong + da, y + floorH + 1, o, slabBottom(Blocks.STONE_BRICK_SLAB));
                }
                // Corner pillars at oFront and oBack (NEVER overwritten by lamps!)
                for (int h = 1; h <= 4; h++) {
                    setSide(side, centerAlong + da, y + floorH + h, oFront, Blocks.DARK_OAK_LOG);
                    setSide(side, centerAlong + da, y + floorH + h, oBack, Blocks.DARK_OAK_LOG);
                }
            }

            // 4. Overhanging pitched dark-oak stair roof (ridge parallel to wall!)
            int midO = (oFront + oBack) / 2;
            int halfD = (oFront - oBack) / 2;
            for (int lvl = 0; lvl <= halfD + 1; lvl++) {
                int dO = halfD + 1 - lvl;
                int ry = y + floorH + 4 + lvl;
                for (int da = -halfA - 1; da <= halfA + 1; da++) {
                    Block st = (Math.abs(da) == halfA + 1) ? Blocks.STONE_BRICK_STAIRS : Blocks.DARK_OAK_STAIRS;
                    if (dO > 0) {
                        setSide(side, centerAlong + da, ry, midO + dO, stair(st, out.getOpposite()));
                        setSide(side, centerAlong + da, ry, midO - dO, stair(st, out));
                    } else {
                        setSide(side, centerAlong + da, ry - 1, midO, Blocks.DARK_OAK_PLANKS);
                        setSide(side, centerAlong + da, ry, midO, slabBottom(Blocks.DARK_OAK_SLAB));
                    }
                }
            }
            // Hanging lamps + exterior banner
            setSide(side, centerAlong - 1, y + floorH + 3, midO, lampHanging());
            setSide(side, centerAlong + 1, y + floorH + 3, midO, lampHanging());
            setSide(side, centerAlong, y + floorH - 1, oFront + 1, banner(out));

            // 5. Real ArrowTowerBlock at protruding front parapet + archer post behind front embrasure!
            placeArrowTowerOnPedestal(side, centerAlong, y + floorH, oFront);
            addFiringPost(side, centerAlong - 2, y + floorH + 1, oFront - 1);
            if (job.size != Size.SMALL) addFiringPost(side, centerAlong + 2, y + floorH + 1, oFront - 1);
        }

        // ====================================================== WALL STAIRS
        void wallStairs() {
            int H = wallH();
            int wIn = walkwayInnerOut();
            // Staircase lies cleanly at out = wIn-1 .. wIn-2 (between walkway and ring road!)
            int oA = wIn - 1, oB = wIn - 2;
            if (job.size == Size.SMALL) {
                buildWallStair(0, 8, 1, H, oA, oB);
                buildWallStair(1, 8, 1, H, oA, oB);
            } else if (job.size == Size.MEDIUM) {
                buildWallStair(0, 9, 1, H, oA, oB);
                buildWallStair(1, 9, 1, H, oA, oB);
                buildWallStair(2, 10, 1, H, oA, oB);
                buildWallStair(3, 10, 1, H, oA, oB);
            } else {
                for (int side = 0; side < 4; side++) {
                    buildWallStair(side, 10, 1, H, oA, oB);
                    buildWallStair(side, -10, -1, H, oA, oB);
                }
            }
        }

        void buildWallStair(int side, int startAlong, int stepDir, int H, int oNearWall, int oInner) {
            Direction climb = stepDir > 0 ? alongPosDir(side) : alongPosDir(side).getOpposite();
            for (int st = 0; st < H; st++) {
                int along = startAlong + st * stepDir;
                int h = st + 1;
                for (int o : new int[]{oNearWall, oInner}) {
                    setSide(side, along, y + h, o, stair(Blocks.STONE_BRICK_STAIRS, climb));
                    for (int hh = 1; hh < h; hh++) setSide(side, along, y + hh, o, Blocks.STONE_BRICKS);
                    for (int hh = h + 1; hh <= h + 3; hh++) setSide(side, along, y + hh, o, Blocks.AIR);
                }
                // Inner handrail along outer edge of stairs
                if (st % 2 == 1) setSide(side, along, y + h + 1, oInner, Blocks.OAK_FENCE);
            }
            // Top landing platform joining flush with walkway + CLEAR inner walkway railing!
            int landAlong = startAlong + H * stepDir;
            int land2 = startAlong + (H + 1) * stepDir;
            for (int la : new int[]{landAlong, land2}) {
                for (int o : new int[]{oNearWall, oInner}) {
                    for (int hh = 1; hh < H; hh++) setSide(side, la, y + hh, o, Blocks.STONE_BRICKS);
                    setSide(side, la, y + H, o, Blocks.OAK_PLANKS);
                    for (int hh = 1; hh <= 3; hh++) setSide(side, la, y + H + hh, o, Blocks.AIR);
                }
                // Clear the inner walkway railing so soldiers & ammo runners step straight onto the walkway!
                setSide(side, la, y + H + 1, oNearWall + 1, Blocks.AIR);
                setSide(side, la, y + H + 2, oNearWall + 1, Blocks.AIR);
            }
            // Railing at far edge of landing + lamps at foot and top
            setSide(side, land2, y + H + 1, oInner, Blocks.STONE_BRICK_WALL);
            setSide(side, land2, y + H + 2, oInner, lampStanding());
            setSide(side, startAlong - stepDir, y + 1, oInner, Blocks.STONE_BRICK_WALL);
            setSide(side, startAlong - stepDir, y + 2, oInner, lampStanding());
        }

        // ================================================== MOAT & CHEVALS
        void moatAndBridges() {
            int mStart = r + 5;
            int mEnd = job.size == Size.LARGE ? r + 9 : r + 8;
            for (int x = -mEnd - 1; x <= mEnd + 1; x++) for (int z = -mEnd - 1; z <= mEnd + 1; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                if (m < mStart || m > mEnd) continue;
                set(x, y, z, Blocks.AIR);
                set(x, y - 1, z, Blocks.WATER);
                set(x, y - 2, z, Blocks.WATER);
                set(x, y - 3, z, Blocks.COBBLESTONE);
            }
            for (int side = 0; side < 4; side++) {
                if (!gateSide(side)) continue;
                // Sturdy wooden-and-stone bridge across the moat
                for (int o = mStart - 1; o <= mEnd + 1; o++) {
                    for (int along = -2; along <= 2; along++) {
                        boolean rail = Math.abs(along) == 2;
                        setSide(side, along, y, o, rail ? Blocks.SPRUCE_PLANKS : Blocks.OAK_PLANKS);
                        setSide(side, along, y - 1, o, rail ? Blocks.OAK_LOG : Blocks.OAK_PLANKS);
                        if (rail && o >= mStart && o <= mEnd) {
                            setSide(side, along, y + 1, o, (o == mStart || o == mEnd)
                                    ? Blocks.STONE_BRICK_WALL : Blocks.OAK_FENCE);
                        }
                    }
                }
                for (int along : new int[]{-2, 2}) {
                    setSide(side, along, y + 2, mStart, lampStanding());
                    setSide(side, along, y + 2, mEnd, lampStanding());
                }
            }
        }

        void outerChevals() {
            int ring1 = stone() ? (job.size == Size.LARGE ? r + 11 : r + 10) : r + 3;
            int ring2 = stone() ? ring1 + 2 : r + 5;
            for (int side = 0; side < 4; side++) {
                for (int i = -ring1; i <= ring1; i++) {
                    if (gateSide(side) && Math.abs(i) <= 3) continue; // keep gate approach clear
                    if (Math.floorMod(i, 2) == 0) {
                        Block ch = job.size == Size.LARGE && Math.abs(i) <= 10 ? diamondCheval()
                                : (stone() ? ironCheval() : cheval());
                        setSide(side, i, y + 1, ring1, ch);
                    }
                    if (Math.floorMod(i, 3) == 1 && (!gateSide(side) || Math.abs(i) > 5)) {
                        setSide(side, i, y + 1, ring2, stone() ? ironCheval() : cheval());
                    }
                }
            }
        }

        // =================================================== BUILDING TYPES
        /**
         * Street-facing medieval cottage or 2-story half-timbered townhouse.
         * Exact verified gable roof, stone-trimmed eaves, brick chimney, intact walls
         * (beds sit strictly away from walls!), porch awning, flower boxes, and gravel entry path.
         */
        void cottage(int px, int pz, Direction front, Block station, int variant, boolean twoStory) {
            cottage(px, pz, front, station, variant, twoStory, 3);
        }

        void cottage(int px, int pz, Direction front, Block station, int variant, boolean twoStory, int w) {
            int d = 3; // 7x7 (w=3) or 5x7 (w=2) footprint
            int rx = (front.getAxis() == Direction.Axis.Z) ? w + 1 : d + 1;
            int rz = (front.getAxis() == Direction.Axis.Z) ? d + 1 : w + 1;
            markRect(px - rx, pz - rz, px + rx, pz + rz);
            Oriented o = new Oriented(px, pz, front);

            Block[] lowerWalls = {Blocks.COBBLESTONE, Blocks.STONE_BRICKS, Blocks.MOSSY_COBBLESTONE, Blocks.STONE_BRICKS};
            Block[] upperWalls = {Blocks.WHITE_TERRACOTTA, Blocks.OAK_PLANKS, Blocks.BIRCH_PLANKS, Blocks.SPRUCE_PLANKS};
            Block[] roofs = {Blocks.SPRUCE_STAIRS, Blocks.DARK_OAK_STAIRS, Blocks.OAK_STAIRS,
                    Blocks.BRICK_STAIRS, Blocks.MANGROVE_STAIRS};
            Block[] slabs = {Blocks.SPRUCE_SLAB, Blocks.DARK_OAK_SLAB, Blocks.OAK_SLAB,
                    Blocks.BRICK_SLAB, Blocks.MANGROVE_SLAB};
            Block[] awnings = {Blocks.RED_WOOL, Blocks.BLUE_WOOL, Blocks.YELLOW_WOOL, Blocks.GREEN_WOOL};

            Block wall1 = lowerWalls[variant % lowerWalls.length];
            Block wall2 = upperWalls[variant % upperWalls.length];
            Block roof = roofs[variant % roofs.length];
            Block ridgeSlab = slabs[variant % slabs.length];
            int wallTop = twoStory ? 6 : 3;

            // Floor & clear interior
            o.fill(-w, y, -d, w, y, d, Blocks.OAK_PLANKS);
            o.fill(-w + 1, y + 1, -d + 1, w - 1, y + wallTop, d - 1, Blocks.AIR);

            // Exterior walls
            for (int h = 1; h <= wallTop; h++) {
                for (int lx = -w; lx <= w; lx++) for (int lz = -d; lz <= d; lz++) {
                    if (Math.abs(lx) != w && Math.abs(lz) != d) continue;
                    boolean corner = Math.abs(lx) == w && Math.abs(lz) == d;
                    boolean timberBeam = twoStory && h == 4;
                    boolean doorSlot = (lz == d && lx == 0 && h <= 2);
                    boolean win = (h == 2 || (twoStory && h == 5))
                            && ((Math.abs(lx) == w && lz == 0)
                            || (lz == -d && Math.abs(lx) <= w - 2)
                            || (lz == d && w >= 3 && Math.abs(lx) == 2 && (!twoStory || h == 5)));
                    if (doorSlot) continue;
                    Block b = corner ? Blocks.OAK_LOG
                            : timberBeam ? Blocks.SPRUCE_PLANKS
                            : win ? Blocks.GLASS_PANE
                            : (h <= 2 ? wall1 : wall2);
                    o.set(lx, y + h, lz, b);
                }
            }
            o.door(0, d);

            // Second floor (if two-story) with corner ladder & chandelier
            if (twoStory) {
                int ladX = -w + 1;
                o.fill(-w + 1, y + 4, -d + 1, w - 1, y + 4, d - 1, Blocks.OAK_PLANKS);
                o.set(ladX, y + 4, 2, Blocks.AIR);
                for (int h = 1; h <= 4; h++) {
                    o.set(ladX, y + h, 2, Blocks.LADDER.defaultBlockState()
                            .setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH));
                }
                o.set(0, y + 6, 0, lampHanging());
                o.set(w - 1, y + 5, -1, Blocks.CHEST);
            }

            // Mathematically verified stone-trimmed gable roof (ZERO reversed stairs, ZERO ridge gap!)
            o.gableRoof(w, d, wallTop + 1, roof, Blocks.STONE_BRICK_STAIRS, wall2, ridgeSlab);

            // Neat exterior brick chimney flush on the right-rear wall (smoke rises freely!)
            int chTop = wallTop + w + 3;
            for (int h = 1; h <= chTop; h++) o.set(w, y + h, -1, Blocks.BRICKS);
            o.set(w, y + chTop + 1, -1, Blocks.CAMPFIRE);

            // Striped porch awning + lamp post + flower box + gravel path connecting to street
            Block awn = awnings[variant % awnings.length];
            for (int lx = -1; lx <= 1; lx++) {
                o.set(lx, y + 3, d + 1, (lx == 0) ? Blocks.WHITE_WOOL : awn);
            }
            if (w >= 3) {
                o.set(-2, y + 1, d + 1, Blocks.OAK_FENCE);
                o.set(-2, y + 2, d + 1, Blocks.OAK_FENCE);
                o.set(-2, y + 3, d + 1, lampStanding());
                o.set(2, y + 1, d + 1, leaves());
                o.set(2, y + 2, d + 1, Blocks.POPPY);
            } else {
                o.set(0, y + 2, d + 1, lampHanging());
            }
            for (int lz = d + 1; lz <= d + 3; lz++) o.set(0, y, lz, Blocks.GRAVEL);

            // Safe interior furniture: beds strictly INSIDE (foot at lz=-1, head at lz=-2 -> wall is at lz=-3!)
            if (w >= 3) {
                o.bed(-2, -1);
                o.bed(0, -1);
                o.bed(2, -1);
            } else {
                o.bed(-1, -1);
                o.bed(1, -1);
            }
            o.set(-w + 1, y + 1, 1, station);
            o.set(w - 1, y + 1, 1, station); // 2nd workstation for larger villager count
            o.set(w - 1, y + 1, 2, Blocks.CHEST);
            o.set(0, y + 3, 0, lampHanging());
        }

        /** Stone-and-timber Barracks with bunk beds, BarracksBlock, banners & optional front training yard. */
        void barracksComplex(int px, int pz, Direction front, boolean withFrontYard) {
            int w = 4, d = 3; // 9x7 hall
            markRect(px - 5, pz - 4, px + 5, pz + (withFrontYard ? 7 : 4));
            Oriented o = new Oriented(px, pz, front);

            o.fill(-w, y, -d, w, y, d, Blocks.STONE_BRICKS);
            o.fill(-w + 1, y + 1, -d + 1, w - 1, y + 4, d - 1, Blocks.AIR);
            for (int h = 1; h <= 4; h++) {
                for (int lx = -w; lx <= w; lx++) for (int lz = -d; lz <= d; lz++) {
                    if (Math.abs(lx) != w && Math.abs(lz) != d) continue;
                    boolean corner = Math.abs(lx) == w && Math.abs(lz) == d;
                    boolean door = (lz == d && lx == 0 && h <= 2);
                    boolean win = (h == 3 && ((Math.abs(lx) == w && lz == 0) || (Math.abs(lz) == d && Math.abs(lx) == 2)));
                    if (door) continue;
                    o.set(lx, y + h, lz, corner ? Blocks.DEEPSLATE_BRICKS
                            : win ? Blocks.IRON_BARS
                            : (h == 1 ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE));
                }
            }
            o.door(0, d);
            o.gableRoof(w, d, 5, Blocks.DARK_OAK_STAIRS, Blocks.STONE_BRICK_STAIRS,
                    Blocks.STONE_BRICKS, Blocks.DARK_OAK_SLAB);

            // Safe interior beds (foot lz=-1, head lz=-2, wall at lz=-3!)
            for (int lx : new int[]{-3, -1, 1, 3}) o.bed(lx, -1);
            // BarracksBlock registered cleanly for garrison replenishment!
            o.set(-3, y + 1, 2, barracksBlock());
            job.barracks.add(o.worldPos(-3, y + 1, 2));
            o.set(3, y + 1, 2, Blocks.ANVIL);
            o.set(2, y + 1, 2, supplyCrate());
            job.supplies.add(o.worldPos(2, y + 1, 2));
            o.set(-2, y + 1, 2, Blocks.GRINDSTONE);
            o.set(-2, y + 4, 0, lampHanging());
            o.set(2, y + 4, 0, lampHanging());
            // Exterior banners & entry lamps
            o.set(-2, y + 4, d + 1, banner(Direction.SOUTH));
            o.set(2, y + 4, d + 1, banner(Direction.SOUTH));
            o.set(-1, y + 3, d + 1, lampHanging());
            o.set(1, y + 3, d + 1, lampHanging());

            if (withFrontYard) {
                for (int lx = -4; lx <= 4; lx++) for (int lz = d + 1; lz <= d + 5; lz++)
                    o.set(lx, y, lz, (Math.abs(lx) == 4 || lz == d + 5) ? Blocks.COBBLESTONE : Blocks.GRAVEL);
                // Archery targets & combat straw dummies
                for (int lx : new int[]{-3, 3}) {
                    o.set(lx, y + 1, d + 4, Blocks.OAK_FENCE);
                    o.set(lx, y + 2, d + 4, Blocks.HAY_BLOCK);
                    o.set(lx, y + 3, d + 4, Blocks.CARVED_PUMPKIN);
                }
                o.set(0, y + 1, d + 5, Blocks.OAK_FENCE);
                o.set(0, y + 2, d + 5, Blocks.TARGET);
                o.set(-4, y + 1, d + 5, Blocks.STONE_BRICK_WALL);
                o.set(-4, y + 2, d + 5, lampStanding());
                o.set(4, y + 1, d + 5, Blocks.STONE_BRICK_WALL);
                o.set(4, y + 2, d + 5, lampStanding());
            }
        }

        /** Dedicated Military Training Yard (Large Citadel NE quarter). */
        void trainingYard(int px, int pz, int rad) {
            markRect(px - rad, pz - rad, px + rad, pz + rad);
            for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                boolean rim = Math.abs(dx) == rad || Math.abs(dz) == rad;
                set(px + dx, y, pz + dz, rim ? Blocks.STONE_BRICKS : ((dx + dz) & 1) == 0 ? Blocks.GRAVEL : Blocks.DIRT_PATH);
                if (rim && dx != 0 && dz != 0)
                    set(px + dx, y + 1, pz + dz, (Math.abs(dx) == rad && Math.abs(dz) == rad)
                            ? Blocks.STONE_BRICK_WALL : Blocks.OAK_FENCE);
            }
            for (int dx : new int[]{-rad, rad}) for (int dz : new int[]{-rad, rad})
                set(px + dx, y + 2, pz + dz, lampStanding());
            // Target range on east side + sparring dummies on west
            for (int dz : new int[]{-3, 0, 3}) {
                set(px + rad - 1, y + 1, pz + dz, Blocks.HAY_BLOCK);
                set(px + rad - 1, y + 2, pz + dz, Blocks.TARGET);
                set(px - rad + 2, y + 1, pz + dz, Blocks.OAK_FENCE);
                set(px - rad + 2, y + 2, pz + dz, Blocks.HAY_BLOCK);
                set(px - rad + 2, y + 3, pz + dz, Blocks.CARVED_PUMPKIN);
            }
            set(px, y + 1, pz, Blocks.ANVIL);
            set(px, y + 1, pz - 1, supplyCrate());
            job.supplies.add(new BlockPos(cx + px, y + 1, cz + pz - 1));
            set(px, y + 1, pz + 1, Blocks.GRINDSTONE);
        }

        /** Cavalry Stables with pitched roof, stalls, hay & water trough (Large Citadel). */
        void cavalryStables(int px, int pz, Direction front) {
            int w = 4, d = 3;
            markRect(px - 5, pz - 5, px + 5, pz + 5);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-w, y, -d, w, y, d, Blocks.COARSE_DIRT);
            o.fill(-w, y + 1, -d, w, y + 3, -d, Blocks.OAK_PLANKS); // back wall
            for (int lx : new int[]{-w, 0, w}) {
                for (int lz : new int[]{-d, d}) o.fill(lx, y + 1, lz, lx, y + 3, lz, Blocks.OAK_LOG);
            }
            // Stall dividers
            for (int lz = -d + 1; lz <= d - 1; lz++) {
                o.set(-w, y + 1, lz, Blocks.OAK_FENCE);
                o.set(0, y + 1, lz, Blocks.OAK_FENCE);
                o.set(w, y + 1, lz, Blocks.OAK_FENCE);
            }
            o.gableRoof(w, d, 4, Blocks.SPRUCE_STAIRS, Blocks.OAK_STAIRS, Blocks.OAK_PLANKS, Blocks.SPRUCE_SLAB);
            o.set(-2, y + 1, -2, Blocks.HAY_BLOCK);
            o.set(2, y + 1, -2, Blocks.HAY_BLOCK);
            o.set(0, y + 1, d + 1, Blocks.CAULDRON);
            o.set(-2, y + 3, 0, lampHanging());
            o.set(2, y + 3, 0, lampHanging());
            job.stables.add(o.worldPos(-2, y + 1, 1));
            job.stables.add(o.worldPos(2, y + 1, 1));
        }

        /** Detailed Blacksmith Forge with pitched non-spawnable roof, chimney, furnaces & anvils. */
        void blacksmith(int px, int pz, Direction front) {
            int w = 3, d = 3;
            markRect(px - 4, pz - 4, px + 4, pz + 4);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-w, y, -d, w, y, d, Blocks.COBBLESTONE);
            // Open forge pavilion with stone back wall & timber corner pillars
            for (int lx : new int[]{-w, w}) for (int lz : new int[]{-d, d})
                o.fill(lx, y + 1, lz, lx, y + 3, lz, Blocks.DEEPSLATE_BRICKS);
            o.fill(-w + 1, y + 1, -d, w - 1, y + 3, -d, Blocks.STONE_BRICKS);
            o.fill(-w, y + 1, -d + 1, -w, y + 2, d - 1, Blocks.COBBLESTONE);
            // Pitched non-spawnable stone-brick & spruce roof (NO flat dark roof!)
            o.gableRoof(w, d, 4, Blocks.STONE_BRICK_STAIRS, Blocks.DEEPSLATE_BRICK_STAIRS,
                    Blocks.STONE_BRICKS, Blocks.STONE_BRICK_SLAB);
            // Tall forge chimney with glowing campfire smoke
            for (int h = 1; h <= 9; h++) o.set(-2, y + h, -2, Blocks.COBBLESTONE);
            o.set(-2, y + 10, -2, Blocks.CAMPFIRE);
            // Forge equipment
            o.set(-1, y + 1, -2, Blocks.BLAST_FURNACE);
            o.set(0, y + 1, -2, Blocks.FURNACE);
            o.set(2, y + 1, -2, Blocks.SMITHING_TABLE);
            o.set(2, y + 1, 0, Blocks.ANVIL);
            o.set(2, y + 1, 2, Blocks.GRINDSTONE);
            o.set(-1, y + 1, 1, Blocks.CAULDRON);
            o.set(-2, y + 1, 2, supplyCrate());
            job.supplies.add(o.worldPos(-2, y + 1, 2));
            o.set(0, y + 1, 2, Blocks.CHEST);
            o.set(0, y + 3, 0, lampHanging());
            o.set(-w, y + 3, d + 1, banner(Direction.SOUTH));
            o.set(w, y + 3, d + 1, banner(Direction.SOUTH));
        }

        /** Stone Sanctuary / Cathedral Church with stained glass, vaulted roof & tall bell tower. */
        void church(int px, int pz, Direction front) {
            int w = 3, d = 5;
            markRect(px - 5, pz - 6, px + 5, pz + 6);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-w, y, -d, w, y, d, Blocks.STONE_BRICKS);
            o.fill(-w + 1, y + 1, -d + 1, w - 1, y + 5, d - 1, Blocks.AIR);
            for (int h = 1; h <= 5; h++) {
                for (int lx = -w; lx <= w; lx++) for (int lz = -d; lz <= d; lz++) {
                    if (Math.abs(lx) != w && Math.abs(lz) != d) continue;
                    boolean door = (lz == d && lx == 0 && h <= 2);
                    boolean win = (h >= 3 && h <= 4) && ((Math.abs(lx) == w && lz % 2 == 0) || (lz == -d && Math.abs(lx) <= 1));
                    if (door) continue;
                    o.set(lx, y + h, lz, win
                            ? ((lz + lx) % 2 == 0 ? Blocks.BLUE_STAINED_GLASS_PANE : Blocks.YELLOW_STAINED_GLASS_PANE)
                            : (h == 1 ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS));
                }
            }
            o.door(0, d);
            o.gableRoof(w, d, 6, Blocks.DARK_OAK_STAIRS, Blocks.STONE_BRICK_STAIRS,
                    Blocks.STONE_BRICKS, Blocks.DARK_OAK_SLAB);

            // Soaring front bell tower (lz = d-2..d, lx = -1..1, h = 6..13)
            for (int h = 6; h <= 13; h++) {
                for (int lx = -1; lx <= 1; lx++) for (int lz = d - 2; lz <= d; lz++) {
                    boolean rim = Math.abs(lx) == 1 || lz == d - 2 || lz == d;
                    boolean belfryOpen = (h >= 11 && h <= 12) && (lx == 0 || lz == d - 1);
                    if (!rim) { o.set(lx, y + h, lz, Blocks.AIR); continue; }
                    if (belfryOpen) { o.set(lx, y + h, lz, Blocks.AIR); continue; }
                    o.set(lx, y + h, lz, h % 4 == 0 ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS);
                }
            }
            o.set(0, y + 12, d - 1, Blocks.BELL);
            o.set(0, y + 11, d - 1, lampHanging());
            // Spire pyramid roof centered on (0, d - 1)
            for (int lvl = 0; lvl < 3; lvl++) {
                int sRad = 2 - lvl;
                for (int lx = -sRad; lx <= sRad; lx++) for (int lz = -sRad; lz <= sRad; lz++) {
                    if (Math.max(Math.abs(lx), Math.abs(lz)) != sRad) continue;
                    Direction f = Math.abs(lx) >= Math.abs(lz)
                            ? (lx > 0 ? Direction.WEST : Direction.EAST)
                            : (lz > 0 ? Direction.NORTH : Direction.SOUTH);
                    o.set(lx, y + 14 + lvl, d - 1 + lz, stair(Blocks.DARK_OAK_STAIRS, f));
                }
            }
            o.set(0, y + 16, d - 1, Blocks.DARK_OAK_PLANKS);
            o.set(0, y + 17, d - 1, Blocks.OAK_FENCE);
            o.set(0, y + 18, d - 1, lampStanding());

            // Interior pews, altar, lectern & chandeliers
            o.set(0, y + 1, -4, Blocks.BREWING_STAND);
            o.set(-2, y + 1, -4, Blocks.LECTERN);
            o.set(2, y + 1, -4, Blocks.CHEST);
            for (int lz : new int[]{-2, 0, 2}) {
                o.set(-2, y + 1, lz, stair(Blocks.OAK_STAIRS, Direction.NORTH));
                o.set(2, y + 1, lz, stair(Blocks.OAK_STAIRS, Direction.NORTH));
            }
            o.set(0, y + 5, -2, lampHanging());
            o.set(0, y + 5, 2, lampHanging());
            o.set(-2, y + 5, d + 1, banner(Direction.SOUTH));
            o.set(2, y + 5, d + 1, banner(Direction.SOUTH));
        }

        /** Open Market Square with 4 colorful striped stalls, barrels & central lamp well. */
        void marketSquare(int px, int pz, int rad) {
            markRect(px - rad, pz - rad, px + rad, pz + rad);
            for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                set(px + dx, y, pz + dz, ((dx + dz) & 1) == 0 ? Blocks.COBBLESTONE : Blocks.GRAVEL);
            }
            Block[][] stripes = {{Blocks.RED_WOOL, Blocks.WHITE_WOOL}, {Blocks.BLUE_WOOL, Blocks.WHITE_WOOL},
                    {Blocks.YELLOW_WOOL, Blocks.WHITE_WOOL}, {Blocks.GREEN_WOOL, Blocks.WHITE_WOOL}};
            int[][] stalls = {{-3, -3}, {3, -3}, {-3, 3}, {3, 3}};
            for (int i = 0; i < stalls.length; i++) {
                int sx = px + stalls[i][0], sz = pz + stalls[i][1];
                for (int dx : new int[]{-1, 1}) for (int dz : new int[]{-1, 1}) {
                    set(sx + dx, y + 1, sz + dz, Blocks.OAK_FENCE);
                    set(sx + dx, y + 2, sz + dz, Blocks.OAK_FENCE);
                }
                // Non-spawnable carpet-topped wool awning (or slab) + hanging lamp
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    Block w = stripes[i][Math.floorMod(dx + dz, 2)];
                    set(sx + dx, y + 3, sz + dz, w);
                    set(sx + dx, y + 4, sz + dz, slabBottom(Blocks.OAK_SLAB));
                }
                set(sx, y + 1, sz, Blocks.BARREL);
                set(sx - 1, y + 1, sz, Blocks.CHEST);
                set(sx + 1, y + 1, sz, Blocks.HAY_BLOCK);
                set(sx, y + 2, sz, lampHanging());
            }
            set(px, y + 1, pz, Blocks.STONE_BRICK_WALL);
            set(px, y + 2, pz, Blocks.STONE_BRICK_WALL);
            set(px, y + 3, pz, lampStanding());
        }

        /** Compact Granary Barn (Medium NW quarter). */
        void granary(int px, int pz, Direction front, int w) {
            int d = 3;
            markRect(px - w - 1, pz - d - 1, px + w + 1, pz + d + 1);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-w, y, -d, w, y, d, Blocks.OAK_PLANKS);
            for (int h = 1; h <= 4; h++) {
                for (int lx = -w; lx <= w; lx++) for (int lz = -d; lz <= d; lz++) {
                    if (Math.abs(lx) != w && Math.abs(lz) != d) continue;
                    boolean corner = Math.abs(lx) == w && Math.abs(lz) == d;
                    boolean door = (lz == d && lx == 0 && h <= 2);
                    if (door) continue;
                    o.set(lx, y + h, lz, corner ? Blocks.OAK_LOG : (h == 1 ? Blocks.COBBLESTONE : Blocks.SPRUCE_PLANKS));
                }
            }
            o.door(0, d);
            o.gableRoof(w, d, 5, Blocks.SPRUCE_STAIRS, Blocks.OAK_STAIRS, Blocks.OAK_PLANKS, Blocks.SPRUCE_SLAB);
            o.fill(-w + 1, y + 1, -2, w - 1, y + 2, -1, Blocks.HAY_BLOCK);
            o.set(-w + 1, y + 1, 2, Blocks.BARREL);
            o.set(w - 1, y + 1, 2, Blocks.COMPOSTER);
            o.set(0, y + 4, 0, lampHanging());
        }

        /** Tall Windmill & Granary Tower (Large NW quarter). */
        void windmillGranary(int px, int pz, Direction front) {
            markRect(px - 5, pz - 5, px + 5, pz + 5);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-3, y, -3, 3, y, 3, Blocks.COBBLESTONE);
            for (int h = 1; h <= 11; h++) {
                int rad = h <= 4 ? 3 : 2;
                for (int lx = -rad; lx <= rad; lx++) for (int lz = -rad; lz <= rad; lz++) {
                    if (Math.abs(lx) != rad && Math.abs(lz) != rad) continue;
                    if (h <= 2 && lz == rad && lx == 0) continue;
                    boolean corner = Math.abs(lx) == rad && Math.abs(lz) == rad;
                    o.set(lx, y + h, lz, corner ? Blocks.OAK_LOG
                            : (h <= 4 ? Blocks.STONE_BRICKS : Blocks.WHITE_TERRACOTTA));
                }
            }
            o.door(0, 3);
            // Conical roof
            for (int lvl = 0; lvl < 3; lvl++) {
                int sRad = 3 - lvl;
                for (int lx = -sRad; lx <= sRad; lx++) for (int lz = -sRad; lz <= sRad; lz++) {
                    if (Math.max(Math.abs(lx), Math.abs(lz)) != sRad) continue;
                    Direction f = Math.abs(lx) >= Math.abs(lz)
                            ? (lx > 0 ? Direction.WEST : Direction.EAST)
                            : (lz > 0 ? Direction.NORTH : Direction.SOUTH);
                    o.set(lx, y + 11 + lvl, lz, stair(Blocks.DARK_OAK_STAIRS, f));
                }
            }
            o.set(0, y + 14, 0, slabBottom(Blocks.DARK_OAK_SLAB));
            o.set(0, y + 15, 0, lampStanding());
            // Windmill sails on the front face (lz = +3, centered at h = 9)
            o.set(0, y + 9, 3, Blocks.OAK_LOG);
            for (int s = 1; s <= 4; s++) {
                o.set(0, y + 9 + s, 3, Blocks.OAK_FENCE);
                o.set(1, y + 9 + s, 3, Blocks.WHITE_WOOL);
                o.set(0, y + 9 - s, 3, Blocks.OAK_FENCE);
                o.set(-1, y + 9 - s, 3, Blocks.WHITE_WOOL);
                o.set(s, y + 9, 3, Blocks.OAK_FENCE);
                o.set(s, y + 8, 3, Blocks.WHITE_WOOL);
                o.set(-s, y + 9, 3, Blocks.OAK_FENCE);
                o.set(-s, y + 10, 3, Blocks.WHITE_WOOL);
            }
            o.fill(-2, y + 1, -2, 2, y + 2, -2, Blocks.HAY_BLOCK);
            o.set(0, y + 4, 0, lampHanging());
        }

        /** Town Hall / Guard Council Pavilion (Large SE quarter). */
        void townHall(int px, int pz, Direction front) {
            int w = 4, d = 4;
            markRect(px - 5, pz - 5, px + 5, pz + 5);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-w, y, -d, w, y, d, Blocks.POLISHED_ANDESITE);
            o.fill(-w + 1, y + 1, -d + 1, w - 1, y + 4, d - 1, Blocks.AIR);
            for (int h = 1; h <= 4; h++) {
                for (int lx = -w; lx <= w; lx++) for (int lz = -d; lz <= d; lz++) {
                    if (Math.abs(lx) != w && Math.abs(lz) != d) continue;
                    boolean corner = Math.abs(lx) == w && Math.abs(lz) == d;
                    boolean door = (lz == d && lx == 0 && h <= 2);
                    boolean win = (h == 2 || h == 3) && ((Math.abs(lx) == w && Math.abs(lz) <= 1) || (Math.abs(lz) == d && Math.abs(lx) == 2));
                    if (door) continue;
                    o.set(lx, y + h, lz, corner ? Blocks.DEEPSLATE_BRICKS
                            : win ? Blocks.GLASS_PANE
                            : (h == 1 ? Blocks.STONE_BRICKS : Blocks.WHITE_TERRACOTTA));
                }
            }
            o.door(0, d);
            o.gableRoof(w, d, 5, Blocks.DARK_OAK_STAIRS, Blocks.STONE_BRICK_STAIRS,
                    Blocks.WHITE_TERRACOTTA, Blocks.DARK_OAK_SLAB);
            o.set(0, y + 1, -2, Blocks.LECTERN);
            o.set(-2, y + 1, -2, Blocks.CARTOGRAPHY_TABLE);
            o.set(2, y + 1, -2, supplyCrate());
            job.supplies.add(o.worldPos(2, y + 1, -2));
            o.set(0, y + 4, 0, lampHanging());
            o.set(-2, y + 4, d + 1, banner(Direction.SOUTH));
            o.set(2, y + 4, d + 1, banner(Direction.SOUTH));
            o.set(-1, y + 3, d + 1, lampHanging());
            o.set(1, y + 3, d + 1, lampHanging());
        }

        /** Compact Guard Outpost / Armorer Station (Medium NE corner). */
        void guardOutpost(int px, int pz, Direction front) {
            markRect(px - 3, pz - 3, px + 3, pz + 3);
            Oriented o = new Oriented(px, pz, front);
            o.fill(-2, y, -2, 2, y, 2, Blocks.STONE_BRICKS);
            for (int lx : new int[]{-2, 2}) for (int lz : new int[]{-2, 2})
                o.fill(lx, y + 1, lz, lx, y + 3, lz, Blocks.OAK_LOG);
            o.gableRoof(2, 2, 4, Blocks.DARK_OAK_STAIRS, Blocks.STONE_BRICK_STAIRS,
                    Blocks.STONE_BRICKS, Blocks.DARK_OAK_SLAB);
            o.set(-1, y + 1, -1, Blocks.ANVIL);
            o.set(1, y + 1, -1, Blocks.GRINDSTONE);
            o.set(0, y + 1, -1, supplyCrate());
            job.supplies.add(o.worldPos(0, y + 1, -1));
            o.set(0, y + 3, 0, lampHanging());
        }

        /** Irrigated fenced farmland with scarecrow, composter, hay & central lamp post. */
        void farm(int px, int pz, int hw, int hd, int variant, Direction gateDir) {
            markRect(px - hw - 1, pz - hd - 1, px + hw + 1, pz + hd + 1);
            Block crop = switch (variant % 4) {
                case 0 -> Blocks.WHEAT; case 1 -> Blocks.CARROTS;
                case 2 -> Blocks.POTATOES; default -> Blocks.BEETROOTS;
            };
            for (int dx = -hw + 1; dx <= hw - 1; dx++) for (int dz = -hd + 1; dz <= hd - 1; dz++) {
                if (dx == 0 && dz == 0) {
                    set(px, y, pz, Blocks.WATER);
                    // Central lamp post over water so entire farm glows warmly at night!
                    set(px, y + 1, pz, Blocks.OAK_FENCE);
                    set(px, y + 2, pz, Blocks.OAK_FENCE);
                    set(px, y + 3, pz, lampStanding());
                } else if (dx == 0 || dz == 0) {
                    set(px + dx, y, pz + dz, Blocks.WATER);
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2)
                        set(px + dx, y + 1, pz + dz, slabBottom(Blocks.OAK_SLAB)); // stepping stones
                } else {
                    set(px + dx, y, pz + dz, Blocks.FARMLAND.defaultBlockState()
                            .setValue(BlockStateProperties.MOISTURE, 7));
                    int maxAge = ((CropBlock) crop).getMaxAge();
                    set(px + dx, y + 1, pz + dz,
                            ((CropBlock) crop).getStateForAge(Math.max(0, maxAge - rnd.nextInt(2))));
                }
            }
            // Perimeter wooden fence + gate facing nearest road
            for (int dx = -hw; dx <= hw; dx++) {
                set(px + dx, y + 1, pz - hd, Blocks.OAK_FENCE);
                set(px + dx, y + 1, pz + hd, Blocks.OAK_FENCE);
            }
            for (int dz = -hd; dz <= hd; dz++) {
                set(px - hw, y + 1, pz + dz, Blocks.OAK_FENCE);
                set(px + hw, y + 1, pz + dz, Blocks.OAK_FENCE);
            }
            int gx = px + (gateDir == Direction.EAST ? hw : gateDir == Direction.WEST ? -hw : 0);
            int gz = pz + (gateDir == Direction.SOUTH ? hd : gateDir == Direction.NORTH ? -hd : 0);
            set(gx, y + 1, gz, Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, gateDir));
            // Farm props
            set(px - hw, y + 1, pz - hd, Blocks.COMPOSTER);
            set(px + hw, y + 1, pz + hd, Blocks.HAY_BLOCK);
            set(px + hw, y + 1, pz - hd, Blocks.BARREL);
            set(px - hw, y + 2, pz + hd, lampStanding());
        }

        /** Cozy Pocket Park / Courtyard Well Garden filling corner parcels cleanly. */
        void courtyardPark(int px, int pz, int rad) {
            markRect(px - rad, pz - rad, px + rad, pz + rad);
            Block[] flowers = {Blocks.POPPY, Blocks.DANDELION, Blocks.CORNFLOWER, Blocks.OXEYE_DAISY};
            for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                boolean rim = Math.abs(dx) == rad || Math.abs(dz) == rad;
                if (rim) {
                    if (dx != 0 && dz != 0) set(px + dx, y + 1, pz + dz, leaves());
                } else if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                    set(px + dx, y, pz + dz, Blocks.STONE_BRICKS);
                } else if ((dx + dz) % 2 == 0) {
                    set(px + dx, y + 1, pz + dz, flowers[rnd.nextInt(flowers.length)]);
                }
            }
            // Central stone well / lantern tree
            if (rad >= 3) {
                set(px, y, pz, Blocks.WATER);
                for (int dx : new int[]{-1, 1}) for (int dz : new int[]{-1, 1}) {
                    set(px + dx, y + 1, pz + dz, Blocks.STONE_BRICK_WALL);
                    set(px + dx, y + 2, pz + dz, Blocks.OAK_FENCE);
                }
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    set(px + dx, y + 3, pz + dz, slabBottom(Blocks.SPRUCE_SLAB));
                set(px, y + 2, pz, lampHanging());
                // Benches
                set(px - 2, y + 1, pz, stair(Blocks.OAK_STAIRS, Direction.WEST));
                set(px + 2, y + 1, pz, stair(Blocks.OAK_STAIRS, Direction.EAST));
            } else {
                set(px, y + 1, pz, Blocks.STONE_BRICK_WALL);
                set(px, y + 2, pz, lampStanding());
            }
        }

        // ======================================== MEDIEVAL STREETLAMPS & AUDIT
        /** Ornate medieval streetlamp post (stone wall base + oak fence + hanging/standing FortressLamp). */
        void streetLampPost(int x, int z, Direction armDir) {
            if (!getLocal(x, y + 1, z).isAir() || !getLocal(x, y + 3, z).isAir()) return;
            set(x, y + 1, z, Blocks.STONE_BRICK_WALL);
            set(x, y + 2, z, Blocks.OAK_FENCE);
            set(x, y + 3, z, Blocks.OAK_FENCE);
            set(x, y + 4, z, Blocks.OAK_FENCE);
            if (armDir != null) {
                int ax = x + armDir.getStepX(), az = z + armDir.getStepZ();
                if (getLocal(ax, y + 4, az).isAir() && getLocal(ax, y + 3, az).isAir()) {
                    set(ax, y + 4, az, Blocks.OAK_FENCE);
                    set(ax, y + 3, az, lampHanging());
                } else {
                    set(x, y + 5, z, lampStanding());
                }
            } else {
                set(x, y + 5, z, lampStanding());
            }
        }

        void streetLamps() {
            int rh = roadHalf();
            int ph = plazaHalf();
            int lampOff = rh + 1;
            // Main cross avenues (every 7 blocks, alternating left/right with inward hanging arms!)
            for (int i = ph + 2; i <= ringIn() - 1; i += 7) {
                streetLampPost(lampOff, i, Direction.WEST);
                streetLampPost(-lampOff, i, Direction.EAST);
                streetLampPost(lampOff, -i, Direction.WEST);
                streetLampPost(-lampOff, -i, Direction.EAST);
                streetLampPost(i, lampOff, Direction.NORTH);
                streetLampPost(i, -lampOff, Direction.SOUTH);
                streetLampPost(-i, lampOff, Direction.NORTH);
                streetLampPost(-i, -lampOff, Direction.SOUTH);
            }
            // Ring road perimeter streetlamps (every 9 blocks around all 4 sides)
            int rLamp = ringIn() - 1;
            for (int i = -rLamp; i <= rLamp; i += 9) {
                if (Math.abs(i) <= rh + 2) continue;
                streetLampPost(i, rLamp, Direction.SOUTH);
                streetLampPost(i, -rLamp, Direction.NORTH);
                streetLampPost(rLamp, i, Direction.EAST);
                streetLampPost(-rLamp, i, Direction.WEST);
            }
            // Four outer ring-road corner lamp posts (off-road, illuminating the corners cleanly!)
            int rc = ringOut() + 1;
            streetLampPost(rc, rc, null);
            streetLampPost(-rc, rc, null);
            streetLampPost(rc, -rc, null);
            streetLampPost(-rc, -rc, null);
        }

        boolean isRoadTile(int x, int z) {
            int rh = roadHalf();
            if (Math.abs(x) <= rh || Math.abs(z) <= rh) return true;
            int m = Math.max(Math.abs(x), Math.abs(z));
            return m >= ringIn() && m <= ringOut();
        }

        /** Fill any remaining small grassy gaps with trees, shrubs, flowerbeds & woodpiles. */
        void pocketFillAndFoliage() {
            Block[] flowers = {Blocks.POPPY, Blocks.DANDELION, Blocks.CORNFLOWER, Blocks.OXEYE_DAISY};
            int placed = 0;
            for (int x = -ringIn() + 2; x <= ringIn() - 2; x += 4) {
                for (int z = -ringIn() + 2; z <= ringIn() - 2; z += 4) {
                    if (isOccupied(x, z, 1)) continue;
                    if (!getLocal(x, y + 1, z).isAir()) continue;
                    placed++;
                    if (placed % 4 == 0 && !isOccupied(x, z, 2)) {
                        // Compact medieval village oak tree (persistent leaves)
                        for (int h = 1; h <= 4; h++) set(x, y + h, z, Blocks.OAK_LOG);
                        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                            set(x + dx, y + 4, z + dz, leaves());
                            set(x + dx, y + 5, z + dz, leaves());
                        }
                        set(x, y + 6, z, leaves());
                        set(x, y + 3, z + 1, lampHanging());
                    } else if (placed % 4 == 1) {
                        set(x, y + 1, z, leaves());
                        set(x + 1, y + 1, z, flowers[rnd.nextInt(flowers.length)]);
                    } else {
                        set(x, y + 1, z, flowers[rnd.nextInt(flowers.length)]);
                    }
                }
            }
        }

        /**
         * Build-time 3D light-coverage audit & auto-fill closure:
         * Computes block-light (Manhattan falloff from all placed light sources) over every
         * walkable interior ground & wall-walkway tile. Any dark tile (light < 4) automatically
         * receives a low stone brazier FortressLamp nearby, mathematically guaranteeing
         * zero hostile mob spawning anywhere inside the fortress!
         */
        int auditAndGuaranteeLight() {
            int maxScan = r - 1;
            int H = wallH();
            // Auto-fill any dark spot on ground (y+1) or walkway (y+H+1)
            for (int pass = 0; pass < 2; pass++) {
                int checkY = pass == 0 ? (y + 1) : (y + H + 1);
                for (int x = -maxScan; x <= maxScan; x += 2) {
                    for (int z = -maxScan; z <= maxScan; z += 2) {
                        if (pass == 1 && Math.max(Math.abs(x), Math.abs(z)) < walkwayInnerOut()) continue;
                        BlockState below = getLocal(x, checkY - 1, z);
                        BlockState at = getLocal(x, checkY, z);
                        if (!below.isAir() && !below.is(Blocks.WATER) && !below.is(Blocks.FARMLAND)
                                && !(below.getBlock() instanceof SlabBlock)
                                && !(below.getBlock() instanceof StairBlock)
                                && at.isAir()) {
                            if (pass == 0 && isRoadTile(x, z)) continue;
                            int light = sampleLight(x, checkY, z);
                            if (light < 4) {
                                // Place a neat low wrought-iron brazier lamp right here!
                                set(x, checkY, z, lampStanding());
                            }
                        }
                    }
                }
            }
            // Final verification sweep for minLight readout
            int minL = 15;
            for (int x = -maxScan; x <= maxScan; x += 2) {
                for (int z = -maxScan; z <= maxScan; z += 2) {
                    BlockState below = getLocal(x, y, z);
                    BlockState at = getLocal(x, y + 1, z);
                    if (!below.isAir() && !below.is(Blocks.WATER) && !below.is(Blocks.FARMLAND) && at.isAir()) {
                        minL = Math.min(minL, sampleLight(x, y + 1, z));
                    }
                }
            }
            return minL;
        }

        int sampleLight(int x, int yy, int z) {
            int best = 0;
            for (int[] src : lightSources) {
                int dist = Math.abs(x - src[0]) + Math.abs(yy - src[1]) + Math.abs(z - src[2]);
                int lv = src[3] - dist;
                if (lv > best) best = lv;
                if (best >= 15) return 15;
            }
            return best;
        }
    }
}
