package com.teo.villagersoldiers.event;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.teo.villagersoldiers.Reg;
import com.teo.villagersoldiers.SoldierClass;
import com.teo.villagersoldiers.entity.ChevalBashGoal;
import com.teo.villagersoldiers.entity.PillagerFaction;
import com.teo.villagersoldiers.entity.UndeadLegion;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.world.ModState;
import com.teo.villagersoldiers.world.WildMonsterSpawner;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import com.teo.villagersoldiers.block.BarracksBlockEntity;
import com.teo.villagersoldiers.entity.TankEntity;
import com.teo.villagersoldiers.world.FortressVillage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.AbstractIllager;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Fabric event wiring (port of the event parts of Forge VillagerSoldiers,
 * village/GarrisonHandler and invasion/InvasionManager).
 *
 * <ul>
 * <li>UseEntityCallback: recruitment (item -> soldier class, see
 *     {@link #recruitType}), elite/knight promotion and XP-crystal feeding.
 *     Returning SUCCESS here runs before mobInteract, so a soldier-side
 *     mobInteract implementation of promotion/XP would not double-fire.</li>
 * <li>AttackEntityCallback + ServerLivingEntityEvents.ALLOW_DAMAGE:
 *     player aggression - damaging a villager/soldier turns every soldier
 *     within 48 blocks hostile to that player until the player dies
 *     (creative/spectator ignored; the siege itself lives in the soldier).</li>
 * <li>AFTER_DEATH: kill XP to a soldier attacker; player death clears
 *     hostile marks. ALLOW_DEATH: evoker totem revive.</li>
 * <li>ENTITY_LOAD: pillager-faction modification, ChevalBashGoal +
 *     soldier-target goal for monsters, vex cap, natural-village garrison
 *     queueing, wild-spawn expiry re-tracking after restart.</li>
 * <li>Server tick: garrison spawning, wilderness patrols, and the
 *     simplified 4-wave undead invasion (blood moon / command / war banner).</li>
 * </ul>
 *
 * Invasion / garrison state persists via world.ModState (SavedData):
 * statics below are a live cache written through on mutation and
 * restored on SERVER_STARTED.
 *
 * NOTE: Mob.goalSelector / Mob.targetSelector are protected in vanilla;
 * adding goals here needs access-widener entries for both fields.
 */
public final class ModEvents {
    private ModEvents() {}

    private static final Logger LOGGER = LoggerFactory.getLogger("VillagerSoldiers");

    /** Monsters already given the soldier-target goal (per live instance). */
    private static final Set<Mob> SOLDIER_TARGET_ADDED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static void register() {
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (level.isClientSide) return InteractionResult.PASS;
            return onUseEntity(player, entity, player.getItemInHand(hand));
        });

        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!level.isClientSide && entity instanceof LivingEntity victim) {
                onPlayerAggression(player, victim);
            }
            return InteractionResult.PASS;
        });

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            // Friendly fire off: soldier / arrow-tower arrows never hurt
            // soldiers or villagers (archer stray shots killed a patrol
            // in the first Fabric melee test).
            if ((entity instanceof VillagerSoldierEntity || entity instanceof Villager)
                    && source.getDirectEntity() instanceof AbstractArrow arrow
                    && (source.getEntity() instanceof VillagerSoldierEntity
                        || arrow.getTags().contains("VSTowerArrow")
                        || arrow.getTags().contains("vs_tower_arrow"))) {
                return false;
            }
            if (source.getDirectEntity() instanceof net.minecraft.world.entity.projectile.ThrownTrident spear
                    && spear.getTags().contains("vs_hurler_spear")) {
                entity.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.HUNGER, 80, 0));
            }
            if (amount > 0 && source.getEntity() instanceof Player attacker) {
                onPlayerAggression(attacker, entity);
            }
            return true;
        });

        // Restore invasion / garrison state persisted in ModState.
        ServerLifecycleEvents.SERVER_STARTED.register(ModEvents::loadState);

        ServerLivingEntityEvents.AFTER_DEATH.register(ModEvents::onAfterDeath);

        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof Evoker && PillagerFaction.tryTotemRevive(entity)) {
                return false; // totem saved it: prevent death
            }
            return true;
        });

        ServerEntityEvents.ENTITY_LOAD.register(ModEvents::onEntityLoad);

        ServerTickEvents.END_SERVER_TICK.register(ModEvents::onServerTick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                registerCommands(dispatcher));
    }

    // ------------------------------------------------------------------
    // Recruitment / promotion / XP crystal (UseEntityCallback)
    // ------------------------------------------------------------------

    private static InteractionResult onUseEntity(Player player, Entity target, ItemStack held) {
        if (!(target.level() instanceof ServerLevel sl)) return InteractionResult.PASS;

        if (target instanceof VillagerSoldierEntity soldier) {
            // Knight promotion: netherite ingot right-click a Lv.15+ elite -> knight
            if (soldier.soldierClass() == SoldierClass.ELITE && held.is(Items.NETHERITE_INGOT)) {
                if (soldier.getSoldierLevel() < 15) {
                    player.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.knight_need_level",
                            soldier.getSoldierLevel()), true);
                } else {
                    VillagerSoldierEntity knight = promote(soldier, Reg.KNIGHT);
                    if (knight != null) {
                        if (!player.getAbilities().instabuild) held.shrink(1);
                        player.displayClientMessage(Component.translatable(
                                "message.villagersoldiers.knight_promoted",
                                knight.getSoldierLevel()), true);
                    }
                }
                return InteractionResult.SUCCESS;
            }
            // XP crystal: feed a soldier +50 xp
            if (held.is(Reg.XP_CRYSTAL)) {
                soldier.addXp(50);
                if (!player.getAbilities().instabuild) held.shrink(1);
                player.displayClientMessage(Component.translatable(
                        "message.villagersoldiers.xp_fed", soldier.getSoldierLevel()), true);
                return InteractionResult.SUCCESS;
            }
            // Promotion: diamond or undead core right-click a Lv.10+ swordsman -> elite
            if (soldier.soldierClass() == SoldierClass.SOLDIER
                    && (held.is(Items.DIAMOND) || held.is(Reg.UNDEAD_CORE))) {
                if (soldier.getSoldierLevel() < 10) {
                    player.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.promote_need_level",
                            soldier.getSoldierLevel()), true);
                } else {
                    VillagerSoldierEntity elite = promote(soldier, Reg.ELITE);
                    if (elite != null) {
                        if (!player.getAbilities().instabuild) held.shrink(1);
                        player.displayClientMessage(Component.translatable(
                                "message.villagersoldiers.promoted",
                                elite.getSoldierLevel()), true);
                    }
                }
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS; // let mobInteract open the soldier menu
        }

        if (!(target instanceof Villager villager)) return InteractionResult.PASS;
        // Worker recruitment (v3.1.1): profession-gated, adult only (Forge parity).
        if (held.is(Items.IRON_HOE) || held.is(Items.IRON_AXE) || held.is(Items.IRON_PICKAXE)) {
            VillagerProfession prof = villager.getVillagerData().getProfession();
            EntityType<VillagerSoldierEntity> worker = null;
            String hint = null;
            if (held.is(Items.IRON_HOE)) {
                if (prof == VillagerProfession.FARMER) worker = Reg.FARMER;
                else hint = "message.villagersoldiers.recruit_farmer_hint";
            } else if (held.is(Items.IRON_AXE)) {
                if (prof == VillagerProfession.WEAPONSMITH || prof == VillagerProfession.TOOLSMITH
                        || prof == VillagerProfession.ARMORER || prof == VillagerProfession.MASON) worker = Reg.CRAFTSMAN;
                else hint = "message.villagersoldiers.recruit_craftsman_hint";
            } else {
                if (prof == VillagerProfession.NONE) worker = Reg.MINER;
                else hint = "message.villagersoldiers.recruit_miner_hint";
            }
            if (villager.isBaby()) { worker = null; hint = "message.villagersoldiers.recruit_adult_hint"; }
            if (worker == null) {
                player.displayClientMessage(Component.translatable(hint), true);
                return InteractionResult.SUCCESS; // no consume, no trade UI
            }
            VillagerSoldierEntity soldier = worker.create(sl);
            if (soldier == null) return InteractionResult.PASS;
            soldier.moveTo(villager.getX(), villager.getY(), villager.getZ(), villager.getYRot(), 0);
            soldier.setOwnerUuid(player.getUUID());
            soldier.finalizeSpawn(sl, sl.getCurrentDifficultyAt(villager.blockPosition()),
                    MobSpawnType.CONVERSION, null);
            soldier.setGuardPos(villager.blockPosition());
            sl.addFreshEntity(soldier);
            villager.discard();
            if (!player.getAbilities().instabuild) held.shrink(1);
            player.displayClientMessage(Component.translatable("message.villagersoldiers.recruited",
                    Component.translatable("entity.villagersoldiers." + soldier.soldierClass().id)), true);
            return InteractionResult.SUCCESS;
        }
        EntityType<VillagerSoldierEntity> type = recruitType(held);
        if (type == null) return InteractionResult.PASS;
        VillagerSoldierEntity soldier = type.create(sl);
        if (soldier == null) return InteractionResult.PASS;
        soldier.moveTo(villager.getX(), villager.getY(), villager.getZ(), villager.getYRot(), 0);
        soldier.setOwnerUuid(player.getUUID());
        soldier.finalizeSpawn(sl, sl.getCurrentDifficultyAt(villager.blockPosition()),
                MobSpawnType.CONVERSION, null);
        if (held.is(Reg.REPEATING_CROSSBOW)) {
            soldier.equipRepeatingCrossbow(held.copyWithCount(1));
        }
        soldier.setGuardPos(villager.blockPosition());
        sl.addFreshEntity(soldier);
        villager.discard();
        if (!player.getAbilities().instabuild) held.shrink(1);
        player.displayClientMessage(Component.translatable("message.villagersoldiers.recruited",
                Component.translatable("entity.villagersoldiers." + soldier.soldierClass().id)), true);
        return InteractionResult.SUCCESS;
    }

    /** Recruitment item -> soldier type (Forge mapping). */
    private static EntityType<VillagerSoldierEntity> recruitType(ItemStack held) {
        if (held.is(Items.NETHERITE_SWORD)) return Reg.KNIGHT;
        if (held.is(Items.DIAMOND_SWORD)) return Reg.ELITE;
        if (held.is(Items.IRON_SWORD)) return Reg.SOLDIER;
        if (held.is(Items.BOW) || held.is(Reg.HUNTER_LONGBOW)) return Reg.ARCHER;
        if (held.is(Items.SADDLE)) return Reg.CAVALRY;
        if (held.is(Items.GOLDEN_APPLE) || held.is(Reg.HEALER_STAFF)) return Reg.HEALER;
        if (held.is(Items.COMPASS)) return Reg.PATROL;
        if (held.is(Items.ARROW)) return Reg.AMMO_RUNNER;
        if (held.is(Items.CROSSBOW) || held.is(Reg.REPEATING_CROSSBOW)) return Reg.CROSSBOWMAN;
        if (held.is(Reg.MAGIC_BOOK)) return Reg.PRIEST;
        return null;
    }

    /**
     * Convert a soldier to another class type, keeping level/xp/inventory/
     * mode/guard/owner/hostile via an NBT copy (Forge promoteToElite/Knight).
     * Class keys are stripped so a persisted class cannot override the new
     * type; health ratio is preserved against the new max health. Unlike
     * Forge there is no finishPromotion re-equip hook in the contract, so
     * the promoted soldier keeps its current equipment.
     */
    private static VillagerSoldierEntity promote(VillagerSoldierEntity old,
                                                 EntityType<VillagerSoldierEntity> type) {
        if (!(old.level() instanceof ServerLevel sl)) return null;
        VillagerSoldierEntity neo = type.create(sl);
        if (neo == null) return null;
        float ratio = old.getMaxHealth() > 0 ? old.getHealth() / old.getMaxHealth() : 1.0f;
        CompoundTag tag = old.saveWithoutId(new CompoundTag());
        tag.remove("UUID");
        tag.remove("SoldierClass");
        tag.remove("soldierClass");
        tag.remove("Class");
        tag.remove("class");
        neo.load(tag);
        neo.moveTo(old.getX(), old.getY(), old.getZ(), old.getYRot(), 0);
        // Re-apply contract fields in case their NBT keys differ.
        if (old.getGuardPos() != null) neo.setGuardPos(old.getGuardPos());
        neo.setOwnerUuid(old.getOwnerUuid());
        neo.setMode(old.getMode());
        neo.setHostilePlayer(old.getHostilePlayer());
        sl.addFreshEntity(neo);
        old.discard();
        neo.setHealth(Math.max(1.0f, ratio * neo.getMaxHealth()));
        return neo;
    }

    // ------------------------------------------------------------------
    // Player aggression: 48-block siege until the player dies
    // ------------------------------------------------------------------

    private static void onPlayerAggression(Player attacker, LivingEntity victim) {
        if (!(victim instanceof Villager) && !(victim instanceof VillagerSoldierEntity)) return;
        if (attacker.isCreative() || attacker.isSpectator()) return; // ignored
        if (!(victim.level() instanceof ServerLevel sl)) return;
        var soldiers = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                victim.getBoundingBox().inflate(48), LivingEntity::isAlive);
        boolean newly = false;
        for (VillagerSoldierEntity s : soldiers) {
            if (!attacker.getUUID().equals(s.getHostilePlayer())) newly = true;
            s.setHostilePlayer(attacker.getUUID());
        }
        if (!soldiers.isEmpty() && newly) {
            sl.playSound(null, victim.blockPosition(), SoundEvents.RAID_HORN.value(),
                    SoundSource.NEUTRAL, 2.0f, 0.8f);
            Component msg = Component.translatable(
                    "message.villagersoldiers.player_aggression", attacker.getDisplayName());
            sl.players().stream()
                    .filter(p -> p.distanceToSqr(victim.position()) < 64 * 64)
                    .forEach(p -> p.displayClientMessage(msg, false));
        }
    }

    // ------------------------------------------------------------------
    // Death: kill XP, hostile-mark cleanup (totem is ALLOW_DEATH above)
    // ------------------------------------------------------------------

    private static void onAfterDeath(LivingEntity victim,
                                     net.minecraft.world.damagesource.DamageSource source) {
        if (victim instanceof Player dead
                && victim.level() instanceof ServerLevel sl) {
            // Siege ends when the player dies.
            for (VillagerSoldierEntity s : sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    dead.getBoundingBox().inflate(256), LivingEntity::isAlive)) {
                if (dead.getUUID().equals(s.getHostilePlayer())) s.setHostilePlayer(null);
            }
        }
        if (victim instanceof VillagerSoldierEntity deadSoldier
                && victim.level() instanceof ServerLevel sl) {
            com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity.onNearbySoldierDeath(
                    sl, deadSoldier.blockPosition(), deadSoldier.getName());
        }
        if (!(source.getEntity() instanceof VillagerSoldierEntity soldier)) return;
        int xp;
        if (victim instanceof UndeadLegion.WitchMage) xp = 45;
        else if (victim instanceof UndeadLegion.StoneGolem) xp = 60;
        else if (victim instanceof UndeadLegion.ZombieSapper) xp = 25;
        else if (victim instanceof UndeadLegion.ZombieShieldbearer) xp = 25;
        else if (victim instanceof UndeadLegion.ZombiePlaguebearer) xp = 25;
        else if (victim instanceof UndeadLegion.ZombieSprinter) xp = 20;
        else if (victim instanceof UndeadLegion.ZombieJuggernaut) xp = 55;
        else if (victim instanceof UndeadLegion.ZombieBannerman) xp = 35;
        else if (victim instanceof UndeadLegion.ZombieHurler) xp = 25;
        else if (victim instanceof UndeadLegion.ZombieBerserker) xp = 30;
        else if (victim instanceof UndeadLegion.ZombieHalberdier) xp = 28;
        else if (victim instanceof UndeadLegion.ZombieCinder) xp = 28;
        else if (victim instanceof UndeadLegion.ZombieFrostbitten) xp = 28;
        else if (victim instanceof UndeadLegion.WitchPriest) xp = 30;
        else if (victim instanceof UndeadLegion.SkeletonCrossbowman) xp = 20;
        else if (victim instanceof UndeadLegion.ZombieInfantry) xp = 15;
        else if (victim instanceof UndeadLegion.CreeperBomber) xp = 25;
        else if (victim instanceof UndeadLegion.SkeletonRider) xp = 25;
        else if (victim instanceof UndeadLegion.SpiderScout) xp = 15;
        else if (victim instanceof UndeadLegion.LichKing) xp = 150;
        else if (victim instanceof UndeadLegion.ZombieElite) xp = 40;
        else if (victim instanceof PillagerFaction.PillagerCaptain) xp = 50;
        else if (victim instanceof Zombie) xp = 10;
        else if (victim instanceof AbstractSkeleton) xp = 15;
        else if (victim instanceof Creeper) xp = 20;
        else if (victim instanceof Enemy) xp = Math.max(5, (int) (victim.getMaxHealth() / 2));
        else return;
        soldier.addXp(xp);
    }

    // ------------------------------------------------------------------
    // ENTITY_LOAD: pillager modification, monster goals, vex cap,
    // garrison queueing, wild-spawn re-tracking
    // ------------------------------------------------------------------

    private static void onEntityLoad(Entity entity, ServerLevel level) {
        // Vex cap: discard excess vexes (per-evoker limit + summon cooldown).
        if (entity instanceof Vex vex && PillagerFaction.vexOverLimit(vex)) {
            vex.discard();
            return;
        }

        // Pillager faction equipment/behaviour, once per mob (enforced inside
        // modify). Captain keeps its own kit; the undead witch priest is not
        // a pillager-faction witch.
        if (entity instanceof Mob mob
                && !(mob instanceof PillagerFaction.PillagerCaptain)
                && !(mob instanceof UndeadLegion.WitchPriest)
                && (mob instanceof AbstractIllager || mob instanceof Ravager
                    || mob instanceof Witch)) {
            PillagerFaction.modify(mob);
        }

        if (entity instanceof Monster monster) {
            // Hostile mobs treat soldiers (incl. healers) as targets, like villagers.
            // (NearestAttackableTargetGoal.targetType is not public, so dedupe by
            // instance identity: a reloaded chunk yields a fresh instance.)
            if (SOLDIER_TARGET_ADDED.add(monster)) {
                monster.targetSelector.addGoal(3,
                        new NearestAttackableTargetGoal<>(monster, VillagerSoldierEntity.class, true));
            }
            // Cheval bashing: ground monsters stop and smash a cheval de frise
            // blocking their path. Excluded: the bomber (blows works up instead),
            // flyers, wall-climbers, teleporters, the mounted skeleton rider.
            boolean canBash = !(monster instanceof UndeadLegion.CreeperBomber)
                    && !(monster instanceof UndeadLegion.ZombieSapper)
                    && !(monster instanceof UndeadLegion.ZombieJuggernaut)
                    && !(monster instanceof UndeadLegion.SkeletonRider)
                    && !(monster instanceof Vex)
                    && !(monster instanceof Blaze)
                    && !(monster instanceof Spider)
                    && !(monster instanceof EnderMan);
            boolean hasBash = monster.goalSelector.getAvailableGoals().stream()
                    .anyMatch(g -> g.getGoal() instanceof ChevalBashGoal);
            if (canBash && !hasBash) monster.goalSelector.addGoal(1, new ChevalBashGoal(monster));
        }

        if (entity instanceof Villager villager) queueGarrison(villager, level);

        // Wild spawns whose expiry map was lost on restart: re-track.
        if (entity.getTags().contains(WildMonsterSpawner.WILD_TAG)) {
            WildMonsterSpawner.trackIfAbsent(entity,
                    level.getGameTime() + WildMonsterSpawner.RETRACK_LIFETIME);
        }
    }

    // ------------------------------------------------------------------
    // Natural village garrison + wilderness patrol (Forge GarrisonHandler,
    // done-set persisted via ModState SavedData)
    // ------------------------------------------------------------------

    private static final int GARRISON_CHECK_DELAY = 100; // let village chunks settle
    private static final double WILD_PATROL_CHANCE_DAY = 0.12;   // per player per 30s
    private static final double WILD_PATROL_CHANCE_NIGHT = 0.06; // per player per 30s
    private static final int WILD_PATROL_NEARBY_CAP = 12;
    private static final long WILD_PATROL_LIFETIME = 18000; // 15 minutes

    private record Pending(ServerLevel level, String key, BlockPos center,
                           BoundingBox box, long dueTick) {}

    private static final List<Pending> PENDING = new ArrayList<>();
    private static final Set<String> QUEUED = new HashSet<>();
    private static final Set<String> GARRISON_DONE = new HashSet<>();

    private static void queueGarrison(Villager villager, ServerLevel sl) {
        if (!sl.dimension().equals(Level.OVERWORLD)) return;
        StructureStart start = sl.structureManager()
                .getStructureWithPieceAt(villager.blockPosition(), StructureTags.VILLAGE);
        if (start == null || !start.isValid()) return;
        String key = sl.dimension().location() + "|" + start.getChunkPos().x
                + "," + start.getChunkPos().z;
        if (QUEUED.contains(key) || ModState.get(sl).garrisonRecords.containsKey(key)) return;
        BoundingBox box = start.getBoundingBox();
        BlockPos center = new BlockPos((box.minX() + box.maxX()) / 2,
                (box.minY() + box.maxY()) / 2, (box.minZ() + box.maxZ()) / 2);
        QUEUED.add(key);
        PENDING.add(new Pending(sl, key, center, box, sl.getGameTime() + GARRISON_CHECK_DELAY));
    }

    private static void spawnGarrison(Pending p) {
        ServerLevel sl = p.level();
        if (ModState.get(sl).garrisonRecords.containsKey(p.key())) return;
        boolean adoptOnly = GARRISON_DONE.contains(p.key())
                || ModState.get(sl).garrisonDone.contains(p.key());
        AABB area = new AABB(p.box().minX(), p.box().minY() - 8, p.box().minZ(),
                p.box().maxX(), p.box().maxY() + 16, p.box().maxZ()).inflate(16);
        int villagers = sl.getEntitiesOfClass(Villager.class, area,
                v -> v.isAlive() && !v.isBaby()).size();
        if (villagers < 3) return; // zombie/abandoned village: retry on later joins
        var existingList = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(p.center()).inflate(48), VillagerSoldierEntity::isAlive);
        int existing = existingList.size();
        GARRISON_DONE.add(p.key());
        ModState state = ModState.get(sl);
        state.garrisonDone.add(p.key());
        // Scale with village size; medium is the standard 3/2/1/1.
        int swords, archers, patrols, healers = 1;
        if (villagers < 8)        { swords = 2; archers = 1; patrols = 1; }
        else if (villagers <= 15) { swords = 3; archers = 2; patrols = 1; }
        else                      { swords = 5; archers = 3; patrols = 2; }
        if (!adoptOnly && existing >= 3) { state.markDirty(); return; } // player guards it
        long[] rec = {p.center().getX(), p.center().getY(), p.center().getZ(),
                swords, archers, patrols, healers, sl.getGameTime()};
        if (adoptOnly) {
            int[] adopted = adoptExisting(existingList, rec, p.key());
            if (existing >= swords + archers + patrols + healers) {
                rec[3] = adopted[0]; rec[4] = adopted[1]; rec[5] = adopted[2]; rec[6] = adopted[3];
            }
            state.garrisonRecords.put(p.key(), encodeRecord(rec));
            state.markDirty();
            return;
        }
        state.garrisonRecords.put(p.key(), encodeRecord(rec));
        state.markDirty();
        List<EntityType<VillagerSoldierEntity>> squad = new ArrayList<>();
        for (int i = 0; i < swords; i++) squad.add(Reg.SOLDIER);
        for (int i = 0; i < archers; i++) squad.add(Reg.ARCHER);
        for (int i = 0; i < patrols; i++) squad.add(Reg.PATROL);
        for (int i = 0; i < healers; i++) squad.add(Reg.HEALER);
        spawnSquad(sl, squad, p.center(), false, p.key());
        LOGGER.info("Village garrison spawned at {} ({} villagers, {} soldiers)",
                p.center(), villagers, squad.size());
    }

    /** Spawn a squad in a ring around {@code center}, guarding that point. */
    private static void spawnSquad(ServerLevel sl,
                                   List<EntityType<VillagerSoldierEntity>> squad,
                                   BlockPos center, boolean wildPatrol) {
        spawnSquad(sl, squad, center, wildPatrol, null);
    }

    private static void spawnSquad(ServerLevel sl,
                                   List<EntityType<VillagerSoldierEntity>> squad,
                                   BlockPos center, boolean wildPatrol, String garrisonKey) {
        for (int i = 0; i < squad.size(); i++) {
            double a = 2 * Math.PI * i / squad.size();
            int x = center.getX() + (int) Math.round(3 * Math.cos(a));
            int z = center.getZ() + (int) Math.round(3 * Math.sin(a));
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            VillagerSoldierEntity soldier = squad.get(i).create(sl);
            if (soldier == null) continue;
            soldier.moveTo(x + 0.5, y, z + 0.5, sl.random.nextFloat() * 360, 0);
            soldier.finalizeSpawn(sl, sl.getCurrentDifficultyAt(soldier.blockPosition()),
                    MobSpawnType.EVENT, null);
            soldier.setGuardPos(center);
            if (garrisonKey != null) soldier.addTag(garrisonTag(garrisonKey));
            soldier.setPersistenceRequired();
            if (wildPatrol) {
                soldier.addTag("wild_patrol");
                WildMonsterSpawner.track(soldier, sl.getGameTime() + WILD_PATROL_LIFETIME);
            }
            sl.addFreshEntity(soldier);
        }
    }

    static String garrisonTag(String key) {
        return "vsg_" + key.replaceAll("[^A-Za-z0-9]", "_").replace("-", "m");
    }
    private static String encodeRecord(long[] r) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.length; i++) { if (i > 0) sb.append(','); sb.append(r[i]); }
        return sb.toString();
    }
    private static long[] decodeRecord(String v) {
        String[] parts = v.split(",");
        long[] r = new long[8];
        for (int i = 0; i < Math.min(8, parts.length); i++) {
            try { r[i] = Long.parseLong(parts[i]); } catch (NumberFormatException ignored) {}
        }
        return r;
    }
    private static int[] adoptExisting(List<VillagerSoldierEntity> existing, long[] rec, String key) {
        int[] adopted = new int[4];
        long[] caps = {rec[3], rec[4], rec[5], rec[6]};
        for (VillagerSoldierEntity s : existing) {
            int idx = switch (s.getSoldierClass()) {
                case SOLDIER -> 0; case ARCHER -> 1; case PATROL -> 2; case HEALER -> 3;
                default -> -1;
            };
            if (idx >= 0 && adopted[idx] < caps[idx]) { s.addTag(garrisonTag(key)); adopted[idx]++; }
        }
        return adopted;
    }

    private static final long REPLENISH_INTERVAL = 2400; // 1 soldier / 2 min / garrison

    /** Barracks-gated replenishment (v3.1.0): only villages/bases WITH a
     *  barracks auto-replenish, daytime, no invasion/combat, at the
     *  barracks. Barracks-bound soldiers count toward composition. */
    private static void replenish(ServerLevel sl) {
        if (!sl.isDay() || invasionActive) return;
        ModState state = ModState.get(sl);
        // register fortress villages with size-scaled core composition (v3.2.3)
        for (String v : com.teo.villagersoldiers.world.FortressVillage.generatedVillages(sl)) {
            String[] parts = v.split(",");
            if (parts.length < 4) continue;
            String key = "fortress|" + v;
            int[] core;
            try { core = com.teo.villagersoldiers.world.FortressVillage.Size.valueOf(parts[0]).coreComposition(); }
            catch (IllegalArgumentException ex) { continue; }
            BlockPos fcenter = new BlockPos(Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            state.garrisonRecords.entrySet().removeIf(en -> {
                if (!en.getKey().startsWith("base|")) return false;
                long[] r = decodeRecord(en.getValue());
                return new BlockPos((int) r[0], (int) r[1], (int) r[2]).distSqr(fcenter) <= 64 * 64;
            });
            long[] existing = state.garrisonRecords.containsKey(key)
                    ? decodeRecord(state.garrisonRecords.get(key)) : null;
            long last = existing != null ? existing[7] : sl.getGameTime();
            long[] rec = {Long.parseLong(parts[1]), Long.parseLong(parts[2]),
                    Long.parseLong(parts[3]), core[0], core[1], core[2], core[3], last};
            String encoded = encodeRecord(rec);
            if (!encoded.equals(state.garrisonRecords.get(key))) {
                state.garrisonRecords.put(key, encoded);
                state.markDirty();
            }
        }
        for (GlobalPos gp : BarracksBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            boolean covered = false;
            for (String v : state.garrisonRecords.values()) {
                long[] r = decodeRecord(v);
                if (new BlockPos((int) r[0], (int) r[1], (int) r[2]).distSqr(gp.pos()) <= 64 * 64) { covered = true; break; }
            }
            if (covered) continue;
            String key = "base|" + gp.pos().getX() + "," + gp.pos().getY() + "," + gp.pos().getZ();
            if (!state.garrisonRecords.containsKey(key)) {
                state.garrisonRecords.put(key, encodeRecord(new long[]{
                        gp.pos().getX(), gp.pos().getY(), gp.pos().getZ(), 3, 2, 1, 1, sl.getGameTime() - REPLENISH_INTERVAL + 600}));
                state.markDirty();
            }
        }
        long now = sl.getGameTime();
        for (var e : new ArrayList<>(state.garrisonRecords.entrySet())) {
            long[] rec = decodeRecord(e.getValue());
            if (rec[7] <= now && now - rec[7] < REPLENISH_INTERVAL) continue;
            BlockPos center = new BlockPos((int) rec[0], (int) rec[1], (int) rec[2]);
            BlockPos barracks = null; double bestB = 64 * 64;
            for (GlobalPos gp : BarracksBlockEntity.REGISTRY) {
                if (!gp.dimension().equals(sl.dimension())) continue;
                double dist = center.distSqr(gp.pos());
                if (dist < bestB && sl.getBlockEntity(gp.pos()) instanceof BarracksBlockEntity) {
                    bestB = dist; barracks = gp.pos();
                }
            }
            if (barracks == null) continue; // no barracks = no replenishment
            boolean loaded = true;
            for (int dx = -48; dx <= 48 && loaded; dx += 16)
                for (int dz = -48; dz <= 48; dz += 16)
                    if (!sl.hasChunk((center.getX() + dx) >> 4, (center.getZ() + dz) >> 4)) { loaded = false; break; }
            if (!loaded) continue;
            if (!e.getKey().startsWith("base|") && !e.getKey().startsWith("fortress|")
                    && sl.getEntitiesOfClass(Villager.class, new AABB(center).inflate(64),
                            v -> v.isAlive() && !v.isBaby()).isEmpty()) continue;
            if (!sl.getEntitiesOfClass(Mob.class, new AABB(center).inflate(48),
                    m -> m.isAlive() && m instanceof Enemy && !(m instanceof VillagerSoldierEntity)).isEmpty())
                continue;
            String tag = garrisonTag(e.getKey());
            int[] have = new int[4];
            for (VillagerSoldierEntity s : sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    new AABB(center).inflate(96), VillagerSoldierEntity::isAlive)) {
                if (!s.getTags().contains(tag) && !s.getTags().contains("fortress_garrison")
                        && !barracks.equals(s.getBarracksPos())
                        && s.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(barracks)) > 256) continue; // bound or near barracks counts
                switch (s.getSoldierClass()) {
                    case SOLDIER -> have[0]++; case ARCHER -> have[1]++;
                    case PATROL -> have[2]++; case HEALER -> have[3]++;
                    default -> {}
                }
            }
            EntityType<VillagerSoldierEntity> type = null;
            if (have[0] < rec[3]) type = Reg.SOLDIER;
            else if (have[1] < rec[4]) type = Reg.ARCHER;
            else if (have[2] < rec[5]) type = Reg.PATROL;
            else if (have[3] < rec[6]) type = Reg.HEALER;
            if (type == null) continue;
            int x = barracks.getX() + sl.random.nextInt(5) - 2;
            int z = barracks.getZ() + sl.random.nextInt(5) - 2;
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            VillagerSoldierEntity soldier = type.create(sl);
            if (soldier == null) continue;
            soldier.moveTo(x + 0.5, y, z + 0.5, sl.random.nextFloat() * 360, 0);
            soldier.finalizeSpawn(sl, sl.getCurrentDifficultyAt(soldier.blockPosition()),
                    MobSpawnType.EVENT, null);
            soldier.setGuardPos(center);
            soldier.bindBarracks(barracks);
            soldier.addTag(tag);
            if (e.getKey().startsWith("fortress|")) soldier.addTag("fortress_garrison");
            soldier.setPersistenceRequired();
            sl.addFreshEntity(soldier);
            rec[7] = now;
            state.garrisonRecords.put(e.getKey(), encodeRecord(rec));
            state.markDirty();
            LOGGER.info("Garrison replenished {} at barracks {} ({})",
                    soldier.getSoldierClass().id, barracks, e.getKey());
        }
    }

    private static void maybeWildPatrol(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.level() instanceof ServerLevel sl)) continue;
            if (!sl.dimension().equals(Level.OVERWORLD)) continue;
            if (!player.isAlive() || player.isSpectator()) continue;
            int nearby = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    player.getBoundingBox().inflate(160),
                    s -> s.isAlive() && s.getTags().contains("wild_patrol")).size();
            if (nearby >= WILD_PATROL_NEARBY_CAP) continue;
            double chance = sl.isDay() ? WILD_PATROL_CHANCE_DAY : WILD_PATROL_CHANCE_NIGHT;
            if (sl.random.nextDouble() >= chance) continue;
            BlockPos pos = null;
            for (int attempt = 0; attempt < 8; attempt++) {
                double angle = sl.random.nextDouble() * 2 * Math.PI;
                double dist = 40 + sl.random.nextDouble() * 24;
                int x = (int) (player.getX() + dist * Math.cos(angle));
                int z = (int) (player.getZ() + dist * Math.sin(angle));
                if (!sl.hasChunk(x >> 4, z >> 4)) continue;
                int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                BlockPos cand = new BlockPos(x, y, z);
                StructureStart start = sl.structureManager()
                        .getStructureWithPieceAt(cand, StructureTags.VILLAGE);
                if (start != null && start.isValid()) continue;
                if (!sl.getBlockState(cand.below()).isSolid()) continue;
                if (!sl.getFluidState(cand).isEmpty() || !sl.getFluidState(cand.below()).isEmpty()) continue;
                if (!sl.getBlockState(cand).getCollisionShape(sl, cand).isEmpty()
                        || !sl.getBlockState(cand.above()).getCollisionShape(sl, cand.above()).isEmpty()) continue;
                if (!sl.getEntitiesOfClass(Villager.class, new AABB(cand).inflate(32),
                        Villager::isAlive).isEmpty()) continue;
                pos = cand;
                break;
            }
            if (pos == null) continue;
            spawnSquad(sl, List.of(Reg.PATROL, Reg.PATROL, Reg.PATROL, Reg.PATROL, Reg.PATROL),
                    pos, true);
            for (ServerPlayer sp : sl.players()) {
                if (sp.blockPosition().closerThan(pos, 96)) {
                    sp.sendSystemMessage(Component.translatable(
                            "message.villagersoldiers.wild_villager_patrol"));
                }
            }
            LOGGER.info("Wilderness patrol spawned at {}", pos);
            break; // at most one patrol per check, server-wide
        }
    }

    // ------------------------------------------------------------------
    // Undead invasion (Forge InvasionManager: 4 waves, 30s rest,
    // blood moon every 7th day, war-banner challenge). Live state in
    // statics, written through to ModState SavedData on every mutation.
    // ------------------------------------------------------------------

    public static final int TOTAL_WAVES = 4;
    private static final int REST_TICKS = 300; // 15s between waves
    private static final int MAX_SPIDER_SCOUTS = 10;

    private static final ServerBossEvent BLOOD_MOON_BAR = new ServerBossEvent(
            Component.translatable("bossbar.villagersoldiers.blood_moon_wave", 1, TOTAL_WAVES, 0),
            BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
    private static MinecraftServer bossBarServer;

    static {
        BLOOD_MOON_BAR.setDarkenScreen(true);
    }

    private static boolean invasionActive;
    private static ServerLevel invasionLevel;
    private static BlockPos invasionCenter = BlockPos.ZERO;
    private static int invasionChallenge;
    private static int soldiersAtStart;
    private static int villagersAtStart;
    private static int waveIndex;      // 0..3 current wave
    private static int waveInitialCount; // total spawned in current wave (for boss bar progress)
    private static long restUntil;     // game time when next wave spawns (0 = fighting)
    private static long invasionStartTime;
    private static long lastInvasionDay = -1;
    private static long warnedDay = -1;
    private static int bannerChallengeCount;
    private static final List<UUID> waveMembers = new ArrayList<>();

    public static boolean isInvasionActive() {
        return invasionActive;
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

    private static void empowerBloodMoon(Mob mob, int currentWave, int challenge) {
        AttributeInstance hpAttr = mob.getAttribute(Attributes.MAX_HEALTH);
        if (hpAttr != null) {
            double scaled = Math.round(hpAttr.getBaseValue() * (1.0 + 0.15 * currentWave + 0.15 * challenge));
            hpAttr.setBaseValue(Math.max(1.0, scaled));
            mob.setHealth(mob.getMaxHealth());
        }
        AttributeInstance dmgAttr = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (dmgAttr != null) {
            dmgAttr.setBaseValue(dmgAttr.getBaseValue() + 0.5 * currentWave + 0.8 * challenge);
        }
        AttributeInstance spdAttr = mob.getAttribute(Attributes.MOVEMENT_SPEED);
        if (spdAttr != null) {
            double mult = 1.0 + Math.min(0.18, 0.05 * currentWave + 0.02 * challenge);
            spdAttr.setBaseValue(spdAttr.getBaseValue() * mult);
        }
        if (currentWave >= 2) {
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

    /** War banner entry point: difficulty grows per use. False if one is already active. */
    public static boolean startBannerInvasion(ServerLevel level, BlockPos center) {
        if (!startInvasion(level, center, bannerChallengeCount)) return false;
        bannerChallengeCount++;
        syncState(level);
        return true;
    }

    /** Start an invasion centered on {@code center}. Returns false if one is already active. */
    public static boolean startInvasion(ServerLevel level, BlockPos center, int challenge) {
        if (invasionActive) return false;
        int[] fort = findNearbyFortress(level, center, 12);
        if (fort != null) {
            center = new BlockPos(fort[1], fort[2], fort[3]);
        }
        soldiersAtStart = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(center).inflate(96), LivingEntity::isAlive).size();
        villagersAtStart = level.getEntitiesOfClass(Villager.class,
                new AABB(center).inflate(96), LivingEntity::isAlive).size();
        invasionActive = true;
        invasionLevel = level;
        invasionCenter = center;
        invasionChallenge = challenge;
        waveIndex = 0;
        waveInitialCount = 1;
        invasionStartTime = level.getGameTime();
        bossBarServer = level.getServer();
        broadcast(level.getServer(),
                Component.translatable("message.villagersoldiers.invasion_start"));
        spawnWave(level);
        syncState(level);
        return true;
    }

    /** Composition of one wave, scaled by defender strength and challenge tier. */
    private static List<EntityType<? extends Mob>> waveComposition(int wave) {
        int defenders = Math.max(0, soldiersAtStart) + Math.max(0, villagersAtStart) / 2;
        int tier = Math.min(8, defenders / 6);
        int ch = invasionChallenge;
        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        switch (wave) {
            case 0 -> { // vanguard assault
                add(comp, Reg.ZOMBIE_SPRINTER, 4 + tier / 2 + ch);
                add(comp, Reg.SPIDER_SCOUT, Math.min(MAX_SPIDER_SCOUTS, 4 + tier / 2 + ch));
                add(comp, Reg.ZOMBIE_SHIELDBEARER, 2 + tier / 2 + ch / 2);
                add(comp, Reg.ZOMBIE_HALBERDIER, 2 + tier / 2 + ch / 2);
                add(comp, Reg.ZOMBIE_HURLER, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_BERSERKER, 1 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_BANNERMAN, 1 + tier / 5);
            }
            case 1 -> { // iron phalanx
                add(comp, Reg.ZOMBIE_SHIELDBEARER, 4 + tier / 2 + ch);
                add(comp, Reg.ZOMBIE_HALBERDIER, 3 + tier / 2 + ch);
                add(comp, Reg.ZOMBIE_BERSERKER, 3 + tier / 2 + ch);
                add(comp, Reg.ZOMBIE_PLAGUEBEARER, 2 + tier / 2 + ch / 2);
                add(comp, Reg.ZOMBIE_HURLER, 3 + tier / 3 + ch);
                add(comp, Reg.ZOMBIE_BANNERMAN, 1 + tier / 4 + ch / 2);
                add(comp, Reg.SKELETON_CROSSBOWMAN, 4 + tier / 2 + ch);
                add(comp, Reg.WITCH_PRIEST, 2 + tier / 4 + ch / 2);
                add(comp, Reg.ZOMBIE_INFANTRY, 2 + tier / 3);
            }
            case 2 -> { // siege & cataclysm
                add(comp, Reg.ZOMBIE_JUGGERNAUT, 2 + tier / 3 + ch / 2);
                add(comp, Reg.CREEPER_BOMBER, 3 + tier / 2 + ch);
                add(comp, Reg.ZOMBIE_SAPPER, 3 + tier / 2 + ch);
                add(comp, Reg.ZOMBIE_CINDER, 2 + tier / 2 + ch / 2);
                add(comp, Reg.ZOMBIE_FROSTBITTEN, 2 + tier / 2 + ch / 2);
                add(comp, Reg.ZOMBIE_PLAGUEBEARER, 3 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_BERSERKER, 3 + tier / 3 + ch / 2);
                add(comp, Reg.SKELETON_RIDER, 3 + tier / 2 + ch / 2);
                add(comp, Reg.ZOMBIE_BANNERMAN, 2 + ch / 2);
                add(comp, Reg.WITCH_MAGE, 1 + tier / 5 + ch / 2);
            }
            default -> { // blood moon reckoning
                add(comp, Reg.LICH_KING, 1 + (ch >= 3 ? 1 : 0));
                add(comp, Reg.ZOMBIE_ELITE, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_JUGGERNAUT, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_SHIELDBEARER, 3 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_BERSERKER, 3 + tier / 2 + ch);
                add(comp, Reg.ZOMBIE_CINDER, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_FROSTBITTEN, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_PLAGUEBEARER, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_HALBERDIER, 2 + tier / 3 + ch / 2);
                add(comp, Reg.ZOMBIE_BANNERMAN, 2 + ch / 2);
                add(comp, Reg.SKELETON_CROSSBOWMAN, 3 + tier / 3 + ch);
                add(comp, Reg.SKELETON_RIDER, 2 + tier / 4 + ch / 2);
                add(comp, Reg.WITCH_PRIEST, 2 + ch / 2);
                add(comp, Reg.WITCH_MAGE, 1 + tier / 4 + ch / 2);
            }
        }
        return comp;
    }

    private static void add(List<EntityType<? extends Mob>> comp,
                            EntityType<? extends Mob> type, int count) {
        for (int i = 0; i < count; i++) comp.add(type);
    }

    private static void spawnWave(ServerLevel level) {
        int[] ring = resolvePerimeter(level, invasionCenter);
        int minR = ring[0], maxR = ring[1];
        List<EntityType<? extends Mob>> comp = waveComposition(waveIndex);
        waveMembers.clear();
        double baseAngle = level.random.nextDouble() * Math.PI * 2;
        int mainColumnEnd = (int) Math.ceil(comp.size() * 0.6);
        for (int i = 0; i < comp.size(); i++) {
            EntityType<? extends Mob> type = comp.get(i);
            double angle;
            if (waveIndex == 0) {
                angle = baseAngle + i * (Math.PI * 2 / Math.max(1, comp.size()));
            } else if (waveIndex == 1) {
                angle = baseAngle + (i % 2 == 0 ? 0 : Math.PI)
                        + (level.random.nextDouble() - 0.5) * 0.85;
            } else if (waveIndex == 2) {
                if (i < mainColumnEnd) {
                    angle = baseAngle + (level.random.nextDouble() - 0.5) * 0.9;
                } else {
                    double wing = (i % 2 == 0 ? 1.25 : -1.25);
                    angle = baseAngle + wing + (level.random.nextDouble() - 0.5) * 0.5;
                }
            } else {
                if (type == Reg.LICH_KING || type == Reg.ZOMBIE_JUGGERNAUT) {
                    angle = baseAngle + (level.random.nextDouble() - 0.5) * 0.6;
                } else {
                    int prong = i % 3;
                    angle = baseAngle + prong * (Math.PI * 2 / 3.0)
                            + (level.random.nextDouble() - 0.5) * 0.65;
                }
            }
            BlockPos pos = findSafeSpawnPos(level, invasionCenter, angle, ring);
            Mob mob = type.create(level);
            if (mob == null) continue;
            double dx = invasionCenter.getX() + 0.5 - (pos.getX() + 0.5);
            double dz = invasionCenter.getZ() + 0.5 - (pos.getZ() + 0.5);
            float faceCenterYaw = (float) (Math.atan2(-dx, dz) * 180.0 / Math.PI);
            mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, faceCenterYaw, 0);
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()),
                    MobSpawnType.EVENT, null);
            mob.setPersistenceRequired();
            mob.addTag(UndeadLegion.INVASION_TAG);
            if (mob.getVehicle() instanceof Mob mount) {
                mount.setPersistenceRequired();
            }
            empowerBloodMoon(mob, waveIndex, invasionChallenge);
            level.addFreshEntity(mob);
            mob.getNavigation().moveTo(invasionCenter.getX() + 0.5, invasionCenter.getY(),
                    invasionCenter.getZ() + 0.5, 1.15);
            waveMembers.add(mob.getUUID());
        }
        waveInitialCount = Math.max(1, waveMembers.size());
        restUntil = 0;
        LOGGER.info("[Invasion] Wave {}/{} spawned {} mobs at {} (ring {}-{}, ch={})",
                waveIndex + 1, TOTAL_WAVES, waveMembers.size(), invasionCenter, minR, maxR, invasionChallenge);
        broadcast(level.getServer(), Component.translatable(
                "message.villagersoldiers.invasion_wave", waveIndex + 1, TOTAL_WAVES, waveMembers.size()));
        level.playSound(null, invasionCenter, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE,
                4.0f, 0.8f + waveIndex * 0.1f);
        updateBossBar(level, waveMembers.size());
        syncState(level);
    }

    private static Set<Mob> collectActiveMobs(ServerLevel level) {
        Set<Mob> activeMobs = new LinkedHashSet<>();
        for (UUID u : waveMembers) {
            Entity e = level.getEntity(u);
            if (e instanceof Mob m && m.isAlive()) activeMobs.add(m);
        }
        for (Mob m : level.getEntitiesOfClass(Mob.class, new AABB(invasionCenter).inflate(128),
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

    private static void updateBossBar(ServerLevel level, int aliveCount) {
        if (!invasionActive) {
            clearBossBar();
            return;
        }
        MinecraftServer server = level.getServer();
        if (bossBarServer != server) {
            BLOOD_MOON_BAR.removeAllPlayers();
            bossBarServer = server;
        }
        for (ServerPlayer sp : level.players()) {
            double dSq = sp.distanceToSqr(invasionCenter.getX() + 0.5, invasionCenter.getY(),
                    invasionCenter.getZ() + 0.5);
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
        if (restUntil > 0) {
            long ticksLeft = Math.max(0L, restUntil - level.getGameTime());
            long secsLeft = (ticksLeft + 19L) / 20L;
            BLOOD_MOON_BAR.setName(Component.translatable(
                    "bossbar.villagersoldiers.blood_moon_rest",
                    Math.min(TOTAL_WAVES, waveIndex + 2), TOTAL_WAVES, secsLeft));
            float p = 1.0f - Math.max(0.0f, Math.min(1.0f, (float) ticksLeft / REST_TICKS));
            BLOOD_MOON_BAR.setProgress(p);
        } else {
            BLOOD_MOON_BAR.setName(Component.translatable(
                    "bossbar.villagersoldiers.blood_moon_wave",
                    waveIndex + 1, TOTAL_WAVES, aliveCount));
            float p = Math.max(0.0f, Math.min(1.0f, (float) aliveCount / Math.max(1, waveInitialCount)));
            BLOOD_MOON_BAR.setProgress(p);
        }
    }

    private static void finishInvasion(ServerLevel level, boolean victory) {
        if (victory) {
            spawnReward(level, new ItemStack(Reg.UNDEAD_CORE, 1 + invasionChallenge));
            spawnReward(level, new ItemStack(Reg.XP_CRYSTAL, 3 + invasionChallenge * 2));
            broadcast(level.getServer(),
                    Component.translatable("message.villagersoldiers.invasion_victory"));
            level.playSound(null, invasionCenter, SoundEvents.RAID_HORN.value(),
                    SoundSource.NEUTRAL, 4.0f, 1.2f);
        } else {
            for (Mob m : collectActiveMobs(level)) {
                m.discard();
            }
            broadcast(level.getServer(),
                    Component.translatable("message.villagersoldiers.invasion_defeat"));
        }
        invasionActive = false;
        waveMembers.clear();
        waveInitialCount = 0;
        restUntil = 0;
        clearBossBar();
        syncState(level);
        invasionLevel = null;
    }

    private static void spawnReward(ServerLevel level, ItemStack stack) {
        ItemEntity item = new ItemEntity(level, invasionCenter.getX() + 0.5,
                invasionCenter.getY() + 1.0, invasionCenter.getZ() + 0.5, stack);
        item.setDefaultPickUpDelay();
        level.addFreshEntity(item);
    }

    private static void broadcast(MinecraftServer server, Component msg) {
        if (server != null) server.getPlayerList().broadcastSystemMessage(msg, false);
    }

    // ------------------------------------------------------------------
    // Persistence (ModState SavedData): statics are the live cache,
    // written through on every mutation and restored on server start,
    // so an active invasion / banner difficulty / garrison-done marks
    // survive a restart (Forge SavedData parity).
    // ------------------------------------------------------------------

    private static void syncState(ServerLevel level) {
        if (level == null) return;
        ModState st = ModState.get(level);
        st.garrisonDone.addAll(GARRISON_DONE);
        st.invasionActive = invasionActive;
        st.invasionDim = invasionLevel != null
                ? invasionLevel.dimension().location().toString()
                : (invasionActive ? st.invasionDim : "");
        st.invasionCenter = invasionCenter;
        st.invasionChallenge = invasionChallenge;
        st.soldiersAtStart = soldiersAtStart;
        st.villagersAtStart = villagersAtStart;
        st.waveIndex = waveIndex;
        st.waveInitialCount = waveInitialCount;
        st.restUntil = restUntil;
        st.invasionStartTime = invasionStartTime;
        st.waveMembers.clear();
        st.waveMembers.addAll(waveMembers);
        st.lastInvasionDay = lastInvasionDay;
        st.warnedDay = warnedDay;
        st.bannerChallengeCount = bannerChallengeCount;
        st.markDirty();
    }

    private static void loadState(MinecraftServer server) {
        clearBossBar();
        ModState st = ModState.get(server.overworld());
        GARRISON_DONE.addAll(st.garrisonDone);
        invasionActive = st.invasionActive;
        invasionCenter = st.invasionCenter;
        invasionChallenge = st.invasionChallenge;
        soldiersAtStart = st.soldiersAtStart;
        villagersAtStart = st.villagersAtStart;
        waveIndex = st.waveIndex;
        restUntil = st.restUntil;
        invasionStartTime = st.invasionStartTime;
        waveMembers.clear();
        waveMembers.addAll(st.waveMembers);
        waveInitialCount = st.waveInitialCount > 0 ? st.waveInitialCount : Math.max(1, waveMembers.size());
        lastInvasionDay = st.lastInvasionDay;
        warnedDay = st.warnedDay;
        bannerChallengeCount = st.bannerChallengeCount;
        invasionLevel = null;
        if (invasionActive && st.invasionDim != null && !st.invasionDim.isEmpty()) {
            for (ServerLevel l : server.getAllLevels()) {
                if (l.dimension().location().toString().equals(st.invasionDim)) {
                    invasionLevel = l;
                    break;
                }
            }
            if (invasionLevel == null) invasionLevel = server.overworld();
            LOGGER.info("Restored active invasion wave {}/{} at {} ({} members)",
                    waveIndex + 1, TOTAL_WAVES, invasionCenter, waveMembers.size());
        }
    }

    private static int tickCounter = 0;

    private static void onServerTick(MinecraftServer server) {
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
        if (tickCounter % 600 == 0) maybeWildPatrol(server);
        if (tickCounter % 200 == 0) replenish(server.overworld());
        if (tickCounter % 20 == 0) tickInvasion(server);
    }

    private static void tickInvasion(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        long dayTime = overworld.getDayTime();
        long day = dayTime / 24000L;
        long tod = dayTime % 24000L;

        // Warning the day before a blood moon (every 7th day).
        if ((day + 1) % 7 == 0 && tod < 12000 && warnedDay != day && !invasionActive) {
            warnedDay = day;
            syncState(overworld);
            broadcast(server, Component.translatable("message.villagersoldiers.blood_moon_warning"));
        }
        // Blood-moon night: invasion begins with automatic escalation per cycle.
        if (day % 7 == 0 && day > 0 && tod >= 12800 && tod < 22500
                && lastInvasionDay != day && !invasionActive) {
            BlockPos center = findVillageCenter(overworld);
            if (center != null) {
                lastInvasionDay = day;
                syncState(overworld);
                int autoChallenge = Math.min(5, (int) (day / 7) - 1);
                startInvasion(overworld, center, autoChallenge);
            }
        }

        if (!invasionActive || invasionLevel == null) {
            if (!BLOOD_MOON_BAR.getPlayers().isEmpty()) clearBossBar();
            return;
        }
        ServerLevel level = invasionLevel;
        long elapsed = level.getGameTime() - invasionStartTime;
        int soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(invasionCenter).inflate(96), LivingEntity::isAlive).size();
        if (soldiersAtStart > 0 && soldiers == 0 && elapsed > 200) {
            finishInvasion(level, false);
            return;
        }
        if (elapsed > 24000) { // 20 min timeout: legion retreats, no reward
            finishInvasion(level, false);
            return;
        }

        if (restUntil > 0) { // resting between waves
            updateBossBar(level, 0);
            if (level.getGameTime() >= restUntil) {
                waveIndex++;
                spawnWave(level);
            }
            return;
        }

        Set<Mob> activeMobs = collectActiveMobs(level);
        int alive = activeMobs.size();
        updateBossBar(level, alive);
        if (alive > 0) {
            int[] ring = null;
            for (Mob m : activeMobs) {
                // Rescue mobs trapped deep underground or drifted too far away
                double dSq = m.distanceToSqr(invasionCenter.getX() + 0.5, invasionCenter.getY(),
                        invasionCenter.getZ() + 0.5);
                if (m.getY() < invasionCenter.getY() - 26 || dSq > 135.0 * 135.0) {
                    if (ring == null) ring = resolvePerimeter(level, invasionCenter);
                    BlockPos rescued = findSafeSpawnPos(level, invasionCenter,
                            level.random.nextDouble() * Math.PI * 2, ring);
                    m.moveTo(rescued.getX() + 0.5, rescued.getY(), rescued.getZ() + 0.5, m.getYRot(), m.getXRot());
                    if (m.getVehicle() instanceof Mob mount) {
                        mount.moveTo(rescued.getX() + 0.5, rescued.getY(), rescued.getZ() + 0.5, mount.getYRot(), mount.getXRot());
                    }
                    m.getNavigation().moveTo(invasionCenter.getX() + 0.5, invasionCenter.getY(),
                            invasionCenter.getZ() + 0.5, 1.15);
                }
                // Relentless march toward defenders or village center
                if (m.getTarget() == null || !m.getTarget().isAlive()) {
                    List<VillagerSoldierEntity> nearSoldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                            m.getBoundingBox().inflate(110), LivingEntity::isAlive);
                    if (!nearSoldiers.isEmpty()) {
                        nearSoldiers.sort(Comparator.comparingDouble(m::distanceToSqr));
                        m.setTarget(nearSoldiers.get(0));
                    } else {
                        List<Villager> nearVillagers = level.getEntitiesOfClass(Villager.class,
                                m.getBoundingBox().inflate(110), LivingEntity::isAlive);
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
                        m.getNavigation().moveTo(invasionCenter.getX() + 0.5, invasionCenter.getY(),
                                invasionCenter.getZ() + 0.5, 1.15);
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
        if (waveIndex >= TOTAL_WAVES - 1) {
            finishInvasion(level, true);
        } else {
            restUntil = level.getGameTime() + REST_TICKS;
            waveMembers.clear();
            syncState(level);
            broadcast(server, Component.translatable("message.villagersoldiers.invasion_rest",
                    waveIndex + 1, REST_TICKS / 20));
            updateBossBar(level, 0);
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
                        p.getBoundingBox().inflate(128.0), LivingEntity::isAlive)) {
                    double dSq = s.distanceToSqr(p);
                    if (dSq <= bestSoldierSq) {
                        bestSoldierSq = dSq;
                        bestSoldier = s;
                    }
                }
            }
            if (bestSoldier != null) {
                List<VillagerSoldierEntity> group = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                        bestSoldier.getBoundingBox().inflate(64.0), LivingEntity::isAlive);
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
                        p.getBoundingBox().inflate(128.0), LivingEntity::isAlive)) {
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
            if (e instanceof VillagerSoldierEntity soldier && soldier.isAlive()
                    && soldier.getGuardPos() != null)
                return soldier.getGuardPos();
        }
        return null;
    }

    // ------------------------------------------------------------------
    // /undeadinvasion start [challenge] | status | stop
    // ------------------------------------------------------------------

    private static void registerCommands(
            com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("undeadinvasion")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("start")
                        .executes(ctx -> startCmd(ctx.getSource(), 0))
                        .then(Commands.argument("challenge", IntegerArgumentType.integer(0, 10))
                                .executes(ctx -> startCmd(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "challenge")))))
                .then(Commands.literal("status").executes(ctx -> {
                    int aliveFinal = invasionActive && invasionLevel != null
                            ? collectActiveMobs(invasionLevel).size() : 0;
                    long restLeft = restUntil > 0 && invasionLevel != null
                            ? Math.max(0, (restUntil - invasionLevel.getGameTime()) / 20) : 0;
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "invasion active=" + invasionActive + " wave=" + (waveIndex + 1) + "/" + TOTAL_WAVES
                                    + " wave_alive=" + aliveFinal + " wave_total=" + waveInitialCount
                                    + " rest_seconds_left=" + restLeft
                                    + " challenge=" + invasionChallenge
                                    + " center=" + invasionCenter.toShortString()), false);
                    return 1;
                }))
                .then(Commands.literal("stop").executes(ctx -> {
                    if (invasionActive && invasionLevel != null) finishInvasion(invasionLevel, false);
                    return 1;
                })));
    }

    private static int startCmd(net.minecraft.commands.CommandSourceStack source, int challenge) {
        ServerLevel level = source.getLevel();
        BlockPos center = BlockPos.containing(source.getPosition());
        boolean ok = startInvasion(level, center, challenge);
        source.sendSuccess(() -> Component.literal(ok
                ? "undead invasion started at " + center.toShortString()
                : "an invasion is already active"), true);
        return ok ? 1 : 0;
    }
}
