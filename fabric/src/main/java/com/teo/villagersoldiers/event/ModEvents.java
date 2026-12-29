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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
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
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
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
    private static final double WILD_PATROL_CHANCE = 0.005; // per player per 30s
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
            if (!sl.dimension().equals(Level.OVERWORLD) || !sl.isDay()) continue;
            if (sl.random.nextDouble() >= WILD_PATROL_CHANCE) continue;
            double angle = sl.random.nextDouble() * 2 * Math.PI;
            double dist = 48 + sl.random.nextDouble() * 16;
            int x = (int) (player.getX() + dist * Math.cos(angle));
            int z = (int) (player.getZ() + dist * Math.sin(angle));
            if (!sl.hasChunk(x >> 4, z >> 4)) continue;
            int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            // Wilderness only: not in a village, not on water/void.
            StructureStart start = sl.structureManager()
                    .getStructureWithPieceAt(pos, StructureTags.VILLAGE);
            if (start != null && start.isValid()) continue;
            if (!sl.getBlockState(pos.below()).isSolid()) continue;
            if (!sl.getEntitiesOfClass(Villager.class, new AABB(pos).inflate(48),
                    Villager::isAlive).isEmpty()) continue;
            spawnSquad(sl, List.of(Reg.PATROL, Reg.PATROL, Reg.PATROL, Reg.PATROL, Reg.PATROL),
                    pos, true);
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
    private static final int REST_TICKS = 600; // 30s between waves
    private static final int MAX_SPIDER_SCOUTS = 8;

    private static boolean invasionActive;
    private static ServerLevel invasionLevel;
    private static BlockPos invasionCenter = BlockPos.ZERO;
    private static int invasionChallenge;
    private static int soldiersAtStart;
    private static int villagersAtStart;
    private static int waveIndex;      // 0..3 current wave
    private static long restUntil;     // game time when next wave spawns (0 = fighting)
    private static long invasionStartTime;
    private static long lastInvasionDay = -1;
    private static long warnedDay = -1;
    private static int bannerChallengeCount;
    private static final List<UUID> waveMembers = new ArrayList<>();

    public static boolean isInvasionActive() {
        return invasionActive;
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
        soldiersAtStart = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(center).inflate(80), LivingEntity::isAlive).size();
        villagersAtStart = level.getEntitiesOfClass(Villager.class,
                new AABB(center).inflate(80), LivingEntity::isAlive).size();
        invasionActive = true;
        invasionLevel = level;
        invasionCenter = center;
        invasionChallenge = challenge;
        waveIndex = 0;
        invasionStartTime = level.getGameTime();
        broadcast(level.getServer(),
                Component.translatable("message.villagersoldiers.invasion_start"));
        spawnWave(level);
        syncState(level);
        return true;
    }

    /** Composition of one wave, scaled by prosperity (soldiers+villagers) and challenge. */
    private static List<EntityType<? extends Mob>> waveComposition(int wave) {
        int extra = Math.max(0, (soldiersAtStart + villagersAtStart - 7) / 3);
        int ch = invasionChallenge;
        List<EntityType<? extends Mob>> comp = new ArrayList<>();
        switch (wave) {
            case 0 -> { // scout
                add(comp, Reg.SPIDER_SCOUT, Math.min(MAX_SPIDER_SCOUTS, 4 + extra / 2 + ch));
                add(comp, Reg.ZOMBIE_SPRINTER, 2 + ch / 2);
                add(comp, Reg.ZOMBIE_INFANTRY, 2 + ch);
            }
            case 1 -> { // main, two-pronged
                add(comp, Reg.ZOMBIE_INFANTRY, 4 + extra + ch);
                add(comp, Reg.ZOMBIE_SHIELDBEARER, 2 + ch / 2);
                add(comp, Reg.ZOMBIE_HALBERDIER, 2 + ch / 2);
                add(comp, Reg.ZOMBIE_BANNERMAN, 1);
                add(comp, Reg.ZOMBIE_HURLER, 1 + ch / 2);
                add(comp, Reg.SKELETON_CROSSBOWMAN, 3 + ch);
                add(comp, Reg.WITCH_PRIEST, 1 + ch / 2);
            }
            case 2 -> { // siege
                add(comp, Reg.CREEPER_BOMBER, 2 + ch);
                add(comp, Reg.ZOMBIE_SAPPER, 2 + ch); // v2.8
                add(comp, Reg.ZOMBIE_JUGGERNAUT, 1 + ch / 3);
                add(comp, Reg.ZOMBIE_PLAGUEBEARER, 2 + ch / 2);
                add(comp, Reg.ZOMBIE_BERSERKER, 1 + ch / 2);
                add(comp, Reg.SKELETON_RIDER, 2 + ch / 2);
                add(comp, Reg.ZOMBIE_INFANTRY, 2 + extra / 2 + ch);
            }
            default -> { // decisive: lich king + zombie elite lead the legion
                add(comp, Reg.LICH_KING, 1);
                add(comp, Reg.ZOMBIE_ELITE, 1 + ch / 3);
                add(comp, Reg.ZOMBIE_JUGGERNAUT, 1);
                add(comp, Reg.ZOMBIE_BANNERMAN, 1);
                add(comp, Reg.ZOMBIE_BERSERKER, 1 + ch / 2);
                add(comp, Reg.ZOMBIE_CINDER, 1 + ch / 3);
                add(comp, Reg.ZOMBIE_FROSTBITTEN, 1 + ch / 3);
                add(comp, Reg.ZOMBIE_INFANTRY, 2 + extra + ch);
                if (ch >= 1) add(comp, Reg.SKELETON_CROSSBOWMAN, ch);
                if (ch >= 1) add(comp, Reg.SKELETON_RIDER, ch / 2);
                add(comp, Reg.SPIDER_SCOUT, Math.min(MAX_SPIDER_SCOUTS, 2 + ch));
                add(comp, Reg.WITCH_MAGE, 1); // v2.8
            }
        }
        return comp;
    }

    private static void add(List<EntityType<? extends Mob>> comp,
                            EntityType<? extends Mob> type, int count) {
        for (int i = 0; i < count; i++) comp.add(type);
    }

    private static void spawnWave(ServerLevel level) {
        List<EntityType<? extends Mob>> comp = waveComposition(waveIndex);
        waveMembers.clear();
        double baseAngle = level.random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < comp.size(); i++) {
            double angle;
            if (waveIndex == 0) {
                angle = baseAngle + i * (Math.PI * 2 / Math.max(1, comp.size())); // all around
            } else if (waveIndex == 2) {
                angle = baseAngle + (level.random.nextDouble() - 0.5) * 0.8; // siege column
            } else {
                angle = baseAngle + (i % 2 == 0 ? 0 : Math.PI)
                        + (level.random.nextDouble() - 0.5) * 0.9; // two-pronged
            }
            double radius = 28 + level.random.nextDouble() * 8;
            int x = invasionCenter.getX() + (int) Math.round(Math.cos(angle) * radius);
            int z = invasionCenter.getZ() + (int) Math.round(Math.sin(angle) * radius);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            Mob mob = comp.get(i).create(level);
            if (mob == null) continue;
            mob.moveTo(x + 0.5, y, z + 0.5, level.random.nextFloat() * 360, 0);
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()),
                    MobSpawnType.EVENT, null);
            mob.setPersistenceRequired();
            level.addFreshEntity(mob);
            waveMembers.add(mob.getUUID());
        }
        restUntil = 0;
        broadcast(level.getServer(), Component.translatable(
                "message.villagersoldiers.invasion_wave", waveIndex + 1, TOTAL_WAVES, comp.size()));
        level.playSound(null, invasionCenter, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE,
                4.0f, 0.8f + waveIndex * 0.1f);
        syncState(level);
    }

    private static void finishInvasion(ServerLevel level, boolean victory) {
        if (victory) {
            spawnReward(level, new ItemStack(Reg.UNDEAD_CORE, 1 + invasionChallenge));
            spawnReward(level, new ItemStack(Reg.XP_CRYSTAL, 2 + invasionChallenge * 2));
            broadcast(level.getServer(),
                    Component.translatable("message.villagersoldiers.invasion_victory"));
            level.playSound(null, invasionCenter, SoundEvents.RAID_HORN.value(),
                    SoundSource.NEUTRAL, 4.0f, 1.2f);
        } else {
            for (UUID u : waveMembers) {
                Entity e = level.getEntity(u);
                if (e != null && e.isAlive()) e.discard(); // legion retreats
            }
            broadcast(level.getServer(),
                    Component.translatable("message.villagersoldiers.invasion_defeat"));
        }
        invasionActive = false;
        waveMembers.clear();
        restUntil = 0;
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
        // Blood-moon night: invasion begins.
        if (day % 7 == 0 && day > 0 && tod >= 13000 && tod < 20000
                && lastInvasionDay != day && !invasionActive) {
            BlockPos center = findVillageCenter(overworld);
            if (center != null) {
                lastInvasionDay = day;
                syncState(overworld);
                startInvasion(overworld, center, 0);
            }
        }

        if (!invasionActive || invasionLevel == null) return;
        ServerLevel level = invasionLevel;
        long elapsed = level.getGameTime() - invasionStartTime;
        int soldiers = level.getEntitiesOfClass(VillagerSoldierEntity.class,
                new AABB(invasionCenter).inflate(80), LivingEntity::isAlive).size();
        if (soldiersAtStart > 0 && soldiers == 0 && elapsed > 200) {
            finishInvasion(level, false);
            return;
        }
        if (elapsed > 24000) { // 20 min timeout: legion retreats, no reward
            finishInvasion(level, false);
            return;
        }

        if (restUntil > 0) { // resting between waves
            if (level.getGameTime() >= restUntil) {
                waveIndex++;
                spawnWave(level);
            }
            return;
        }

        int alive = 0;
        for (UUID u : waveMembers) {
            Entity e = level.getEntity(u);
            if (e != null && e.isAlive()) alive++;
        }
        // Summons (zombie elite / lich king reinforcements) also hold the wave.
        if (alive == 0) {
            alive = level.getEntitiesOfClass(Mob.class, new AABB(invasionCenter).inflate(96),
                    m -> m.isAlive() && m.getType().getDescriptionId()
                            .startsWith("entity.villagersoldiers.")
                            && !(m instanceof VillagerSoldierEntity)).size();
        }
        if (alive > 0) return;
        // Wave cleared.
        if (waveIndex >= TOTAL_WAVES - 1) {
            finishInvasion(level, true);
        } else {
            restUntil = level.getGameTime() + REST_TICKS;
            waveMembers.clear();
            syncState(level);
            broadcast(server, Component.translatable("message.villagersoldiers.invasion_rest",
                    waveIndex + 1, REST_TICKS / 20));
        }
    }

    private static BlockPos findVillageCenter(ServerLevel level) {
        for (Entity e : level.getAllEntities()) {
            if (e instanceof VillagerSoldierEntity soldier && soldier.isAlive()
                    && soldier.getGuardPos() != null)
                return soldier.getGuardPos();
        }
        if (!level.players().isEmpty()) return level.players().get(0).blockPosition();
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
                    int alive = 0;
                    if (invasionLevel != null) {
                        for (UUID u : waveMembers) {
                            Entity e = invasionLevel.getEntity(u);
                            if (e != null && e.isAlive()) alive++;
                        }
                    }
                    int aliveFinal = alive;
                    long restLeft = restUntil > 0 && invasionLevel != null
                            ? Math.max(0, (restUntil - invasionLevel.getGameTime()) / 20) : 0;
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "invasion active=" + invasionActive + " wave=" + (waveIndex + 1) + "/" + TOTAL_WAVES
                                    + " wave_alive=" + aliveFinal + " rest_seconds_left=" + restLeft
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
