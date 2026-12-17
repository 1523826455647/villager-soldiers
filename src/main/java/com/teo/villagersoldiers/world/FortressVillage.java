package com.teo.villagersoldiers.world;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.Set;

/**
 * Fortress villages (v3.2.3: 3-thick walls, portcullis gates, covered firing posts, lamp grid): large fortified settlements that appear as the
 * world is explored. Candidate sites sit on a seeded 384-block grid; when a
 * player comes near, a site on flat, dry, non-village land is built over
 * several ticks (terrain flattening, walls, gates, arrow towers, houses,
 * farms, barracks, supply crates), then populated with villagers, workers
 * and a barracks-bound garrison. Debug: /fortress generate|locate|status.
 */
public final class FortressVillage {
    private FortressVillage() {}

    public enum Size {
        SMALL(49, 18, 6, 2, 1, 0, 0, 0, 4, 1),
        MEDIUM(73, 30, 10, 3, 1, 1, 1, 1, 10, 2),
        LARGE(97, 48, 16, 5, 2, 1, 1, 1, 16, 3);
        final int span, villagers, houses, farms, barracks, smithy, church, market, towers, supply;
        Size(int span, int villagers, int houses, int farms, int barracks, int smithy,
             int church, int market, int towers, int supply) {
            this.span = span; this.villagers = villagers; this.houses = houses;
            this.farms = farms; this.barracks = barracks; this.smithy = smithy;
            this.church = church; this.market = market; this.towers = towers; this.supply = supply;
        }
        int r() { return span / 2; }
        /** Core classes covered by barracks replenishment: swords, archers, patrols, healers. */
        public int[] coreComposition() {
            return switch (this) {
                case SMALL -> new int[]{4, 3, 2, 1};
                case MEDIUM -> new int[]{7, 5, 3, 2};
                case LARGE -> new int[]{12, 9, 4, 3};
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
        final List<BlockPos> gates = new ArrayList<>(), firingPosts = new ArrayList<>();
        int minLight = -1;
        final List<BlockPos> forced = new ArrayList<>();
        final long seed;
        Job(ServerLevel level, Size size, BlockPos center, int baseY, long seed) {
            this.level = level; this.size = size; this.center = center; this.baseY = baseY; this.seed = seed;
        }
    }
    private static Job active;
    private static int tickCounter;

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (active != null) { stepJob(); return; }
        if (++tickCounter % 200 != 0) return;
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (player.level().dimension() != Level.OVERWORLD) continue;
            if (tryNatural((ServerLevel) player.level(), player.blockPosition())) return;
        }
    }

    // ------------------------------------------------------------- natural
    private static final int CELL = 384;

    private record Candidate(int cellX, int cellZ, Size size, int x, int z) {}

    private static Candidate candidate(ServerLevel level, int cellX, int cellZ) {
        long h = level.getSeed() ^ (cellX * 341873128712L) ^ (cellZ * 132897987541L) ^ 0x465254525353L;
        Random rnd = new Random(h);
        if (rnd.nextDouble() > 0.55) return null;
        double roll = rnd.nextDouble();
        Size size = roll < 0.50 ? Size.SMALL : roll < 0.85 ? Size.MEDIUM : Size.LARGE;
        int x = cellX * CELL + CELL / 2 + rnd.nextInt(129) - 64;
        int z = cellZ * CELL + CELL / 2 + rnd.nextInt(129) - 64;
        if (Math.abs(x) < 256 && Math.abs(z) < 256) return null; // keep spawn clear
        return new Candidate(cellX, cellZ, size, x, z);
    }

    private static boolean tryNatural(ServerLevel level, BlockPos near) {
        int pcx = Math.floorDiv(near.getX(), CELL), pcz = Math.floorDiv(near.getZ(), CELL);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Candidate c = candidate(level, pcx + dx, pcz + dz);
            if (c == null) continue;
            if (Math.abs(c.x - near.getX()) > 160 || Math.abs(c.z - near.getZ()) > 160) continue;
            State state = State.get(level);
            String key = c.cellX + "," + c.cellZ;
            if (state.processedCells.contains(key)) continue;
            if (!level.hasChunk(c.x >> 4, c.z >> 4)) continue; // retry when explored closer
            state.processedCells.add(key); state.setDirty();
            int baseY = suitableBaseY(level, c);
            if (baseY == Integer.MIN_VALUE) {
                VillagerSoldiers.LOGGER.info("[Fortress] site {} {} rejected (terrain/water/village)", c.x, c.z);
                continue;
            }
            start(level, c.size, new BlockPos(c.x, baseY + 1, c.z), baseY, level.getSeed() ^ key.hashCode());
            return true;
        }
        return false;
    }

    /** Returns ground Y if the site is flat/dry/empty enough, else MIN_VALUE. */
    private static int suitableBaseY(ServerLevel level, Candidate c) {
        int r = c.size.r();
        int centerY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.x, c.z) - 1;
        // No absolute-Y floor: ocean is rejected by biome + water sampling below,
        // and low-lying plains (or flat worlds) must not be mistaken for ocean.
        int water = 0, samples = 0, min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int x = c.x - r; x <= c.x + r; x += 8) for (int z = c.z - r; z <= c.z + r; z += 8) {
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
            min = Math.min(min, y); max = Math.max(max, y); samples++;
            if (!level.getFluidState(new BlockPos(x, y + 1, z)).isEmpty()
                    || level.getBlockState(new BlockPos(x, y, z)).is(Blocks.WATER)) water++;
        }
        if (max - min > 10 || water > samples / 10) return Integer.MIN_VALUE;
        String biome = level.getBiome(new BlockPos(c.x, centerY + 1, c.z))
                .unwrapKey().map(k -> k.location().getPath()).orElse("");
        if (!(biome.contains("plains") || biome.contains("savanna") || biome.contains("meadow")
                || biome.contains("taiga") || biome.contains("forest"))) return Integer.MIN_VALUE;
        // Avoid existing (vanilla) villages / player settlements: any villager
        // or bed already inside the footprint rejects the site.
        AABB box = new AABB(c.x - r, centerY - 8, c.z - r, c.x + r, centerY + 24, c.z + r);
        if (!level.getEntitiesOfClass(Villager.class, box).isEmpty()) return Integer.MIN_VALUE;
        return centerY;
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
        level.getChunk(at.getX() >> 4, at.getZ() >> 4); // heightmap needs a loaded chunk
        int baseY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ()) - 1;
        try {
            start(level, size, new BlockPos(at.getX(), baseY + 1, at.getZ()), baseY,
                    level.getSeed() ^ (at.getX() * 31L + at.getZ()));
        } catch (Throwable t) {
            VillagerSoldiers.LOGGER.error("[Fortress] generation failed", t);
            src.sendFailure(Component.literal("Fortress generation failed: " + t));
            return 0;
        }
        src.sendSuccess(() -> Component.literal("Generating " + size.name().toLowerCase()
                + " fortress village at " + at.getX() + " " + (baseY + 1) + " " + at.getZ()), true);
        return 1;
    }

    private static int locate(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        BlockPos from = BlockPos.containing(src.getPosition());
        State state = State.get(level);
        String best = null; double bestD = Double.MAX_VALUE;
        for (String v : state.villages) {
            String[] p = v.split(",");
            double d = Math.hypot(Integer.parseInt(p[1]) - from.getX(), Integer.parseInt(p[3]) - from.getZ());
            if (d < bestD) { bestD = d; best = v; }
        }
        if (best != null) {
            String[] p = best.split(",");
            String msg = "Nearest fortress village (" + p[0].toLowerCase() + ") at "
                    + p[1] + " " + p[2] + " " + p[3] + " (" + (int) bestD + " blocks away)";
            src.sendSuccess(() -> Component.literal(msg), false);
            return 1;
        }
        // No generated village yet: point at the nearest candidate site.
        int pcx = Math.floorDiv(from.getX(), CELL), pcz = Math.floorDiv(from.getZ(), CELL);
        Candidate bc = null; double bd = Double.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            Candidate c = candidate(level, pcx + dx, pcz + dz);
            if (c == null) continue;
            double d = Math.hypot(c.x - from.getX(), c.z - from.getZ());
            if (d < bd) { bd = d; bc = c; }
        }
        if (bc == null) {
            src.sendFailure(Component.literal("No fortress village generated yet and no candidate site nearby."));
            return 0;
        }
        Candidate fc = bc; int fbd = (int) bd;
        src.sendSuccess(() -> Component.literal("No fortress village generated yet. Nearest candidate ("
                + fc.size.name().toLowerCase() + ") near " + fc.x + " " + fc.z
                + " (" + fbd + " blocks away); it builds when you explore close to it."), false);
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
        Builder b = new Builder(job);
        b.build();
        job.queue.addAll(b.placements());
        // Force-load the footprint so placement never stalls on chunk gen.
        int r = size.r() + 8;
        for (int cx = (center.getX() - r) >> 4; cx <= (center.getX() + r) >> 4; cx++)
            for (int cz = (center.getZ() - r) >> 4; cz <= (center.getZ() + r) >> 4; cz++)
                if (level.setChunkForced(cx, cz, true)) job.forced.add(new BlockPos(cx, 0, cz));
        active = job;
        VillagerSoldiers.LOGGER.info("[Fortress] generating {} village at {} ({} placements)",
                size.name().toLowerCase(), center.toShortString(), job.queue.size());
    }

    private static void stepJob() {
        Job job = active;
        int budget = 5000;
        while (budget-- > 0 && !job.queue.isEmpty()) {
            Placement p = job.queue.poll();
            job.level.setBlock(p.pos, p.state, 18);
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
                crate.setItem(6, new ItemStack(Items.GOLDEN_APPLE, 4));
            }
        int[] counts = populate(job);
        State state = State.get(level);
        state.villages.add(job.size.name() + "," + job.center.getX() + "," + job.center.getY() + "," + job.center.getZ());
        state.setDirty();
        String msg = "[Fortress] " + job.size.name().toLowerCase() + " village done at "
                + job.center.toShortString() + " villagers=" + counts[0] + " garrison=" + counts[1]
                + " towers=" + job.towers.size() + " barracks=" + job.barracks.size()
                + " supply=" + job.supplies.size() + " gates=" + job.gates.size()
                + " firingPosts=" + job.firingPosts.size() + " minLight~" + job.minLight;
        VillagerSoldiers.LOGGER.info(msg);
        for (ServerPlayer p : level.players())
            if (p.blockPosition().closerThan(job.center, 256))
                p.sendSystemMessage(Component.literal("A fortress village stands at " + job.center.toShortString()));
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
        for (int i = 0; i < job.size.villagers; i++) {
            Villager v = EntityType.VILLAGER.create(level);
            if (v == null) continue;
            double a = rnd.nextDouble() * Math.PI * 2, d = 4 + rnd.nextDouble() * (r - 10);
            v.moveTo(cx + Math.cos(a) * d, y, cz + Math.sin(a) * d, rnd.nextFloat() * 360, 0);
            VillagerProfession prof = profs[i % profs.length];
            v.setVillagerData(new VillagerData(VillagerType.PLAINS, prof, prof == VillagerProfession.NONE ? 1 : 2));
            if (i % 6 == 5) v.setAge(-24000); // children
            v.setPersistenceRequired();
            v.addTag("fortress_villager");
            level.addFreshEntity(v);
        }
        List<Object[]> roster = new ArrayList<>(); // type, count, postAngleRadius
        switch (job.size) {
            case SMALL -> {
                roster.add(new Object[]{VillagerSoldiers.SOLDIER.get(), 4});
                roster.add(new Object[]{VillagerSoldiers.ARCHER.get(), 3, true});
                roster.add(new Object[]{VillagerSoldiers.PATROL.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.HEALER.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.FARMER.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.CRAFTSMAN.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.MINER.get(), 1});
            }
            case MEDIUM -> {
                roster.add(new Object[]{VillagerSoldiers.SOLDIER.get(), 7});
                roster.add(new Object[]{VillagerSoldiers.ARCHER.get(), 5, true});
                roster.add(new Object[]{VillagerSoldiers.CROSSBOWMAN.get(), 3, true});
                roster.add(new Object[]{VillagerSoldiers.PATROL.get(), 3});
                roster.add(new Object[]{VillagerSoldiers.HEALER.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.PRIEST.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.AMMO_RUNNER.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.FARMER.get(), 2});
                roster.add(new Object[]{VillagerSoldiers.CRAFTSMAN.get(), 1});
                roster.add(new Object[]{VillagerSoldiers.MINER.get(), 1});
            }
            case LARGE -> {
                roster.add(new Object[]{VillagerSoldiers.SOLDIER.get(), 12});
                roster.add(new Object[]{VillagerSoldiers.ARCHER.get(), 9, true});
                roster.add(new Object[]{VillagerSoldiers.CROSSBOWMAN.get(), 5, true});
                roster.add(new Object[]{VillagerSoldiers.PATROL.get(), 4});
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
        int total = 0, idx = 0, postIdx = 0;
        for (Object[] entry : roster) {
            @SuppressWarnings("unchecked")
            EntityType<VillagerSoldierEntity> type = (EntityType<VillagerSoldierEntity>) entry[0];
            int count = (Integer) entry[1];
            for (int i = 0; i < count; i++, idx++, total++) {
                VillagerSoldierEntity s = type.create(level);
                if (s == null) continue;
                double a = idx * 2.39996; // golden angle spread of posts
                double d = (idx % 3 == 0) ? r - 6 : (idx % 3 == 1 ? r * 0.55 : 6);
                int px = cx + (int) Math.round(Math.cos(a) * d);
                int pz = cz + (int) Math.round(Math.sin(a) * d);
                int py = y;
                // archers/crossbowmen man the covered firing positions
                boolean ranged = entry.length > 2 && Boolean.TRUE.equals(entry[2]);
                if (ranged && postIdx < job.firingPosts.size()) {
                    BlockPos post = job.firingPosts.get(postIdx++);
                    px = post.getX(); py = post.getY(); pz = post.getZ();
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

    // -------------------------------------------------------------- builder
    private static final class Builder {
        final Job job; final int cx, cz, y, r; final Random rnd;
        final List<int[]> plotList = new ArrayList<>();
        final List<int[]> lampHeads = new ArrayList<>();
        final Map<BlockPos, BlockState> map = new LinkedHashMap<>();

        Builder(Job job) {
            this.job = job; cx = job.center.getX(); cz = job.center.getZ();
            y = job.baseY; r = job.size.r(); rnd = new Random(job.seed ^ 0xB17D);
        }

        Block wallBrick() { return VillagerSoldiers.WALL_BRICK.get(); }
        Block cheval() { return VillagerSoldiers.CHEVAL.get(); }
        Block ironCheval() { return VillagerSoldiers.IRON_CHEVAL.get(); }
        Block arrowTower() { return VillagerSoldiers.ARROW_TOWER.get(); }
        Block supplyCrate() { return VillagerSoldiers.SUPPLY_CRATE.get(); }
        Block barracksBlock() { return VillagerSoldiers.BARRACKS.get(); }
        Block portcullis() { return VillagerSoldiers.PORTCULLIS.get(); }
        int wallH() { return job.size == Size.MEDIUM ? 7 : job.size == Size.LARGE ? 9 : 5; }
        boolean stone() { return job.size != Size.SMALL; }
        BlockState stair(Block b, Direction f) {
            return b.defaultBlockState().setValue(StairBlock.FACING, f);
        }
        BlockState banner(Direction f) {
            return Blocks.BLUE_WALL_BANNER.defaultBlockState().setValue(WallBannerBlock.FACING, f);
        }
        void lanternPost(int x, int z) {
            set(x, y + 1, z, Blocks.OAK_FENCE); set(x, y + 2, z, Blocks.OAK_FENCE);
            set(x, y + 3, z, Blocks.LANTERN);
            lampHeads.add(new int[]{x, y + 3, z});
        }

        List<Placement> placements() {
            List<Placement> out = new ArrayList<>(map.size());
            map.forEach((p, s) -> {
                if (s.isAir() && job.level.hasChunkAt(p) && job.level.getBlockState(p).isAir()) return;
                out.add(new Placement(p, s));
            });
            return out;
        }
        void set(int x, int yy, int z, BlockState s) { map.put(new BlockPos(cx + x, yy, cz + z), s); }
        void set(int x, int yy, int z, Block b) { set(x, yy, z, b.defaultBlockState()); }
        void fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockState s) {
            for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
                for (int yy = Math.min(y1, y2); yy <= Math.max(y1, y2); yy++)
                    for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) set(x, yy, z, s);
        }
        void fill(int x1, int y1, int z1, int x2, int y2, int z2, Block b) {
            fill(x1, y1, z1, x2, y2, z2, b.defaultBlockState());
        }

        // side 0 south(+z) 1 north(-z) 2 east(+x) 3 west(-x);
        // "out" = distance from center along the outward normal.
        Direction outward(int side) {
            return side == 0 ? Direction.SOUTH : side == 1 ? Direction.NORTH
                    : side == 2 ? Direction.EAST : Direction.WEST;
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
        boolean gateSide(int side) {
            return switch (job.size) {
                case SMALL -> side == 0;
                case MEDIUM -> side == 0 || side == 1;
                case LARGE -> true;
            };
        }

        void build() {
            flatten();
            roads();
            plots();
            plaza();
            gardens();
            decor();
            lamps();
            perimeter();
            for (int side = 0; side < 4; side++) if (gateSide(side)) gatehouse(side);
            turrets();
            stairs();
            if (stone()) moat();
            job.minLight = estimateMinLight();
        }

        void flatten() {
            for (int x = -r - 12; x <= r + 12; x++) for (int z = -r - 12; z <= r + 12; z++) {
                set(x, y - 2, z, Blocks.DIRT);
                set(x, y - 1, z, Blocks.DIRT);
                boolean inside = Math.abs(x) <= r && Math.abs(z) <= r;
                set(x, y, z, inside ? Blocks.GRASS_BLOCK : Blocks.DIRT);
                for (int yy = y + 1; yy <= y + 24; yy++) set(x, yy, z, Blocks.AIR);
            }
        }

        void roads() {
            for (int i = -r; i <= r; i++) for (int w = -1; w <= 1; w++) {
                Block b = Math.floorMod(i * 7 + w * 13, 5) == 0 ? Blocks.GRAVEL
                        : Math.floorMod(i + w, 4) == 0 ? Blocks.COBBLESTONE : Blocks.DIRT_PATH;
                set(i, y, w, b); set(w, y, i, b);
            }
            int ring = r - 7;
            for (int i = -ring; i <= ring; i++) {
                Block b = Math.floorMod(i, 4) == 0 ? Blocks.GRAVEL : Blocks.DIRT_PATH;
                set(i, y, -ring, b); set(i, y, ring, b);
                set(-ring, y, i, b); set(ring, y, i, b);
            }
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++)
                set(x, y, z, (Math.abs(x) == 4 || Math.abs(z) == 4 || (x + z) % 2 == 0)
                        ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE);
        }

        // ---------------------------------------------------------- perimeter
        void perimeter() {
            int H = wallH();
            for (int side = 0; side < 4; side++) {
                for (int i = -r; i <= r; i++) {
                    if (gateSide(side) && Math.abs(i) <= 3) continue; // gatehouse
                    if (!stone()) palisade(side, i);
                    else stoneWall(side, i, H);
                    if (i % 3 == 0 && Math.abs(i) > 5)
                        setSide(side, i, y + 1, r + 3, stone() ? ironCheval() : cheval());
                }
            }
        }

        void stoneWall(int side, int i, int H) {
            // 3-thick wall body: outer durability layer + 2 stone-brick layers
            for (int h = 1; h <= H; h++) {
                Block outer = Math.floorMod(i * 3 + h, 13) == 0 ? Blocks.MOSSY_STONE_BRICKS : wallBrick();
                if (h == H - 2 && Math.floorMod(i, 6) == 3) outer = Blocks.IRON_BARS; // arrow slit
                setSide(side, i, y + h, r, outer);
                setSide(side, i, y + h, r - 1, h == H ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS);
                setSide(side, i, y + h, r - 2, Blocks.STONE_BRICKS);
            }
            // wide walkway: wall top (3) + inner timber platform (2 more)
            setSide(side, i, y + H, r - 3, Blocks.OAK_PLANKS);
            setSide(side, i, y + H, r - 4, Blocks.SPRUCE_PLANKS);
            if (Math.floorMod(i, 6) == 0) {
                for (int h = 1; h < H; h++) setSide(side, i, y + h, r - 4, Blocks.OAK_LOG);
                setSide(side, i, y + H - 1, r - 3, stair(Blocks.OAK_STAIRS, outward(side)));
            }
            // parapets both sides, crenellated
            if (Math.floorMod(i, 2) == 0) setSide(side, i, y + H + 1, r, Blocks.STONE_BRICK_WALL);
            if (Math.floorMod(i, 2) == 0) setSide(side, i, y + H + 1, r - 4, Blocks.OAK_FENCE);
            // buttresses outside
            if (Math.floorMod(i, 8) == 0 && Math.abs(i) < r - 3 && Math.abs(i) > 5) {
                for (int h = 1; h <= H - 1; h++) setSide(side, i, y + h, r + 1, Blocks.STONE_BRICKS);
                setSide(side, i, y + H, r + 1, Blocks.STONE_BRICK_WALL);
            }
            if (Math.floorMod(i, 12) == 6) {
                setSide(side, i, y + H + 1, r, Blocks.LANTERN);
                int[] p = sideXZ(side, i, r); lampHeads.add(new int[]{p[0], y + H + 1, p[1]});
            }
            if (Math.floorMod(i, 12) == 0 && Math.abs(i) > 5)
                setSide(side, i, y + H - 3, r - 4, Blocks.WALL_TORCH.defaultBlockState()
                        .setValue(WallTorchBlock.FACING, outward(side).getOpposite()));
            if (Math.floorMod(i, 16) == 8 && Math.abs(i) > 5)
                setSide(side, i, y + H - 2, r + 1, banner(outward(side)));
        }

        void palisade(int side, int i) {
            Block log = Math.floorMod(i, 2) == 0 ? Blocks.OAK_LOG : Blocks.SPRUCE_LOG;
            for (int h = 1; h <= 4; h++) setSide(side, i, y + h, r, log);
            setSide(side, i, y + 5, r, Blocks.OAK_FENCE);
            for (int h = 1; h <= 3; h++) setSide(side, i, y + h, r - 1, log);
            // inner walkway platform
            setSide(side, i, y + 4, r - 2, Blocks.OAK_PLANKS);
            setSide(side, i, y + 4, r - 3, Blocks.SPRUCE_PLANKS);
            if (Math.floorMod(i, 6) == 0)
                for (int h = 1; h <= 3; h++) setSide(side, i, y + h, r - 3, Blocks.OAK_LOG);
            if (Math.floorMod(i, 2) == 0) setSide(side, i, y + 5, r - 3, Blocks.OAK_FENCE);
            if (Math.floorMod(i, 12) == 6) {
                setSide(side, i, y + 6, r, Blocks.LANTERN);
                int[] p = sideXZ(side, i, r); lampHeads.add(new int[]{p[0], y + 6, p[1]});
            }
        }

        // ----------------------------------------------------------- gatehouse
        void gatehouse(int side) {
            int H = wallH();
            Direction out = outward(side);
            int top = stone() ? H + 2 : 6;
            // deep pillars either side of the 3-wide opening
            for (int along : new int[]{-3, -2, 2, 3})
                for (int o = r + 1; o >= r - 3; o--)
                    for (int h = 1; h <= top; h++)
                        setSide(side, along, y + h, o, stone()
                                ? (h % 3 == 0 ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS)
                                : Blocks.OAK_LOG);
            // portcullis gate segments filling the opening (4 high)
            for (int along = -1; along <= 1; along++)
                for (int h = 1; h <= 4; h++)
                    setSide(side, along, y + h, r, portcullis().defaultBlockState()
                            .setValue(HorizontalDirectionalBlock.FACING, out));
            // arch over the opening, full gatehouse depth
            for (int along = -1; along <= 1; along++)
                for (int o = r + 1; o >= r - 3; o--)
                    for (int h = 5; h <= top; h++)
                        setSide(side, along, y + h, o, stone() ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
            // machicolation ledge outside, above the gate
            for (int along = -2; along <= 2; along++) {
                setSide(side, along, y + 5, r + 2, Blocks.STONE_BRICK_SLAB);
                if (along % 2 == 0) setSide(side, along, y + 4, r + 2, Blocks.OAK_TRAPDOOR.defaultBlockState()
                        .setValue(TrapDoorBlock.FACING, out)
                        .setValue(TrapDoorBlock.HALF, Half.TOP));
            }
            for (int along : new int[]{-2, 2}) {
                setSide(side, along, y + top + 1, r + 1, Blocks.LANTERN);
                setSide(side, along, y + top - 2, r + 2, banner(out));
                int[] p = sideXZ(side, along, r + 1); lampHeads.add(new int[]{p[0], y + top + 1, p[1]});
            }
            // road out through the gate + cheval flanks (center left clear)
            for (int o = r + 1; o <= r + 7; o++)
                for (int along = -1; along <= 1; along++)
                    setSide(side, along, y, o, Blocks.DIRT_PATH);
            for (int along : new int[]{-6, -5, -4, 4, 5, 6})
                setSide(side, along, y + 1, stone() ? r + 10 : r + 4, stone() ? ironCheval() : cheval());
            int[] gp = sideXZ(side, 0, r);
            job.gates.add(new BlockPos(cx + gp[0], y + 1, cz + gp[1]));
            // covered firing position + arrow tower directly above the gate
            int[] tp = sideXZ(side, 0, r - 1);
            turret(tp[0], tp[1], top + 1, false);
        }

        // ------------------------------------------------- covered firing posts
        void turrets() {
            int c = r - 1;
            switch (job.size) {
                case SMALL -> {
                    turret(-c, c, 5, true);
                    turret(c, c, 5, true);
                    turret(0, -c, 5, true);
                }
                case MEDIUM -> {
                    turret(-c, -c, wallH() + 3, true);
                    turret(c, -c, wallH() + 3, true);
                    turret(-c, c, wallH() + 3, true);
                    turret(c, c, wallH() + 3, true);
                    turret(c, 0, wallH() + 1, true);
                    turret(-c, 0, wallH() + 1, true);
                    turret(-18, c, wallH() + 1, true);
                    turret(-18, -c, wallH() + 1, true);
                }
                case LARGE -> {
                    turret(-c, -c, wallH() + 3, true);
                    turret(c, -c, wallH() + 3, true);
                    turret(-c, c, wallH() + 3, true);
                    turret(c, c, wallH() + 3, true);
                    for (int off : new int[]{-24, 24}) {
                        turret(off, c, wallH() + 1, true);
                        turret(off, -c, wallH() + 1, true);
                        turret(c, off, wallH() + 1, true);
                        turret(-c, off, wallH() + 1, true);
                    }
                }
            }
        }

        /** Roofed firing platform with a real arrow-tower block at its center. */
        void turret(int tx, int tz, int floorH, boolean bastion) {
            Block body = stone() ? Blocks.STONE_BRICKS : Blocks.OAK_LOG;
            if (bastion) {
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                    for (int h = 1; h < floorH; h++) {
                        Block b = body;
                        if (h == floorH - 3 && Math.abs(dx) + Math.abs(dz) == 2) b = Blocks.IRON_BARS;
                        set(tx + dx, y + h, tz + dz, b);
                    }
                }
            }
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                set(tx + dx, y + floorH, tz + dz,
                        Math.abs(dx) == 2 || Math.abs(dz) == 2 ? Blocks.STONE_BRICKS : Blocks.OAK_PLANKS);
            // parapet with firing gaps at side centers
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                if (dx == 0 || dz == 0) continue; // firing gap
                if ((dx + dz) % 2 == 0)
                    set(tx + dx, y + floorH + 1, tz + dz,
                            stone() ? Blocks.STONE_BRICK_WALL : Blocks.OAK_FENCE);
            }
            // corner posts + roof (stairs ascend toward the center)
            for (int dx : new int[]{-2, 2}) for (int dz : new int[]{-2, 2})
                for (int h = 1; h <= 3; h++) set(tx + dx, y + floorH + h, tz + dz, Blocks.OAK_LOG);
            Block roofStairs = stone() ? Blocks.DARK_OAK_STAIRS : Blocks.SPRUCE_STAIRS;
            for (int lvl = 0; lvl < 3; lvl++) {
                int rad = 3 - lvl;
                for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != rad) continue;
                    Direction f = Math.abs(dx) >= Math.abs(dz)
                            ? (dx > 0 ? Direction.WEST : Direction.EAST)
                            : (dz > 0 ? Direction.NORTH : Direction.SOUTH);
                    set(tx + dx, y + floorH + 4 + lvl, tz + dz, stair(roofStairs, f));
                }
            }
            set(tx, y + floorH + 7, tz, Blocks.OAK_SLAB);
            set(tx, y + floorH + 8, tz, Blocks.OAK_FENCE);
            set(tx - 2, y + floorH + 3, tz - 2, Blocks.LANTERN);
            set(tx + 2, y + floorH + 3, tz + 2, Blocks.LANTERN);
            lampHeads.add(new int[]{tx - 2, y + floorH + 3, tz - 2});
            // arrow tower on a pedestal so its muzzle clears the parapet
            set(tx, y + floorH + 1, tz, Blocks.STONE_BRICKS);
            set(tx, y + floorH + 2, tz, arrowTower());
            job.towers.add(new BlockPos(cx + tx, y + floorH + 2, cz + tz));
            // archer/crossbow guard post beside the tower, facing outward
            int px = tx, pz = tz;
            if (Math.abs(tx) >= Math.abs(tz)) px = tx + (tx > 0 ? -1 : 1);
            else pz = tz + (tz > 0 ? -1 : 1);
            job.firingPosts.add(new BlockPos(cx + px, y + floorH + 1, cz + pz));
        }

        /** Moat ring + gate bridges (medium/large, per design reference). */
        void moat() {
            for (int x = -r - 9; x <= r + 9; x++) for (int z = -r - 9; z <= r + 9; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                if (m < r + 5 || m > r + 8) continue;
                set(x, y, z, Blocks.AIR);
                set(x, y - 1, z, Blocks.WATER);
                set(x, y - 2, z, Blocks.DIRT);
            }
            for (int side = 0; side < 4; side++) {
                if (!gateSide(side)) continue;
                for (int o = r + 3; o <= r + 10; o++)
                    for (int along = -2; along <= 2; along++) {
                        setSide(side, along, y, o, Blocks.OAK_PLANKS);
                        if (Math.abs(along) == 2 && o > r + 3 && o < r + 10)
                            setSide(side, along, y + 1, o, Blocks.OAK_FENCE);
                    }
                for (int along : new int[]{-2, 2}) {
                    int[] p = sideXZ(side, along, r + 10);
                    lanternPost(p[0], p[1]);
                }
            }
        }

        void stairs() {
            int H = stone() ? wallH() : 4;
            for (int side = 0; side < 4; side++) {
                if (!stone() && side != 0 && side != 1) continue;
                Direction up = side <= 1 ? Direction.EAST : Direction.SOUTH;
                for (int st = 0; st < H; st++) {
                    int along = 8 + st, h = st + 1;
                    for (int o : new int[]{r - 5, r - 6}) {
                        setSide(side, along, y + h, o, stair(Blocks.OAK_STAIRS, up));
                        for (int hh = 1; hh < h; hh++) setSide(side, along, y + hh, o, Blocks.OAK_PLANKS);
                    }
                }
                // landing joining the walkway
                setSide(side, 8 + H, y + H, r - 5, Blocks.OAK_PLANKS);
                setSide(side, 8 + H, y + H, r - 6, Blocks.OAK_PLANKS);
                setSide(side, 8 + H, y + H, r - 4, Blocks.OAK_PLANKS);
            }
        }

        // ------------------------------------------------------------- plots
        List<int[]> plotCenters(int needed) {
            // Candidate grid, then greedy maximin pick with quadrant balance
            // so buildings spread over the whole village, never one cluster.
            List<int[]> slots = new ArrayList<>();
            for (int x = -r + 9; x <= r - 9; x += 10)
                for (int z = -r + 9; z <= r - 9; z += 10) {
                    int px = x + 5, pz = z + 5;
                    if (Math.abs(px) > r - 9 || Math.abs(pz) > r - 9) continue;
                    if (Math.abs(px) < 9 && Math.abs(pz) < 9) continue; // plaza
                    slots.add(new int[]{px, pz});
                }
            List<int[]> chosen = new ArrayList<>();
            int[] quad = new int[4];
            while (chosen.size() < needed && !slots.isEmpty()) {
                int[] best = null; double bestScore = -1;
                for (int[] s : slots) {
                    double minD = 999;
                    for (int[] o : chosen) minD = Math.min(minD, Math.hypot(s[0] - o[0], s[1] - o[1]));
                    if (!chosen.isEmpty() && minD < 10) continue;
                    int q = (s[0] > 0 ? 1 : 0) + (s[1] > 0 ? 2 : 0);
                    double score = Math.min(minD, 30) + (chosen.size() / 4 - quad[q]) * 6
                            + rnd.nextDouble() * 2;
                    if (score > bestScore) { bestScore = score; best = s; }
                }
                if (best == null) break;
                chosen.add(best);
                quad[(best[0] > 0 ? 1 : 0) + (best[1] > 0 ? 2 : 0)]++;
                slots.remove(best);
            }
            return chosen;
        }

        void plots() {
            Size s = job.size;
            int needed = s.houses + s.farms + s.barracks + s.smithy + s.church + s.market;
            List<int[]> plots = plotCenters(needed);
            plotList.addAll(plots);
            int idx = 0;
            for (int i = 0; i < s.barracks && idx < plots.size(); i++, idx++) barracks(plots.get(idx));
            for (int i = 0; i < s.smithy && idx < plots.size(); i++, idx++) smithy(plots.get(idx));
            for (int i = 0; i < s.church && idx < plots.size(); i++, idx++) church(plots.get(idx));
            for (int i = 0; i < s.market && idx < plots.size(); i++, idx++) market(plots.get(idx));
            for (int i = 0; i < s.farms && idx < plots.size(); i++, idx++) farm(plots.get(idx), i);
            Block[] stations = {Blocks.COMPOSTER, Blocks.SMITHING_TABLE, Blocks.GRINDSTONE,
                    Blocks.BLAST_FURNACE, Blocks.STONECUTTER, Blocks.BREWING_STAND,
                    Blocks.LECTERN, Blocks.SMOKER, Blocks.FLETCHING_TABLE, Blocks.CARTOGRAPHY_TABLE};
            for (int i = 0; i < s.houses && idx < plots.size(); i++, idx++)
                house(plots.get(idx), stations[i % stations.length], i);
            for (int[] p : plots) lanternPost(p[0] + 6, p[1] + 6);
            int[][] supplySpots = {{4, 4}, {-4, 4}, {4, -4}};
            for (int i = 0; i < s.supply; i++) {
                int[] sp = supplySpots[i % supplySpots.length];
                set(sp[0], y + 1, sp[1], supplyCrate());
                job.supplies.add(new BlockPos(cx + sp[0], y + 1, cz + sp[1]));
            }
        }

        void house(int[] p, Block station, int variant) {
            int px = p[0], pz = p[1], w = 3, d = 3;
            Block[] walls = {Blocks.COBBLESTONE, Blocks.OAK_PLANKS, Blocks.STONE_BRICKS,
                    Blocks.WHITE_TERRACOTTA, Blocks.SPRUCE_PLANKS};
            Block[] roofs = {Blocks.OAK_STAIRS, Blocks.SPRUCE_STAIRS, Blocks.DARK_OAK_STAIRS,
                    Blocks.BIRCH_STAIRS, Blocks.ACACIA_STAIRS, Blocks.JUNGLE_STAIRS,
                    Blocks.BRICK_STAIRS, Blocks.NETHER_BRICK_STAIRS, Blocks.RED_NETHER_BRICK_STAIRS,
                    Blocks.PRISMARINE_BRICK_STAIRS, Blocks.MANGROVE_STAIRS, Blocks.CHERRY_STAIRS};
            Block wall = walls[variant % walls.length];
            Block roof = roofs[variant % roofs.length];
            fill(px - w, y, pz - d, px + w, y, pz + d, Blocks.OAK_PLANKS);
            for (int h = 1; h <= 3; h++)
                for (int dx = -w; dx <= w; dx++) for (int dz = -d; dz <= d; dz++) {
                    if (Math.abs(dx) != w && Math.abs(dz) != d) continue;
                    boolean corner = Math.abs(dx) == w && Math.abs(dz) == d;
                    boolean window = h == 2 && ((Math.abs(dx) == w && dz == 0) || (Math.abs(dz) == d && dx == 0));
                    boolean door = dz == d && dx == 0 && h <= 2;
                    if (door) continue;
                    set(px + dx, y + h, pz + dz, corner ? Blocks.OAK_LOG : window ? Blocks.GLASS_PANE : wall);
                }
            door(px, pz + d);
            roof(px, pz, w, d, 4, roof);
            for (int h = 5; h <= 8; h++) set(px + 2, y + h, pz - 2, Blocks.COBBLESTONE);
            set(px + 2, y + 9, pz - 2, Blocks.CAMPFIRE);
            Block[] awn = {Blocks.RED_WOOL, Blocks.BLUE_WOOL, Blocks.YELLOW_WOOL, Blocks.GREEN_WOOL};
            fill(px - 1, y + 3, pz + d + 1, px + 1, y + 3, pz + d + 1, awn[variant % awn.length]);
            set(px - 1, y + 1, pz + d + 1, Blocks.FLOWER_POT);
            set(px + 1, y + 1, pz + d + 1, Blocks.POPPY);
            set(px - 2, y + 1, pz + d + 1, Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.PERSISTENT, true));
            set(px + 2, y + 1, pz + d + 1, Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.PERSISTENT, true));
            for (int dz = d + 2; dz <= d + 4; dz++) set(px, y, pz + dz, Blocks.GRAVEL);
            bed(px - 2, pz - 2); bed(px, pz - 2); bed(px + 2, pz - 2);
            set(px - 2, y + 1, pz + 2, station);
            set(px + 2, y + 1, pz + 2, Blocks.CHEST);
            set(px + 2, y + 1, pz, station); // 2nd workstation for larger population
            set(px, y + 3, pz, Blocks.LANTERN);
            lampHeads.add(new int[]{px, y + 3, pz});
        }

        void roof(int px, int pz, int w, int d, int baseH, Block stairs) {
            // Stair FACING is the ascending direction: each slope faces the ridge.
            for (int level = 0; level <= w; level++) {
                int dx = w + 1 - level;
                for (int dz = -d - 1; dz <= d + 1; dz++) {
                    if (dx > 0) {
                        set(px - dx, y + baseH + level, pz + dz, stair(stairs, Direction.EAST));
                        set(px + dx, y + baseH + level, pz + dz, stair(stairs, Direction.WEST));
                    }
                }
                if (dx == 0) fill(px, y + baseH + level, pz - d - 1, px, y + baseH + level, pz + d + 1, Blocks.OAK_PLANKS);
                for (int gx = -dx + 1; gx <= dx - 1; gx++) {
                    set(px + gx, y + baseH + level, pz - d, Blocks.OAK_PLANKS);
                    set(px + gx, y + baseH + level, pz + d, Blocks.OAK_PLANKS);
                }
            }
        }

        void door(int x, int z) {
            set(x, y + 1, z, Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(DoorBlock.FACING, Direction.SOUTH)
                    .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
            set(x, y + 2, z, Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(DoorBlock.FACING, Direction.SOUTH)
                    .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        }

        void bed(int x, int z) {
            set(x, y + 1, z, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.FOOT));
            set(x, y + 1, z - 1, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.HEAD));
        }

        void barracks(int[] p) {
            int px = p[0], pz = p[1], w = 5, d = 4;
            fill(px - w, y, pz - d, px + w, y, pz + d, Blocks.STONE_BRICKS);
            for (int h = 1; h <= 4; h++)
                for (int dx = -w; dx <= w; dx++) for (int dz = -d; dz <= d; dz++) {
                    if (Math.abs(dx) != w && Math.abs(dz) != d) continue;
                    boolean corner = Math.abs(dx) == w && Math.abs(dz) == d;
                    boolean window = h == 3 && (dx % 2 == 0 || dz % 2 == 0);
                    boolean door = dz == d && dx == 0 && h <= 2;
                    if (door) continue;
                    set(px + dx, y + h, pz + dz, corner ? Blocks.STONE_BRICKS
                            : window ? Blocks.GLASS_PANE : Blocks.COBBLESTONE);
                }
            door(px, pz + d);
            roof(px, pz, w, d, 5, Blocks.STONE_BRICK_STAIRS);
            for (int i = -3; i <= 3; i += 2) bed(px + i, pz - 2);
            set(px - 4, y + 1, pz + 3, barracksBlock());
            job.barracks.add(new BlockPos(cx + px - 4, y + 1, cz + pz + 3));
            set(px + 4, y + 1, pz + 3, Blocks.ANVIL);
            set(px, y + 4, pz, Blocks.LANTERN);
            lampHeads.add(new int[]{px, y + 4, pz});
            set(px - 2, y + 5, pz + d + 1, banner(Direction.SOUTH));
            set(px + 2, y + 5, pz + d + 1, banner(Direction.SOUTH));
            for (int dx : new int[]{-3, 0, 3}) {
                set(px + dx, y + 1, pz + d + 3, Blocks.OAK_FENCE);
                set(px + dx, y + 2, pz + d + 3, Blocks.HAY_BLOCK);
                set(px + dx, y + 3, pz + d + 3, Blocks.CARVED_PUMPKIN);
            }
            set(px - 5, y + 2, pz + d + 3, Blocks.TARGET);
            set(px + 5, y + 2, pz + d + 3, Blocks.TARGET);
            set(px - 4, y + 1, pz + d + 2, Blocks.BARREL);
            set(px + 4, y + 1, pz + d + 2, Blocks.BARREL);
            lanternPost(px - 6, pz + d + 3); lanternPost(px + 6, pz + d + 3);
        }

        void smithy(int[] p) {
            int px = p[0], pz = p[1];
            fill(px - 4, y, pz - 3, px + 4, y, pz + 3, Blocks.COBBLESTONE);
            for (int dx : new int[]{-4, 4}) for (int dz : new int[]{-3, 3})
                fill(px + dx, y + 1, pz + dz, px + dx, y + 3, pz + dz, Blocks.OAK_LOG);
            fill(px - 4, y + 4, pz - 3, px + 4, y + 4, pz + 3, Blocks.SPRUCE_PLANKS);
            fill(px - 4, y + 1, pz - 3, px + 4, y + 2, pz - 3, Blocks.COBBLESTONE);
            set(px - 3, y + 1, pz - 2, Blocks.BLAST_FURNACE);
            set(px - 1, y + 1, pz - 2, Blocks.FURNACE);
            set(px + 1, y + 1, pz - 2, Blocks.SMITHING_TABLE);
            set(px + 3, y + 1, pz - 2, Blocks.ANVIL);
            set(px, y + 1, pz + 1, Blocks.CAMPFIRE);
            set(px - 3, y + 1, pz + 2, Blocks.GRINDSTONE);
            set(px + 3, y + 1, pz + 2, Blocks.CHEST);
            for (int h = 3; h <= 8; h++) set(px - 3, y + h, pz - 2, Blocks.COBBLESTONE);
            set(px - 3, y + 9, pz - 2, Blocks.CAMPFIRE);
            set(px + 2, y + 1, pz + 1, Blocks.CAULDRON);
            set(px - 2, y + 1, pz + 2, Blocks.BARREL);
            set(px + 4, y + 1, pz + 2, Blocks.ANVIL);
            set(px, y + 5, pz, Blocks.LANTERN);
            lampHeads.add(new int[]{px, y + 5, pz});
            set(px - 4, y + 3, pz + 4, banner(Direction.SOUTH));
            set(px + 4, y + 3, pz + 4, banner(Direction.SOUTH));
        }

        void church(int[] p) {
            int px = p[0], pz = p[1], w = 3, d = 5;
            fill(px - w, y, pz - d, px + w, y, pz + d, Blocks.STONE_BRICKS);
            for (int h = 1; h <= 5; h++)
                for (int dx = -w; dx <= w; dx++) for (int dz = -d; dz <= d; dz++) {
                    if (Math.abs(dx) != w && Math.abs(dz) != d) continue;
                    boolean window = h >= 3 && h <= 4 && ((Math.abs(dx) == w && dz % 2 == 0) || dz == -d);
                    boolean door = dz == d && dx == 0 && h <= 2;
                    if (door) continue;
                    set(px + dx, y + h, pz + dz, window ? (dz % 4 == 0 ? Blocks.BLUE_STAINED_GLASS_PANE : Blocks.WHITE_STAINED_GLASS_PANE) : Blocks.STONE_BRICKS);
                }
            door(px, pz + d);
            roof(px, pz, w, d, 6, Blocks.STONE_BRICK_STAIRS);
            for (int h = 6; h <= 13; h++)
                for (int dx = -1; dx <= 1; dx++) for (int dz = 0; dz <= 1; dz++) {
                    boolean opening = h >= 11 && h <= 12 && dx == 0;
                    if (!opening && (dx != 0 || h == 13))
                        set(px + dx, y + h, pz + d - 1 + dz,
                                h % 4 == 0 ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS);
                }
            set(px, y + 12, pz + d, Blocks.BELL);
            for (int lvl = 0; lvl < 3; lvl++) {
                int rad = 2 - lvl;
                for (int dx = -rad; dx <= rad; dx++) for (int dz = -rad; dz <= rad; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != rad) continue;
                    Direction f = Math.abs(dx) >= Math.abs(dz)
                            ? (dx > 0 ? Direction.WEST : Direction.EAST)
                            : (dz > 0 ? Direction.NORTH : Direction.SOUTH);
                    set(px + dx, y + 14 + lvl, pz + d + dz, stair(Blocks.DARK_OAK_STAIRS, f));
                }
            }
            set(px, y + 17, pz + d, Blocks.OAK_FENCE);
            set(px, y + 18, pz + d, Blocks.LANTERN);
            set(px - 2, y + 6, pz + d + 1, banner(Direction.SOUTH));
            set(px + 2, y + 6, pz + d + 1, banner(Direction.SOUTH));
            set(px, y + 1, pz - 4, Blocks.BREWING_STAND);
            set(px - 2, y + 1, pz - 4, Blocks.LECTERN);
            set(px + 2, y + 1, pz - 4, Blocks.CHEST);
            for (int dz = -2; dz <= 2; dz += 2) {
                set(px - 2, y + 1, pz + dz, stair(Blocks.OAK_STAIRS, Direction.NORTH));
                set(px + 2, y + 1, pz + dz, stair(Blocks.OAK_STAIRS, Direction.NORTH));
            }
            set(px, y + 5, pz, Blocks.LANTERN);
            lampHeads.add(new int[]{px, y + 5, pz});
        }

        void market(int[] p) {
            int px = p[0], pz = p[1];
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++)
                set(px + x, y, pz + z, (x + z) % 2 == 0 ? Blocks.COBBLESTONE : Blocks.GRAVEL);
            Block[][] stripes = {{Blocks.RED_WOOL, Blocks.WHITE_WOOL}, {Blocks.BLUE_WOOL, Blocks.WHITE_WOOL},
                    {Blocks.YELLOW_WOOL, Blocks.WHITE_WOOL}, {Blocks.GREEN_WOOL, Blocks.WHITE_WOOL}};
            int[][] stalls = {{-3, -3}, {3, -3}, {-3, 3}, {3, 3}};
            for (int i = 0; i < stalls.length; i++) {
                int sx = px + stalls[i][0], sz = pz + stalls[i][1];
                for (int dx : new int[]{-1, 1}) for (int dz : new int[]{-1, 1})
                    fill(sx + dx, y + 1, sz + dz, sx + dx, y + 2, sz + dz, Blocks.OAK_LOG);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    set(sx + dx, y + 3, sz + dz, stripes[i][Math.floorMod(dx + dz, 2)]);
                set(sx, y + 1, sz, Blocks.BARREL);
                set(sx - 1, y + 1, sz, Blocks.CHEST);
                set(sx + 1, y + 1, sz, Blocks.HAY_BLOCK);
                set(sx, y + 2, sz + 1, Blocks.LANTERN);
                lampHeads.add(new int[]{sx, y + 2, sz + 1});
            }
            set(px, y + 1, pz, Blocks.COBBLESTONE_WALL);
            set(px, y + 2, pz, Blocks.LANTERN);
            lampHeads.add(new int[]{px, y + 2, pz});
            lanternPost(px - 5, pz); lanternPost(px + 5, pz);
        }

        void farm(int[] p, int variant) {
            int px = p[0], pz = p[1];
            Block crop = switch (variant % 4) {
                case 0 -> Blocks.WHEAT; case 1 -> Blocks.CARROTS;
                case 2 -> Blocks.POTATOES; default -> Blocks.BEETROOTS;
            };
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                if (dx == 0 || dz == 0) {
                    set(px + dx, y, pz + dz, Blocks.WATER);
                } else {
                    set(px + dx, y, pz + dz, Blocks.FARMLAND.defaultBlockState()
                            .setValue(BlockStateProperties.MOISTURE, 7));
                    int maxAge = ((CropBlock) crop).getMaxAge();
                    set(px + dx, y + 1, pz + dz,
                            ((CropBlock) crop).getStateForAge(Math.max(0, maxAge - rnd.nextInt(2))));
                }
            }
            set(px - 5, y + 1, pz - 5, Blocks.COMPOSTER);
            set(px + 5, y + 1, pz + 5, Blocks.HAY_BLOCK);
            set(px + 5, y + 1, pz - 5, Blocks.BARREL);
            for (int i = -5; i <= 5; i++) {
                if (i != 0) set(px + i, y + 1, pz + 5, Blocks.OAK_FENCE);
                set(px + i, y + 1, pz - 5, Blocks.OAK_FENCE);
                set(px - 5, y + 1, pz + i, Blocks.OAK_FENCE);
                set(px + 5, y + 1, pz + i, Blocks.OAK_FENCE);
            }
            set(px, y + 1, pz + 5, Blocks.OAK_FENCE_GATE.defaultBlockState()
                    .setValue(FenceGateBlock.FACING, Direction.SOUTH));
            set(px + 2, y + 1, pz + 2, Blocks.OAK_FENCE);
            set(px + 2, y + 2, pz + 2, Blocks.HAY_BLOCK);
            set(px + 2, y + 3, pz + 2, Blocks.CARVED_PUMPKIN);
            set(px + 1, y + 2, pz + 2, Blocks.OAK_FENCE);
            set(px + 3, y + 2, pz + 2, Blocks.OAK_FENCE);
            lanternPost(px - 5, pz + 5);
        }

        void plaza() {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                boolean rim = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                set(dx, y + 1, dz, rim ? Blocks.STONE_BRICKS : Blocks.WATER);
            }
            set(0, y + 1, 0, Blocks.COBBLESTONE_WALL);
            set(0, y + 2, 0, Blocks.COBBLESTONE_WALL);
            set(0, y + 3, 0, Blocks.LANTERN);
            lampHeads.add(new int[]{0, y + 3, 0});
            for (int[] p : new int[][]{{-4, -4}, {4, -4}, {-4, 4}, {4, 4}}) {
                set(p[0], y + 1, p[1], Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(LeavesBlock.PERSISTENT, true));
                set(p[0], y + 2, p[1], Blocks.POPPY);
            }
            for (int[] p : new int[][]{{0, -4}, {0, 4}, {-4, 0}, {4, 0}})
                set(p[0], y + 1, p[1], stair(Blocks.OAK_STAIRS,
                        p[1] < 0 ? Direction.SOUTH : p[1] > 0 ? Direction.NORTH
                                : p[0] < 0 ? Direction.EAST : Direction.WEST));
        }

        /** Garden patches on leftover grid slots so no quadrant sits empty. */
        void gardens() {
            Block[] flowers = {Blocks.POPPY, Blocks.DANDELION, Blocks.CORNFLOWER, Blocks.OXEYE_DAISY};
            int made = 0;
            for (int x = -r + 9; x <= r - 9 && made < r / 3; x += 10)
                for (int z = -r + 9; z <= r - 9 && made < r / 3; z += 10) {
                    int px = x + 5, pz = z + 5;
                    if (Math.abs(px) > r - 9 || Math.abs(pz) > r - 9) continue;
                    boolean clear = true;
                    for (int[] o : plotList) if (Math.hypot(px - o[0], pz - o[1]) < 11) { clear = false; break; }
                    if (!clear || (Math.abs(px) < 9 && Math.abs(pz) < 9)) continue;
                    made++;
                    for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                        if (Math.abs(dx) == 3 || Math.abs(dz) == 3)
                            set(px + dx, y + 1, pz + dz, Blocks.OAK_LEAVES.defaultBlockState()
                                    .setValue(LeavesBlock.PERSISTENT, true));
                        else if ((dx + dz) % 2 == 0)
                            set(px + dx, y + 1, pz + dz, flowers[rnd.nextInt(flowers.length)]);
                    }
                    set(px, y + 1, pz, Blocks.HAY_BLOCK);
                    lanternPost(px + 4, pz + 4);
                }
        }

        void decor() {
            Block[] flowers = {Blocks.POPPY, Blocks.DANDELION, Blocks.CORNFLOWER, Blocks.OXEYE_DAISY};
            int placed = 0;
            for (int k = 0; k < 400 && placed < r; k++) {
                int x = rnd.nextInt(2 * r - 14) - r + 7;
                int z = rnd.nextInt(2 * r - 14) - r + 7;
                if (Math.abs(x) < 7 || Math.abs(z) < 7) continue;
                boolean ok = true;
                for (int[] o : plotList) if (Math.hypot(x - o[0], z - o[1]) < 9) { ok = false; break; }
                if (!ok) continue;
                placed++;
                if (placed % 3 == 0) {
                    for (int h = 1; h <= 4; h++) set(x, y + h, z, Blocks.OAK_LOG);
                    for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                        for (int h = 4; h <= 6; h++) {
                            if (h == 6 && Math.abs(dx) + Math.abs(dz) > 1) continue;
                            if (Math.abs(dx) == 2 && Math.abs(dz) == 2 && rnd.nextBoolean()) continue;
                            set(x + dx, y + h, z + dz, Blocks.OAK_LEAVES.defaultBlockState()
                                    .setValue(LeavesBlock.PERSISTENT, true));
                        }
                    set(x, y + 7, z, Blocks.OAK_LEAVES.defaultBlockState()
                            .setValue(LeavesBlock.PERSISTENT, true));
                } else if (placed % 3 == 1) {
                    for (int i = -1; i <= 1; i++)
                        set(x + i, y + 1, z, Blocks.OAK_LEAVES.defaultBlockState()
                                .setValue(LeavesBlock.PERSISTENT, true));
                    set(x, y + 1, z + 1, flowers[rnd.nextInt(flowers.length)]);
                    set(x + 1, y + 1, z - 1, flowers[rnd.nextInt(flowers.length)]);
                } else {
                    set(x, y + 1, z, flowers[rnd.nextInt(flowers.length)]);
                    set(x + 1, y + 1, z + 1, flowers[rnd.nextInt(flowers.length)]);
                    set(x - 1, y + 1, z, Blocks.FERN);
                }
            }
        }

        /** Street-lamp grid: roads, ring road and a 10-block interior lattice
         *  so every interior ground block keeps block-light above zero. */
        void lamps() {
            for (int i = -r + 8; i <= r - 8; i += 8) {
                lanternPost(i, 3); lanternPost(i, -3);
                lanternPost(3, i); lanternPost(-3, i);
            }
            int ring = r - 7;
            for (int i = -ring + 4; i <= ring - 4; i += 10) {
                lanternPost(i, ring - 2); lanternPost(i, -ring + 2);
                lanternPost(ring - 2, i); lanternPost(-ring + 2, i);
            }
            for (int x = -r + 3; x <= r - 3; x += 6)
                for (int z = -r + 3; z <= r - 3; z += 6) {
                    if (Math.abs(x) < 6 || Math.abs(z) < 6) continue;
                    if (Math.max(Math.abs(x), Math.abs(z)) > r - 7) continue;
                    boolean nearPlot = false;
                    for (int[] o : plotList) if (Math.hypot(x - o[0], z - o[1]) < 6) { nearPlot = true; break; }
                    if (!nearPlot) lanternPost(x, z);
                }
            // ground lamp posts just inside the wall, all four sides
            for (int side = 0; side < 4; side++)
                for (int i = -r + 10; i <= r - 10; i += 10) {
                    if (gateSide(side) && Math.abs(i) < 8) continue;
                    int[] p = sideXZ(side, i, r - 6);
                    lanternPost(p[0], p[1]);
                }
        }

        /** Rough ground light estimate: lantern 15 minus Manhattan distance. */
        int estimateMinLight() {
            int min = 15;
            for (int x = -r + 4; x <= r - 4; x += 2)
                for (int z = -r + 4; z <= r - 4; z += 2) {
                    boolean inPlot = false;
                    for (int[] o : plotList) if (Math.hypot(x - o[0], z - o[1]) < 6) { inPlot = true; break; }
                    if (inPlot) continue;
                    int best = 99;
                    for (int[] lamp : lampHeads)
                        best = Math.min(best, Math.abs(x - lamp[0]) + Math.abs(z - lamp[2])
                                + Math.abs(y + 1 - lamp[1]));
                    min = Math.min(min, Math.max(0, 15 - best));
                }
            return min;
        }
    }
}
