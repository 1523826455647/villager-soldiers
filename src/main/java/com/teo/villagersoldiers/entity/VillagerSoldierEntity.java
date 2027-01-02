package com.teo.villagersoldiers.entity;

import com.teo.villagersoldiers.SoldierClass;
import com.teo.villagersoldiers.block.ArrowSlitBlock;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
import com.teo.villagersoldiers.block.BarracksBlockEntity;
import com.teo.villagersoldiers.block.FortressGateBlock;
import com.teo.villagersoldiers.block.PortcullisBlock;
import com.teo.villagersoldiers.block.SupplyCrateBlockEntity;
import com.teo.villagersoldiers.menu.SoldierMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Container;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.MinecartItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.network.NetworkHooks;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

public class VillagerSoldierEntity extends net.minecraft.world.entity.PathfinderMob implements MenuProvider {
    public static final int MODE_GUARD = 0, MODE_FOLLOW = 1, MODE_STAY = 2, MODE_PATROL = 3;
    public static final int MAX_LEVEL = 20;
    public static final int INV_SIZE = 15; // 0 weapon, 1-4 armor, 5 offhand(shield), 6-14 backpack

    private static final EntityDataAccessor<Integer> DATA_LEVEL = SynchedEntityData.defineId(VillagerSoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_XP = SynchedEntityData.defineId(VillagerSoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_MODE = SynchedEntityData.defineId(VillagerSoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_POSE = SynchedEntityData.defineId(VillagerSoldierEntity.class, EntityDataSerializers.INT);
    public static final int POSE_BLOCKING = 1, POSE_AIMING = 2, POSE_CASTING = 4;

    private final SoldierClass soldierClass;
    private final SimpleContainer inventory = new SimpleContainer(INV_SIZE);
    private BlockPos guardPos;
    private BlockPos barracksPos; // v2.1: bound barracks for night rest
    private boolean elevatedPostCache = false;
    private int elevatedPostCheckTick = -100;
    private UUID ownerUUID;
    private int eatingTicks = 0;
    private int eatingSlot = -1;
    private int healCooldown = 0;
    private int horseCooldown = 0;
    private int shieldCooldown = 0;
    private int attackWindow = 0;
    private int aimingTicks = 0;
    private int castingTicks = 0;
    private int alarmCooldown = 0;
    private int alarmLeashTicks = 0;
    private UUID alarmTargetUUID = null;
    private @Nullable BlockPos reinforcePos = null;
    private int reinforceTicks = 0;
    private int supplyCooldown = 0;
    private int ammoCooldown = 0;
    private int depositCooldown = 0;
    private boolean retreating = false;
    private int retreatTicks = 0;
    private int retreatCooldownTicks = 0;
    private int lastHurtTick = -1000;
    // Pursuit / mop-up memory (v1.0.8): after engaging, remember the last
    // enemy position and keep hunting leftovers for a while so scattered
    // survivors outside the normal 24-block scan don't cause a stalemate.
    private static final int PURSUIT_TICKS = 1200;      // 60s mop-up window, refreshed while engaged
    private static final double PURSUIT_RADIUS = 64.0;  // max distance from guard post while pursuing
    private int pursuitTicks = 0;
    private Vec3 lastEnemyPos = null;
    // Stale-target handling: a target that takes no damage for 10s while far
    // away is unreachable (e.g. a vex that flew off); drop and ignore it for
    // 30s so the mop-up scan can pick the next leftover instead of the whole
    // squad locking onto one unreachable enemy forever.
    private UUID trackedTargetUUID = null;
    private float trackedTargetHealth = 0;
    private int targetStaleTicks = 0;
    private final java.util.Map<UUID, Long> ignoredTargets = new java.util.HashMap<>();
    private final java.util.Map<UUID, long[]> pathReachCache = new java.util.HashMap<>();
    // Knight skills (v2.0)
    private int warCryCooldown = 0;
    private int chargeCooldown = 0;
    private int chargeWindow = 0;
    private int counterCooldown = 0;
    private int sweepCooldownTicks = 0; // v2.4.1: per-swordsman sweep cooldown (100 ticks = 5s)
    // Priest (v3.0.0): AoE heal pulse + Goddess triple spear volley state
    private int priestHealCooldown = 0;
    private int spearCooldown = 0;
    private int purifyCooldown = 0; // v3.0.1 purification, 600 ticks = 30s, single target
    private int spearShotsLeft = 0;
    private int spearShotTimer = 0;
    private int hookCooldown = 0;
    private int hookShowTicks = 0;
    // Player aggression (v2.5.1, revised v2.6): a player who damages a
    // villager or a soldier is besieged by nearby soldiers until that
    // player dies - no timer fade. Creative/spectator players are
    // ignored entirely. Farming soldiers for their gear means fighting
    // the whole squad to the death.
    private UUID hostilePlayerUUID = null;

    /** Turn hostile to this player (combat classes attack; healers flee). */
    public void setHostileToPlayer(Player player) {
        if (player.isCreative() || player.isSpectator()) return;
        hostilePlayerUUID = player.getUUID();
        retreating = false;
        if (!isNonCombat()) setTarget(player);
    }

    public boolean isHostileTo(Player player) {
        return hostilePlayerUUID != null && player.getUUID().equals(hostilePlayerUUID)
                && !player.isCreative() && !player.isSpectator();
    }

    public VillagerSoldierEntity(EntityType<? extends VillagerSoldierEntity> type, Level level, SoldierClass cls) {
        super(type, level);
        this.soldierClass = cls;
        registerGoals(); // Mob constructor called it before soldierClass was set; redo now
        if (cls == SoldierClass.PATROL) entityData.set(DATA_MODE, MODE_PATROL);
        this.setPersistenceRequired();
        this.setPathfindingMalus(com.teo.villagersoldiers.block.PortcullisBlock.PATH_TYPE, 0.0F);
        this.setPathfindingMalus(com.teo.villagersoldiers.block.FortressGateBlock.PATH_TYPE, 0.0F);
        if (getNavigation() instanceof GroundPathNavigation nav) {
            nav.setCanOpenDoors(true);
            nav.setCanPassDoors(true);
        }
        this.inventory.addListener(c -> syncEquipment());
    }

    public SoldierClass getSoldierClass() { return soldierClass; }
    /** Healers and ammo runners never seek or accept combat targets. */
    public boolean isNonCombat() {
        return soldierClass == SoldierClass.HEALER || soldierClass == SoldierClass.AMMO_RUNNER || soldierClass == SoldierClass.CRAFTSMAN || soldierClass == SoldierClass.MINER || soldierClass == SoldierClass.FARMER;
    }
    public SimpleContainer getInventory() { return inventory; }
    public int getLevel() { return entityData.get(DATA_LEVEL); }
    public int getXp() { return entityData.get(DATA_XP); }
    public int getMode() { return entityData.get(DATA_MODE); }
    public int getPoseFlags() { return entityData.get(DATA_POSE); }
    public BlockPos getGuardPos() { return guardPos != null ? guardPos : blockPosition(); }
    public void setGuardPos(BlockPos pos) { this.guardPos = pos; this.elevatedPostCheckTick = -100; }
    public BlockPos getBarracksPos() { return barracksPos; }
    public void bindBarracks(BlockPos pos) { this.barracksPos = pos; this.elevatedPostCheckTick = -100; }
    /** Barracks still exists and is in this dimension. */
    public boolean hasValidBarracks() {
        return barracksPos != null && !level().isClientSide
                && level().getBlockEntity(barracksPos) instanceof BarracksBlockEntity;
    }
    public UUID getOwnerUUID() { return ownerUUID; }
    public void setOwnerUUID(UUID u) { this.ownerUUID = u; }

    public void setMode(int mode) {
        entityData.set(DATA_MODE, mode);
        if (mode == MODE_GUARD || mode == MODE_PATROL) guardPos = blockPosition();
        if (mode == MODE_FOLLOW || mode == MODE_STAY) {
            reinforcePos = null;
            reinforceTicks = 0;
        }
        elevatedPostCheckTick = -100;
        pursuitTicks = 0;
        lastEnemyPos = null;
        getNavigation().stop();
    }

    public boolean isReinforcing() {
        return reinforceTicks > 0 && reinforcePos != null;
    }

    public boolean isReinforcingAt(BlockPos pos) {
        return isReinforcing() && reinforcePos.distSqr(pos) <= 16.0 * 16.0 && reinforceTicks > 600;
    }

    public @Nullable BlockPos getReinforcePos() {
        return reinforcePos;
    }

    public boolean dispatchReinforcement(BlockPos towerBase, @Nullable LivingEntity threat, int durationTicks) {
        if (!isAlive() || isNonCombat()) return false;
        if (getMode() == MODE_FOLLOW || getMode() == MODE_STAY) return false;
        if (isRangedWallDefender() && isElevatedGuardPost()) return false;
        this.reinforcePos = towerBase.immutable();
        this.reinforceTicks = Math.max(this.reinforceTicks, durationTicks);
        addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 0, false, false));
        long wildUntil = getPersistentData().getLong("VSWildPatrolUntil");
        if (wildUntil > 0 && level() instanceof ServerLevel sl) {
            getPersistentData().putLong("VSWildPatrolUntil",
                    Math.max(wildUntil, sl.getGameTime() + durationTicks + 2400L));
        }
        if (level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 2.2, getZ(), 6, 0.3, 0.2, 0.3, 0.05);
            sl.sendParticles(ParticleTypes.NOTE, getX(), getY() + 2.4, getZ(), 4, 0.25, 0.15, 0.25, 0.05);
        }
        if (threat != null && threat.isAlive() && !isTargetIgnored(threat)) {
            receiveAlarm(threat);
        }
        return true;
    }

    private boolean isRangedWallDefender() {
        return soldierClass == SoldierClass.ARCHER || soldierClass == SoldierClass.CROSSBOWMAN;
    }

    @Override
    public int getMaxFallDistance() {
        if (isRangedWallDefender()) return 1;
        return super.getMaxFallDistance();
    }

    private boolean isElevatedGuardPost() {
        if (level().isClientSide) return false;
        if (tickCount - elevatedPostCheckTick < 40 && elevatedPostCheckTick >= 0) return elevatedPostCache;
        elevatedPostCheckTick = tickCount;
        BlockPos g = getGuardPos();
        if (barracksPos != null && g.getY() >= barracksPos.getY() + 3) {
            return elevatedPostCache = true;
        }
        boolean foundDrop = false;
        outer:
        for (int sx = -1; sx <= 1; sx++) {
            for (int sz = -1; sz <= 1; sz++) {
                if (sx == 0 && sz == 0) continue;
                for (int d = 1; d <= 5; d++) {
                    BlockPos p = g.offset(sx * d, 0, sz * d);
                    boolean blocked = !level().getBlockState(p).getCollisionShape(level(), p).isEmpty()
                            && !level().getBlockState(p.above()).getCollisionShape(level(), p.above()).isEmpty();
                    if (blocked) break;
                    if (d >= 2
                            && level().getBlockState(p.below()).getCollisionShape(level(), p.below()).isEmpty()
                            && level().getBlockState(p.below(2)).getCollisionShape(level(), p.below(2)).isEmpty()
                            && level().getBlockState(p.below(3)).getCollisionShape(level(), p.below(3)).isEmpty()) {
                        for (int dy = 4; dy <= 24; dy++) {
                            BlockPos floor = g.offset(sx * d, -dy, sz * d);
                            if (floor.getY() <= level().getMinBuildHeight()) break;
                            if (!level().getBlockState(floor).getCollisionShape(level(), floor).isEmpty()) {
                                if (level().getBlockState(floor.above()).getCollisionShape(level(), floor.above()).isEmpty()
                                        && level().getBlockState(floor.above(2)).getCollisionShape(level(), floor.above(2)).isEmpty()) {
                                    foundDrop = true;
                                    break outer;
                                }
                                break;
                            }
                        }
                    }
                }
            }
        }
        return elevatedPostCache = foundDrop;
    }

    private boolean shouldHoldElevation(@Nullable LivingEntity t) {
        if (getMode() == MODE_STAY) return true;
        if (t != null && getY() - t.getY() >= 2.0) return true;
        return getMode() == MODE_GUARD && isElevatedGuardPost();
    }

    private boolean pathStaysElevated(@Nullable Path path, int minAllowedY) {
        if (path == null || !path.canReach()) return false;
        for (int i = 0; i < path.getNodeCount(); i++) {
            if (path.getNode(i).y < minAllowedY) return false;
        }
        return true;
    }

    public int xpForNextLevel() {
        int lvl = getLevel();
        if (lvl >= MAX_LEVEL) return Integer.MAX_VALUE;
        return (int) Math.round(30 * Math.pow(1.35, lvl - 1));
    }

    public double healAmount() { return 1.0 + (getLevel() - 1) * 0.2; }
    public double arrowDamage() { return 6.0 + (getLevel() - 1) * 0.5; }

    public void addXp(int amount) {
        if (level().isClientSide || getLevel() >= MAX_LEVEL) return;
        int xp = getXp() + amount;
        int lvl = getLevel();
        boolean leveled = false;
        while (lvl < MAX_LEVEL && xp >= (int) Math.round(30 * Math.pow(1.35, lvl - 1))) {
            xp -= (int) Math.round(30 * Math.pow(1.35, lvl - 1));
            lvl++; leveled = true;
        }
        entityData.set(DATA_XP, xp);
        if (leveled) {
            entityData.set(DATA_LEVEL, lvl);
            applyLevelStats();
            heal((float) soldierClass.healthPerLevel * 2);
            if (lvl >= 5 && soldierClass == SoldierClass.CROSSBOWMAN && !hasRepeatingCrossbow()
                    && inventory.getItem(0).is(Items.CROSSBOW)) {
                inventory.setItem(0, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.REPEATING_CROSSBOW.get()));
                if (carriedArrows() < 96) {
                    for (int b = 6; b < INV_SIZE; b++) {
                        if (inventory.getItem(b).isEmpty()) {
                            inventory.setItem(b, new ItemStack(Items.ARROW, 64));
                            break;
                        }
                    }
                }
                syncEquipment();
            }
            if (level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.8, getZ(), 30, 0.5, 0.5, 0.5, 0.1);
                sl.playSound(null, blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.NEUTRAL, 0.8f, 1.2f);
            }
        }
        updateName();
    }

    private void applyLevelStats() {
        int lvl = getLevel();
        var hp = getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) hp.setBaseValue(soldierClass.baseHealth + (lvl - 1) * soldierClass.healthPerLevel);
        var atk = getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null && (soldierClass == SoldierClass.SOLDIER || soldierClass == SoldierClass.CAVALRY || soldierClass == SoldierClass.ELITE || soldierClass == SoldierClass.PATROL || soldierClass == SoldierClass.KNIGHT))
            atk.setBaseValue(soldierClass.baseAttack + (lvl - 1) * soldierClass.powerPerLevel);
    }

    private void updateName() {
        setCustomName(Component.translatable("entity.villagersoldiers." + soldierClass.id)
                .append(Component.literal(" Lv." + getLevel())));
        setCustomNameVisible(true);
    }

    public static AttributeSupplier.Builder createAttributes(SoldierClass cls) {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, cls.baseHealth)
                .add(Attributes.ATTACK_DAMAGE, cls.baseAttack)
                .add(Attributes.MOVEMENT_SPEED, cls.speed)
                .add(Attributes.FOLLOW_RANGE, 32.0)
                .add(Attributes.ARMOR, 0.0);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DATA_LEVEL, 1);
        entityData.define(DATA_XP, 0);
        entityData.define(DATA_MODE, MODE_GUARD);
        entityData.define(DATA_POSE, 0);
    }

    private void equipDefault() {
        switch (soldierClass) {
            case SOLDIER, CAVALRY -> {
                inventory.setItem(0, new ItemStack(Items.IRON_SWORD));
                inventory.setItem(5, new ItemStack(Items.SHIELD));
                setArmor(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
                if (soldierClass == SoldierClass.SOLDIER && random.nextFloat() < 0.30f) {
                    inventory.setItem(7, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.HOOK_ROD.get()));
                }
            }
            case ARCHER -> {
                inventory.setItem(0, new ItemStack(
                        com.teo.villagersoldiers.VillagerSoldiers.HUNTER_LONGBOW.get()));
                setArmor(Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS);
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
            }
            case HEALER -> {
                inventory.setItem(0, new ItemStack(
                        com.teo.villagersoldiers.VillagerSoldiers.HEALER_STAFF.get()));
                setArmor(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS);
                inventory.setItem(6, new ItemStack(Items.GOLDEN_APPLE, 2));
                inventory.setItem(7, new ItemStack(Items.BREAD, 8));
            }
            case CROSSBOWMAN -> {
                // Scheme B: 40% repeating siege crossbow (128 arrows), 60% Piercing I crossbow (64 arrows), NO shield
                if (random.nextFloat() < 0.40f) {
                    inventory.setItem(0, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.REPEATING_CROSSBOW.get()));
                    inventory.setItem(7, new ItemStack(Items.ARROW, 64));
                    inventory.setItem(8, new ItemStack(Items.ARROW, 64));
                } else {
                    inventory.setItem(0, enchanted(Items.CROSSBOW,
                            net.minecraft.world.item.enchantment.Enchantments.PIERCING, 1, null, 0));
                    inventory.setItem(7, new ItemStack(Items.ARROW, 64));
                }
                inventory.setItem(5, ItemStack.EMPTY);
                setArmor(Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS);
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
            }
            case AMMO_RUNNER -> {
                setArmor(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS);
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
                inventory.setItem(7, new ItemStack(Items.ARROW, 16));
            }
            case MINER -> {
                inventory.setItem(0, new ItemStack(Items.IRON_PICKAXE));
                setArmor(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS);
                inventory.setItem(1, ItemStack.EMPTY); // hat texture instead of helmet
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
            }
            case FARMER -> {
                inventory.setItem(0, new ItemStack(Items.IRON_HOE));
                setArmor(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS);
                inventory.setItem(1, ItemStack.EMPTY); // hat texture instead of helmet
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
                inventory.setItem(7, new ItemStack(Items.WHEAT_SEEDS, 16));
            }
            case CRAFTSMAN -> {
                inventory.setItem(0, new ItemStack(Items.IRON_AXE));
                setArmor(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS);
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
            }
            case PATROL -> {
                inventory.setItem(0, new ItemStack(Items.IRON_SWORD));
                setArmor(Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS);
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
                inventory.setItem(7, new ItemStack(Items.BOW));
            }
            case KNIGHT -> {
                equipKnightGear();
                inventory.setItem(6, new ItemStack(Items.COOKED_BEEF, 20));
                inventory.setItem(8, new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 3));
                inventory.setItem(9, new ItemStack(Items.GOLDEN_APPLE, 5));
                inventory.setItem(10, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.HOOK_ROD.get()));
            }
            case PRIEST -> {
                // Magic book + full Goddess's Blessing set (defense 12) + bread
                inventory.setItem(0, new ItemStack(
                        com.teo.villagersoldiers.VillagerSoldiers.MAGIC_BOOK.get()));
                setArmor(com.teo.villagersoldiers.VillagerSoldiers.GODDESS_MITRE.get(),
                        com.teo.villagersoldiers.VillagerSoldiers.GODDESS_ROBE.get(),
                        com.teo.villagersoldiers.VillagerSoldiers.GODDESS_LEGGINGS.get(),
                        com.teo.villagersoldiers.VillagerSoldiers.GODDESS_BOOTS.get());
                inventory.setItem(6, new ItemStack(Items.BREAD, 8));
            }
            case ELITE -> {
                inventory.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                inventory.setItem(5, new ItemStack(Items.SHIELD));
                setArmor(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS);
                inventory.setItem(6, new ItemStack(Items.GOLDEN_APPLE, 2));
                inventory.setItem(7, new ItemStack(Items.COOKED_BEEF, 8));
                inventory.setItem(8, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.HOOK_ROD.get()));
            }
        }
        syncEquipment();
    }

    private static ItemStack enchanted(net.minecraft.world.item.Item item,
                                       net.minecraft.world.item.enchantment.Enchantment ench, int lvl,
                                       net.minecraft.world.item.enchantment.Enchantment ench2, int lvl2) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(ench, lvl);
        if (ench2 != null) stack.enchant(ench2, lvl2);
        return stack;
    }

    private void equipKnightGear() {
        inventory.setItem(0, enchanted(Items.NETHERITE_SWORD,
                net.minecraft.world.item.enchantment.Enchantments.SHARPNESS, 5,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3));
        inventory.setItem(5, enchanted(Items.SHIELD,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3, null, 0));
        inventory.setItem(1, enchanted(Items.NETHERITE_HELMET,
                net.minecraft.world.item.enchantment.Enchantments.ALL_DAMAGE_PROTECTION, 4,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3));
        inventory.setItem(2, enchanted(Items.NETHERITE_CHESTPLATE,
                net.minecraft.world.item.enchantment.Enchantments.ALL_DAMAGE_PROTECTION, 4,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3));
        inventory.setItem(3, enchanted(Items.NETHERITE_LEGGINGS,
                net.minecraft.world.item.enchantment.Enchantments.ALL_DAMAGE_PROTECTION, 4,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3));
        inventory.setItem(4, enchanted(Items.NETHERITE_BOOTS,
                net.minecraft.world.item.enchantment.Enchantments.ALL_DAMAGE_PROTECTION, 4,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3));
        inventory.setItem(7, enchanted(Items.BOW,
                net.minecraft.world.item.enchantment.Enchantments.POWER_ARROWS, 5,
                net.minecraft.world.item.enchantment.Enchantments.UNBREAKING, 3));
    }

    private void setArmor(net.minecraft.world.item.Item h, net.minecraft.world.item.Item c,
                          net.minecraft.world.item.Item l, net.minecraft.world.item.Item b) {
        inventory.setItem(1, new ItemStack(h));
        inventory.setItem(2, new ItemStack(c));
        inventory.setItem(3, new ItemStack(l));
        inventory.setItem(4, new ItemStack(b));
    }

    private void syncEquipment() {
        if (level().isClientSide) return;
        ItemStack mainHand = inventory.getItem(0);
        if (eatingTicks > 0 && eatingSlot >= 6 && eatingSlot < INV_SIZE) {
            ItemStack food = inventory.getItem(eatingSlot);
            if (!food.isEmpty() && food.isEdible()) mainHand = food.copyWithCount(1);
        } else if (hookShowTicks > 0) {
            int hSlot = findHookRodSlot();
            if (hSlot >= 0) mainHand = inventory.getItem(hSlot).copyWithCount(1);
        }
        setItemSlot(EquipmentSlot.MAINHAND, mainHand);
        setItemSlot(EquipmentSlot.HEAD, inventory.getItem(1));
        setItemSlot(EquipmentSlot.CHEST, inventory.getItem(2));
        setItemSlot(EquipmentSlot.LEGS, inventory.getItem(3));
        setItemSlot(EquipmentSlot.FEET, inventory.getItem(4));
        setItemSlot(EquipmentSlot.OFFHAND, inventory.getItem(5));
        for (EquipmentSlot s : EquipmentSlot.values()) setDropChance(s, 0.0f);
        // Ensure armor actually protects: sum equipped armor defense/toughness into attributes.
        double defense = 0, toughness = 0;
        for (int i = 1; i <= 4; i++) {
            if (inventory.getItem(i).getItem() instanceof ArmorItem ai) {
                defense += ai.getDefense();
                toughness += ai.getToughness();
            }
        }
        var armorAttr = getAttribute(Attributes.ARMOR);
        if (armorAttr != null) armorAttr.setBaseValue(defense);
        var toughAttr = getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughAttr != null) toughAttr.setBaseValue(toughness);
    }

    @Nullable
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance diff, MobSpawnType reason,
                                        @Nullable SpawnGroupData data, @Nullable CompoundTag tag) {
        SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data, tag);
        guardPos = blockPosition();
        if (inventory.isEmpty()) equipDefault();
        updateName();
        if (soldierClass == SoldierClass.CAVALRY) spawnHorse();
        return d;
    }

    /**
     * Sit on the saddle like a player: vanilla Player overrides this to
     * -0.35 while the Entity default is 0, which left cavalry hovering
     * above the horse. Same value also seats soldiers correctly in
     * boats/minecarts.
     */
    @Override
    public double getMyRidingOffset() {
        return -0.35;
    }

    public void spawnHorse() {
        if (!(level() instanceof ServerLevel sl) || isPassenger()) return;
        Horse horse = EntityType.HORSE.create(sl);
        if (horse == null) return;
        horse.moveTo(getX(), getY(), getZ(), getYRot(), 0);
        horse.setTamed(true);
        horse.setOwnerUUID(ownerUUID != null ? ownerUUID : UUID.randomUUID());
        horse.equipSaddle(SoundSource.NEUTRAL);
        horse.getSlot(401).set(new ItemStack(Items.IRON_HORSE_ARMOR));
        horse.setPersistenceRequired();
        horse.getAttribute(Attributes.MAX_HEALTH).setBaseValue(30.0);
        horse.setHealth(30.0f);
        if (horse.getAttribute(Attributes.MOVEMENT_SPEED) != null)
            horse.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.35);
        sl.addFreshEntity(horse);
        startRiding(horse, true);
    }

    @Override
    protected void registerGoals() {
        if (soldierClass == null) return; // called from Mob constructor before field init
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(0, new OpenDoorGoal(this, true));
        goalSelector.addGoal(1, new EatFoodGoal());
        goalSelector.addGoal(2, new RetreatGoal());
        if (soldierClass == SoldierClass.SOLDIER || soldierClass == SoldierClass.CAVALRY || soldierClass == SoldierClass.ELITE || soldierClass == SoldierClass.KNIGHT)
            goalSelector.addGoal(2, new ShieldBlockGoal());
        if (soldierClass == SoldierClass.HEALER) {
            goalSelector.addGoal(3, new HealAlliesGoal());
            goalSelector.addGoal(4, new FleeGoal());
        } else if (soldierClass == SoldierClass.AMMO_RUNNER) {
            goalSelector.addGoal(2, new FleeGoal()); // dodge first, haul second
            goalSelector.addGoal(3, new AmmoRunGoal());
        } else if (soldierClass == SoldierClass.CRAFTSMAN || soldierClass == SoldierClass.MINER || soldierClass == SoldierClass.FARMER) {
            goalSelector.addGoal(2, new FleeGoal());
        } else if (soldierClass == SoldierClass.ARCHER) {
            goalSelector.addGoal(3, new ArcherGoal());
        } else if (soldierClass == SoldierClass.CROSSBOWMAN) {
            goalSelector.addGoal(3, new CrossbowGoal());
        } else if (soldierClass == SoldierClass.PRIEST) {
            goalSelector.addGoal(3, new PriestGoal());
        } else if (soldierClass == SoldierClass.PATROL || soldierClass == SoldierClass.KNIGHT) {
            goalSelector.addGoal(3, new PatrolCombatGoal());
        } else if (soldierClass == SoldierClass.CAVALRY) {
            goalSelector.addGoal(3, new CavalryChargeGoal());
        } else {
            goalSelector.addGoal(3, new MeleeAttackGoal(this, 1.15, true));
        }
        goalSelector.addGoal(4, new PursuitGoal());
        goalSelector.addGoal(4, new ReinforceGoal());
        goalSelector.addGoal(4, new SupplyGoal());
        goalSelector.addGoal(4, new DepositLootGoal());
        goalSelector.addGoal(4, new BarracksRestGoal());
        goalSelector.addGoal(5, new GuardPatrolGoal());
        goalSelector.addGoal(6, new FollowOwnerGoal());
        goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 8.0f));
        goalSelector.addGoal(8, new RandomLookAroundGoal(this));

        if (!isNonCombat()) {
            targetSelector.addGoal(1, new HurtByTargetGoal(this) {
                @Override public boolean canUse() {
                    LivingEntity t = getLastHurtByMob();
                    if (t == null || t instanceof Player || t instanceof Villager || t instanceof VillagerSoldierEntity) return false;
                    return super.canUse();
                }
            });
            targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, Mob.class, 10, true, false,
                    this::isTargetableEnemy));
        }
    }

    @Override
    public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
        boolean ok = super.doHurtTarget(target);
        // Knight charge impact: bonus damage + heavy knockback on the dash hit
        if (ok && soldierClass == SoldierClass.KNIGHT && chargeWindow > 0
                && target instanceof LivingEntity le && !level().isClientSide) {
            chargeWindow = 0;
            le.hurt(damageSources().mobAttack(this), 6.0f);
            Vec3 dir = le.position().subtract(position());
            if (dir.lengthSqr() > 0.01) { dir = dir.normalize().scale(1.4); le.push(dir.x, 0.5, dir.z); }
            if (level() instanceof ServerLevel sl)
                sl.sendParticles(ParticleTypes.CRIT, le.getX(), le.getY() + 1.0, le.getZ(), 16, 0.4, 0.4, 0.4, 0.2);
        }
        if (ok && soldierClass == SoldierClass.CAVALRY && isPassenger() && target instanceof LivingEntity le) {
            double speed = getVehicle() != null ? getVehicle().getDeltaMovement().horizontalDistance() : 0;
            if (speed > 0.12) {
                le.hurt(damageSources().mobAttack(this), 4.0f);
                Vec3 dir = le.position().subtract(position()).normalize().scale(1.2);
                le.push(dir.x, 0.45, dir.z);
            }
        }
        // Swordsman sweep: nearby enemies around the main target take fixed 2 damage + knockback.
        // v2.4.1: in mass battles many swordsmen sweep the same enemy in the same
        // tick and each push() added up, launching zombies skyward. Now a target
        // only takes sweep knockback once per 10 ticks, and the resulting
        // velocity is capped (horizontal 0.5, vertical 0.25) so it can never
        // stack beyond a single normal shove.
        if (ok && (soldierClass == SoldierClass.SOLDIER || soldierClass == SoldierClass.ELITE || soldierClass == SoldierClass.PATROL || soldierClass == SoldierClass.KNIGHT) && target instanceof LivingEntity le && !level().isClientSide) {
            // Main-target melee knockback from vanilla can stack the same way
            // when a crowd focuses one enemy; cap it too (knight charge and
            // cavalry charge above intentionally keep their heavier shove).
            if (soldierClass != SoldierClass.KNIGHT) clampKnockback(le, 0.6, 0.3);
            // v2.4.1: sweep has a 5s (100 tick) per-swordsman cooldown;
            // attacks during cooldown are plain single-target hits.
            if (sweepCooldownTicks > 0) return ok;
            float sweep = 2.0f;
            long now = level().getGameTime();
            boolean swept = false;
            for (Mob e : level().getEntitiesOfClass(Mob.class, le.getBoundingBox().inflate(2.2),
                    m -> m != le && m instanceof Enemy && m.isAlive() && !(m instanceof VillagerSoldierEntity))) {
                swept = true;
                e.hurt(damageSources().mobAttack(this), sweep);
                long lastKb = e.getPersistentData().getLong("VSSweepKbTick");
                if (now - lastKb >= 10) {
                    e.getPersistentData().putLong("VSSweepKbTick", now);
                    Vec3 dir = e.position().subtract(position());
                    dir = new Vec3(dir.x, 0, dir.z);
                    if (dir.lengthSqr() > 0.01) { dir = dir.normalize().scale(0.5); e.push(dir.x, 0.25, dir.z); }
                }
                // hurt() itself also applies vanilla knockback; cap every time.
                clampKnockback(e, 0.5, 0.25);
            }
            if (swept) sweepCooldownTicks = 100;
            if (level() instanceof ServerLevel sl)
                sl.sendParticles(ParticleTypes.SWEEP_ATTACK, le.getX(), le.getY() + 1.0, le.getZ(), 1, 0, 0, 0, 0);
        }
        return ok;
    }

    /**
     * Death drops (v2.6.1, user spec): equipment never drops (weapon,
     * armor, shield/offhand all vanish with the soldier, to cut item
     * entity clutter/lag). Only backpack consumables drop: edible food
     * (bread, steak, golden apples, ...) and arrows. Looted equipment
     * sitting in the backpack does not drop either. Equipment slots
     * share stacks with inventory slots 0-5 and drop chances stay 0,
     * so nothing else can leak out via vanilla equipment drops.
     */
    @Override
    protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
        super.dropCustomDeathLoot(source, looting, recentlyHit);
        for (int i = 0; i < INV_SIZE; i++) {
            ItemStack stack = inventory.getItem(i);
            if (i >= 6 && !stack.isEmpty() && isDeathDropConsumable(stack)) {
                spawnAtLocation(stack.copy());
            }
            inventory.setItem(i, ItemStack.EMPTY);
        }
    }

    /** Backpack items allowed to drop on death: food and arrows only. */
    private static boolean isDeathDropConsumable(ItemStack stack) {
        return stack.isEdible()
                || stack.is(Items.ARROW)
                || stack.is(Items.SPECTRAL_ARROW)
                || stack.is(Items.TIPPED_ARROW);
    }

    /** Cap an entity's velocity so repeated knockback cannot stack into a launch. */
    private static void clampKnockback(LivingEntity e, double maxHorizontal, double maxVertical) {
        Vec3 v = e.getDeltaMovement();
        double horiz = Math.sqrt(v.x * v.x + v.z * v.z);
        double scale = horiz > maxHorizontal ? maxHorizontal / horiz : 1.0;
        double vy = Math.min(v.y, maxVertical);
        if (scale < 1.0 || vy != v.y) {
            e.setDeltaMovement(v.x * scale, vy, v.z * scale);
            e.hurtMarked = true;
        }
    }


    // Boat/minecart trap escape (v2.6.2): a soldier stuffed into a boat
    // or minecart struggles free after 3s; the vehicle breaks into its
    // item (container contents spill too) instead of deleting it, and
    // the player who trapped him is treated as an attacker - nearby
    // soldiers besiege them until death, same as hitting a villager.
    // A cavalry horse caught the same way is freed too, whether the
    // rider is still on it or it was taken alone.
    private long trapStartTime = -1;
    private UUID trapperUUID = null;
    private UUID trappedVehicleUUID = null;

    private static boolean isTrapVehicle(Entity e) {
        return e instanceof Boat || e instanceof AbstractMinecart;
    }

    private void tickTrapEscape() {
        Entity vehicle = getVehicle();
        Entity trap = null;
        if (isTrapVehicle(vehicle)) trap = vehicle;
        else if (vehicle instanceof Horse horse && isTrapVehicle(horse.getVehicle()))
            trap = horse.getVehicle();
        else if (trappedVehicleUUID != null || tickCount % 10 == 0) {
            // Any soldier frees a trapped horse nearby (cavalry scans
            // wider - it is usually his own mount being taken).
            double radius = soldierClass == SoldierClass.CAVALRY ? 48 : 32;
            for (Horse horse : level().getEntitiesOfClass(Horse.class,
                    getBoundingBox().inflate(radius), h -> isTrapVehicle(h.getVehicle()))) {
                trap = horse.getVehicle();
                break;
            }
        } else return; // between scans, keep current trap state
        if (trap == null) {
            trapStartTime = -1;
            trapperUUID = null;
            trappedVehicleUUID = null;
            return;
        }
        if (!trap.getUUID().equals(trappedVehicleUUID)) {
            trappedVehicleUUID = trap.getUUID();
            trapStartTime = level().getGameTime();
            trapperUUID = null;
        }
        // Who stuffed him in? A co-passenger player first, else the
        // nearest survival player - creative/spectator are ignored.
        if (trapperUUID == null) {
            for (Entity passenger : trap.getPassengers()) {
                if (passenger instanceof Player p && !p.isCreative() && !p.isSpectator()) {
                    trapperUUID = p.getUUID();
                    break;
                }
            }
            if (trapperUUID == null) {
                Player nearest = null;
                double best = 10 * 10;
                for (Player p : level().getEntitiesOfClass(Player.class,
                        getBoundingBox().inflate(10),
                        p -> p.isAlive() && !p.isCreative() && !p.isSpectator())) {
                    double d = distanceToSqr(p);
                    if (d < best) { best = d; nearest = p; }
                }
                if (nearest != null) trapperUUID = nearest.getUUID();
            }
        }
        long trapElapsed = level().getGameTime() - trapStartTime;
        if (level() instanceof ServerLevel sl && tickCount % 20 == 0) {
            sl.sendParticles(ParticleTypes.ANGRY_VILLAGER,
                    getX(), getY() + 2.0, getZ(), 3, 0.3, 0.2, 0.3, 0.0);
            sl.playSound(null, blockPosition(), SoundEvents.VILLAGER_NO,
                    SoundSource.NEUTRAL, 1.0f, 0.9f);
        }
        if (trapElapsed < 60) return; // 3 seconds of struggling
        // Break free: everyone gets out, vehicle drops as its item.
        if (!(level() instanceof ServerLevel sl)) return;
        ItemStack drop = trap.getPickResult();
        Vec3 pos = trap.position();
        if (trap instanceof Container container) {
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack stack = container.getItem(i);
                if (!stack.isEmpty()) {
                    ItemEntity item = new ItemEntity(sl, pos.x, pos.y + 0.5, pos.z, stack.copy());
                    item.setDefaultPickUpDelay();
                    sl.addFreshEntity(item);
                }
            }
            container.clearContent();
        }
        for (Entity passenger : new java.util.ArrayList<>(trap.getPassengers()))
            passenger.stopRiding();
        trap.discard();
        if (drop != null && !drop.isEmpty()) {
            ItemEntity item = new ItemEntity(sl, pos.x, pos.y + 0.5, pos.z, drop);
            item.setDefaultPickUpDelay();
            sl.addFreshEntity(item);
        }
        sl.sendParticles(ParticleTypes.POOF, pos.x, pos.y + 0.5, pos.z,
                12, 0.4, 0.3, 0.4, 0.02);
        sl.playSound(null, blockPosition(), SoundEvents.ITEM_BREAK,
                SoundSource.NEUTRAL, 1.0f, 0.8f);
        UUID trapper = trapperUUID;
        trapStartTime = -1;
        trapperUUID = null;
        trappedVehicleUUID = null;
        // Counterattack: trapping counts as attacking a soldier.
        if (trapper != null && sl.getEntity(trapper) instanceof Player attacker
                && attacker.isAlive() && !attacker.isCreative() && !attacker.isSpectator()) {
            var soldiers = sl.getEntitiesOfClass(VillagerSoldierEntity.class,
                    getBoundingBox().inflate(48), LivingEntity::isAlive);
            boolean newly = false;
            for (VillagerSoldierEntity s : soldiers) {
                if (!s.isHostileTo(attacker)) newly = true;
                s.setHostileToPlayer(attacker);
            }
            if (!soldiers.isEmpty() && newly) {
                sl.playSound(null, blockPosition(), SoundEvents.RAID_HORN.value(),
                        SoundSource.NEUTRAL, 2.0f, 0.8f);
                Component msg = Component.translatable(
                        "message.villagersoldiers.trap_escape", attacker.getDisplayName());
                sl.players().stream()
                        .filter(p -> p.distanceToSqr(position()) < 64 * 64)
                        .forEach(p -> p.displayClientMessage(msg, false));
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        // Dead soldiers must not act during the death animation - in
        // particular pickupNearbyLoot would re-loot their own death
        // drops (food/arrows) before the corpse is removed.
        if (level().isClientSide || !isAlive()) return;
        tickTrapEscape(); // v2.6.2 boat/minecart trap escape
        if (healCooldown > 0) healCooldown--;
        if (shieldCooldown > 0) shieldCooldown--;
        if (attackWindow > 0) attackWindow--;
        if (aimingTicks > 0) aimingTicks--;
        if (castingTicks > 0) castingTicks--;
        if (alarmCooldown > 0) alarmCooldown--;
        if (sweepCooldownTicks > 0) sweepCooldownTicks--;
        if (soldierClass == SoldierClass.CRAFTSMAN) tickCraftsman();
        if (soldierClass == SoldierClass.MINER) tickMiner();
        if (soldierClass == SoldierClass.FARMER) tickFarmer();
        if (soldierClass == SoldierClass.PRIEST) {
            if (spearCooldown > 0) spearCooldown--;
            tickPurify();
            tickDispel();
            tickPrayer();
            tickPriestHeal();
        }
        if (alarmLeashTicks > 0) alarmLeashTicks--;
        if (reinforceTicks > 0) {
            if (getMode() == MODE_FOLLOW || getMode() == MODE_STAY || --reinforceTicks <= 0) {
                reinforcePos = null;
                reinforceTicks = 0;
            }
        }
        if (supplyCooldown > 0) supplyCooldown--;
        if (ammoCooldown > 0) ammoCooldown--;
        if (depositCooldown > 0) depositCooldown--;
        if (retreating && getHealth() / getMaxHealth() >= 0.5f) retreating = false;
        if (retreating && hasAnyFood() && !hasCombatFood() && !outOfCombat()) retreating = false;
        if (retreatCooldownTicks > 0) retreatCooldownTicks--;
        // retreat timeout (v1.0.8): if no healer/crate/food actually restores
        // health within 30s, give up retreating and fight instead of sitting
        // at the guard post forever while the battle stalemates around them
        if (retreating) {
            if (++retreatTicks > 600) {
                retreating = false;
                retreatTicks = 0;
                retreatCooldownTicks = 600;
            }
        } else retreatTicks = 0;
        if (tickCount % 10 == 0) pickupNearbyLoot();
        // wilderness patrols move on after their lifetime (v2.5.1)
        if (tickCount % 100 == 0) {
            long wildUntil = getPersistentData().getLong("VSWildPatrolUntil");
            if (wildUntil > 0 && level().getGameTime() > wildUntil
                    && level().getEntitiesOfClass(Player.class,
                            getBoundingBox().inflate(48), Player::isAlive).isEmpty()) {
                discard();
                return;
            }
        }
        int pose = 0;
        if (isUsingItem() && getUsedItemHand() == InteractionHand.OFF_HAND) pose |= POSE_BLOCKING;
        if (aimingTicks > 0) pose |= POSE_AIMING;
        if (castingTicks > 0) pose |= POSE_CASTING;
        if (pose != entityData.get(DATA_POSE)) entityData.set(DATA_POSE, pose);
        // pursuit memory: refresh while engaged, count down after disengaging
        LivingEntity curTarget = getTarget();
        if (curTarget != null && isPurifiable(curTarget) && priestNearby(curTarget)) { setTarget(null); curTarget = null; }
        if (curTarget != null && curTarget.isAlive() && curTarget instanceof Enemy
                && !isNonCombat()) {
            pursuitTicks = PURSUIT_TICKS;
            lastEnemyPos = curTarget.position();
            // v2.5.1: a pursued enemy that escapes past the leash and goes
            // quiet is judged routed instead of freezing at the loaded edge
            if (curTarget instanceof Mob mobTarget)
                RoutResolution.engage(mobTarget, RoutResolution.anchorOf(this));
        } else if (pursuitTicks > 0) {
            pursuitTicks--;
            if (pursuitTicks == 0) lastEnemyPos = null;
        }
        boolean pursuing = pursuitTicks > 0 && !retreating && !isNonCombat()
                && (getMode() == MODE_GUARD || getMode() == MODE_PATROL);
        // stale-target drop: drop unreachable targets (even within 12 blocks if unseen/buried)
        if (curTarget != null && curTarget.isAlive() && curTarget instanceof Enemy
                && !isNonCombat()) {
            if (!curTarget.getUUID().equals(trackedTargetUUID)) {
                trackedTargetUUID = curTarget.getUUID();
                trackedTargetHealth = curTarget.getHealth();
                targetStaleTicks = 0;
            } else if (curTarget.getHealth() < trackedTargetHealth - 0.01f) {
                trackedTargetHealth = curTarget.getHealth();
                targetStaleTicks = 0;
            } else {
                if (curTarget.getHealth() > trackedTargetHealth) trackedTargetHealth = curTarget.getHealth();
                if (eatingTicks <= 0) targetStaleTicks++;
            }
            boolean ignored = isTargetIgnored(curTarget);
            boolean unseenStale = targetStaleTicks > 140
                    && !hasLineOfSight(curTarget) && !canShootTarget(curTarget);
            boolean farStale = targetStaleTicks > 200 && distanceTo(curTarget) > 12;
            boolean buriedUnreachable = targetStaleTicks > 40 && (tickCount % 20 == 0)
                    && !isReachableThreat(curTarget);
            if (!retreating && (unseenStale || farStale || buriedUnreachable
                    || (ignored && tickCount - getLastHurtByMobTimestamp() > 100))) {
                ignoreTarget(curTarget.getUUID(), 600L);
                setTarget(null);
                trackedTargetUUID = null;
                targetStaleTicks = 0;
                if (lastEnemyPos != null && lastEnemyPos.distanceToSqr(curTarget.position()) <= 25.0) {
                    pursuitTicks = 0;
                    lastEnemyPos = null;
                }
            }
        } else {
            trackedTargetUUID = null;
            targetStaleTicks = 0;
        }
        boolean rangedLoS = soldierClass == SoldierClass.ARCHER || soldierClass == SoldierClass.CROSSBOWMAN
                || soldierClass == SoldierClass.PRIEST;
        // while mopping up, switch from a far target to a much closer leftover
        if (pursuing && getTarget() != null && tickCount % 20 == 0 && distanceTo(getTarget()) > 32) {
            Vec3 guardCenter = Vec3.atCenterOf(getGuardPos());
            LivingEntity current = getTarget();
            List<Mob> foes = level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(PURSUIT_RADIUS),
                    e -> e != current && isTargetableEnemy(e)
                            && e.position().distanceToSqr(guardCenter) <= PURSUIT_RADIUS * PURSUIT_RADIUS);
            sortFoesByPriority(foes, rangedLoS);
            if (!foes.isEmpty() && distanceTo(foes.get(0)) < distanceTo(current) * 0.5) setTarget(foes.get(0));
        }
        // reliable target acquisition (mounted riders can fail vanilla sight checks)
        if (!retreating && !isNonCombat() && getTarget() == null && tickCount % 10 == 0) {
            // normal scan 24; while mopping up after a fight, scan wider (64)
            // but only for enemies still within PURSUIT_RADIUS of the guard post
            // hunter longbow archers and crossbowmen scan to 34 so 32-block range is usable
            double scan = pursuing ? PURSUIT_RADIUS
                    : (soldierClass == SoldierClass.PRIEST ? 30
                    : ((hasLongbow() || soldierClass == SoldierClass.CROSSBOWMAN) ? 34 : 24));
            Vec3 guardCenter = Vec3.atCenterOf(getGuardPos());
            List<Mob> foes = level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(scan),
                    e -> isTargetableEnemy(e)
                            && (!pursuing || e.position().distanceToSqr(guardCenter) <= PURSUIT_RADIUS * PURSUIT_RADIUS));
            sortFoesByPriority(foes, rangedLoS);
            if (!foes.isEmpty()) setTarget(foes.get(0));
        }
        // alarm: an engaged soldier calls guard/patrol allies within 48 blocks to the same target
        LivingEntity engaged = getTarget();
        if (!retreating && engaged != null && engaged.isAlive() && engaged instanceof Enemy
                && alarmCooldown <= 0 && canBroadcastAlarm(engaged)) broadcastAlarm(engaged);
        // player aggression: besiege the hostile player until they die.
        // No timer: hostility only ends on the player's death (or the
        // player switching to creative/spectator, who are ignored).
        // A player who logs out or changes dimension keeps the grudge:
        // it resumes when they are back in this level.
        if (hostilePlayerUUID != null && level() instanceof ServerLevel sl) {
            Player hp = sl.getEntity(hostilePlayerUUID) instanceof Player p ? p : null;
            if (hp != null && (!hp.isAlive() || hp.isCreative() || hp.isSpectator())) {
                hostilePlayerUUID = null;
                if (getTarget() instanceof Player) setTarget(null);
            } else if (hp != null && !isNonCombat()
                    && getTarget() != hp && tickCount % 10 == 0) {
                setTarget(hp); // reacquire after eating/retreat interruptions
            }
        }
        // leash: drop target too far from guard post (alarm responders may travel
        // beyond their post; while mopping up the leash extends to 64 blocks).
        // A hostile player is exempt: the squad chases the attacker off.
        LivingEntity t = getTarget();
        boolean alarmExempt = t != null && alarmLeashTicks > 0 && t.getUUID().equals(alarmTargetUUID);
        boolean hostileExempt = t instanceof Player hp2 && isHostileTo(hp2);
        double leash = pursuing ? PURSUIT_RADIUS : 48;
        BlockPos leashAnchor = isReinforcing() ? reinforcePos : getGuardPos();
        if (t != null && !alarmExempt && !hostileExempt && (getMode() == MODE_GUARD || getMode() == MODE_PATROL) && t.distanceToSqr(Vec3.atCenterOf(leashAnchor)) > leash * leash) setTarget(null);
        if (t != null && !hostileExempt && (t instanceof Player || t instanceof Villager || t instanceof VillagerSoldierEntity)) setTarget(null);
        t = getTarget();
        if (t != null && isReinforcing() && eatingTicks <= 0
                && tickCount % 20 == 0 && distanceTo(t) > 28) {
            Vec3 dir = t.position().subtract(position());
            Vec3 waypoint = position().add(dir.normalize().scale(20));
            if (isPassenger()) steerMountToward(waypoint, 0.34);
            else getNavigation().moveTo(waypoint.x, waypoint.y, waypoint.z, 1.25);
        }
        if (soldierClass == SoldierClass.KNIGHT) tickKnightSkills();
        if (hookCooldown > 0) hookCooldown--;
        if (hookShowTicks > 0 && --hookShowTicks == 0) syncEquipment();
        if (canUseHookRod()) tickHookRod();
        // barracks (v2.1): auto-bind to a nearby barracks; validate binding
        if (tickCount % 200 == 0 && (getMode() == MODE_GUARD || getMode() == MODE_PATROL)) {
            if (barracksPos != null && !hasValidBarracks()) barracksPos = null;
            if (barracksPos == null) {
                BlockPos best = null; double bestDist = 48 * 48;
                for (GlobalPos gp : BarracksBlockEntity.REGISTRY) {
                    if (!gp.dimension().equals(level().dimension())) continue;
                    double d = distanceToSqr(Vec3.atCenterOf(gp.pos()));
                    if (d < bestDist) { bestDist = d; best = gp.pos(); }
                }
                if (best != null) barracksPos = best;
            }
        }
        // night rest at the barracks: recover 1 HP every 2s (double the
        // usual slow recovery), only while no enemy is engaged
        if (!level().isDay() && getTarget() == null && hasValidBarracks()
                && distanceToSqr(Vec3.atCenterOf(barracksPos)) < 6 * 6
                && getHealth() < getMaxHealth() && tickCount % 40 == 0) {
            heal(1.0f);
            if (level() instanceof ServerLevel sl)
                sl.sendParticles(ParticleTypes.HEART, getX(), getY() + 2.0, getZ(), 2, 0.3, 0.2, 0.3, 0.02);
        }
        // cavalry remount / new horse
        if (soldierClass == SoldierClass.CAVALRY && !isPassenger()) {
            if (horseCooldown > 0) horseCooldown--;
            else {
                List<Horse> horses = level().getEntitiesOfClass(Horse.class, getBoundingBox().inflate(12),
                        h -> h.isTamed() && h.getPassengers().isEmpty());
                if (!horses.isEmpty()) { startRiding(horses.get(0), true); }
                else if (getTarget() == null) { spawnHorse(); horseCooldown = 600; }
            }
        }
    }

    private boolean canUseHookRod() {
        return soldierClass == SoldierClass.SOLDIER
                || soldierClass == SoldierClass.ELITE
                || soldierClass == SoldierClass.PATROL
                || soldierClass == SoldierClass.KNIGHT
                || soldierClass == SoldierClass.CAVALRY;
    }

    private int findHookRodSlot() {
        for (int i = 6; i < INV_SIZE; i++) {
            if (inventory.getItem(i).getItem() instanceof com.teo.villagersoldiers.item.HookRodItem) return i;
        }
        if (inventory.getItem(0).getItem() instanceof com.teo.villagersoldiers.item.HookRodItem) return 0;
        return -1;
    }

    private boolean isPriorityHookTarget(LivingEntity target) {
        if (target instanceof Player) return true;
        if (Math.abs(target.getY() - navMob().getY()) >= 1.5) return true;
        return target instanceof net.minecraft.world.entity.monster.AbstractSkeleton
                || target instanceof net.minecraft.world.entity.monster.Pillager
                || target instanceof net.minecraft.world.entity.monster.Witch
                || target instanceof Evoker
                || target instanceof net.minecraft.world.entity.monster.Phantom
                || target instanceof net.minecraft.world.entity.monster.Vex
                || target instanceof net.minecraft.world.entity.monster.Blaze
                || target instanceof net.minecraft.world.entity.monster.Ghast;
    }

    private void tickHookRod() {
        if (hookCooldown > 0 || eatingTicks > 0 || retreating || isBlocking()) return;
        if (findHookRodSlot() < 0) return;
        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) return;
        if (target instanceof net.minecraft.world.entity.monster.Creeper) return;
        if (HookProjectileEntity.isHeavyTarget(target)) return;
        if (HookProjectileEntity.isPullImmune(target)) return;
        if (target instanceof Player p && (p.isCreative() || p.isSpectator())) return;
        double dist = distanceTo(target);
        double minDist = isPriorityHookTarget(target) ? 5.0 : 6.0;
        if (dist < minDist || dist > 14.0 || !hasLineOfSight(target)) return;

        HookProjectileEntity hook = new HookProjectileEntity(level(), this);
        double sx = getX(), sy = getEyeY() - 0.15, sz = getZ();
        hook.setPos(sx, sy, sz);
        double dx = target.getX() - sx;
        double dy = target.getY(0.55) - sy;
        double dz = target.getZ() - sz;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        hook.shoot(dx, dy + horiz * 0.06, dz, 1.75f, 1.5f);
        level().addFreshEntity(hook);
        swing(InteractionHand.MAIN_HAND);
        level().playSound(null, blockPosition(), SoundEvents.FISHING_BOBBER_THROW,
                SoundSource.NEUTRAL, 0.9f, 0.9f);
        hookCooldown = 160; // 8s per soldier
        hookShowTicks = 12; // visibly hold hook rod for 0.6s
        syncEquipment();
    }

    /** Knight skills: war cry, charge dash, last stand. (Block counter is in hurt().) */
    private void tickKnightSkills() {
        if (warCryCooldown > 0) warCryCooldown--;
        if (chargeCooldown > 0) chargeCooldown--;
        if (chargeWindow > 0) chargeWindow--;
        if (counterCooldown > 0) counterCooldown--;
        LivingEntity target = getTarget();
        boolean engaged = target != null && target.isAlive() && target instanceof Enemy;
        // Last stand: below 30% HP gain Resistance II and never retreat
        if (getHealth() / getMaxHealth() < 0.30f) {
            retreating = false;
            retreatCooldownTicks = Math.max(retreatCooldownTicks, 100);
            addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 60, 1, false, true));
            if (tickCount % 10 == 0 && level() instanceof ServerLevel sl)
                sl.sendParticles(ParticleTypes.FLAME, getX(), getY() + 1.2, getZ(), 4, 0.3, 0.4, 0.3, 0.02);
        }
        // War cry: every 20s while engaged, buff nearby allies
        if (engaged && warCryCooldown <= 0) {
            warCryCooldown = 400;
            for (LivingEntity ally : level().getEntitiesOfClass(LivingEntity.class,
                    getBoundingBox().inflate(12),
                    e -> (e instanceof VillagerSoldierEntity || e instanceof Player) && e.isAlive())) {
                ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 200, 0));
                ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 0));
            }
            level().playSound(null, blockPosition(), SoundEvents.RAID_HORN.value(),
                    SoundSource.NEUTRAL, 2.0f, 1.4f);
            if (level() instanceof ServerLevel sl)
                sl.sendParticles(ParticleTypes.NOTE, getX(), getY() + 2.4, getZ(), 16, 0.5, 0.2, 0.5, 0.05);
        }
        // Charge: dash at a target 5-12 blocks away, next hit is empowered
        if (engaged && chargeCooldown <= 0 && eatingTicks <= 0) {
            double dist = distanceTo(target);
            if (dist >= 5 && dist <= 12 && hasLineOfSight(target)) {
                chargeCooldown = 240; // 12s
                chargeWindow = 30;
                Vec3 dir = target.position().subtract(position()).normalize().scale(1.15);
                setDeltaMovement(dir.x, 0.25, dir.z);
                hasImpulse = true;
                level().playSound(null, blockPosition(), SoundEvents.HORSE_GALLOP,
                        SoundSource.NEUTRAL, 0.8f, 1.2f);
            }
        }
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (!level().isClientSide && player instanceof ServerPlayer sp) {
            NetworkHooks.openScreen(sp, this, buf -> buf.writeVarInt(getId()));
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override public Component getDisplayName() {
        Component custom = getCustomName();
        if (custom != null) return custom;
        return Component.translatable("entity.villagersoldiers." + soldierClass.id)
                .append(Component.literal(" Lv." + getLevel()));
    }
    @Nullable @Override
    public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        return new SoldierMenu(id, inv, this);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("VSLevel", getLevel());
        tag.putInt("VSXp", getXp());
        tag.putInt("VSMode", getMode());
        BlockPos g = getGuardPos();
        tag.putInt("GuardX", g.getX()); tag.putInt("GuardY", g.getY()); tag.putInt("GuardZ", g.getZ());
        if (barracksPos != null) {
            tag.putInt("BarracksX", barracksPos.getX());
            tag.putInt("BarracksY", barracksPos.getY());
            tag.putInt("BarracksZ", barracksPos.getZ());
        }
        if (ownerUUID != null) tag.putUUID("Owner", ownerUUID);
        ListTag list = new ListTag();
        for (int i = 0; i < INV_SIZE; i++) {
            ItemStack s = inventory.getItem(i);
            if (!s.isEmpty()) { CompoundTag it = new CompoundTag(); it.putByte("Slot", (byte) i); s.save(it); list.add(it); }
        }
        tag.put("VSInventory", list);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (soldierClass == SoldierClass.MINER) { setInvisible(false); setInvulnerable(false); setCustomNameVisible(true); removeEffect(MobEffects.INVISIBILITY); minerState = 0; }
        entityData.set(DATA_LEVEL, Math.max(1, tag.getInt("VSLevel")));
        entityData.set(DATA_XP, tag.getInt("VSXp"));
        if (tag.contains("VSMode")) entityData.set(DATA_MODE, tag.getInt("VSMode"));
        guardPos = tag.contains("GuardX")
                ? new BlockPos(tag.getInt("GuardX"), tag.getInt("GuardY"), tag.getInt("GuardZ"))
                : blockPosition();
        if (tag.hasUUID("Owner")) ownerUUID = tag.getUUID("Owner");
        barracksPos = tag.contains("BarracksX")
                ? new BlockPos(tag.getInt("BarracksX"), tag.getInt("BarracksY"), tag.getInt("BarracksZ"))
                : null;
        ListTag list = tag.getList("VSInventory", 10);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag it = list.getCompound(i);
            inventory.setItem(it.getByte("Slot") & 255, ItemStack.of(it));
        }
        applyLevelStats();
        // /summon with NBT skips finalizeSpawn; no saved inventory means keep default equipment
        if (!tag.contains("VSInventory") && inventory.isEmpty()) equipDefault();
        else syncEquipment();
        updateName();
    }

    @Override public boolean removeWhenFarAway(double dist) { return false; }
    @Override public SoundSource getSoundSource() { return SoundSource.NEUTRAL; }

    @Override
    protected void hurtArmor(DamageSource source, float damage) {
        if (level().isClientSide || damage <= 0.0f) return;
        int dmg = Math.max(1, (int) (damage / 4.0f));
        EquipmentSlot[] slots = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
        boolean changed = false;
        for (int i = 0; i < slots.length; i++) {
            int invSlot = i + 1;
            ItemStack stack = inventory.getItem(invSlot);
            if (!(stack.getItem() instanceof ArmorItem) || !stack.isDamageableItem()) continue;
            if (source.is(DamageTypeTags.IS_FIRE) && stack.getItem().isFireResistant()) continue;
            int beforeDamage = stack.getDamageValue();
            int beforeCount = stack.getCount();
            EquipmentSlot slot = slots[i];
            stack.hurtAndBreak(dmg, this, e -> e.broadcastBreakEvent(slot));
            if (stack.isEmpty()) inventory.setItem(invSlot, ItemStack.EMPTY);
            if (stack.isEmpty() || stack.getCount() != beforeCount || stack.getDamageValue() != beforeDamage) {
                changed = true;
            }
        }
        if (changed) syncEquipment();
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean wasBlocking = isBlocking();
        boolean result = super.hurt(source, amount);
        if (result && !level().isClientSide && source.getEntity() instanceof LivingEntity attacker) {
            if (amount > 0) lastHurtTick = tickCount;
            ignoredTargets.remove(attacker.getUUID());
            pathReachCache.remove(attacker.getUUID());
            if (!isNonCombat() && attacker instanceof Enemy) {
                pursuitTicks = PURSUIT_TICKS;
                lastEnemyPos = attacker.position();
            }
        }
        if (wasBlocking && !level().isClientSide) {
            ItemStack shield = getOffhandItem();
            if (shield.is(Items.SHIELD)) {
                shield.hurtAndBreak(1 + (int) amount, this, e -> e.broadcastBreakEvent(EquipmentSlot.OFFHAND));
                if (shield.isEmpty()) inventory.setItem(5, ItemStack.EMPTY);
                syncEquipment();
            }
            // Knight block counter: a successful block answers with an immediate strike
            if (soldierClass == SoldierClass.KNIGHT && counterCooldown <= 0
                    && source.getEntity() instanceof LivingEntity attacker
                    && attacker instanceof Enemy && distanceTo(attacker) < 4.0) {
                counterCooldown = 60;
                swing(InteractionHand.MAIN_HAND);
                attacker.hurt(damageSources().mobAttack(this), 7.0f);
                Vec3 dir = attacker.position().subtract(position());
                if (dir.lengthSqr() > 0.01) { dir = dir.normalize().scale(0.8); attacker.push(dir.x, 0.35, dir.z); }
                if (level() instanceof ServerLevel sl)
                    sl.sendParticles(ParticleTypes.CRIT, attacker.getX(), attacker.getY() + 1.0,
                            attacker.getZ(), 10, 0.3, 0.3, 0.3, 0.15);
            }
            // axe disables shield (vanilla-style shield cooldown)
            if (source.getEntity() instanceof LivingEntity attacker
                    && attacker.getMainHandItem().getItem() instanceof net.minecraft.world.item.AxeItem) {
                stopUsingItem();
                shieldCooldown = 100;
                level().playSound(null, blockPosition(), SoundEvents.SHIELD_BREAK, SoundSource.NEUTRAL, 0.8f, 0.8f);
            }
        }
        return result;
    }

    private boolean isTargetIgnored(LivingEntity target) {
        if (target == null || ignoredTargets.isEmpty()) return false;
        Long until = ignoredTargets.get(target.getUUID());
        if (until == null) return false;
        if (level().getGameTime() >= until) {
            ignoredTargets.remove(target.getUUID());
            return false;
        }
        return true;
    }

    private void ignoreTarget(UUID uuid, long durationTicks) {
        long now = level().getGameTime();
        if (ignoredTargets.size() > 32) {
            ignoredTargets.entrySet().removeIf(en -> now >= en.getValue());
        }
        ignoredTargets.put(uuid, now + durationTicks);
    }

    private boolean canPathToTarget(LivingEntity target) {
        long now = level().getGameTime();
        long[] cached = pathReachCache.get(target.getUUID());
        if (cached != null && now - cached[0] < 40L) {
            return cached[1] != 0L;
        }
        if (pathReachCache.size() > 64) {
            pathReachCache.entrySet().removeIf(en -> now - en.getValue()[0] >= 40L);
        }
        Path p = navMob().getNavigation().createPath(target, 2);
        boolean ok = false;
        if (p != null && p.canReach()) {
            net.minecraft.world.level.pathfinder.Node end = p.getEndNode();
            ok = end != null && Math.abs(end.y - target.getBlockY()) <= 1;
        }
        pathReachCache.put(target.getUUID(), new long[]{now, ok ? 1L : 0L});
        return ok;
    }

    /**
     * Whether an enemy can actually be engaged (visible/shootable, or reachable
     * via a walkable path to its elevation). Stops surface soldiers from locking
     * onto cave monsters under the village and bunching/spinning above them.
     */
    private boolean isReachableThreat(LivingEntity e) {
        if (e == null || !e.isAlive()) return false;
        if (hasLineOfSight(e) || canShootTarget(e)) return true;
        double selfY = navMob().getY();
        double absDy = Math.abs(e.getY() - selfY);
        if (absDy > 12.0) return false;
        // Vertically separated with no line of sight (underground cave, cellar,
        // high ledge/roof): require a walkable path to the target's elevation.
        if (absDy >= 2.0) {
            return canPathToTarget(e);
        }
        // Same elevation with no LoS: if under solid cover (e.g. sealed hillside
        // cave) within pathing range, verify a path exists (village houses with
        // wooden doors pass because GroundPathNavigation can open doors).
        if (distanceToSqr(e) <= 28.0 * 28.0 && !level().canSeeSky(e.blockPosition().above())) {
            return canPathToTarget(e);
        }
        return true;
    }

    private boolean isTargetableEnemy(LivingEntity e) {
        if (!(e instanceof Enemy) || !e.isAlive() || e instanceof VillagerSoldierEntity) return false;
        if (isTargetIgnored(e)) return false;
        if (isPurifiable(e) && priestNearby(e)) return false;
        return isReachableThreat(e);
    }

    private boolean canBroadcastAlarm(LivingEntity enemy) {
        if (enemy == null || !enemy.isAlive()) return false;
        if (hasLineOfSight(enemy) || canShootTarget(enemy)) return true;
        return Math.abs(enemy.getY() - navMob().getY()) < 2.5
                && distanceToSqr(enemy) <= 12.0 * 12.0
                && canPathToTarget(enemy);
    }

    /**
     * Alarm linkage: when this soldier engages an enemy, guard/patrol allies
     * within 48 blocks switch to the same target and come to help. A 10s
     * cooldown (also applied to responders, so alarms don't chain-relay
     * across the map) prevents horn spam.
     */
    private void broadcastAlarm(LivingEntity enemy) {
        alarmCooldown = 200;
        List<VillagerSoldierEntity> allies = level().getEntitiesOfClass(VillagerSoldierEntity.class,
                getBoundingBox().inflate(48),
                a -> a != this && a.isAlive() && !a.isNonCombat()
                        && (a.getMode() == MODE_GUARD || a.getMode() == MODE_PATROL));
        int responders = 0;
        for (VillagerSoldierEntity ally : allies) {
            LivingEntity current = ally.getTarget();
            if (current != null && current.isAlive() && current != enemy) continue; // already busy elsewhere
            ally.receiveAlarm(enemy);
            if (ally.getTarget() == enemy) responders++;
        }
        if (level() instanceof ServerLevel sl) {
            sl.playSound(null, blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.NEUTRAL, 2.5f, 1.0f);
            sl.sendParticles(ParticleTypes.NOTE, getX(), getY() + 2.3, getZ(), 12, 0.4, 0.2, 0.4, 0.05);
            sl.sendParticles(ParticleTypes.ANGRY_VILLAGER, getX(), getY() + 2.0, getZ(), 6, 0.3, 0.2, 0.3, 0.02);
        }
        if (responders > 0 && level() instanceof ServerLevel sl) {
            for (VillagerSoldierEntity ally : allies) {
                if (ally.getTarget() == enemy)
                    sl.sendParticles(ParticleTypes.NOTE, ally.getX(), ally.getY() + 2.3, ally.getZ(), 4, 0.3, 0.2, 0.3, 0.05);
            }
        }
    }

    public void receiveAlarm(LivingEntity enemy) {
        if (enemy == null || !enemy.isAlive() || isTargetIgnored(enemy)) return; // unreachable for me
        if (isPurifiable(enemy) && priestNearby(enemy)) return;
        boolean elevatedRanged = isRangedWallDefender() && isElevatedGuardPost();
        if (elevatedRanged && !canShootTarget(enemy) && distanceToSqr(enemy) > 34.0 * 34.0) return;
        if (distanceToSqr(enemy) <= 28.0 * 28.0) {
            if (!isReachableThreat(enemy)) return;
        } else {
            double absDy = Math.abs(enemy.getY() - navMob().getY());
            if (absDy > 12.0 && !canShootTarget(enemy)) return;
            if (absDy >= 2.5 && !hasLineOfSight(enemy) && !canShootTarget(enemy)
                    && !level().canSeeSky(enemy.blockPosition().above())) return;
        }
        setTarget(enemy);
        alarmTargetUUID = enemy.getUUID();
        alarmLeashTicks = elevatedRanged ? 0 : 600; // wall archers stay on post instead of chasing out
        alarmCooldown = 200;   // responders don't relay the alarm further
    }

    /** The mob whose navigation actually moves us (the horse when mounted). */
    private Mob navMob() {
        return getVehicle() instanceof Mob m ? m : this;
    }

    /**
     * Manually steer the mount toward a point. A ridden horse ignores its own
     * navigation (travel is driven by the controlling passenger's input, which
     * a mob rider never provides), so we displace it directly.
     */
    private void steerMountToward(Vec3 dest, double blocksPerTick) {
        if (!(getVehicle() instanceof Mob mount)) return;
        Vec3 to = dest.subtract(mount.position());
        double horiz = Math.sqrt(to.x * to.x + to.z * to.z);
        if (horiz < 0.05) return;
        double step = Math.min(blocksPerTick, horiz);
        Vec3 delta = new Vec3(to.x / horiz * step, 0, to.z / horiz * step);
        float yaw = (float) (Math.atan2(-delta.x, delta.z) * 180.0 / Math.PI);
        mount.setYRot(yaw);
        mount.yBodyRot = yaw;
        mount.yHeadRot = yaw;
        setYRot(yaw);
        mount.move(net.minecraft.world.entity.MoverType.SELF, delta);
        mount.setDeltaMovement(delta.x, mount.getDeltaMovement().y, delta.z);
    }

    // ---------- Goals ----------
    class CavalryChargeGoal extends Goal {
        private int attackCooldown = 0;
        private int repath = 0;
        CavalryChargeGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean canUse() {
            LivingEntity t = getTarget();
            return t != null && t.isAlive() && eatingTicks <= 0;
        }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void stop() { navMob().getNavigation().stop(); }
        @Override public void tick() {
            LivingEntity t = getTarget();
            if (t == null) return;
            getLookControl().setLookAt(t, 30f, 30f);
            double distSqr = distanceToSqr(t);
            if (isPassenger()) {
                if (distSqr > 2.2 * 2.2) steerMountToward(t.position(), 0.34); // gallop
            } else if (--repath <= 0) {
                repath = 10;
                getNavigation().moveTo(t, 1.3);
            }
            if (attackCooldown > 0) attackCooldown--;
            // generous reach: rider sits above the horse, target is on the ground
            if (distSqr < 3.2 * 3.2 && attackCooldown <= 0) {
                swing(InteractionHand.MAIN_HAND);
                doHurtTarget(t);
                attackCooldown = 20;
            }
        }
    }

    class ShieldBlockGoal extends Goal {
        private int blockTicks = 0;
        ShieldBlockGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        private boolean arrowIncoming() {
            for (Arrow a : level().getEntitiesOfClass(Arrow.class, getBoundingBox().inflate(10))) {
                if (a.getOwner() == VillagerSoldierEntity.this) continue;
                Vec3 toMe = position().add(0, 1, 0).subtract(a.position()).normalize();
                if (a.getDeltaMovement().length() > 0.3 && a.getDeltaMovement().normalize().dot(toMe) > 0.85) return true;
            }
            return false;
        }
        private int nearbyEnemies() {
            return level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(5),
                    e -> e instanceof Enemy && e.isAlive()).size();
        }
        @Override public boolean canUse() {
            if (shieldCooldown > 0 || attackWindow > 0 || eatingTicks > 0) return false;
            if (soldierClass == SoldierClass.CAVALRY && isPassenger()) return false; // charge, don't turtle on horseback
            if (!getOffhandItem().is(Items.SHIELD)) return false;
            LivingEntity t = getTarget();
            if (arrowIncoming()) return true;
            if (t == null || !t.isAlive()) return false;
            double d = distanceTo(t);
            // block briefly when enemy in striking range, or surrounded; counterattack often
            return (d < 4.5 && random.nextFloat() < 0.5f) || nearbyEnemies() >= 4;
        }
        @Override public boolean canContinueToUse() {
            return blockTicks > 0 && getOffhandItem().is(Items.SHIELD) && shieldCooldown <= 0;
        }
        @Override public void start() {
            blockTicks = 12 + random.nextInt(9); // 0.6-1.0s block
            startUsingItem(InteractionHand.OFF_HAND);
            getNavigation().stop();
        }
        @Override public void stop() {
            stopUsingItem();
            attackWindow = 50; // drop shield and counterattack for 2.5s
        }
        @Override public void tick() {
            blockTicks--;
            LivingEntity t = getTarget();
            if (t != null) getLookControl().setLookAt(t, 30f, 30f);
            if (!isUsingItem()) startUsingItem(InteractionHand.OFF_HAND);
        }
    }

    private static boolean isCombatFood(ItemStack stack) {
        return stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    private boolean hasCombatFood() {
        for (int i = 6; i < INV_SIZE; i++) {
            if (isCombatFood(inventory.getItem(i))) return true;
        }
        return false;
    }

    /** Auto-eat: golden apples may be eaten in combat below 30% HP; ordinary food is only eaten below 50% HP once outOfCombat(). */
    class EatFoodGoal extends Goal {
        EatFoodGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean requiresUpdateEveryTick() { return true; }
        private int findFood(boolean golden) {
            for (int i = 6; i < INV_SIZE; i++) {
                ItemStack s = inventory.getItem(i);
                if (s.isEmpty() || !s.isEdible() || s.is(Items.ROTTEN_FLESH)) continue;
                if (isCombatFood(s) == golden) return i;
            }
            return -1;
        }
        @Override public boolean canUse() {
            float ratio = getHealth() / getMaxHealth();
            if (ratio < 0.30f) {
                int goldenSlot = findFood(true);
                if (goldenSlot >= 0) {
                    eatingSlot = goldenSlot;
                    return true;
                }
            }
            if (ratio < 0.50f && outOfCombat()) {
                int normalSlot = findFood(false);
                if (normalSlot >= 0) {
                    eatingSlot = normalSlot;
                    return true;
                }
            }
            return false;
        }
        @Override public boolean canContinueToUse() {
            if (eatingTicks <= 0 || eatingSlot < 6 || eatingSlot >= INV_SIZE) return false;
            ItemStack s = inventory.getItem(eatingSlot);
            if (s.isEmpty() || !s.isEdible() || s.is(Items.ROTTEN_FLESH)) return false;
            if (!isCombatFood(s) && !outOfCombat()) return false;
            return true;
        }
        @Override public void start() {
            eatingTicks = 32;
            getNavigation().stop();
            syncEquipment();
        }
        @Override public void stop() {
            eatingTicks = 0;
            eatingSlot = -1;
            syncEquipment();
        }
        @Override public void tick() {
            if (eatingSlot < 6 || eatingSlot >= INV_SIZE) { eatingTicks = 0; return; }
            ItemStack s = inventory.getItem(eatingSlot);
            if (s.isEmpty() || !s.isEdible() || s.is(Items.ROTTEN_FLESH)) { eatingTicks = 0; return; }
            if (!isCombatFood(s) && !outOfCombat()) { eatingTicks = 0; return; }
            if (!ItemStack.isSameItemSameTags(getMainHandItem(), s)) {
                setItemSlot(EquipmentSlot.MAINHAND, s.copyWithCount(1));
            }
            if (eatingTicks % 8 == 0) {
                level().playSound(null, blockPosition(), SoundEvents.GENERIC_EAT, SoundSource.NEUTRAL, 0.7f, 1.0f);
            }
            if (--eatingTicks <= 0) {
                int slot = eatingSlot;
                eatingTicks = 0;
                eatingSlot = -1;
                ItemStack eaten = inventory.removeItem(slot, 1);
                if (inventory.getItem(slot).isEmpty()) inventory.setItem(slot, ItemStack.EMPTY);
                if (!eaten.isEmpty() && eaten.isEdible()) {
                    FoodProperties food = eaten.getFoodProperties(VillagerSoldierEntity.this);
                    if (eaten.is(Items.ENCHANTED_GOLDEN_APPLE)) {
                        addEffect(new MobEffectInstance(MobEffects.REGENERATION, 400, 1));
                        addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 2400, 3));
                        addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 6000, 0));
                        addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 6000, 0));
                    } else if (eaten.is(Items.GOLDEN_APPLE)) {
                        addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 1));
                        addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 2400, 0));
                    }
                    if (food != null) heal(food.getNutrition());
                    level().playSound(null, blockPosition(), SoundEvents.PLAYER_BURP, SoundSource.NEUTRAL, 0.5f, 1.0f);
                }
                syncEquipment();
            }
        }
    }

    class HealAlliesGoal extends Goal {
        @Override public boolean canUse() { return healCooldown <= 0; }
        @Override public void tick() {
            if (healCooldown > 0) return;
            AABB box = getBoundingBox().inflate(12);
            List<LivingEntity> allies = level().getEntitiesOfClass(LivingEntity.class, box,
                    e -> (e instanceof VillagerSoldierEntity || e instanceof Player || e instanceof Villager)
                            && !(e instanceof Player hp && isHostileTo(hp))
                            && e.isAlive() && e.getHealth() < e.getMaxHealth());
            if (allies.isEmpty()) { healCooldown = 20; return; }
            allies.sort((a, b) -> Float.compare(a.getHealth() / a.getMaxHealth(), b.getHealth() / b.getMaxHealth()));
            LivingEntity target = allies.get(0);
            float amount = (float) Math.min(healAmount(), target.getMaxHealth() - target.getHealth());
            target.heal(amount);
            getLookControl().setLookAt(target);
            if (level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.HEART, target.getX(), target.getY() + 1.8, target.getZ(), 5, 0.3, 0.3, 0.3, 0.05);
                // Healer staff (v2.7): golden sparkles around staff + ally
                if (getMainHandItem().is(com.teo.villagersoldiers.VillagerSoldiers.HEALER_STAFF.get())) {
                    sl.sendParticles(ParticleTypes.END_ROD, getX(), getY() + 1.6, getZ(), 12, 0.35, 0.45, 0.35, 0.03);
                    sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, target.getX(), target.getY() + 1.2, target.getZ(), 8, 0.4, 0.6, 0.4, 0.02);
                    level().playSound(null, blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.NEUTRAL, 0.7f, 1.3f);
                }
            }
            level().playSound(null, target.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.NEUTRAL, 0.5f, 1.4f);
            castingTicks = 24;
            addXp(Math.max(1, Math.round(amount * 2)));
            healCooldown = 60; // 3s, single-target only (lowest HP ratio ally)
        }
    }

    /**
     * Priest AoE heal (v3.0.0): every 4s, ALL injured allies (soldiers,
     * villagers, non-hostile players, and the priest himself) within
     * 16 blocks heal 2 HP; wearing the full Goddess's Blessing set
     * extends the radius to 20. Runs from tick() so the aura keeps
     * pulsing while the priest kites or casts spears. When nobody is
     * injured it re-checks every 0.5s, so the first injury is answered
     * quickly and the 4s cadence runs from that pulse.
     */



        // ---- Miner + Farmer (v3.1.0): non-combat workers ----
    private final java.util.List<ItemStack> workerCarrying = new java.util.ArrayList<>();
    private int minerState = 0; // 0 idle/rest, 1 to anchor, 2 underground, 3 return+deposit
    private int minerTimer = 200; // first trip soon after spawn, then rest 1200
    private BlockPos minerAnchor = null;
    private BlockPos workerCratePos = null;
    private BlockPos farmerTarget = null;
    private int farmerWheat = 0;

    private SupplyCrateBlockEntity nearestWorkerCrate(ServerLevel sl, double radius) {
        return nearestWorkerCrateFor(sl, radius, null);
    }
    private SupplyCrateBlockEntity nearestWorkerCrateFor(ServerLevel sl, double radius, java.util.List<ItemStack> carrying) {
        SupplyCrateBlockEntity crate = null; double best = radius * radius;
        for (GlobalPos gp : SupplyCrateBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            double d = distanceToSqr(Vec3.atCenterOf(gp.pos()));
            if (d < best && sl.hasChunkAt(gp.pos()) && sl.getBlockEntity(gp.pos()) instanceof SupplyCrateBlockEntity c) {
                if (carrying != null && !carrying.isEmpty() && !canCrateAcceptAny(c, carrying)) continue;
                best = d; crate = c; workerCratePos = gp.pos();
            }
        }
        return crate;
    }
    private static boolean canCrateAcceptAny(SupplyCrateBlockEntity crate, java.util.List<ItemStack> goodsList) {
        for (ItemStack goods : goodsList) {
            if (goods.isEmpty()) continue;
            for (int i = 0; i < crate.getContainerSize(); i++) {
                ItemStack slot = crate.getItem(i);
                if (slot.isEmpty()) return true;
                if (ItemStack.isSameItemSameTags(slot, goods) && slot.getCount() < slot.getMaxStackSize()) return true;
            }
        }
        return false;
    }
    private static boolean canCrateAcceptFull(SupplyCrateBlockEntity crate, ItemStack stack) {
        if (stack.isEmpty()) return true;
        int remaining = stack.getCount();
        for (int i = 0; i < crate.getContainerSize() && remaining > 0; i++) {
            ItemStack slot = crate.getItem(i);
            if (slot.isEmpty()) remaining -= stack.getMaxStackSize();
            else if (ItemStack.isSameItemSameTags(slot, stack) && slot.getCount() < slot.getMaxStackSize())
                remaining -= (slot.getMaxStackSize() - slot.getCount());
        }
        return remaining <= 0;
    }
    private boolean workerDanger() {
        return !level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(10),
                e -> e.isAlive() && e instanceof Enemy && !(e instanceof VillagerSoldierEntity)
                        && isReachableThreat(e)).isEmpty();
    }
    /** Insert into crate, return true if fully stored. */
    private boolean insertWorkerGoods(SupplyCrateBlockEntity crate, ItemStack goods) {
        int before = goods.getCount();
        for (int i = 0; i < crate.getContainerSize() && !goods.isEmpty(); i++) {
            ItemStack slot = crate.getItem(i);
            if (!slot.isEmpty() && ItemStack.isSameItemSameTags(slot, goods) && slot.getCount() < slot.getMaxStackSize()) {
                int add = Math.min(goods.getCount(), slot.getMaxStackSize() - slot.getCount());
                slot.grow(add); goods.shrink(add);
            }
        }
        for (int i = 0; i < crate.getContainerSize() && !goods.isEmpty(); i++)
            if (crate.getItem(i).isEmpty()) { crate.setItem(i, goods.copy()); goods.setCount(0); }
        if (goods.getCount() != before) crate.setChanged();
        return goods.isEmpty();
    }
    private boolean depositWorkerCarrying(ServerLevel sl) {
        SupplyCrateBlockEntity crate = nearestWorkerCrateFor(sl, 32, workerCarrying);
        if (crate == null || workerCratePos == null) return false;
        if (distanceToSqr(Vec3.atCenterOf(workerCratePos)) > 9) {
            navigateToBlock(workerCratePos, 1.0);
            return false;
        }
        getNavigation().stop();
        workerCarrying.removeIf(g -> insertWorkerGoods(crate, g));
        return workerCarrying.isEmpty();
    }

    /** Semi-simulated miner: NEVER breaks blocks. Daytime walks to a mine
     *  anchor (exposed stone/cobble nearby, else supply crate/barracks/guard
     *  post), "descends" invisible+invulnerable for 45s, emerges with raw
     *  iron/coal/cobblestone and deposits into the supply crate. Night or
     *  danger before descending cancels; night underground ends the trip
     *  early with partial loot. */
    private void tickMiner() {
        if (!(level() instanceof ServerLevel sl)) return;
        if (minerState == 2) { // underground: pinned, hidden, untouchable
            getNavigation().stop(); setTarget(null); setDeltaMovement(0, 0, 0);
            if (minerAnchor != null) setPos(minerAnchor.getX() + 0.5, minerAnchor.getY(), minerAnchor.getZ() + 0.5);
            if (!level().isDay()) minerTimer = Math.min(minerTimer, 1); // night: come up now
            if (--minerTimer <= 0) {
                setInvisible(false); setInvulnerable(false); setCustomNameVisible(true);
                int scale = level().isDay() ? 1 : 0; // partial loot if night cut it short
                workerCarrying.add(new ItemStack(Items.RAW_IRON, 2 + random.nextInt(3) + scale));
                workerCarrying.add(new ItemStack(Items.COAL, 3 + random.nextInt(4)));
                workerCarrying.add(new ItemStack(Items.COBBLESTONE, 8 + random.nextInt(9)));
                minerState = 3;
                sl.sendParticles(ParticleTypes.POOF, getX(), getY() + 0.5, getZ(), 14, 0.4, 0.4, 0.4, 0.02);
                level().playSound(null, blockPosition(), SoundEvents.GRAVEL_BREAK, SoundSource.NEUTRAL, 0.8f, 0.9f);
            }
            return;
        }
        if (tickCount % 20 != 0) return;
        if (minerState == 3) {
            if (depositWorkerCarrying(sl)) { minerState = 0; minerTimer = 1200; addXp(5); }
            return;
        }
        if (!level().isDay() || workerDanger()) { minerState = 0; return; } // FleeGoal / night rest
        if (minerState == 0) {
            if (minerTimer > 0) { minerTimer -= 20; return; }
            if (nearestWorkerCrate(sl, 32) == null) return; // nowhere to deposit: stay home
            minerAnchor = findMineAnchor(sl);
            minerState = 1;
        }
        if (minerState == 1 && minerAnchor != null) {
            if (distanceToSqr(Vec3.atCenterOf(minerAnchor)) > 4) {
                getNavigation().moveTo(minerAnchor.getX() + 0.5, minerAnchor.getY(), minerAnchor.getZ() + 0.5, 1.0);
                return;
            }
            getNavigation().stop(); swing(InteractionHand.MAIN_HAND);
            setInvisible(true); setInvulnerable(true); setCustomNameVisible(false);
            addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 940, 0, false, false));
            minerTimer = 900; minerState = 2; // 45 seconds underground
            sl.sendParticles(ParticleTypes.POOF, getX(), getY() + 0.5, getZ(), 14, 0.4, 0.4, 0.4, 0.02);
            level().playSound(null, blockPosition(), SoundEvents.GRAVEL_BREAK, SoundSource.NEUTRAL, 0.8f, 0.7f);
        }
    }
    private BlockPos findMineAnchor(ServerLevel sl) {
        BlockPos origin = blockPosition(); BlockPos best = null; double bestD = 24 * 24;
        for (BlockPos p : BlockPos.betweenClosed(origin.offset(-24, -3, -24), origin.offset(24, 3, 24))) {
            var st = sl.getBlockState(p);
            boolean rock = st.is(net.minecraft.world.level.block.Blocks.STONE)
                    || st.is(net.minecraft.world.level.block.Blocks.COBBLESTONE)
                    || st.is(net.minecraft.world.level.block.Blocks.DEEPSLATE)
                    || st.is(net.minecraft.world.level.block.Blocks.ANDESITE)
                    || st.is(net.minecraft.world.level.block.Blocks.GRANITE)
                    || st.is(net.minecraft.world.level.block.Blocks.DIORITE);
            if (!rock || !sl.getBlockState(p.above()).isAir()) continue;
            double d = distanceToSqr(Vec3.atCenterOf(p));
            if (d < bestD) { bestD = d; best = p.above().immutable(); }
        }
        if (best != null) return best;
        if (workerCratePos != null) return workerCratePos;
        if (hasValidBarracks()) return barracksPos;
        return getGuardPos();
    }

    /** Farmer: harvests mature wheat/carrots/potatoes/beetroot within 24
     *  blocks, replants in place (age reset, farmland untouched), 3 wheat
     *  becomes 1 bread, produce goes to the supply crate. No farmland =
     *  no harvest (no free bread). */
    private void tickFarmer() {
        if (tickCount % 20 != 0 || !(level() instanceof ServerLevel sl)) return;
        if (!workerCarrying.isEmpty()) { depositWorkerCarrying(sl); return; }
        if (!level().isDay() || workerDanger()) { farmerTarget = null; return; }
        if (farmerTarget == null || !isMatureCrop(sl, farmerTarget)) farmerTarget = findMatureCrop(sl);
        if (farmerTarget == null) return;
        if (distanceToSqr(Vec3.atCenterOf(farmerTarget)) > 6.25) {
            getNavigation().moveTo(farmerTarget.getX() + 0.5, farmerTarget.getY(), farmerTarget.getZ() + 0.5, 1.0);
            return;
        }
        getNavigation().stop(); swing(InteractionHand.MAIN_HAND);
        var state = sl.getBlockState(farmerTarget);
        if (state.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop) {
            if (state.is(net.minecraft.world.level.block.Blocks.WHEAT)) {
                farmerWheat += 1;
                if (farmerWheat >= 3) { farmerWheat -= 3; workerCarrying.add(new ItemStack(Items.BREAD)); }
                else workerCarrying.add(new ItemStack(Items.WHEAT_SEEDS)); // surplus seed to crate
            } else if (state.is(net.minecraft.world.level.block.Blocks.CARROTS)) {
                workerCarrying.add(new ItemStack(Items.CARROT, 2 + random.nextInt(2)));
            } else if (state.is(net.minecraft.world.level.block.Blocks.POTATOES)) {
                workerCarrying.add(new ItemStack(Items.POTATO, 2 + random.nextInt(2)));
            } else if (state.is(net.minecraft.world.level.block.Blocks.BEETROOTS)) {
                workerCarrying.add(new ItemStack(Items.BEETROOT));
            }
            sl.setBlock(farmerTarget, crop.getStateForAge(0), 3); // replant same crop
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, farmerTarget.getX() + 0.5,
                    farmerTarget.getY() + 0.6, farmerTarget.getZ() + 0.5, 6, 0.3, 0.3, 0.3, 0.02);
            level().playSound(null, farmerTarget, SoundEvents.CROP_BREAK, SoundSource.NEUTRAL, 0.7f, 1.0f);
            addXp(1);
        }
        farmerTarget = null;
    }
    private boolean isMatureCrop(ServerLevel sl, BlockPos p) {
        var state = sl.getBlockState(p);
        return state.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop && crop.isMaxAge(state);
    }
    private BlockPos findMatureCrop(ServerLevel sl) {
        BlockPos origin = blockPosition(); BlockPos best = null; double bestD = 24 * 24;
        for (BlockPos p : BlockPos.betweenClosed(origin.offset(-24, -3, -24), origin.offset(24, 3, 24))) {
            if (!isMatureCrop(sl, p)) continue;
            double d = distanceToSqr(Vec3.atCenterOf(p));
            if (d < bestD) { bestD = d; best = p.immutable(); }
        }
        return best;
    }

    private int craftsmanProdCooldown = 200; // first production soon after spawn (testable), then 6000
    private int craftsmanCycle = 0;
    /** Craftsman (v3.0.1): repair wall/cheval/tank like mason; daytime
     *  production rotation into nearest supply crate within 32 blocks:
     *  arrows x16, iron armor pieces, iron sword, bow, shield (6000 ticks). */
    private void tickCraftsman() {
        if (tickCount % 20 != 0) return;
        if (!(level() instanceof ServerLevel sl)) return;
        boolean danger = !level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(8),
                e -> e.isAlive() && e instanceof Enemy && !(e instanceof VillagerSoldierEntity)).isEmpty();
        if (danger) return; // FleeGoal handles escape
        // tank repair first
        var tanks = level().getEntitiesOfClass(TankEntity.class, getBoundingBox().inflate(24),
                e -> e.isAlive() && e.getHealth() < e.getMaxHealth());
        if (!tanks.isEmpty()) {
            TankEntity tank = tanks.get(0);
            if (distanceTo(tank) > 3.5) { getNavigation().moveTo(tank, 1.0); return; }
            getNavigation().stop(); swing(InteractionHand.MAIN_HAND); tank.heal(8);
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, tank.getX(), tank.getY() + 1.2, tank.getZ(), 4, 0.4, 0.3, 0.4, 0.02);
            return;
        }
        BlockPos work = com.teo.villagersoldiers.block.DefenseWorks.mostDamaged(sl, position(), 24);
        if (work != null) {
            Vec3 center = Vec3.atCenterOf(work);
            if (position().distanceTo(center) > 3.0) { getNavigation().moveTo(center.x, work.getY(), center.z, 1.0); return; }
            getNavigation().stop(); swing(InteractionHand.MAIN_HAND);
            if (com.teo.villagersoldiers.block.DefenseWorks.repair(sl, work, 8) > 0) {
                sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, center.x, center.y + 0.6, center.z, 4, 0.3, 0.3, 0.3, 0.02);
                level().playSound(null, work, SoundEvents.ANVIL_USE, SoundSource.NEUTRAL, 0.25f, 1.4f);
                addXp(1);
            }
            return;
        }
        // production
        if (craftsmanProdCooldown > 0) { craftsmanProdCooldown -= 20; return; }
        if (!level().isDay()) return;
        record CrateDist(SupplyCrateBlockEntity crate, double distSqr) {}
        java.util.List<CrateDist> crates = new java.util.ArrayList<>();
        for (GlobalPos gp : SupplyCrateBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            double d = distanceToSqr(Vec3.atCenterOf(gp.pos()));
            if (d <= 32.0 * 32.0 && sl.hasChunkAt(gp.pos())
                    && sl.getBlockEntity(gp.pos()) instanceof SupplyCrateBlockEntity c) {
                crates.add(new CrateDist(c, d));
            }
        }
        if (crates.isEmpty()) return;
        crates.sort(java.util.Comparator.comparingDouble(CrateDist::distSqr));
        ItemStack[] rotation = {new ItemStack(Items.ARROW, 16), new ItemStack(Items.IRON_HELMET),
                new ItemStack(Items.IRON_CHESTPLATE), new ItemStack(Items.IRON_LEGGINGS),
                new ItemStack(Items.IRON_BOOTS), new ItemStack(Items.IRON_SWORD),
                new ItemStack(Items.BOW), new ItemStack(Items.SHIELD), new ItemStack(Items.ARROW, 16)};
        for (int step = 0; step < rotation.length; step++) {
            ItemStack goods = rotation[Math.floorMod(craftsmanCycle + step, rotation.length)].copy();
            for (CrateDist cd : crates) {
                if (cd.crate.canAcceptProducedItem(goods) && canCrateAcceptFull(cd.crate, goods)) {
                    insertWorkerGoods(cd.crate, goods);
                    craftsmanCycle += step + 1;
                    craftsmanProdCooldown = 6000;
                    addXp(5);
                    swing(InteractionHand.MAIN_HAND);
                    sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.8, getZ(), 6, 0.3, 0.3, 0.3, 0.02);
                    return;
                }
            }
        }
    }

    private int dispelCooldown = 0; // 女神的庇护 10s
    private int prayerCooldown = 0; // 忠实的信徒 60s
    /** 女神的庇护 (dispel): clear negative effects from allies in heal radius, 10s cooldown. */
    private void tickDispel() {
        if (dispelCooldown > 0) { dispelCooldown--; return; }
        if (tickCount % 10 != 0) return;
        double radius = com.teo.villagersoldiers.item.GoddessArmorItem.hasFullSet(this) ? 20.0 : 16.0;
        var negatives = java.util.List.of(MobEffects.POISON, MobEffects.WITHER, MobEffects.MOVEMENT_SLOWDOWN,
                MobEffects.WEAKNESS, MobEffects.BLINDNESS, MobEffects.HUNGER, MobEffects.DIG_SLOWDOWN,
                MobEffects.LEVITATION, MobEffects.DARKNESS, MobEffects.CONFUSION);
        boolean any = false;
        for (LivingEntity ally : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(radius),
                e -> (e instanceof VillagerSoldierEntity || e instanceof Player || e instanceof Villager)
                        && !(e instanceof Player hp && isHostileTo(hp)) && e.isAlive()
                        && distanceToSqr(e) <= radius * radius)) {
            for (var fx : negatives) if (ally.hasEffect(fx)) { ally.removeEffect(fx); any = true;
                if (level() instanceof ServerLevel sl)
                    sl.sendParticles(ParticleTypes.END_ROD, ally.getX(), ally.getY() + 1.4, ally.getZ(), 12, 0.4, 0.5, 0.4, 0.03); }
        }
        if (any) { dispelCooldown = 200; castingTicks = Math.max(castingTicks, 16);
            level().playSound(null, blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.NEUTRAL, 0.9f, 1.8f); }
    }
    /** 忠实的信徒 (prayer): non-combat at barracks/guard post, every 60s party buff. */
    private void tickPrayer() {
        if (prayerCooldown > 0) { prayerCooldown--; return; }
        if (tickCount % 20 != 0 || getTarget() != null) return;
        boolean atPost = distanceToSqr(Vec3.atCenterOf(getGuardPos())) <= 64
                || (hasValidBarracks() && distanceToSqr(Vec3.atCenterOf(barracksPos)) <= 256);
        if (!atPost) return;
        if (!level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(24),
                e -> e instanceof Enemy && e.isAlive() && !(e instanceof VillagerSoldierEntity) && !isPurifiable(e)).isEmpty()) return;
        prayerCooldown = 1200; castingTicks = Math.max(castingTicks, 40);
        swing(InteractionHand.MAIN_HAND);
        for (LivingEntity ally : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(16),
                e -> (e instanceof VillagerSoldierEntity || e instanceof Player || e instanceof Villager)
                        && !(e instanceof Player hp && isHostileTo(hp)) && e.isAlive() && distanceToSqr(e) <= 256)) {
            ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 300, 0));
            ally.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 300, 0));
            ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 300, 0));
            if (level() instanceof ServerLevel sl)
                sl.sendParticles(ParticleTypes.END_ROD, ally.getX(), ally.getY() + 1.8, ally.getZ(), 16, 0.4, 0.6, 0.4, 0.03);
        }
        level().playSound(null, blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.NEUTRAL, 0.8f, 1.2f);
        if (level() instanceof ServerLevel sl) {
            Component msg = Component.translatable("message.villagersoldiers.priest_prayer");
            sl.players().stream().filter(pl -> pl.distanceToSqr(position()) < 64 * 64)
                    .forEach(pl -> pl.displayClientMessage(msg, false));
        }
    }

    /** v3.0.1: vanilla zombie villager (not zombie elite) near a priest is
     *  protected from soldier targeting so it can be purified instead. */
    static boolean isPurifiable(LivingEntity e) {
        return e.getType() == EntityType.ZOMBIE_VILLAGER && e instanceof ZombieVillager zv && !zv.isConverting();
    }
    boolean priestNearby(LivingEntity e) {
        return !level().getEntitiesOfClass(VillagerSoldierEntity.class, e.getBoundingBox().inflate(32),
                s -> s.soldierClass == SoldierClass.PRIEST && s.isAlive()).isEmpty();
    }
    /** Purification: single vanilla zombie villager within 24 blocks,
     *  converts in 3s via vanilla conversion (profession/trades preserved),
     *  30s cooldown. Zombie elite (custom type) is never purified. */
    private void tickPurify() {
        if (purifyCooldown > 0) { purifyCooldown--; return; }
        if (tickCount % 10 != 0) return;
        ZombieVillager best = null;
        for (ZombieVillager zv : level().getEntitiesOfClass(ZombieVillager.class, getBoundingBox().inflate(24),
                z -> isPurifiable(z) && z.isAlive() && distanceToSqr(z) <= 24 * 24)) {
            if (best == null || distanceToSqr(zv) < distanceToSqr(best)) best = zv;
        }
        if (best == null) return;
        purifyCooldown = 600;
        castingTicks = Math.max(castingTicks, 20);
        swing(InteractionHand.MAIN_HAND);
        // startConverting is private; manual conversion preserving data/trades
        Villager cured = EntityType.VILLAGER.create(level());
        if (cured == null) return;
        CompoundTag tag = new CompoundTag();
        best.saveWithoutId(tag); // VillagerData, Offers, Xp, Gossips preserved
        cured.load(tag);
        cured.moveTo(best.getX(), best.getY(), best.getZ(), best.getYRot(), best.getXRot());
        cured.setHealth(Math.min(cured.getMaxHealth(), Math.max(10.0f, best.getHealth())));
        cured.setPersistenceRequired();
        best.discard();
        level().addFreshEntity(cured);
        best = null;
        if (level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.END_ROD, cured.getX(), cured.getY() + 1.2, cured.getZ(), 40, 0.5, 0.8, 0.5, 0.05);
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, cured.getX(), cured.getY() + 1.8, cured.getZ(), 16, 0.4, 0.4, 0.4, 0.02);
            sl.sendParticles(ParticleTypes.ENCHANT, getX(), getY() + 1.6, getZ(), 20, 0.4, 0.5, 0.4, 0.05);
        }
        level().playSound(null, cured.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.NEUTRAL, 1.0f, 1.4f);
        level().playSound(null, cured.blockPosition(), SoundEvents.ZOMBIE_VILLAGER_CURE, SoundSource.NEUTRAL, 1.0f, 1.0f);
        addXp(20);
    }

    private void tickPriestHeal() {
        if (priestHealCooldown > 0) { priestHealCooldown--; return; }
        double radius = com.teo.villagersoldiers.item.GoddessArmorItem.hasFullSet(this) ? 20.0 : 16.0;
        List<LivingEntity> allies = level().getEntitiesOfClass(LivingEntity.class,
                getBoundingBox().inflate(radius),
                e -> (e instanceof VillagerSoldierEntity || e instanceof Player || e instanceof Villager)
                        && !(e instanceof Player hp && isHostileTo(hp))
                        && e.isAlive() && e.getHealth() < e.getMaxHealth()
                        && distanceToSqr(e) <= radius * radius);
        if (allies.isEmpty()) { priestHealCooldown = 10; return; }
        for (LivingEntity ally : allies) {
            ally.heal(2.0f);
            if (level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.HEART, ally.getX(), ally.getY() + 1.8, ally.getZ(),
                        3, 0.3, 0.3, 0.3, 0.05);
                sl.sendParticles(ParticleTypes.END_ROD, ally.getX(), ally.getY() + 1.2, ally.getZ(),
                        6, 0.4, 0.6, 0.4, 0.02);
            }
        }
        if (level() instanceof ServerLevel sl)
            sl.sendParticles(ParticleTypes.END_ROD, getX(), getY() + 1.6, getZ(),
                    16, 0.5, 0.5, 0.5, 0.03);
        level().playSound(null, blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.NEUTRAL, 0.8f, 1.1f);
        castingTicks = Math.max(castingTicks, 20);
        addXp(2);
        priestHealCooldown = 80; // 4s
    }

    /**
     * Priest combat (v3.0.0): Goddess's triple spear. Every 3.5s a volley
     * of three golden light spears is cast one after another (12 ticks
     * apart) at the target, range 28. Each spear deals 2.5 physical damage
     * against non-undead targets (players, humanoids, animals) and 10
     * against undead (MobType.UNDEAD: zombies, skeletons, ...).
     * Armor applies. The priest kites like an archer when pressed.
     */
    class PriestGoal extends Goal {
        PriestGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean requiresUpdateEveryTick() { return true; }
        @Override public boolean canUse() {
            return eatingTicks <= 0 && (spearShotsLeft > 0 || pickTarget() != null);
        }
        @Override public void stop() { spearShotsLeft = 0; }
        private LivingEntity pickTarget() {
            LivingEntity cur = getTarget();
            if (cur instanceof Player hp && isHostileTo(hp) && hp.isAlive()) return hp;
            // A volley in flight stays on its target for all three spears
            if (spearShotsLeft > 0 && cur != null && cur.isAlive() && cur instanceof Enemy && !isTargetIgnored(cur)) return cur;
            LivingEntity bestVisible = null;
            LivingEntity bestFallback = null;
            for (Mob e : level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(28),
                    m -> isTargetableEnemy(m) && !isPurifiable(m) && distanceToSqr(m) <= 28 * 28)) {
                if (hasLineOfSight(e)) {
                    if (bestVisible == null || distanceToSqr(e) < distanceToSqr(bestVisible)) bestVisible = e;
                } else {
                    if (bestFallback == null || distanceToSqr(e) < distanceToSqr(bestFallback)) bestFallback = e;
                }
            }
            LivingEntity best = bestVisible != null ? bestVisible : bestFallback;
            if (best != null) setTarget(best);
            return best;
        }
        @Override public void tick() {
            LivingEntity t = pickTarget();
            if (t == null) { spearShotsLeft = 0; return; }
            double dist = distanceTo(t);
            getLookControl().setLookAt(t, 30f, 30f);
            if (dist < 8) {
                Vec3 away = position().subtract(t.position()).normalize().scale(10).add(position());
                if (getMode() == MODE_GUARD || getMode() == MODE_PATROL) {
                    Vec3 guard = Vec3.atCenterOf(getGuardPos());
                    if (away.distanceTo(guard) > 32)
                        away = guard.add(away.subtract(guard).normalize().scale(32));
                }
                getNavigation().moveTo(away.x, away.y, away.z, 1.0); // v3.0.1 kite cap: 0.24 base, no multiplier
            } else if (dist > 26 || !hasLineOfSight(t)) {
                getNavigation().moveTo(t, 1.1);
            } else getNavigation().stop();
            // Volley: 3 spears spaced 12 ticks apart (outside vanilla 10-tick i-frames), next volley in 3.5s
            if (spearShotsLeft > 0) {
                if (dist > 32 || !t.isAlive() || !hasLineOfSight(t)) { spearShotsLeft = 0; return; }
                if (spearShotTimer-- <= 0) {
                    fireHolySpear(t);
                    spearShotsLeft--;
                    spearShotTimer = 11; // next spear 12 ticks later
                }
            } else if (spearCooldown <= 0 && dist <= 28 && hasLineOfSight(t)) {
                spearCooldown = 70; // 3.5s from the first spear
                spearShotsLeft = 2;
                spearShotTimer = 11;
                level().playSound(null, blockPosition(), SoundEvents.ILLUSIONER_CAST_SPELL,
                        SoundSource.NEUTRAL, 0.9f, 1.2f);
                fireHolySpear(t); // first of the three
            }
        }
    }

    /** One golden light spear: beam particles from the priest to the target, then damage (2.5 non-undead, 10 undead; armor applies). */
    private void fireHolySpear(LivingEntity target) {
        swing(InteractionHand.MAIN_HAND);
        castingTicks = Math.max(castingTicks, 16);
        Vec3 from = position().add(0, 1.45, 0);
        Vec3 to = target.position().add(0, target.getBbHeight() * 0.6, 0);
        if (level() instanceof ServerLevel sl) {
            DustParticleOptions gold = new DustParticleOptions(
                    new org.joml.Vector3f(1.0f, 0.8f, 0.1f), 1.4f);
            double len = from.distanceTo(to);
            int steps = Math.max(4, (int) (len / 0.4));
            for (int i = 0; i <= steps; i++) {
                Vec3 p = from.lerp(to, (double) i / steps);
                sl.sendParticles(gold, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                if (i % 3 == 0)
                    sl.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0.05, 0.05, 0.05, 0.01);
            }
        }
        float dmg = target.getMobType() == MobType.UNDEAD ? 10.0f : 2.5f;
        target.hurt(damageSources().mobAttack(this), dmg);
        if (level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.END_ROD, target.getX(), target.getY() + 1.0, target.getZ(),
                    14, 0.35, 0.5, 0.35, 0.05);
            sl.sendParticles(ParticleTypes.ENCHANT, target.getX(), target.getY() + 1.2, target.getZ(),
                    8, 0.4, 0.5, 0.4, 0.05);
        }
        level().playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.NEUTRAL, 0.9f, 1.6f);
    }

    class FleeGoal extends Goal {
        FleeGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        private LivingEntity threat;
        @Override public boolean canUse() {
            // flee a hostile player too (healer/ammo runner don't fight back)
            if (hostilePlayerUUID != null && level() instanceof ServerLevel sl) {
                Player hp = sl.getEntity(hostilePlayerUUID) instanceof Player p ? p : null;
                if (hp != null && hp.isAlive() && distanceToSqr(hp) < 14 * 14) {
                    threat = hp; return true;
                }
            }
            List<Mob> mobs = level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(10),
                    e -> e instanceof Enemy && e.isAlive() && isReachableThreat(e));
            if (mobs.isEmpty()) return false;
            threat = mobs.get(0); return true;
        }
        @Override public void tick() {
            if (threat == null) return;
            Vec3 away = position().subtract(threat.position()).normalize().scale(10).add(position());
            // leash fleeing to the guard post so healers don't kite forever (stalemate)
            Vec3 guard = Vec3.atCenterOf(getGuardPos());
            if (away.distanceTo(guard) > 14) away = guard.add(away.subtract(guard).normalize().scale(14));
            getNavigation().moveTo(away.x, away.y, away.z, 1.2);
        }
    }

    private boolean isParapetOrPermeable(BlockPos bp) {
        BlockState st = level().getBlockState(bp);
        if (st.isAir()) return true;
        Block b = st.getBlock();
        if (b instanceof ArrowSlitBlock || b instanceof PortcullisBlock
                || b instanceof FortressGateBlock || b instanceof SlabBlock
                || b instanceof StairBlock || b instanceof WallBlock
                || b instanceof FenceBlock || b instanceof IronBarsBlock) {
            return true;
        }
        VoxelShape shape = st.getCollisionShape(level(), bp);
        return shape.isEmpty() || shape.bounds().maxY <= 0.75;
    }

    private boolean isOpenPoint(Vec3 p) {
        BlockPos bp = BlockPos.containing(p);
        VoxelShape shape = level().getBlockState(bp).getCollisionShape(level(), bp);
        if (shape.isEmpty()) return true;
        Vec3 local = p.subtract(bp.getX(), bp.getY(), bp.getZ());
        for (AABB box : shape.toAabbs()) {
            if (box.inflate(0.05).contains(local)) return false;
        }
        return true;
    }

    private boolean canClearHit(Vec3 from, Vec3 aim) {
        return level().clip(new ClipContext(from, aim, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this))
                .getType() == HitResult.Type.MISS;
    }

    private Vec3 findRangedShotOrigin(LivingEntity target) {
        Vec3 aimMid = new Vec3(target.getX(), target.getY(0.50), target.getZ());
        Vec3 aimHigh = new Vec3(target.getX(), target.getY(0.75), target.getZ());
        Vec3 eye = new Vec3(getX(), getEyeY() - 0.1, getZ());
        if (canClearHit(eye, aimMid) || canClearHit(eye, aimHigh)) return eye;
        double hdx = target.getX() - getX();
        double hdz = target.getZ() - getZ();
        double hlen = Math.sqrt(hdx * hdx + hdz * hdz);
        double hx = hlen > 1e-4 ? hdx / hlen : 0.0;
        double hz = hlen > 1e-4 ? hdz / hlen : 0.0;
        Vec3[] cands = {
                eye.add(0, 0.45, 0),
                eye.add(hx * 0.85, 0.15, hz * 0.85),
                eye.add(hx * 1.15, 0.35, hz * 1.15),
                eye.add(hx * 1.15, -0.15, hz * 1.15)
        };
        for (Vec3 cand : cands) {
            boolean pathClear = true;
            for (int s = 1; s <= 4; s++) {
                if (!isParapetOrPermeable(BlockPos.containing(eye.lerp(cand, s * 0.25)))) {
                    pathClear = false;
                    break;
                }
            }
            if (pathClear && isOpenPoint(cand) && (canClearHit(cand, aimMid) || canClearHit(cand, aimHigh))) {
                return cand;
            }
        }
        return null;
    }

    private boolean canShootTarget(LivingEntity target) {
        return findRangedShotOrigin(target) != null;
    }

    private boolean canShootFromPos(BlockPos standPos, LivingEntity target) {
        Vec3 aimMid = new Vec3(target.getX(), target.getY(0.50), target.getZ());
        Vec3 aimHigh = new Vec3(target.getX(), target.getY(0.75), target.getZ());
        Vec3 eye = new Vec3(standPos.getX() + 0.5, standPos.getY() + getEyeHeight() - 0.1, standPos.getZ() + 0.5);
        if (canClearHit(eye, aimMid) || canClearHit(eye, aimHigh)) return true;
        double hdx = target.getX() - (standPos.getX() + 0.5);
        double hdz = target.getZ() - (standPos.getZ() + 0.5);
        double hlen = Math.sqrt(hdx * hdx + hdz * hdz);
        double hx = hlen > 1e-4 ? hdx / hlen : 0.0;
        double hz = hlen > 1e-4 ? hdz / hlen : 0.0;
        Vec3[] cands = {
                eye.add(0, 0.45, 0),
                eye.add(hx * 0.85, 0.15, hz * 0.85),
                eye.add(hx * 1.15, 0.35, hz * 1.15),
                eye.add(hx * 1.15, -0.15, hz * 1.15)
        };
        for (Vec3 cand : cands) {
            boolean pathClear = true;
            for (int s = 1; s <= 4; s++) {
                if (!isParapetOrPermeable(BlockPos.containing(eye.lerp(cand, s * 0.25)))) {
                    pathClear = false;
                    break;
                }
            }
            if (pathClear && isOpenPoint(cand) && (canClearHit(cand, aimMid) || canClearHit(cand, aimHigh))) {
                return true;
            }
        }
        return false;
    }

    private @Nullable Path findFiringPath(LivingEntity target, boolean stayElevated, int minAllowedY) {
        double hdx = target.getX() - getX();
        double hdz = target.getZ() - getZ();
        double hlen = Math.sqrt(hdx * hdx + hdz * hdz);
        if (hlen < 1e-4) return null;
        double hx = hdx / hlen;
        double hz = hdz / hlen;
        double px = -hz;
        double pz = hx;
        int baseY = blockPosition().getY();
        int[] fwds = stayElevated ? new int[]{0, 1, -1, 2} : new int[]{0, 2};
        int[] lats = stayElevated
                ? new int[]{1, -1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6}
                : new int[]{2, -2, 1, -1, 3, -3, 4, -4};
        BlockPos guard = getGuardPos();
        for (int fwd : fwds) {
            for (int lat : lats) {
                int cx = (int) Math.floor(getX() + px * lat + hx * fwd);
                int cz = (int) Math.floor(getZ() + pz * lat + hz * fwd);
                for (int dy : new int[]{0, 1, -1}) {
                    int cy = baseY + dy;
                    if (stayElevated && cy < minAllowedY) continue;
                    BlockPos p = new BlockPos(cx, cy, cz);
                    if (stayElevated && getMode() == MODE_GUARD && p.distSqr(guard) > 100.0) continue;
                    if (!isWalkableStandPos(p)) continue;
                    if (canShootFromPos(p, target)) {
                        Path path = getNavigation().createPath(p, 0);
                        if (path != null && path.canReach()
                                && (!stayElevated || pathStaysElevated(path, minAllowedY))) {
                            return path;
                        }
                    }
                    break;
                }
            }
        }
        return null;
    }

    private @Nullable Path findElevatedEdgeApproach(LivingEntity target, int minAllowedY) {
        double hdx = target.getX() - getX();
        double hdz = target.getZ() - getZ();
        double hlen = Math.sqrt(hdx * hdx + hdz * hdz);
        if (hlen < 1e-4) return null;
        double hx = hdx / hlen;
        double hz = hdz / hlen;
        int baseY = blockPosition().getY();
        BlockPos guard = getGuardPos();
        for (int fwd = 4; fwd >= 1; fwd--) {
            int cx = (int) Math.floor(getX() + hx * fwd);
            int cz = (int) Math.floor(getZ() + hz * fwd);
            for (int dy : new int[]{0, 1, -1}) {
                int cy = baseY + dy;
                if (cy < minAllowedY) continue;
                BlockPos p = new BlockPos(cx, cy, cz);
                if (getMode() == MODE_GUARD && p.distSqr(guard) > 64.0) continue;
                if (!isWalkableStandPos(p)) continue;
                Path path = getNavigation().createPath(p, 0);
                if (pathStaysElevated(path, minAllowedY)) return path;
            }
        }
        return null;
    }

    private void repositionForShot(LivingEntity target, double speed, boolean stayElevated) {
        if (getMode() == MODE_STAY) {
            getNavigation().stop();
            return;
        }
        int minAllowedY = Math.min(blockPosition().getY(), getGuardPos().getY()) - 1;
        if (target != null && getY() - target.getY() >= 2.0) {
            minAllowedY = Math.max(minAllowedY, blockPosition().getY() - 1);
        }
        Path vantage = findFiringPath(target, stayElevated, minAllowedY);
        if (vantage != null) getNavigation().moveTo(vantage, speed);
        else if (stayElevated) getNavigation().stop();
        else getNavigation().moveTo(target, speed);
    }

    private void sortFoesByPriority(List<Mob> foes, boolean rangedLoS) {
        java.util.Map<Mob, Integer> losMap = rangedLoS ? new java.util.IdentityHashMap<>() : null;
        foes.sort((a, b) -> {
            if (rangedLoS) {
                int sa = losMap.computeIfAbsent(a, m -> canShootTarget(m) ? 0 : 1);
                int sb = losMap.computeIfAbsent(b, m -> canShootTarget(m) ? 0 : 1);
                if (sa != sb) return Integer.compare(sa, sb);
            }
            int pa = a instanceof Evoker ? 0 : 1, pb = b instanceof Evoker ? 0 : 1;
            return pa != pb ? Integer.compare(pa, pb) : Double.compare(distanceToSqr(a), distanceToSqr(b));
        });
    }

    /** Hunter longbow in main hand or weapon slot (v2.7). */
    boolean hasLongbow() {
        return getMainHandItem().is(com.teo.villagersoldiers.VillagerSoldiers.HUNTER_LONGBOW.get())
                || inventory.getItem(0).is(com.teo.villagersoldiers.VillagerSoldiers.HUNTER_LONGBOW.get());
    }

    class ArcherGoal extends Goal {
        private int shootCooldown = 0;
        private int repathTicks = 0;
        private int wallBlockedTicks = 0;
        ArcherGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean requiresUpdateEveryTick() { return true; }
        @Override public boolean canUse() {
            LivingEntity t = getTarget();
            return t != null && t.isAlive() && eatingTicks <= 0;
        }
        @Override public void start() { repathTicks = 0; wallBlockedTicks = 0; }
        @Override public void stop() { repathTicks = 0; wallBlockedTicks = 0; }
        @Override public void tick() {
            LivingEntity t = getTarget();
            if (t == null) return;
            double dist = distanceTo(t);
            aimingTicks = 10;
            getLookControl().setLookAt(t, 30f, 30f);
            if (repathTicks > 0) repathTicks--;
            Vec3 shotOrigin = findRangedShotOrigin(t);
            boolean canShoot = shotOrigin != null;
            boolean stayElevated = shouldHoldElevation(t);
            boolean longbow = hasLongbow();
            boolean shouldKite = !stayElevated && ((canShoot && dist < 8) || dist < 4.5);
            if (canShoot) {
                wallBlockedTicks = 0;
            }
            if (shouldKite) {
                if (repathTicks <= 0 || getNavigation().isDone()) {
                    Vec3 away = position().subtract(t.position()).normalize().scale(8).add(position());
                    if (getMode() == MODE_GUARD || getMode() == MODE_PATROL) {
                        Vec3 guard = Vec3.atCenterOf(getGuardPos());
                        if (away.distanceTo(guard) > 32)
                            away = guard.add(away.subtract(guard).normalize().scale(32));
                    }
                    getNavigation().moveTo(away.x, away.y, away.z, 1.2);
                    repathTicks = 10;
                }
            } else if (!canShoot) {
                if (stayElevated) {
                    wallBlockedTicks++;
                    if (wallBlockedTicks >= 40) {
                        ignoreTarget(t.getUUID(), 120L);
                        setTarget(null);
                        wallBlockedTicks = 0;
                        getNavigation().stop();
                        return;
                    }
                }
                if (getMode() == MODE_STAY) {
                    getNavigation().stop();
                } else if (repathTicks <= 0 || getNavigation().isDone()) {
                    repositionForShot(t, 1.15, stayElevated);
                    repathTicks = 10;
                }
            } else if (dist > (longbow ? 30 : 22)) {
                if (getMode() == MODE_STAY) {
                    getNavigation().stop();
                } else if (stayElevated) {
                    if (repathTicks <= 0 || getNavigation().isDone()) {
                        int minY = Math.max(Math.min(blockPosition().getY(), getGuardPos().getY()) - 1,
                                getY() - t.getY() >= 2.0 ? blockPosition().getY() - 1 : level().getMinBuildHeight());
                        Path edge = findElevatedEdgeApproach(t, minY);
                        if (edge != null) getNavigation().moveTo(edge, 1.1);
                        else getNavigation().stop();
                        repathTicks = 10;
                    }
                } else if (repathTicks <= 0 || getNavigation().isDone()) {
                    getNavigation().moveTo(t, 1.1);
                    repathTicks = 10;
                }
            } else {
                getNavigation().stop();
                repathTicks = 0;
            }
            if (shootCooldown > 0) shootCooldown--;
            if (dist <= (longbow ? 32 : 24) && shootCooldown <= 0 && canShoot) {
                Arrow arrow = new Arrow(level(), VillagerSoldierEntity.this);
                arrow.setPos(shotOrigin.x, shotOrigin.y, shotOrigin.z);
                double dx = t.getX() - shotOrigin.x, dy = t.getY(0.6) - shotOrigin.y, dz = t.getZ() - shotOrigin.z;
                double horiz = Math.sqrt(dx * dx + dz * dz);
                double aimDy = (horiz < 1.5 && dy < -1.0) ? dy : dy + (longbow ? horiz * horiz / 190.0 : horiz * 0.12);
                arrow.shoot(dx, aimDy, dz, longbow ? 2.2f : 1.6f, longbow ? 2.0f : 4.0f);
                arrow.setBaseDamage(arrowDamage() / (longbow ? 2.75 : 2.0));
                arrow.setCritArrow(true);
                level().addFreshEntity(arrow);
                level().playSound(null, blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.NEUTRAL, 1.0f, 1.0f);
                shootCooldown = Math.max(20, 38 - getLevel());
            }
        }
    }


    public boolean hasRepeatingCrossbow() {
        return getMainHandItem().getItem() instanceof com.teo.villagersoldiers.item.RepeatingCrossbowItem
                || inventory.getItem(0).getItem() instanceof com.teo.villagersoldiers.item.RepeatingCrossbowItem;
    }

    public void equipRepeatingCrossbow(ItemStack weapon) {
        ItemStack stack = weapon.isEmpty()
                ? new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.REPEATING_CROSSBOW.get())
                : weapon;
        inventory.setItem(0, stack);
        inventory.setItem(5, ItemStack.EMPTY);
        int need = 128 - carriedArrows();
        while (need > 0) {
            int chunk = Math.min(64, need);
            int moved = mergeIntoBackpack(new ItemStack(Items.ARROW, chunk), chunk);
            if (moved <= 0) break;
            need -= moved;
        }
        syncEquipment();
    }

    private int crossbowMinArrows() { return hasRepeatingCrossbow() ? 24 : 16; }
    private int crossbowMaxArrows() { return hasRepeatingCrossbow() ? 128 : 64; }

    /**
     * Crossbowman (v2.4.1): vanilla crossbow fires ~12 damage shield-piercing
     * bolt (3s reload). Repeating siege crossbow fires a steady 3-round burst
     * (11-tick spacing, 75-tick reload, Piercing II, ~6 damage/bolt).
     * Consumes backpack arrows.
     */
    class CrossbowGoal extends Goal {
        private int reloadTicks = 0;
        private int burstLeft = 0;
        private int burstDelay = 0;
        private int repathTicks = 0;
        private int wallBlockedTicks = 0;
        CrossbowGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean requiresUpdateEveryTick() { return true; }
        @Override public boolean canUse() {
            if (eatingTicks > 0) return false;
            if (carriedArrows() <= 0 && supplyCooldown <= 0 && findSupplyCrate() != null) return false;
            return pickTarget() != null;
        }
        @Override public void start() { repathTicks = 0; wallBlockedTicks = 0; }
        @Override public void stop() { repathTicks = 0; burstDelay = 0; wallBlockedTicks = 0; }
        private LivingEntity pickTarget() {
            LivingEntity cur = getTarget();
            if (cur instanceof Player hp && isHostileTo(hp) && hp.isAlive()) return hp;
            LivingEntity bestVisible = null;
            LivingEntity bestFallback = null;
            for (Mob e : level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(32),
                    VillagerSoldierEntity.this::isTargetableEnemy)) {
                if (canShootTarget(e)) {
                    if (bestVisible == null || e.getHealth() > bestVisible.getHealth()) bestVisible = e;
                } else {
                    if (bestFallback == null || e.getHealth() > bestFallback.getHealth()) bestFallback = e;
                }
            }
            LivingEntity best = bestVisible;
            if (best == null && bestFallback != null) {
                boolean holdWall = getMode() == MODE_STAY || (getMode() == MODE_GUARD && isElevatedGuardPost());
                if (holdWall && getY() - bestFallback.getY() >= 2.0) {
                    if (getMode() != MODE_STAY && findFiringPath(bestFallback, true, blockPosition().getY() - 1) != null) {
                        best = bestFallback;
                    }
                } else {
                    best = bestFallback;
                }
            }
            if (best != null) setTarget(best);
            return best;
        }
        private boolean consumeArrow() {
            for (int i = 6; i < INV_SIZE; i++) {
                ItemStack s = inventory.getItem(i);
                if (!s.isEmpty() && s.getItem() instanceof ArrowItem) {
                    ItemStack used = inventory.removeItem(i, 1);
                    if (inventory.getItem(i).isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
                    return !used.isEmpty();
                }
            }
            return false;
        }
        private void fireCrossbowBolt(LivingEntity t, Vec3 shotOrigin, boolean repeating, boolean finalBurstShot) {
            Arrow bolt = new Arrow(level(), VillagerSoldierEntity.this);
            bolt.setPos(shotOrigin.x, shotOrigin.y, shotOrigin.z);
            double dx = t.getX() - shotOrigin.x, dy = t.getY(0.6) - shotOrigin.y, dz = t.getZ() - shotOrigin.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            int lvl = getLevel();
            if (repeating) {
                double aimDy = (horiz < 1.5 && dy < -1.0) ? dy : dy + horiz * 0.05;
                bolt.shoot(dx, aimDy, dz, 2.5f, 1.2f);
                double dmg = 6.0 + (lvl - 1) * 0.45;
                bolt.setBaseDamage(dmg / 2.5);
                bolt.setCritArrow(true);
                bolt.setPierceLevel((byte) 2);
                bolt.getPersistentData().putBoolean("VSPierce", true);
                bolt.getPersistentData().putFloat("VSPierceDamage", (float) dmg);
                level().addFreshEntity(bolt);
                level().playSound(null, blockPosition(), SoundEvents.CROSSBOW_SHOOT, SoundSource.NEUTRAL, 1.0f,
                        finalBurstShot ? 0.90f : 1.15f);
            } else {
                double aimDy = (horiz < 1.5 && dy < -1.0) ? dy : dy + horiz * 0.08;
                bolt.shoot(dx, aimDy, dz, 2.0f, 1.5f);
                double dmg = 12.0 + (lvl - 1) * soldierClass.powerPerLevel;
                bolt.setBaseDamage(dmg / 2.0);
                bolt.setCritArrow(true);
                bolt.setPierceLevel((byte) 1);
                bolt.getPersistentData().putBoolean("VSPierce", true);
                bolt.getPersistentData().putFloat("VSPierceDamage", (float) dmg);
                level().addFreshEntity(bolt);
                level().playSound(null, blockPosition(), SoundEvents.CROSSBOW_SHOOT, SoundSource.NEUTRAL, 1.0f, 1.0f);
            }
        }
        @Override public void tick() {
            LivingEntity t = pickTarget();
            if (t == null) return;
            double dist = distanceTo(t);
            aimingTicks = 10;
            getLookControl().setLookAt(t, 30f, 30f);
            if (repathTicks > 0) repathTicks--;
            Vec3 shotOrigin = findRangedShotOrigin(t);
            boolean canShoot = shotOrigin != null;
            boolean stayElevated = shouldHoldElevation(t);
            boolean shouldKite = !stayElevated && ((canShoot && dist < 12) || dist < 4.5);
            if (canShoot) {
                wallBlockedTicks = 0;
            }
            if (shouldKite) {
                if (repathTicks <= 0 || getNavigation().isDone()) {
                    Vec3 away = position().subtract(t.position()).normalize().scale(16).add(position());
                    if (getMode() == MODE_GUARD || getMode() == MODE_PATROL) {
                        Vec3 guard = Vec3.atCenterOf(getGuardPos());
                        if (away.distanceTo(guard) > 40)
                            away = guard.add(away.subtract(guard).normalize().scale(40));
                    }
                    getNavigation().moveTo(away.x, away.y, away.z, 1.35);
                    repathTicks = 10;
                }
            } else if (!canShoot) {
                if (stayElevated) {
                    wallBlockedTicks++;
                    if (wallBlockedTicks >= 40) {
                        ignoreTarget(t.getUUID(), 120L);
                        setTarget(null);
                        wallBlockedTicks = 0;
                        getNavigation().stop();
                        return;
                    }
                }
                if (getMode() == MODE_STAY) {
                    getNavigation().stop();
                } else if (repathTicks <= 0 || getNavigation().isDone()) {
                    repositionForShot(t, 1.15, stayElevated);
                    repathTicks = 10;
                }
            } else if (dist > 28) {
                if (getMode() == MODE_STAY) {
                    getNavigation().stop();
                } else if (stayElevated) {
                    if (repathTicks <= 0 || getNavigation().isDone()) {
                        int minY = Math.max(Math.min(blockPosition().getY(), getGuardPos().getY()) - 1,
                                getY() - t.getY() >= 2.0 ? blockPosition().getY() - 1 : level().getMinBuildHeight());
                        Path edge = findElevatedEdgeApproach(t, minY);
                        if (edge != null) getNavigation().moveTo(edge, 1.1);
                        else getNavigation().stop();
                        repathTicks = 10;
                    }
                } else if (repathTicks <= 0 || getNavigation().isDone()) {
                    getNavigation().moveTo(t, 1.1);
                    repathTicks = 10;
                }
            } else {
                getNavigation().stop();
                repathTicks = 0;
            }
            boolean repeating = hasRepeatingCrossbow();
            if (!repeating) {
                burstLeft = 0;
                burstDelay = 0;
                if (reloadTicks > 0) reloadTicks--;
                if (dist <= 32 && reloadTicks <= 0 && canShoot && consumeArrow()) {
                    fireCrossbowBolt(t, shotOrigin, false, true);
                    reloadTicks = 60;
                }
            } else if (burstLeft > 0) {
                if (burstDelay > 0) burstDelay--;
                else if (dist <= 32 && canShoot) {
                    if (consumeArrow()) {
                        boolean last = (burstLeft == 1);
                        fireCrossbowBolt(t, shotOrigin, true, last);
                        burstLeft--;
                        if (burstLeft > 0) burstDelay = 11;
                        else reloadTicks = 75;
                    } else {
                        burstLeft = 0;
                        burstDelay = 0;
                        reloadTicks = 75;
                    }
                }
            } else {
                if (reloadTicks > 0) reloadTicks--;
                if (dist <= 32 && reloadTicks <= 0 && canShoot && consumeArrow()) {
                    fireCrossbowBolt(t, shotOrigin, true, false);
                    burstLeft = 2;
                    burstDelay = 11;
                }
            }
        }
    }

    /** Patrol class: bow beyond 8 blocks, iron sword within 8 blocks, with visible weapon swap. */
    class PatrolCombatGoal extends Goal {
        private int shootCooldown = 0;
        private int meleeCooldown = 0;
        private int repathTicks = 0;
        private boolean bowOut = false;
        PatrolCombatGoal() { setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean requiresUpdateEveryTick() { return true; }
        @Override public boolean canUse() {
            LivingEntity t = getTarget();
            return t != null && t.isAlive() && eatingTicks <= 0;
        }
        @Override public void start() { repathTicks = 0; }
        @Override public void stop() { repathTicks = 0; swapWeapon(false); }
        private void swapWeapon(boolean bow) {
            if (hookShowTicks > 0) return;
            ItemStack held = bow ? inventory.getItem(7) : inventory.getItem(0);
            if (held.isEmpty()) held = new ItemStack(bow ? Items.BOW : Items.IRON_SWORD);
            if (bow == bowOut && getMainHandItem().is(held.getItem())) return;
            bowOut = bow;
            setItemSlot(EquipmentSlot.MAINHAND, held);
        }
        @Override public void tick() {
            LivingEntity t = getTarget();
            if (t == null) return;
            double dist = distanceTo(t);
            getLookControl().setLookAt(t, 30f, 30f);
            if (repathTicks > 0) repathTicks--;
            if (shootCooldown > 0) shootCooldown--;
            if (meleeCooldown > 0) meleeCooldown--;
            if (dist > 8) {
                swapWeapon(true);
                aimingTicks = 10;
                Vec3 shotOrigin = findRangedShotOrigin(t);
                boolean canShoot = shotOrigin != null;
                // knights press forward under bow fire instead of sniping from max range
                double closeRange = soldierClass == SoldierClass.KNIGHT ? 14 : 22;
                if (!canShoot) {
                    if (repathTicks <= 0 || getNavigation().isDone()) {
                        repositionForShot(t, 1.15, false);
                        repathTicks = 10;
                    }
                } else if (dist > closeRange) {
                    if (repathTicks <= 0 || getNavigation().isDone()) {
                        getNavigation().moveTo(t, 1.15);
                        repathTicks = 10;
                    }
                } else {
                    getNavigation().stop();
                    repathTicks = 0;
                }
                if (dist <= 24 && shootCooldown <= 0 && canShoot) {
                    Arrow arrow = new Arrow(level(), VillagerSoldierEntity.this);
                    arrow.setPos(shotOrigin.x, shotOrigin.y, shotOrigin.z);
                    double dx = t.getX() - shotOrigin.x, dy = t.getY(0.6) - shotOrigin.y, dz = t.getZ() - shotOrigin.z;
                    double horiz = Math.sqrt(dx * dx + dz * dz);
                    double aimDy = (horiz < 1.5 && dy < -1.0) ? dy : dy + horiz * 0.12;
                    boolean knight = soldierClass == SoldierClass.KNIGHT;
                    arrow.shoot(dx, aimDy, dz, 1.7f, knight ? 1.0f : 4.0f);
                    arrow.setBaseDamage(arrowDamage() / 2.0 + (knight ? 2.0 : 0.0));
                    arrow.setCritArrow(true);
                    level().addFreshEntity(arrow);
                    level().playSound(null, blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.NEUTRAL, 1.0f, 1.0f);
                    shootCooldown = Math.max(20, 38 - getLevel());
                }
            } else {
                swapWeapon(false);
                if (repathTicks <= 0 || getNavigation().isDone()) {
                    getNavigation().moveTo(t, 1.2);
                    repathTicks = 10;
                }
                if (dist <= 2.2 && meleeCooldown <= 0) {
                    swing(InteractionHand.MAIN_HAND);
                    doHurtTarget(t);
                    meleeCooldown = 14;
                }
            }
        }
    }


    // ---------- Promotion / loot / retreat helpers ----------
    /** After NBT (level/xp/backpack/mode/owner) was copied onto a fresh elite entity: swap in diamond gear, old gear to backpack or dropped. */
    public void finishPromotion(float healthRatio) {
        for (int slot = 0; slot <= 5; slot++) {
            ItemStack old = inventory.getItem(slot);
            if (old.isEmpty()) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
            boolean stored = false;
            for (int b = 6; b < INV_SIZE; b++) {
                if (inventory.getItem(b).isEmpty()) { inventory.setItem(b, old); stored = true; break; }
            }
            if (!stored) spawnAtLocation(old);
        }
        inventory.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        inventory.setItem(5, new ItemStack(Items.SHIELD));
        setArmor(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS);
        if (findHookRodSlot() < 0) {
            for (int b = 6; b < INV_SIZE; b++) {
                if (inventory.getItem(b).isEmpty()) {
                    inventory.setItem(b, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.HOOK_ROD.get()));
                    break;
                }
            }
        }
        applyLevelStats();
        setHealth(Math.max(1.0f, getMaxHealth() * Math.min(1.0f, healthRatio)));
        syncEquipment();
        updateName();
        if (level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.8, getZ(), 40, 0.5, 0.5, 0.5, 0.1);
            sl.playSound(null, blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.NEUTRAL, 1.0f, 0.8f);
        }
    }

    /** Elite -> Knight promotion: netherite gear + supplies, level/xp/backpack kept. */
    public void finishKnightPromotion(float healthRatio) {
        for (int slot = 0; slot <= 5; slot++) {
            ItemStack old = inventory.getItem(slot);
            if (old.isEmpty()) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
            boolean stored = false;
            for (int b = 6; b < INV_SIZE; b++) {
                if (inventory.getItem(b).isEmpty()) { inventory.setItem(b, old); stored = true; break; }
            }
            if (!stored) spawnAtLocation(old);
        }
        equipKnightGear();
        // top up supplies into free backpack slots
        ItemStack[] supplies = {new ItemStack(Items.COOKED_BEEF, 20),
                new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 3), new ItemStack(Items.GOLDEN_APPLE, 5)};
        for (ItemStack supply : supplies) {
            for (int b = 6; b < INV_SIZE; b++) {
                if (inventory.getItem(b).isEmpty()) { inventory.setItem(b, supply); break; }
            }
        }
        if (findHookRodSlot() < 0) {
            for (int b = 6; b < INV_SIZE; b++) {
                if (inventory.getItem(b).isEmpty()) {
                    inventory.setItem(b, new ItemStack(com.teo.villagersoldiers.VillagerSoldiers.HOOK_ROD.get()));
                    break;
                }
            }
        }
        applyLevelStats();
        setHealth(Math.max(1.0f, getMaxHealth() * Math.min(1.0f, healthRatio)));
        syncEquipment();
        updateName();
        if (level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.8, getZ(), 50, 0.5, 0.5, 0.5, 0.1);
            sl.playSound(null, blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.NEUTRAL, 1.0f, 0.6f);
        }
    }

    private boolean hasAnyFood() {
        for (int i = 6; i < INV_SIZE; i++) {
            ItemStack s = inventory.getItem(i);
            if (!s.isEmpty() && s.isEdible() && !s.is(Items.ROTTEN_FLESH)) return true;
        }
        return false;
    }

    /** Loot = backpack items that are not food reserves (rotten flesh counts as loot), patrol bow, or arrows. */
    private boolean isLootSlot(int slot) {
        if ((soldierClass == SoldierClass.PATROL || soldierClass == SoldierClass.KNIGHT) && slot == 7) return false;
        ItemStack s = inventory.getItem(slot);
        if ((soldierClass == SoldierClass.AMMO_RUNNER || soldierClass == SoldierClass.CROSSBOWMAN)
                && s.getItem() instanceof ArrowItem) return false;
        if (s.isEmpty()) return false;
        if (canUseHookRod() && s.getItem() instanceof com.teo.villagersoldiers.item.HookRodItem) return false;
        if (s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE)) return false;
        return !s.isEdible() || s.is(Items.ROTTEN_FLESH);
    }

    private boolean hasLoot() {
        for (int i = 6; i < INV_SIZE; i++) if (isLootSlot(i)) return true;
        return false;
    }

    private void pickupNearbyLoot() {
        for (ItemEntity drop : level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(3.0),
                e -> e.isAlive() && !e.hasPickUpDelay() && !e.getItem().isEmpty()
                        && !(e.getItem().getItem() instanceof BoatItem)
                        && !(e.getItem().getItem() instanceof MinecartItem))) {
            ItemStack stack = drop.getItem();
            int moved = 0;
            for (int b = 6; b < INV_SIZE && moved < stack.getCount(); b++) {
                ItemStack cur = inventory.getItem(b);
                if (!cur.isEmpty() && ItemStack.isSameItemSameTags(cur, stack) && cur.getCount() < cur.getMaxStackSize()) {
                    int add = Math.min(stack.getCount() - moved, cur.getMaxStackSize() - cur.getCount());
                    cur.grow(add); moved += add;
                }
            }
            for (int b = 6; b < INV_SIZE && moved < stack.getCount(); b++) {
                if (inventory.getItem(b).isEmpty()) {
                    int add = Math.min(stack.getCount() - moved, stack.getMaxStackSize());
                    ItemStack copy = stack.copy(); copy.setCount(add);
                    inventory.setItem(b, copy); moved += add;
                }
            }
            if (moved > 0) {
                stack.shrink(moved);
                if (stack.isEmpty()) drop.discard();
                level().playSound(null, blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.5f, 1.2f);
            }
        }
    }

    private boolean outOfCombat() {
        if (getTarget() != null && getTarget().isAlive()) return false;
        if (tickCount - lastHurtTick < 100) return false;
        int lastHurtMob = getLastHurtByMobTimestamp();
        if (lastHurtMob > 0 && tickCount - lastHurtMob < 100) return false;
        if (hostilePlayerUUID != null && level() instanceof ServerLevel sl) {
            Player hp = sl.getEntity(hostilePlayerUUID) instanceof Player p ? p : null;
            if (hp != null && hp.isAlive() && !hp.isCreative() && !hp.isSpectator()
                    && distanceToSqr(hp) <= 16.0 * 16.0) return false;
        }
        return level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(12),
                e -> e instanceof Enemy && e.isAlive() && !(e instanceof VillagerSoldierEntity)
                        && isReachableThreat(e)).isEmpty();
    }

    private BlockPos findAnyCrate(boolean needSpaceForLoot) {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos best = null;
        double bestDist = 64.0 * 64.0;
        for (GlobalPos gp : SupplyCrateBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            BlockPos pos = gp.pos();
            double d = distanceToSqr(Vec3.atCenterOf(pos));
            if (d > bestDist || !sl.hasChunkAt(pos)) continue;
            if (sl.getBlockEntity(pos) instanceof SupplyCrateBlockEntity crate) {
                if (needSpaceForLoot && !crateCanAcceptLoot(crate)) continue;
                best = pos; bestDist = d;
            }
        }
        return best;
    }

    private boolean crateCanAcceptLoot(SupplyCrateBlockEntity crate) {
        for (int b = 6; b < INV_SIZE; b++) {
            if (!isLootSlot(b)) continue;
            ItemStack loot = inventory.getItem(b);
            for (int i = 0; i < crate.getContainerSize(); i++) {
                ItemStack cur = crate.getItem(i);
                if (cur.isEmpty()) return true;
                if (ItemStack.isSameItemSameTags(cur, loot) && cur.getCount() < cur.getMaxStackSize()) return true;
            }
        }
        return false;
    }

    private void depositLootInto(SupplyCrateBlockEntity crate) {
        for (int b = 6; b < INV_SIZE; b++) {
            if (!isLootSlot(b)) continue;
            ItemStack loot = inventory.getItem(b);
            int moved = 0;
            for (int i = 0; i < crate.getContainerSize() && moved < loot.getCount(); i++) {
                ItemStack cur = crate.getItem(i);
                if (!cur.isEmpty() && ItemStack.isSameItemSameTags(cur, loot) && cur.getCount() < cur.getMaxStackSize()) {
                    int add = Math.min(loot.getCount() - moved, cur.getMaxStackSize() - cur.getCount());
                    cur.grow(add); moved += add;
                }
            }
            for (int i = 0; i < crate.getContainerSize() && moved < loot.getCount(); i++) {
                if (crate.getItem(i).isEmpty()) {
                    int add = Math.min(loot.getCount() - moved, loot.getMaxStackSize());
                    ItemStack copy = loot.copy(); copy.setCount(add);
                    crate.setItem(i, copy); moved += add;
                }
            }
            if (moved > 0) loot.shrink(moved);
            if (loot.isEmpty()) inventory.setItem(b, ItemStack.EMPTY);
        }
        crate.setChanged();
        if (level() instanceof ServerLevel sl)
            sl.playSound(null, blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.8f, 0.9f);
    }

    /** Low HP (<25%) and no food: fall back to nearest healer or supply crate until healed past 50%. */
    class RetreatGoal extends Goal {
        private int repath = 0;
        RetreatGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (soldierClass == SoldierClass.KNIGHT) return false; // last stand: knights don't retreat
            float ratio = getHealth() / getMaxHealth();
            if (ratio >= 0.5f) { retreating = false; return false; }
            if (retreatCooldownTicks > 0) return false;
            if (hasAnyFood()) return false;
            return ratio < 0.25f || retreating;
        }
        @Override public boolean canContinueToUse() {
            return retreating && getHealth() / getMaxHealth() < 0.5f && !hasAnyFood();
        }
        @Override public void start() { retreating = true; setTarget(null); repath = 0; }
        @Override public void stop() { navMob().getNavigation().stop(); }
        @Override public void tick() {
            setTarget(null);
            Vec3 dest = null;
            BlockPos cratePos = null;
            List<VillagerSoldierEntity> healers = level().getEntitiesOfClass(VillagerSoldierEntity.class,
                    getBoundingBox().inflate(64),
                    a -> a != VillagerSoldierEntity.this && a.isAlive()
                            && (a.soldierClass == SoldierClass.HEALER || a.soldierClass == SoldierClass.PRIEST));
            if (!healers.isEmpty()) {
                healers.sort((a, b) -> Double.compare(distanceToSqr(a), distanceToSqr(b)));
                dest = healers.get(0).position();
            } else {
                cratePos = findAnyCrate(false);
                if (cratePos != null) dest = Vec3.atCenterOf(cratePos);
            }
            if (dest == null) dest = Vec3.atCenterOf(getGuardPos());
            double dist = position().distanceTo(dest);
            if (dist <= 2.75) {
                navMob().getNavigation().stop();
                // at a crate: grab food directly so EatFoodGoal can take over
                if (cratePos != null && level().getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity crate && needsSupply())
                    resupplyFrom(crate);
                return;
            }
            if (isPassenger()) steerMountToward(dest, 0.34);
            else if (--repath <= 0) {
                repath = 15;
                if (cratePos != null) navigateToBlock(cratePos, 1.25);
                else getNavigation().moveTo(dest.x, dest.y, dest.z, 1.25);
            }
        }
    }

    private boolean isWalkableStandPos(BlockPos p) {
        return level().getBlockState(p).getCollisionShape(level(), p).isEmpty()
                && level().getBlockState(p.above()).getCollisionShape(level(), p.above()).isEmpty()
                && !level().getBlockState(p.below()).getCollisionShape(level(), p.below()).isEmpty();
    }

    private Vec3 bestApproachPos(BlockPos target) {
        Vec3 best = null;
        double bestDist = Double.MAX_VALUE;
        int[][] cardinalDirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int dy = 0; dy >= -1; dy--) {
            for (int[] d : cardinalDirs) {
                BlockPos p = target.offset(d[0], dy, d[1]);
                if (isWalkableStandPos(p)) {
                    double dist = distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    }
                }
            }
        }
        if (best != null) return best;
        int[][] diagDirs = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int dy = 0; dy >= -1; dy--) {
            for (int[] d : diagDirs) {
                BlockPos p = target.offset(d[0], dy, d[1]);
                if (isWalkableStandPos(p)) {
                    double dist = distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    }
                }
            }
        }
        return best != null ? best : new Vec3(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
    }

    private boolean navigateToBlock(BlockPos target, double speed) {
        int[][] cardinalDirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int[][] diagDirs = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        List<BlockPos> cardinal = new ArrayList<>();
        List<BlockPos> diagonal = new ArrayList<>();
        for (int dy = 0; dy >= -1; dy--) {
            for (int[] d : cardinalDirs) {
                BlockPos p = target.offset(d[0], dy, d[1]);
                if (isWalkableStandPos(p)) cardinal.add(p);
            }
            for (int[] d : diagDirs) {
                BlockPos p = target.offset(d[0], dy, d[1]);
                if (isWalkableStandPos(p)) diagonal.add(p);
            }
        }
        cardinal.sort((a, b) -> Double.compare(
                distanceToSqr(a.getX() + 0.5, a.getY(), a.getZ() + 0.5),
                distanceToSqr(b.getX() + 0.5, b.getY(), b.getZ() + 0.5)));
        diagonal.sort((a, b) -> Double.compare(
                distanceToSqr(a.getX() + 0.5, a.getY(), a.getZ() + 0.5),
                distanceToSqr(b.getX() + 0.5, b.getY(), b.getZ() + 0.5)));
        List<BlockPos> candidates = new ArrayList<>(cardinal.size() + diagonal.size());
        candidates.addAll(cardinal);
        candidates.addAll(diagonal);
        for (BlockPos p : candidates) {
            if (blockPosition().equals(p)) {
                getMoveControl().setWantedPosition(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, speed);
                return true;
            }
            Path path = getNavigation().createPath(p, 0);
            if (path != null && path.canReach()) {
                return getNavigation().moveTo(path, speed);
            }
        }
        Vec3 approach = bestApproachPos(target);
        Path fb = getNavigation().createPath(approach.x, approach.y, approach.z, 0);
        if (fb != null && getNavigation().moveTo(fb, speed)) return true;
        return getNavigation().moveTo(approach.x, approach.y, approach.z, speed);
    }

    /** Out of combat with loot in backpack: deposit it into the nearest supply crate within 64 blocks. */
    class DepositLootGoal extends Goal {
        private BlockPos cratePos = null;
        private int timeout = 0;
        private int repath = 0;
        DepositLootGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (level().isClientSide || eatingTicks > 0 || depositCooldown > 0 || retreating) return false;
            if ((tickCount + getId()) % 20 != 0) return false;
            if (!hasLoot() || !outOfCombat()) return false;
            cratePos = findAnyCrate(true);
            return cratePos != null;
        }
        @Override public boolean canContinueToUse() {
            return cratePos != null && timeout > 0 && outOfCombat() && hasLoot()
                    && level().getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity;
        }
        @Override public void start() { timeout = 600; repath = 0; }
        @Override public void stop() {
            cratePos = null;
            navMob().getNavigation().stop();
            depositCooldown = 200;
        }
        @Override public void tick() {
            if (cratePos == null) return;
            timeout--;
            Vec3 dest = Vec3.atCenterOf(cratePos);
            if (position().distanceTo(dest) <= 2.75) {
                if (level().getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity crate) depositLootInto(crate);
                timeout = 0;
                return;
            }
            if (isPassenger()) steerMountToward(dest, 0.3);
            else if (--repath <= 0) {
                repath = 20;
                navigateToBlock(cratePos, 1.1);
            }
        }
    }

    // ---------- Supply crate ----------
    private int ordinaryFoodCount() {
        int n = 0;
        for (int i = 6; i < INV_SIZE; i++) {
            ItemStack s = inventory.getItem(i);
            if (!s.isEmpty() && s.isEdible() && !s.is(Items.ROTTEN_FLESH) && !s.is(Items.GOLDEN_APPLE) && !s.is(Items.ENCHANTED_GOLDEN_APPLE)) n += s.getCount();
        }
        return n;
    }

    private static double durabilityFraction(ItemStack s) {
        if (s.isEmpty() || !s.isDamageableItem() || s.getMaxDamage() <= 0) return 1.0;
        return (double) (s.getMaxDamage() - s.getDamageValue()) / s.getMaxDamage();
    }

    /** Inventory slots holding worn equipment (patrol/knight bow lives in slot 7). */
    private int[] equipmentSlots() {
        return (soldierClass == SoldierClass.PATROL || soldierClass == SoldierClass.KNIGHT)
                ? new int[]{0, 1, 2, 3, 4, 5, 7} : new int[]{0, 1, 2, 3, 4, 5};
    }

    private boolean usesShield() {
        return soldierClass == SoldierClass.SOLDIER || soldierClass == SoldierClass.CAVALRY
                || soldierClass == SoldierClass.ELITE || soldierClass == SoldierClass.KNIGHT;
    }

    private boolean wearsHelmet() {
        return soldierClass != SoldierClass.MINER && soldierClass != SoldierClass.FARMER;
    }

    private static @Nullable EquipmentSlot armorSlotFor(int invSlot) {
        return switch (invSlot) {
            case 1 -> EquipmentSlot.HEAD;
            case 2 -> EquipmentSlot.CHEST;
            case 3 -> EquipmentSlot.LEGS;
            case 4 -> EquipmentSlot.FEET;
            default -> null;
        };
    }

    private static int armorDefenseOf(ItemStack s) {
        return s.getItem() instanceof ArmorItem ai ? ai.getDefense() : 0;
    }

    private int carriedArrows() {
        int n = 0;
        for (int i = 6; i < INV_SIZE; i++) {
            ItemStack st = inventory.getItem(i);
            if (st.getItem() instanceof ArrowItem) n += st.getCount();
        }
        return n;
    }

    private int mergeIntoBackpack(ItemStack stack, int want) {
        int moved = 0;
        for (int b = 6; b < INV_SIZE && moved < want; b++) {
            ItemStack cur = inventory.getItem(b);
            if (!cur.isEmpty() && ItemStack.isSameItemSameTags(cur, stack) && cur.getCount() < cur.getMaxStackSize()) {
                int add = Math.min(want - moved, cur.getMaxStackSize() - cur.getCount());
                cur.grow(add);
                moved += add;
            }
        }
        for (int b = 6; b < INV_SIZE && moved < want; b++) {
            if (inventory.getItem(b).isEmpty()) {
                int add = Math.min(want - moved, stack.getMaxStackSize());
                ItemStack copy = stack.copy();
                copy.setCount(add);
                inventory.setItem(b, copy);
                moved += add;
            }
        }
        return moved;
    }

    private boolean needsSupply() {
        if (ordinaryFoodCount() < 2) return true;
        if (soldierClass == SoldierClass.CROSSBOWMAN && carriedArrows() < crossbowMinArrows()) return true;
        for (int slot = 1; slot <= 4; slot++) {
            if (slot == 1 && !wearsHelmet()) continue;
            if (inventory.getItem(slot).isEmpty()) return true;
        }
        if (usesShield() && inventory.getItem(5).isEmpty()) return true;
        for (int slot : equipmentSlots()) {
            ItemStack s = inventory.getItem(slot);
            if (!s.isEmpty() && s.isDamageableItem() && durabilityFraction(s) < 0.20) return true;
        }
        return false;
    }

    private boolean crateHasUseful(SupplyCrateBlockEntity crate) {
        boolean needFood = ordinaryFoodCount() < 2;
        boolean needArrows = soldierClass == SoldierClass.CROSSBOWMAN && carriedArrows() < crossbowMinArrows();
        for (int i = 0; i < crate.getContainerSize(); i++) {
            ItemStack s = crate.getItem(i);
            if (s.isEmpty()) continue;
            if (needFood && s.isEdible() && !s.is(Items.GOLDEN_APPLE) && !s.is(Items.ENCHANTED_GOLDEN_APPLE)) return true;
            if (needArrows && s.getItem() instanceof ArrowItem) return true;
            for (int slot = 1; slot <= 4; slot++) {
                if (slot == 1 && !wearsHelmet()) continue;
                EquipmentSlot eq = armorSlotFor(slot);
                ItemStack worn = inventory.getItem(slot);
                if (worn.isEmpty()) {
                    if (s.getCount() == 1 && s.getItem() instanceof ArmorItem ai
                            && ai.getEquipmentSlot() == eq && durabilityFraction(s) >= 0.25) return true;
                } else if (worn.isDamageableItem() && durabilityFraction(worn) < 0.20 && s.getCount() == 1) {
                    if (s.is(worn.getItem()) && durabilityFraction(s) > durabilityFraction(worn)) return true;
                    if (s.getItem() instanceof ArmorItem ai && ai.getEquipmentSlot() == eq
                            && durabilityFraction(s) >= 0.50 && ai.getDefense() >= armorDefenseOf(worn)) return true;
                }
            }
            if (usesShield()) {
                ItemStack shield = inventory.getItem(5);
                if (shield.isEmpty() && s.getCount() == 1 && s.is(Items.SHIELD) && durabilityFraction(s) >= 0.25) return true;
            }
            for (int slot : equipmentSlots()) {
                ItemStack worn = inventory.getItem(slot);
                if (!worn.isEmpty() && worn.isDamageableItem() && durabilityFraction(worn) < 0.20
                        && s.getCount() == 1 && s.is(worn.getItem()) && durabilityFraction(s) > durabilityFraction(worn))
                    return true;
            }
        }
        return false;
    }

    private BlockPos findSupplyCrate() {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos best = null;
        double bestDist = 64.0 * 64.0;
        for (GlobalPos gp : SupplyCrateBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            BlockPos pos = gp.pos();
            double d = distanceToSqr(Vec3.atCenterOf(pos));
            if (d > bestDist || !sl.hasChunkAt(pos)) continue;
            if (sl.getBlockEntity(pos) instanceof SupplyCrateBlockEntity crate && crateHasUseful(crate)) {
                best = pos;
                bestDist = d;
            }
        }
        return best;
    }

    private void resupplyFrom(SupplyCrateBlockEntity crate) {
        // food: top ordinary food up to 8 (golden apples stay in the crate as reserves)
        for (int i = 0; i < crate.getContainerSize() && ordinaryFoodCount() < 8; i++) {
            ItemStack s = crate.getItem(i);
            if (s.isEmpty() || !s.isEdible() || s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE)) continue;
            int moved = mergeIntoBackpack(s, Math.min(8 - ordinaryFoodCount(), s.getCount()));
            if (moved > 0) crate.removeItem(i, moved);
        }
        // crossbowman: top arrows up to 64 (or 128 with repeating crossbow)
        if (soldierClass == SoldierClass.CROSSBOWMAN) {
            int maxArrows = crossbowMaxArrows();
            for (int i = 0; i < crate.getContainerSize() && carriedArrows() < maxArrows; i++) {
                ItemStack s = crate.getItem(i);
                if (!(s.getItem() instanceof ArrowItem)) continue;
                int moved = mergeIntoBackpack(s, Math.min(maxArrows - carriedArrows(), s.getCount()));
                if (moved > 0) crate.removeItem(i, moved);
            }
        }
        // empty armor slots: fill with best same-slot armor (>= 25% durability)
        for (int slot = 1; slot <= 4; slot++) {
            if (slot == 1 && !wearsHelmet()) continue;
            if (!inventory.getItem(slot).isEmpty()) continue;
            EquipmentSlot eq = armorSlotFor(slot);
            int bestSlot = -1;
            int bestDef = -1;
            double bestFrac = 0.0;
            for (int i = 0; i < crate.getContainerSize(); i++) {
                ItemStack s = crate.getItem(i);
                if (s.getCount() != 1 || !(s.getItem() instanceof ArmorItem ai) || ai.getEquipmentSlot() != eq) continue;
                double frac = durabilityFraction(s);
                if (frac < 0.25) continue;
                int def = ai.getDefense();
                if (def > bestDef || (def == bestDef && frac > bestFrac)) {
                    bestDef = def;
                    bestFrac = frac;
                    bestSlot = i;
                }
            }
            if (bestSlot >= 0) {
                ItemStack replacement = crate.getItem(bestSlot);
                crate.setItem(bestSlot, ItemStack.EMPTY);
                inventory.setItem(slot, replacement);
            }
        }
        // empty shield slot: fill with shield (>= 25% durability)
        if (usesShield() && inventory.getItem(5).isEmpty()) {
            int bestSlot = -1;
            double bestFrac = 0.0;
            for (int i = 0; i < crate.getContainerSize(); i++) {
                ItemStack s = crate.getItem(i);
                if (s.getCount() == 1 && s.is(Items.SHIELD)) {
                    double frac = durabilityFraction(s);
                    if (frac >= 0.25 && frac > bestFrac) {
                        bestFrac = frac;
                        bestSlot = i;
                    }
                }
            }
            if (bestSlot >= 0) {
                ItemStack replacement = crate.getItem(bestSlot);
                crate.setItem(bestSlot, ItemStack.EMPTY);
                inventory.setItem(5, replacement);
            }
        }
        // worn-out equipment (<20%): swap for better same-type item or same/higher defense armor (>=50%)
        for (int slot : equipmentSlots()) {
            ItemStack worn = inventory.getItem(slot);
            if (worn.isEmpty() || !worn.isDamageableItem() || durabilityFraction(worn) >= 0.20) continue;
            EquipmentSlot eq = armorSlotFor(slot);
            int wornDef = armorDefenseOf(worn);
            double wornFrac = durabilityFraction(worn);
            int bestSlot = -1;
            int bestDef = -1;
            double bestFrac = wornFrac;
            for (int i = 0; i < crate.getContainerSize(); i++) {
                ItemStack s = crate.getItem(i);
                if (s.getCount() != 1) continue;
                double frac = durabilityFraction(s);
                boolean sameBetter = s.is(worn.getItem()) && frac > wornFrac;
                boolean armorUpgrade = eq != null && s.getItem() instanceof ArmorItem ai
                        && ai.getEquipmentSlot() == eq && frac >= 0.50 && ai.getDefense() >= wornDef;
                if (!sameBetter && !armorUpgrade) continue;
                int def = eq != null ? armorDefenseOf(s) : 0;
                if (bestSlot < 0 || def > bestDef || (def == bestDef && frac > bestFrac)) {
                    bestDef = def;
                    bestFrac = frac;
                    bestSlot = i;
                }
            }
            if (bestSlot >= 0) {
                ItemStack replacement = crate.getItem(bestSlot);
                crate.setItem(bestSlot, worn);
                inventory.setItem(slot, replacement);
            }
        }
        crate.setChanged();
        syncEquipment();
        if (level() instanceof ServerLevel sl) {
            sl.playSound(null, blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.8f, 1.0f);
            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.8, getZ(), 10, 0.4, 0.4, 0.4, 0.05);
        }
    }

    /**
     * Out of combat (or crossbowman completely out of arrows), a soldier short on food,
     * arrows, or equipment/armor durability walks to the nearest useful supply crate within 64 blocks.
     */
    class SupplyGoal extends Goal {
        private BlockPos cratePos = null;
        private int timeout = 0;
        private int repath = 0;
        SupplyGoal() { setFlags(EnumSet.of(Flag.MOVE)); }

        @Override public boolean canUse() {
            boolean urgentAmmo = soldierClass == SoldierClass.CROSSBOWMAN && carriedArrows() == 0;
            if (level().isClientSide || eatingTicks > 0 || (supplyCooldown > 0 && !urgentAmmo)) return false;
            if ((tickCount + getId()) % 20 != 0) return false;
            if (!needsSupply() || (!outOfCombat() && !urgentAmmo)) return false;
            cratePos = findSupplyCrate();
            return cratePos != null;
        }

        @Override public boolean canContinueToUse() {
            boolean urgentAmmo = soldierClass == SoldierClass.CROSSBOWMAN && carriedArrows() == 0;
            return cratePos != null && timeout > 0 && (outOfCombat() || urgentAmmo)
                    && level().getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity;
        }

        @Override public void start() { timeout = 600; repath = 0; }

        @Override public void stop() {
            cratePos = null;
            navMob().getNavigation().stop();
            supplyCooldown = 200;
        }

        @Override public void tick() {
            if (cratePos == null) return;
            timeout--;
            Vec3 dest = Vec3.atCenterOf(cratePos);
            if (position().distanceTo(dest) <= 2.75) {
                if (level().getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity crate) resupplyFrom(crate);
                timeout = 0;
                return;
            }
            if (isPassenger()) {
                steerMountToward(dest, 0.3);
            } else if (--repath <= 0) {
                repath = 20;
                navigateToBlock(cratePos, 1.1);
            }
        }
    }


    // ---------- Ammo runner (v2.3) ----------

    private BlockPos findLowArrowTower() {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos best = null;
        double bestDist = 64.0 * 64.0;
        for (GlobalPos gp : ArrowTowerBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            BlockPos pos = gp.pos();
            double d = distanceToSqr(Vec3.atCenterOf(pos));
            if (d > bestDist || !sl.hasChunkAt(pos)) continue;
            if (sl.getBlockEntity(pos) instanceof ArrowTowerBlockEntity tower && tower.needsRefill()) {
                best = pos; bestDist = d;
            }
        }
        return best;
    }

    private BlockPos findArrowCrate() {
        if (!(level() instanceof ServerLevel sl)) return null;
        BlockPos best = null;
        double bestDist = 64.0 * 64.0;
        for (GlobalPos gp : SupplyCrateBlockEntity.REGISTRY) {
            if (!gp.dimension().equals(sl.dimension())) continue;
            BlockPos pos = gp.pos();
            double d = distanceToSqr(Vec3.atCenterOf(pos));
            if (d > bestDist || !sl.hasChunkAt(pos)) continue;
            if (sl.getBlockEntity(pos) instanceof SupplyCrateBlockEntity crate) {
                for (int i = 0; i < crate.getContainerSize(); i++) {
                    if (crate.getItem(i).is(Items.ARROW)) { best = pos; bestDist = d; break; }
                }
            }
        }
        return best;
    }

    private int takeArrowsFromCrate(SupplyCrateBlockEntity crate, int want) {
        int taken = 0;
        for (int i = 0; i < crate.getContainerSize() && taken < want; i++) {
            ItemStack st = crate.getItem(i);
            if (!st.is(Items.ARROW)) continue;
            int move = Math.min(want - taken, st.getCount());
            int placed = 0;
            for (int b = 6; b < INV_SIZE && placed < move; b++) {
                ItemStack cur = inventory.getItem(b);
                if (cur.is(Items.ARROW) && cur.getCount() < 64) {
                    int add = Math.min(move - placed, 64 - cur.getCount());
                    cur.grow(add); placed += add;
                }
            }
            for (int b = 6; b < INV_SIZE && placed < move; b++) {
                if (inventory.getItem(b).isEmpty()) {
                    int add = Math.min(move - placed, 64);
                    inventory.setItem(b, new ItemStack(Items.ARROW, add));
                    placed += add;
                }
            }
            if (placed > 0) { crate.removeItem(i, placed); taken += placed; }
        }
        if (taken > 0) crate.setChanged();
        return taken;
    }

    private int depositArrowsToTower(ArrowTowerBlockEntity tower) {
        int moved = 0;
        for (int b = 6; b < INV_SIZE; b++) {
            ItemStack st = inventory.getItem(b);
            if (!st.is(Items.ARROW)) continue;
            int accepted = tower.insertArrows(st.getCount());
            if (accepted > 0) {
                st.shrink(accepted);
                moved += accepted;
                if (st.isEmpty()) inventory.setItem(b, ItemStack.EMPTY);
            }
            if (tower.isFull()) break;
        }
        return moved;
    }

    /**
     * Ammo runner logistics (v2.3): when an arrow tower within 64 blocks
     * drops below the refill trigger, haul plain arrows from the nearest
     * supply crate (weaponsmiths stock it) to the tower, up to 64 per
     * trip, repeating trips until the tower is full (384) or the crate
     * runs out. FleeGoal outranks this goal, so the runner dodges away
     * from nearby enemies instead of hauling through a fight, then
     * resumes once clear.
     */
    class AmmoRunGoal extends Goal {
        private BlockPos towerPos = null;
        private BlockPos cratePos = null;
        private boolean toTower = false;
        private int timeout = 0;
        private int repath = 0;
        AmmoRunGoal() { setFlags(EnumSet.of(Flag.MOVE)); }

        @Override public boolean canUse() {
            if (level().isClientSide || eatingTicks > 0 || ammoCooldown > 0 || retreating) return false;
            if (getMode() == MODE_STAY) return false;
            if ((tickCount + getId()) % 20 != 0) return false;
            towerPos = findLowArrowTower();
            if (towerPos == null) return false;
            cratePos = findArrowCrate();
            if (carriedArrows() <= 0 && cratePos == null) return false;
            toTower = carriedArrows() >= 64 || cratePos == null;
            return true;
        }

        @Override public boolean canContinueToUse() {
            return towerPos != null && timeout > 0 && !retreating
                    && level().getBlockEntity(towerPos) instanceof ArrowTowerBlockEntity tower
                    && !tower.isFull();
        }

        @Override public void start() { timeout = 3600; repath = 0; }

        @Override public void stop() {
            towerPos = null; cratePos = null;
            navMob().getNavigation().stop();
            ammoCooldown = 100;
        }

        private void moveToward(BlockPos target) {
            if (--repath <= 0) {
                repath = 20;
                navigateToBlock(target, 1.15);
            }
        }

        @Override public void tick() {
            if (towerPos == null) return;
            timeout--;
            if (!(level().getBlockEntity(towerPos) instanceof ArrowTowerBlockEntity tower)) { timeout = 0; return; }
            if (tower.isFull()) { timeout = 0; return; }
            if (!toTower) {
                if (cratePos == null
                        || !(level().getBlockEntity(cratePos) instanceof SupplyCrateBlockEntity crate)) {
                    if (carriedArrows() > 0) toTower = true; else timeout = 0;
                    return;
                }
                Vec3 dest = Vec3.atCenterOf(cratePos);
                if (position().distanceTo(dest) <= 2.75) {
                    int want = Math.min(64 - carriedArrows(),
                            ArrowTowerBlockEntity.MAX_ARROWS - tower.arrowCount());
                    if (want > 0) takeArrowsFromCrate(crate, want);
                    if (carriedArrows() > 0) {
                        toTower = true; repath = 0;
                        level().playSound(null, blockPosition(), SoundEvents.ITEM_PICKUP,
                                SoundSource.NEUTRAL, 0.8f, 1.1f);
                    } else timeout = 0; // crate ran out of arrows
                    return;
                }
                moveToward(cratePos);
            } else {
                Vec3 dest = Vec3.atCenterOf(towerPos);
                double horiz = Math.sqrt(Math.pow(getX() - dest.x, 2) + Math.pow(getZ() - dest.z, 2));
                // deposit from beside/below the tower (it may sit on a wall)
                if (horiz <= 3.0 && Math.abs(getY() - dest.y) <= 5.0) {
                    int moved = depositArrowsToTower(tower);
                    if (moved > 0) {
                        addXp(moved >= 32 ? 4 : 2);
                        level().playSound(null, blockPosition(), SoundEvents.ITEM_PICKUP,
                                SoundSource.NEUTRAL, 0.8f, 0.9f);
                        if (level() instanceof ServerLevel sl)
                            sl.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                                    getX(), getY() + 1.8, getZ(), 8, 0.4, 0.4, 0.4, 0.05);
                    }
                    if (tower.isFull()) { timeout = 0; return; }
                    cratePos = findArrowCrate();
                    if (cratePos == null && carriedArrows() <= 0) { timeout = 0; return; }
                    toTower = carriedArrows() >= 64 || cratePos == null;
                    repath = 0;
                    return;
                }
                moveToward(towerPos);
            }
        }
    }

    /**
     * Mop-up pursuit (v1.0.8): after a fight, if the last enemy was lost
     * (scattered/wandered out of scan range) and no target is currently
     * acquired, move to the last known enemy position and re-scan there.
     * The wide scan in tick() usually re-acquires leftovers first; this
     * covers enemies beyond scan range of the soldier's current spot.
     * Arriving and finding nothing ends the pursuit early so the soldier
     * returns to its guard post instead of waiting out the full window.
     * Never runs while retreating, eating, or outside guard/patrol modes,
     * and the destination is clamped to PURSUIT_RADIUS of the guard post.
     */
    class PursuitGoal extends Goal {
        private int repath = 0;
        private int failCount = 0;
        PursuitGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (retreating || eatingTicks > 0 || isNonCombat()) return false;
            if (getMode() != MODE_GUARD && getMode() != MODE_PATROL) return false;
            if (getTarget() != null || pursuitTicks <= 0 || lastEnemyPos == null) return false;
            if (isRangedWallDefender() && (isElevatedGuardPost() || getY() - lastEnemyPos.y >= 2.0)) {
                pursuitTicks = 0;
                lastEnemyPos = null;
                return false;
            }
            double dx = lastEnemyPos.x - getX(), dz = lastEnemyPos.z - getZ();
            double horizDistSqr = dx * dx + dz * dz;
            if (horizDistSqr <= 25.0 && Math.abs(lastEnemyPos.y - navMob().getY()) >= 2.5) return false;
            return position().distanceTo(lastEnemyPos) > 6.0;
        }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void start() { failCount = 0; repath = 0; }
        @Override public void stop() { navMob().getNavigation().stop(); }
        @Override public void tick() {
            if (lastEnemyPos == null) return;
            Vec3 guard = Vec3.atCenterOf(getGuardPos());
            Vec3 dest = lastEnemyPos;
            if (dest.distanceTo(guard) > PURSUIT_RADIUS)
                dest = guard.add(dest.subtract(guard).normalize().scale(PURSUIT_RADIUS));
            double dx = dest.x - getX(), dz = dest.z - getZ();
            double horizDistSqr = dx * dx + dz * dz;
            double absDy = Math.abs(dest.y - navMob().getY());
            if (position().distanceTo(dest) <= 4.0 || (horizDistSqr <= 16.0 && absDy >= 2.5)) {
                // reached last known spot (or directly above/below it); stop pursuing
                pursuitTicks = 0;
                lastEnemyPos = null;
                navMob().getNavigation().stop();
                return;
            }
            if (isPassenger()) steerMountToward(dest, 0.3);
            else if (--repath <= 0) {
                repath = 15;
                Path p = getNavigation().createPath(BlockPos.containing(dest), 2);
                if (p == null || (!p.canReach() && absDy >= 2.5)) {
                    if (++failCount >= 3) {
                        pursuitTicks = 0;
                        lastEnemyPos = null;
                        navMob().getNavigation().stop();
                        return;
                    }
                } else {
                    failCount = 0;
                    getNavigation().moveTo(p, 1.15);
                }
            }
        }
    }

    /** Answer a Watchtower beacon reinforcement call using 20-block waypoints. */
    class ReinforceGoal extends Goal {
        private int repath = 0;
        ReinforceGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            return isReinforcing() && !isNonCombat() && !retreating && eatingTicks <= 0
                    && getMode() != MODE_FOLLOW && getMode() != MODE_STAY
                    && getTarget() == null
                    && distanceToSqr(Vec3.atCenterOf(reinforcePos)) > 10.0 * 10.0;
        }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void start() { repath = 0; }
        @Override public void tick() {
            Vec3 dest = Vec3.atCenterOf(reinforcePos);
            double dist = position().distanceTo(dest);
            Vec3 step = dist > 24.0
                    ? position().add(dest.subtract(position()).normalize().scale(20.0))
                    : dest;
            if (isPassenger()) {
                steerMountToward(step, 0.34);
                return;
            }
            if (--repath <= 0 || navMob().getNavigation().isDone()) {
                repath = 15;
                int sx = (int) Math.floor(step.x), sz = (int) Math.floor(step.z);
                double sy = step.y;
                if (dist > 24.0 && level().hasChunk(sx >> 4, sz >> 4)) {
                    sy = level().getHeight(
                            net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                            sx, sz);
                }
                navMob().getNavigation().moveTo(step.x, sy, step.z, 1.25);
            }
        }
    }

    /** Night rest (v2.1): bound soldiers return to the barracks at night
     *  and recover there; combat, eating, supply and pursuit take priority,
     *  and at dawn the guard/patrol goal takes them back to their post. */
    class BarracksRestGoal extends Goal {
        private int repath = 0;
        BarracksRestGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (isReinforcing()) return false;
            if ((soldierClass == SoldierClass.ARCHER || soldierClass == SoldierClass.CROSSBOWMAN)
                    && getHealth() >= getMaxHealth() - 0.5f
                    && barracksPos != null && getGuardPos().getY() >= barracksPos.getY() + 3) {
                return false;
            }
            return (getMode() == MODE_GUARD || getMode() == MODE_PATROL)
                    && getTarget() == null && eatingTicks <= 0 && pursuitTicks <= 0
                    && !level().isDay() && hasValidBarracks();
        }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void tick() {
            Vec3 dest = Vec3.atCenterOf(barracksPos);
            if (distanceToSqr(dest) > 4 * 4) {
                if (isPassenger()) steerMountToward(dest, 0.3);
                else if (--repath <= 0) {
                    repath = 20;
                    getNavigation().moveTo(dest.x, dest.y, dest.z, 1.0);
                }
            } else if (!isPassenger()) {
                getNavigation().stop();
            }
        }
    }

    class GuardPatrolGoal extends Goal {
        private int wait = 0;
        private Vec3 patrolDest = null;
        GuardPatrolGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            return (getMode() == MODE_GUARD || getMode() == MODE_PATROL) && getTarget() == null && eatingTicks <= 0;
        }
        @Override public void tick() {
            BlockPos g = isReinforcing() ? reinforcePos : getGuardPos();
            boolean elevatedRanged = !isReinforcing() && isRangedWallDefender() && isElevatedGuardPost();
            double radius = isReinforcing() ? 10.0
                    : (elevatedRanged ? 3.0
                    : (getMode() == MODE_PATROL ? (level().isDay() ? 32 : 12) : (soldierClass == SoldierClass.CAVALRY ? 16 : 8))); // night watch: patrol shrinks toward post
            if (distanceToSqr(Vec3.atCenterOf(g)) > (radius + 6) * (radius + 6)) {
                if (isPassenger()) steerMountToward(Vec3.atCenterOf(g), 0.3);
                else navMob().getNavigation().moveTo(g.getX() + 0.5, g.getY(), g.getZ() + 0.5, 1.1);
                return;
            }
            if (isPassenger()) {
                if (patrolDest == null || position().distanceTo(patrolDest) < 1.5) {
                    if (wait-- > 0) return;
                    wait = 60 + random.nextInt(120);
                    double a = random.nextDouble() * Math.PI * 2;
                    double r = random.nextDouble() * radius;
                    patrolDest = new Vec3(g.getX() + 0.5 + Math.cos(a) * r, g.getY(), g.getZ() + 0.5 + Math.sin(a) * r);
                }
                steerMountToward(patrolDest, 0.16);
                return;
            }
            if (navMob().getNavigation().isDone()) {
                if (wait-- > 0) return;
                wait = 60 + random.nextInt(120);
                if (elevatedRanged) {
                    for (int attempt = 0; attempt < 6; attempt++) {
                        double a = random.nextDouble() * Math.PI * 2;
                        double r = 0.5 + random.nextDouble() * (radius - 0.5);
                        BlockPos cand = BlockPos.containing(g.getX() + 0.5 + Math.cos(a) * r, g.getY(), g.getZ() + 0.5 + Math.sin(a) * r);
                        if (!isWalkableStandPos(cand)) continue;
                        Path p = navMob().getNavigation().createPath(cand, 0);
                        if (pathStaysElevated(p, g.getY() - 1)) {
                            navMob().getNavigation().moveTo(p, 0.8);
                            break;
                        }
                    }
                    return;
                }
                double a = random.nextDouble() * Math.PI * 2;
                double r = random.nextDouble() * radius;
                navMob().getNavigation().moveTo(g.getX() + 0.5 + Math.cos(a) * r, g.getY(), g.getZ() + 0.5 + Math.sin(a) * r, 0.8);
            }
        }
    }

    class FollowOwnerGoal extends Goal {
        FollowOwnerGoal() { setFlags(EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() { return getMode() == MODE_FOLLOW && getTarget() == null; }
        @Override public void tick() {
            Player owner = null;
            if (ownerUUID != null) owner = level().getPlayerByUUID(ownerUUID);
            if (owner == null) owner = level().getNearestPlayer(VillagerSoldierEntity.this, 48);
            if (owner == null) return;
            double d = distanceTo(owner);
            if (d > 24 && !isPassenger()) teleportTo(owner.getX() + 1, owner.getY(), owner.getZ() + 1);
            else if (d > 4) getNavigation().moveTo(owner, 1.15);
            else getNavigation().stop();
        }
    }
}
