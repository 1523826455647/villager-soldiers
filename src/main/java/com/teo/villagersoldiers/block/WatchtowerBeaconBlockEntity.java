package com.teo.villagersoldiers.block;

import com.teo.villagersoldiers.VillagerSoldiers;
import com.teo.villagersoldiers.entity.PillagerFaction;
import com.teo.villagersoldiers.entity.UndeadLegion;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.invasion.InvasionManager;
import com.teo.villagersoldiers.world.FortressVillage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Watchtower Beacon block entity (Forge 1.20.1):
 * - Scans 64-block horizontal / 32-block vertical radius every 20 ticks,
 *   ignoring sealed underground cave monsters.
 * - Escalates between IDLE (0), ALERT (1), and CRITICAL (2) with 5s hysteresis.
 * - Emits long-distance smoke/flame/crimson columns, bell+horn broadcasts,
 *   tactical GLOWING marks, allied receiveAlarm wakeups, chain relays (depth <= 2),
 *   and companion fortress gate auto-close.
 */
public class WatchtowerBeaconBlockEntity extends BlockEntity {
    public static final int LEVEL_IDLE = 0;
    public static final int LEVEL_ALERT = 1;
    public static final int LEVEL_CRITICAL = 2;

    public static final int MODE_AUTO = 0;
    public static final int MODE_AUTO_NO_GATE = 1;
    public static final int MODE_QUIET = 2;
    public static final int MODE_DRILL = 3;

    private static final int MAX_RELAY_DEPTH = 2;
    private static final double SCAN_RADIUS = 64.0;
    private static final double SCAN_Y = 32.0;
    private static final double RELAY_RADIUS = 96.0;
    private static final double BROADCAST_RADIUS = 128.0;
    private static final double WAKE_RADIUS = 64.0;
    private static final double GLOW_RADIUS = 48.0;
    private static final double REINFORCE_RADIUS_ALERT = 96.0;
    private static final double REINFORCE_RADIUS_CRITICAL = 128.0;
    private static final int REINFORCE_MAX_ALERT = 5;
    private static final int REINFORCE_MAX_CRITICAL = 10;
    private static final int REINFORCE_DURATION = 1800; // 90s
    private static final long REINFORCE_AUTO_COOLDOWN = 600L; // 30s
    private static final long REINFORCE_MANUAL_COOLDOWN = 200L; // 10s
    private static final long BROADCAST_COOLDOWN = 900L; // 45s

    private static final DustParticleOptions CRIMSON_SMOKE =
            new DustParticleOptions(new Vector3f(0.95f, 0.14f, 0.08f), 2.4f);
    private static final DustParticleOptions AMBER_SMOKE =
            new DustParticleOptions(new Vector3f(1.0f, 0.58f, 0.12f), 1.9f);
    private static final DustParticleOptions EVE_SMOKE =
            new DustParticleOptions(new Vector3f(0.75f, 0.25f, 0.22f), 1.3f);

    private static final Map<ServerLevel, Set<BlockPos>> LOADED_BEACONS = new WeakHashMap<>();

    private String towerName = "Watchtower";
    private int mode = MODE_AUTO;
    private int alertLevel = LEVEL_IDLE;
    private int forcedLevel = -1; // -1 = auto
    private int relayDepth = 0;
    private long relayUntil = 0L;
    private String relaySourceName = "";
    private long soldierDeathAlertUntil = 0L;
    private long manualGlowUntil = 0L;
    private long lastBroadcastTick = -2000L;
    private int lastBroadcastLevel = -1;
    private long lastReinforceTick = -2000L;
    private int lastReinforceLevel = -1;
    private int lastReinforceCount = 0;
    private int belowThresholdTicks = 0;
    private int criticalTicks = 0;
    private int lastThreatCount = 0;
    private String lastThreatSummary = "";
    private String lastDirectionKey = "north";
    private int lastThreatDist = 0;
    private boolean gatesClosedThisAlert = false;
    private @Nullable BlockPos linkedFortress = null;

    public WatchtowerBeaconBlockEntity(BlockPos pos, BlockState state) {
        super(VillagerSoldiers.WATCHTOWER_BEACON_BE.get(), pos, state);
    }

    public static void clearRuntime() {
        LOADED_BEACONS.clear();
    }

    private static void register(ServerLevel sl, BlockPos pos) {
        LOADED_BEACONS.computeIfAbsent(sl, k -> new HashSet<>()).add(pos.immutable());
    }

    public static void unregister(ServerLevel sl, BlockPos pos) {
        Set<BlockPos> set = LOADED_BEACONS.get(sl);
        if (set != null) set.remove(pos);
    }

    public static List<BlockPos> getLoadedBeacons(ServerLevel sl) {
        Set<BlockPos> set = LOADED_BEACONS.get(sl);
        return set == null ? Collections.emptyList() : new ArrayList<>(set);
    }

    public static void onNearbySoldierDeath(ServerLevel sl, BlockPos deathPos, Component name) {
        for (BlockPos bp : getLoadedBeacons(sl)) {
            if (bp.distSqr(deathPos) <= 32.0 * 32.0
                    && sl.getBlockEntity(bp) instanceof WatchtowerBeaconBlockEntity be) {
                be.soldierDeathAlertUntil = sl.getGameTime() + 400L;
                be.lastThreatSummary = name.getString();
                be.setChanged();
                be.evaluateAndApply(sl, sl.getGameTime());
            }
        }
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, WatchtowerBeaconBlockEntity be) {
        if (!(level instanceof ServerLevel sl)) return;
        register(sl, pos);
        long now = sl.getGameTime();
        be.emitParticles(sl, now);
        if (be.alertLevel >= LEVEL_CRITICAL) {
            be.criticalTicks++;
        } else {
            be.criticalTicks = 0;
        }
        if (now % 20L == 0L) {
            be.evaluateAndApply(sl, now);
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel sl) unregister(sl, worldPosition);
        super.setRemoved();
    }

    private void emitParticles(ServerLevel sl, long now) {
        double cx = worldPosition.getX() + 0.5;
        double cy = worldPosition.getY() + 1.05;
        double cz = worldPosition.getZ() + 0.5;
        List<ServerPlayer> viewers = sl.getEntitiesOfClass(ServerPlayer.class,
                new AABB(worldPosition).inflate(160.0));
        if (viewers.isEmpty()) return;

        long day = sl.getDayTime() / 24000L;
        long tod = sl.getDayTime() % 24000L;
        boolean bloodMoonEve = (day + 1) % 7 == 0 && tod >= 10000L && !InvasionManager.isActive(sl);

        if (alertLevel == LEVEL_IDLE) {
            if (now % 10L == 0L) {
                sendAll(sl, viewers, ParticleTypes.FLAME, cx, cy, cz, 1, 0.12, 0.05, 0.12, 0.01);
            }
            if (bloodMoonEve && now % 8L == 0L) {
                for (int h = 1; h <= 10; h += 3) {
                    sendAll(sl, viewers, EVE_SMOKE, cx, cy + h, cz, 1, 0.2, 0.4, 0.2, 0.0);
                }
            }
        } else if (alertLevel == LEVEL_ALERT) {
            if (now % 4L == 0L) {
                sendAll(sl, viewers, ParticleTypes.FLAME, cx, cy, cz, 3, 0.2, 0.1, 0.2, 0.03);
                sendAll(sl, viewers, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, cy + 1.0, cz, 1, 0.2, 0.15, 0.2, 0.06);
                for (int h = 2; h <= 22; h += 4) {
                    sendAll(sl, viewers, AMBER_SMOKE, cx, cy + h, cz, 2, 0.35, 0.8, 0.35, 0.0);
                }
            }
        } else {
            if (now % 2L == 0L) {
                sendAll(sl, viewers, ParticleTypes.FLAME, cx, cy, cz, 5, 0.25, 0.2, 0.25, 0.05);
                sendAll(sl, viewers, ParticleTypes.LAVA, cx, cy + 0.2, cz, 1, 0.2, 0.2, 0.2, 0.08);
                sendAll(sl, viewers, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, cy + 1.0, cz, 2, 0.25, 0.2, 0.25, 0.08);
                for (int h = 2; h <= 32; h += 4) {
                    sendAll(sl, viewers, CRIMSON_SMOKE, cx, cy + h, cz, 2, 0.45, 0.9, 0.45, 0.0);
                }
            }
        }
    }

    private static <T extends net.minecraft.core.particles.ParticleOptions> void sendAll(
            ServerLevel sl, List<ServerPlayer> viewers, T particle,
            double x, double y, double z, int count, double dx, double dy, double dz, double speed) {
        for (ServerPlayer sp : viewers) {
            sl.sendParticles(sp, particle, true, x, y, z, count, dx, dy, dz, speed);
        }
    }

    private boolean isSurfaceExposed(ServerLevel sl, Mob mob) {
        BlockPos bp = mob.blockPosition();
        if (sl.canSeeSky(bp.above())) return true;
        int surfaceY = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bp.getX(), bp.getZ());
        if (bp.getY() >= surfaceY - 4) return true;
        Vec3 from = new Vec3(worldPosition.getX() + 0.5, worldPosition.getY() + 1.5, worldPosition.getZ() + 0.5);
        Vec3 to = mob.getEyePosition();
        HitResult hit = sl.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mob));
        return hit.getType() == HitResult.Type.MISS;
    }

    private static int threatScore(Mob m) {
        if (m instanceof UndeadLegion.LichKing || m instanceof WitherBoss || m instanceof Warden) return 100;
        if (m instanceof UndeadLegion.ZombieJuggernaut || m instanceof PillagerFaction.PillagerCaptain
                || m instanceof Ravager) return 80;
        if (m instanceof UndeadLegion.CreeperBomber || m instanceof UndeadLegion.WitchMage
                || m instanceof UndeadLegion.WitchPriest || m instanceof UndeadLegion.ZombieBannerman) return 60;
        if (m instanceof UndeadLegion.ZombieElite || m instanceof UndeadLegion.ZombieSapper
                || m instanceof UndeadLegion.ZombiePlaguebearer) return 45;
        return 10;
    }

    private static boolean isAlertTriggerMob(Mob m) {
        return threatScore(m) >= 45
                || m instanceof net.minecraft.world.entity.raid.Raider
                || m.getTags().contains("vs_wild")
                || m.getTags().contains(UndeadLegion.INVASION_TAG);
    }

    private static boolean isCriticalBossMob(Mob m) {
        return threatScore(m) >= 80;
    }

    private void evaluateAndApply(ServerLevel sl, long now) {
        AABB box = new AABB(worldPosition).inflate(SCAN_RADIUS, SCAN_Y, SCAN_RADIUS);
        List<Mob> threats = new ArrayList<>();
        Mob primary = null;
        int bestScore = -1;
        boolean hasSpecialAlert = false;
        boolean hasBoss = false;

        for (Mob m : sl.getEntitiesOfClass(Mob.class, box,
                e -> e.isAlive() && e instanceof Enemy && !(e instanceof VillagerSoldierEntity))) {
            if (!isSurfaceExposed(sl, m)) continue;
            threats.add(m);
            int sc = threatScore(m);
            if (isAlertTriggerMob(m)) hasSpecialAlert = true;
            if (isCriticalBossMob(m)) hasBoss = true;
            if (sc > bestScore || (sc == bestScore && primary != null
                    && m.distanceToSqr(Vec3.atCenterOf(worldPosition)) < primary.distanceToSqr(Vec3.atCenterOf(worldPosition)))) {
                bestScore = sc;
                primary = m;
            }
        }

        // Check hostile player aggression near the watchtower
        boolean hostilePlayerNear = false;
        for (VillagerSoldierEntity s : sl.getEntitiesOfClass(VillagerSoldierEntity.class, box,
                VillagerSoldierEntity::isAlive)) {
            if (s.getTarget() instanceof Player p && s.isHostileTo(p) && p.isAlive()) {
                hostilePlayerNear = true;
                break;
            }
        }

        int count = threats.size();
        lastThreatCount = count;
        if (primary != null) {
            lastThreatSummary = primary.getName().getString();
            lastDirectionKey = directionKey(primary.getX() - (worldPosition.getX() + 0.5),
                    primary.getZ() - (worldPosition.getZ() + 0.5));
            lastThreatDist = (int) Math.round(Math.sqrt(primary.distanceToSqr(Vec3.atCenterOf(worldPosition))));
        }

        int desired;
        if (forcedLevel >= 0) {
            desired = forcedLevel;
        } else if (mode == MODE_DRILL) {
            desired = LEVEL_CRITICAL;
        } else {
            boolean bloodMoon = InvasionManager.isActive(sl);
            boolean raid = sl.getRaidAt(worldPosition) != null;
            boolean deathAlert = now < soldierDeathAlertUntil;
            boolean relayed = now < relayUntil;
            if (count >= 8 || hasBoss || bloodMoon || raid || deathAlert || relayed) {
                desired = LEVEL_CRITICAL;
            } else if (count >= 3 || hasSpecialAlert || hostilePlayerNear) {
                desired = LEVEL_ALERT;
            } else {
                desired = LEVEL_IDLE;
            }
            if (!relayed) relayDepth = 0;
        }

        int next = alertLevel;
        if (desired >= alertLevel) {
            next = desired;
            belowThresholdTicks = 0;
        } else if (forcedLevel >= 0) {
            next = desired;
            belowThresholdTicks = 0;
        } else {
            belowThresholdTicks += 20;
            if (belowThresholdTicks >= 100) {
                next = desired;
                belowThresholdTicks = 0;
            }
        }

        int prev = alertLevel;
        if (next != prev) {
            setAlertState(sl, next);
            if (next == LEVEL_IDLE) {
                gatesClosedThisAlert = false;
                relaySourceName = "";
                lastReinforceLevel = -1;
            }
        }

        if (next >= LEVEL_ALERT && mode != MODE_QUIET && mode != MODE_DRILL) {
            boolean escalated = next > prev;
            if (escalated || (next > lastBroadcastLevel) || now - lastBroadcastTick >= BROADCAST_COOLDOWN) {
                broadcastAlert(sl, now, next, count, primary);
            }
            if (next > lastReinforceLevel || now - lastReinforceTick >= REINFORCE_AUTO_COOLDOWN) {
                lastReinforceLevel = next;
                callReinforcements(sl, now,
                        next == LEVEL_CRITICAL ? REINFORCE_RADIUS_CRITICAL : REINFORCE_RADIUS_ALERT,
                        next == LEVEL_CRITICAL ? REINFORCE_MAX_CRITICAL : REINFORCE_MAX_ALERT,
                        primary, false);
            }
        }

        // Tactical glowing marks every 5s
        if (now % 100L == 0L && (next >= LEVEL_ALERT || now < manualGlowUntil)) {
            boolean soldierNear = !sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    new AABB(worldPosition).inflate(28.0), VillagerSoldierEntity::isAlive).isEmpty();
            if (soldierNear || now < manualGlowUntil) {
                threats.sort(Comparator.<Mob>comparingInt(WatchtowerBeaconBlockEntity::threatScore).reversed()
                        .thenComparingDouble(m -> m.distanceToSqr(Vec3.atCenterOf(worldPosition))));
                int marked = 0;
                for (Mob m : threats) {
                    if (m.distanceToSqr(Vec3.atCenterOf(worldPosition)) > GLOW_RADIUS * GLOW_RADIUS) continue;
                    m.addEffect(new MobEffectInstance(MobEffects.GLOWING, 120, 0, false, false));
                    if (++marked >= 6) break;
                }
            }
        }

        // Wake idle soldiers every 3s
        if (next >= LEVEL_ALERT && primary != null && now % 60L == 0L) {
            for (VillagerSoldierEntity s : sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    new AABB(worldPosition).inflate(WAKE_RADIUS),
                    e -> e.isAlive() && !e.isNonCombat() && e.getTarget() == null)) {
                s.receiveAlarm(primary);
            }
        }

        // Chain relay after 3s in CRITICAL
        if (next == LEVEL_CRITICAL && criticalTicks >= 60 && relayDepth < MAX_RELAY_DEPTH && mode != MODE_DRILL) {
            for (BlockPos otherPos : getLoadedBeacons(sl)) {
                if (otherPos.equals(worldPosition)) continue;
                if (otherPos.distSqr(worldPosition) <= RELAY_RADIUS * RELAY_RADIUS
                        && sl.getBlockEntity(otherPos) instanceof WatchtowerBeaconBlockEntity other) {
                    other.receiveRelay(sl, now, towerName, relayDepth + 1);
                }
            }
        }

        // Companion fortress gate auto-close (one-shot per alert cycle)
        if (next == LEVEL_CRITICAL && mode == MODE_AUTO && !gatesClosedThisAlert && mode != MODE_DRILL) {
            BlockPos fort = resolveLinkedFortress(sl);
            if (fort != null) {
                closeFortressGates(sl, fort);
                gatesClosedThisAlert = true;
            }
        }
    }

    private void setAlertState(ServerLevel sl, int levelVal) {
        this.alertLevel = levelVal;
        if (levelVal < LEVEL_CRITICAL) this.criticalTicks = 0;
        BlockState cur = sl.getBlockState(worldPosition);
        if (cur.getBlock() instanceof WatchtowerBeaconBlock && cur.getValue(WatchtowerBeaconBlock.ALERT_LEVEL) != levelVal) {
            sl.setBlock(worldPosition, cur.setValue(WatchtowerBeaconBlock.ALERT_LEVEL, levelVal), 3);
        }
        sl.updateNeighborsAt(worldPosition, cur.getBlock());
        sl.updateNeighborsAt(worldPosition.below(), cur.getBlock());
        setChanged();
    }

    public void receiveRelay(ServerLevel sl, long now, String sourceName, int incomingDepth) {
        if (incomingDepth > MAX_RELAY_DEPTH) return;
        if (this.relayUntil > now && this.relayDepth <= incomingDepth) {
            this.relayUntil = now + 240L;
            return;
        }
        this.relayDepth = incomingDepth;
        this.relaySourceName = sourceName;
        this.relayUntil = now + 240L;
        if (this.alertLevel < LEVEL_CRITICAL) {
            setAlertState(sl, LEVEL_CRITICAL);
            if (mode != MODE_QUIET && mode != MODE_DRILL) {
                sl.playSound(null, worldPosition, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2.5f, 0.85f);
                for (ServerPlayer sp : sl.players()) {
                    if (sp.blockPosition().closerThan(worldPosition, BROADCAST_RADIUS)) {
                        sp.sendSystemMessage(Component.translatable(
                                "message.villagersoldiers.watchtower_relay", towerName, sourceName));
                    }
                }
            }
        }
        setChanged();
    }

    private void broadcastAlert(ServerLevel sl, long now, int lvl, int count, @Nullable Mob primary) {
        lastBroadcastTick = now;
        lastBroadcastLevel = lvl;
        sl.playSound(null, worldPosition, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 3.0f, lvl == LEVEL_CRITICAL ? 0.75f : 1.0f);
        if (lvl == LEVEL_CRITICAL) {
            sl.playSound(null, worldPosition, SoundEvents.RAID_HORN.value(), SoundSource.NEUTRAL, 2.5f, 0.9f);
        }
        Component dir = Component.translatable("direction.villagersoldiers." + lastDirectionKey);
        String threatName = primary != null ? primary.getName().getString()
                : (lastThreatSummary.isEmpty() ? Component.translatable("message.villagersoldiers.watchtower_unknown_threat").getString() : lastThreatSummary);
        String key = lvl == LEVEL_CRITICAL
                ? "message.villagersoldiers.watchtower_critical"
                : "message.villagersoldiers.watchtower_alert";
        Component msg = Component.translatable(key, towerName, dir, lastThreatDist, Math.max(count, 1), threatName);
        for (ServerPlayer sp : sl.players()) {
            if (sp.blockPosition().closerThan(worldPosition, BROADCAST_RADIUS)) {
                sp.sendSystemMessage(msg);
            }
        }
    }

    private @Nullable BlockPos resolveLinkedFortress(ServerLevel sl) {
        if (linkedFortress != null) return linkedFortress;
        BlockPos best = null;
        double bestDistSq = 120.0 * 120.0;
        for (String entry : FortressVillage.generatedVillages(sl)) {
            String[] parts = entry.split(",");
            if (parts.length < 4) continue;
            BlockPos fp = new BlockPos(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            double dSq = fp.distSqr(worldPosition);
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                best = fp;
            }
        }
        return best;
    }

    private void closeFortressGates(ServerLevel sl, BlockPos center) {
        int r = 56;
        for (String entry : FortressVillage.generatedVillages(sl)) {
            String[] parts = entry.split(",");
            if (parts.length < 4) continue;
            int fx = Integer.parseInt(parts[1]), fz = Integer.parseInt(parts[3]);
            if (fx == center.getX() && fz == center.getZ()) {
                try {
                    r = FortressVillage.Size.valueOf(parts[0]).r();
                } catch (IllegalArgumentException ignored) {}
                break;
            }
        }
        int cx = center.getX(), cy = center.getY(), cz = center.getZ();
        int closed = 0;
        for (int dx = -r - 4; dx <= r + 4; dx++) {
            for (int dz = -r - 4; dz <= r + 4; dz++) {
                boolean onBand = Math.abs(dx) >= r - 2 || Math.abs(dz) >= r - 2;
                if (!onBand) continue;
                for (int dy = -1; dy <= 6; dy++) {
                    BlockPos p = new BlockPos(cx + dx, cy + dy, cz + dz);
                    if (!sl.hasChunk(p.getX() >> 4, p.getZ() >> 4)) continue;
                    BlockState s = sl.getBlockState(p);
                    if (s.getBlock() instanceof PortcullisBlock && s.getValue(PortcullisBlock.OPEN)) {
                        PortcullisBlock.toggleGate(sl, p, false);
                        closed++;
                    } else if (s.getBlock() instanceof FortressGateBlock && s.getValue(FortressGateBlock.OPEN)) {
                        FortressGateBlock.toggleGate(sl, p, false);
                        closed++;
                    } else if (s.getBlock() instanceof GateWinchBlock && s.getValue(GateWinchBlock.OPEN)) {
                        sl.setBlock(p, s.setValue(GateWinchBlock.OPEN, false), 3);
                    }
                }
            }
        }
        if (closed > 0) {
            VillagerSoldiers.LOGGER.info("[Watchtower] {} auto-closed {} fortress gate blocks at {}", towerName, closed, center);
        }
    }

    public void cycleMode(Player player) {
        mode = (mode + 1) % 4;
        setChanged();
        String modeKey = switch (mode) {
            case MODE_AUTO_NO_GATE -> "message.villagersoldiers.watchtower_mode_no_gate";
            case MODE_QUIET -> "message.villagersoldiers.watchtower_mode_quiet";
            case MODE_DRILL -> "message.villagersoldiers.watchtower_mode_drill";
            default -> "message.villagersoldiers.watchtower_mode_auto";
        };
        player.displayClientMessage(Component.translatable(modeKey, towerName), true);
        if (level instanceof ServerLevel sl) {
            evaluateAndApply(sl, sl.getGameTime());
        }
    }

    public BlockPos getRallyPos(ServerLevel sl) {
        int gx = worldPosition.getX();
        int gz = worldPosition.getZ() + 7;
        if (sl.hasChunk(gx >> 4, gz >> 4)) {
            int gy = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gx, gz);
            if (Math.abs(gy - worldPosition.getY()) <= 24) {
                return new BlockPos(gx, gy, gz);
            }
        }
        int cx = worldPosition.getX(), cz = worldPosition.getZ();
        if (sl.hasChunk(cx >> 4, cz >> 4)) {
            int cy = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
            if (Math.abs(cy - worldPosition.getY()) <= 6) {
                return new BlockPos(cx, cy, cz);
            }
        }
        return worldPosition;
    }

    /** Calls nearby patrol soldiers to reinforce this watchtower beacon. */
    public int callReinforcements(ServerLevel sl, long now, double radius, int maxResponders,
                                  @Nullable Mob primary, boolean manual) {
        lastReinforceTick = now;
        BlockPos rally = getRallyPos(sl);
        Vec3 rallyVec = Vec3.atCenterOf(rally);
        AABB box = new AABB(worldPosition).inflate(radius, 48.0, radius);
        List<VillagerSoldierEntity> candidates = sl.getEntitiesOfClass(VillagerSoldierEntity.class, box, e -> {
            if (!e.isAlive() || e.isNonCombat()) return false;
            int m = e.getMode();
            if (m == VillagerSoldierEntity.MODE_FOLLOW || m == VillagerSoldierEntity.MODE_STAY) return false;
            if (e.getSoldierClass() != com.teo.villagersoldiers.SoldierClass.PATROL
                    && m != VillagerSoldierEntity.MODE_PATROL) return false;
            if (e.distanceToSqr(rallyVec) <= 16.0 * 16.0) return false;
            if (!manual && e.isReinforcingAt(rally)) return false;
            return true;
        });
        candidates.sort(Comparator.comparingDouble(e -> e.distanceToSqr(rallyVec)));
        int called = 0;
        for (VillagerSoldierEntity s : candidates) {
            if (s.dispatchReinforcement(rally, primary, REINFORCE_DURATION)) {
                called++;
                if (called >= maxResponders) break;
            }
        }
        lastReinforceCount = called;
        if (called > 0) {
            sl.playSound(null, worldPosition, SoundEvents.RAID_HORN.value(), SoundSource.NEUTRAL, 2.5f, 1.25f);
            double cx = worldPosition.getX() + 0.5, cy = worldPosition.getY() + 1.2, cz = worldPosition.getZ() + 0.5;
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, cx, cy, cz, 16, 0.7, 0.5, 0.7, 0.05);
            sl.sendParticles(ParticleTypes.END_ROD, cx, cy + 0.5, cz, 12, 0.35, 1.8, 0.35, 0.08);
            if (manual || mode != MODE_QUIET) {
                Component msg = Component.translatable("message.villagersoldiers.watchtower_reinforce", towerName, called);
                for (ServerPlayer sp : sl.players()) {
                    if (sp.blockPosition().closerThan(worldPosition, BROADCAST_RADIUS)) {
                        sp.sendSystemMessage(msg);
                    }
                }
            }
            VillagerSoldiers.LOGGER.info("[Watchtower] {} rallied {} patrol reinforcements to {}",
                    towerName, called, rally.toShortString());
        }
        setChanged();
        return called;
    }

    public void inspectAndRing(ServerLevel sl, Player player) {
        long now = sl.getGameTime();
        manualGlowUntil = now + 300L; // 15s manual tactical highlight
        sl.playSound(null, worldPosition, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2.0f, 1.0f);
        int neighbors = 0;
        for (BlockPos bp : getLoadedBeacons(sl)) {
            if (!bp.equals(worldPosition) && bp.distSqr(worldPosition) <= RELAY_RADIUS * RELAY_RADIUS) {
                neighbors++;
            }
        }
        evaluateAndApply(sl, now);
        player.sendSystemMessage(Component.translatable("message.villagersoldiers.watchtower_inspect",
                towerName, alertLevel, lastThreatCount, neighbors));
        if (now - lastReinforceTick >= REINFORCE_MANUAL_COOLDOWN) {
            int called = callReinforcements(sl, now, REINFORCE_RADIUS_CRITICAL, REINFORCE_MAX_CRITICAL, null, true);
            if (called == 0) {
                player.sendSystemMessage(Component.translatable("message.villagersoldiers.watchtower_reinforce_none"));
            }
        }
    }

    private static String directionKey(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dx, -dz)); // 0=N, 90=E, 180=S, -90=W
        if (angle < 0) angle += 360.0;
        int sector = (int) Math.round(angle / 45.0) % 8;
        return switch (sector) {
            case 0 -> "north";
            case 1 -> "northeast";
            case 2 -> "east";
            case 3 -> "southeast";
            case 4 -> "south";
            case 5 -> "southwest";
            case 6 -> "west";
            default -> "northwest";
        };
    }

    // ---------- Public API for commands & tests ----------
    public int getAlertLevel() { return alertLevel; }
    public int getRelayDepth() { return relayDepth; }
    public String getTowerName() { return towerName; }
    public void setTowerName(String name) { this.towerName = name; setChanged(); }
    public void setLinkedFortress(@Nullable BlockPos pos) { this.linkedFortress = pos; setChanged(); }
    public @Nullable BlockPos getLinkedFortress() { return linkedFortress; }
    public int getMode() { return mode; }
    public void setMode(int mode) { this.mode = mode; setChanged(); }
    public int getLastThreatCount() { return lastThreatCount; }
    public int getLastReinforceCount() { return lastReinforceCount; }
    public String getRelaySourceName() { return relaySourceName; }

    public void setForcedLevel(int lvl) {
        this.forcedLevel = lvl;
        if (level instanceof ServerLevel sl) {
            if (lvl == LEVEL_CRITICAL) this.criticalTicks = 60;
            if (lvl < 0) {
                this.relayUntil = 0L;
                this.soldierDeathAlertUntil = 0L;
                this.relayDepth = 0;
            }
            evaluateAndApply(sl, sl.getGameTime());
        }
        setChanged();
    }

    public void triggerRelayTickNow() {
        if (level instanceof ServerLevel sl) {
            this.criticalTicks = Math.max(this.criticalTicks, 60);
            evaluateAndApply(sl, sl.getGameTime());
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("TowerName", towerName);
        tag.putInt("Mode", mode);
        tag.putInt("AlertLevel", alertLevel);
        tag.putInt("ForcedLevel", forcedLevel);
        tag.putInt("RelayDepth", relayDepth);
        tag.putLong("RelayUntil", relayUntil);
        tag.putString("RelaySource", relaySourceName);
        tag.putLong("DeathAlertUntil", soldierDeathAlertUntil);
        tag.putBoolean("GatesClosed", gatesClosedThisAlert);
        if (linkedFortress != null) {
            tag.putInt("FortX", linkedFortress.getX());
            tag.putInt("FortY", linkedFortress.getY());
            tag.putInt("FortZ", linkedFortress.getZ());
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("TowerName")) towerName = tag.getString("TowerName");
        mode = tag.getInt("Mode");
        alertLevel = tag.getInt("AlertLevel");
        forcedLevel = tag.contains("ForcedLevel") ? tag.getInt("ForcedLevel") : -1;
        relayDepth = tag.getInt("RelayDepth");
        relayUntil = tag.getLong("RelayUntil");
        relaySourceName = tag.getString("RelaySource");
        soldierDeathAlertUntil = tag.getLong("DeathAlertUntil");
        gatesClosedThisAlert = tag.getBoolean("GatesClosed");
        linkedFortress = tag.contains("FortX")
                ? new BlockPos(tag.getInt("FortX"), tag.getInt("FortY"), tag.getInt("FortZ"))
                : null;
    }
}
