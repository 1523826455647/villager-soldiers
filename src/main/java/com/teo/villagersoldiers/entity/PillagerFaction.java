package com.teo.villagersoldiers.entity;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedCrossbowAttackGoal;
import net.minecraft.world.entity.monster.AbstractIllager;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pillager faction refit (v2.5): vanilla raid mobs get real equipment and
 * roles, mirroring the undead legion. Applied on EntityJoinLevelEvent so
 * raid spawns, patrols and summon commands all get refitted exactly once
 * (persistent-data tag guards against re-equip on chunk reload).
 *
 * - Pillager: leather chestplate + chainmail leggings, Quick Charge I crossbow.
 * - Vindicator: Sharpness II iron axe, chainmail chestplate + iron helmet
 *   (axe breaks shields, the faction's line-breaker).
 * - Evoker: offhand totem of undying, revives once at half health.
 *   Vex summoning is capped (v2.5.2): at most 4 living vexes per evoker
 *   (vanilla stops at 8 nearby), 10s between summon batches, and the
 *   totem revive restarts that cooldown — two evokers plus a revive used
 *   to stack 9+ vexes and shred the backline.
 * - Ravager: carries a pillager crossbow rider, charge attack with knockback.
 * - Witch: aims splash potions at the densest soldier cluster, throws
 *   healing potions at wounded vindicators.
 * - Pillager Captain (new): HP 50, diamond axe, iron armor, shield, ominous
 *   banner; nearby illagers gain Strength I while he lives; when he dies the
 *   whole squad's morale breaks and they flee briefly.
 */
public final class PillagerFaction {
    private PillagerFaction() {}

    private static final String REFIT_TAG = "VSRefit";
    private static final Set<Witch> WITCHES = ConcurrentHashMap.newKeySet();
    private static final Set<Ravager> RAVAGERS = ConcurrentHashMap.newKeySet();
    private static final List<Ravager> PENDING_RIDERS = new ArrayList<>();
    private static int tickCounter = 0;

    // ---------------- join hook / refit ----------------

    /**
     * Called from EntityJoinLevelEvent (server side only).
     * Returns true if the join must be cancelled (vex over the cap/cooldown).
     */
    public static boolean onJoin(net.minecraft.world.entity.Entity entity, boolean loadedFromDisk) {
        if (entity instanceof Vex vex) {
            return !loadedFromDisk && vexOverLimit(vex);
        }
        if (entity instanceof Witch witch && !(witch instanceof UndeadLegion.WitchPriest)) {
            WITCHES.add(witch);
        }
        if (entity instanceof Ravager ravager) {
            RAVAGERS.add(ravager);
            if (!ravager.getPersistentData().getBoolean(REFIT_TAG)) {
                ravager.getPersistentData().putBoolean(REFIT_TAG, true);
                synchronized (PENDING_RIDERS) { PENDING_RIDERS.add(ravager); }
            }
            return false;
        }
        if (!(entity instanceof Mob mob)) return false;
        if (mob instanceof PillagerCaptain) return false; // equips itself
        if (mob.getPersistentData().getBoolean(REFIT_TAG)) return false;
        if (mob instanceof Pillager pillager) {
            mob.getPersistentData().putBoolean(REFIT_TAG, true);
            ItemStack crossbow = UndeadLegion.worn(Items.CROSSBOW, 0.1);
            crossbow.enchant(Enchantments.QUICK_CHARGE, 1);
            pillager.setItemSlot(EquipmentSlot.MAINHAND, crossbow);
            pillager.setItemSlot(EquipmentSlot.CHEST, UndeadLegion.worn(Items.LEATHER_CHESTPLATE, 0.1));
            pillager.setItemSlot(EquipmentSlot.LEGS, UndeadLegion.worn(Items.CHAINMAIL_LEGGINGS, 0.1));
            noDrop(pillager);
        } else if (mob instanceof Vindicator vindicator) {
            mob.getPersistentData().putBoolean(REFIT_TAG, true);
            ItemStack axe = UndeadLegion.worn(Items.IRON_AXE, 0.1);
            axe.enchant(Enchantments.SHARPNESS, 2);
            vindicator.setItemSlot(EquipmentSlot.MAINHAND, axe);
            vindicator.setItemSlot(EquipmentSlot.CHEST, UndeadLegion.worn(Items.CHAINMAIL_CHESTPLATE, 0.1));
            vindicator.setItemSlot(EquipmentSlot.HEAD, UndeadLegion.worn(Items.IRON_HELMET, 0.1));
            noDrop(vindicator);
        } else if (mob instanceof Evoker evoker) {
            mob.getPersistentData().putBoolean(REFIT_TAG, true);
            evoker.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            noDrop(evoker);
        }
        return false;
    }

    // ---------------- vex summon cap (v2.5.2) ----------------

    private static final int VEX_CAP_PER_EVOKER = 4;      // vanilla: stops at 8 nearby
    private static final long VEX_SUMMON_COOLDOWN = 200;  // 10 seconds between batches
    private static final String VEX_SUMMON_TICK = "VSVexSummonTick";

    /**
     * Intercept each freshly summoned vex at join time. Vanilla summons 3
     * per cast; vexes of one cast join on the same tick, so the cooldown
     * only blocks a new batch, and the cap counts this evoker's living
     * vexes anywhere in the level. Command-summoned vexes (no evoker
     * owner) and chunk-reloaded vexes are untouched.
     */
    private static boolean vexOverLimit(Vex vex) {
        if (!(vex.getOwner() instanceof Evoker evoker)) return false;
        if (!(vex.level() instanceof ServerLevel sl)) return false;
        long now = sl.getGameTime();
        CompoundTag data = evoker.getPersistentData();
        if (data.contains(VEX_SUMMON_TICK)) {
            long last = data.getLong(VEX_SUMMON_TICK);
            if (now != last && now - last < VEX_SUMMON_COOLDOWN) return true;
            if (now != last) data.putLong(VEX_SUMMON_TICK, now);
        } else {
            data.putLong(VEX_SUMMON_TICK, now);
        }
        int alive = 0;
        for (net.minecraft.world.entity.Entity e : sl.getAllEntities()) {
            if (e instanceof Vex other && other != vex && other.isAlive()
                    && other.getOwner() == evoker) {
                if (++alive >= VEX_CAP_PER_EVOKER) return true;
            }
        }
        return false;
    }

    private static void noDrop(Mob mob) {
        for (EquipmentSlot slot : EquipmentSlot.values()) mob.setDropChance(slot, 0.0f);
    }

    // ---------------- evoker totem (half-health revive) ----------------

    /** Vanilla totem would revive at 1 HP; intercept for half health. */
    public static void onLivingHurt(LivingHurtEvent event) {
        if (!(event.getEntity() instanceof Evoker evoker)) return;
        if (evoker.level().isClientSide) return;
        if (!evoker.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return;
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        if (event.getAmount() < evoker.getHealth()) return;
        event.setCanceled(true);
        // Revive restarts the vex summon cooldown: no instant re-summon.
        evoker.getPersistentData().putLong(VEX_SUMMON_TICK, evoker.level().getGameTime());
        evoker.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        evoker.setHealth(evoker.getMaxHealth() * 0.5f);
        evoker.removeAllEffects();
        evoker.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 1));
        evoker.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 100, 1));
        evoker.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 200, 0));
        evoker.level().broadcastEntityEvent(evoker, (byte) 35); // totem particles
        evoker.playSound(SoundEvents.TOTEM_USE, 1.0f, 1.0f);
    }

    // ---------------- server tick: riders, witches, ravagers ----------------

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        // Spawn ravager riders one tick after the ravager joins (adding an
        // entity inside EntityJoinLevelEvent is unsafe).
        List<Ravager> pending;
        synchronized (PENDING_RIDERS) {
            pending = new ArrayList<>(PENDING_RIDERS);
            PENDING_RIDERS.clear();
        }
        for (Ravager ravager : pending) {
            if (ravager.isRemoved() || !(ravager.level() instanceof ServerLevel sl)) continue;
            if (!ravager.getPassengers().isEmpty()) continue;
            Pillager rider = EntityType.PILLAGER.create(sl);
            if (rider == null) continue;
            rider.moveTo(ravager.getX(), ravager.getY() + 2.2, ravager.getZ(),
                    ravager.getYRot(), 0);
            rider.setPersistenceRequired();
            sl.addFreshEntity(rider); // join hook refits his equipment
            rider.startRiding(ravager, true);
        }

        tickCounter++;
        if (tickCounter % 10 == 0) ravagerCharges();
        if (tickCounter % 20 == 0) witchSupport();
    }

    /** Ravager charge: dash at the target formation, knock soldiers flying. */
    private static void ravagerCharges() {
        Iterator<Ravager> it = RAVAGERS.iterator();
        while (it.hasNext()) {
            Ravager ravager = it.next();
            if (ravager.isRemoved() || !ravager.isAlive()) { it.remove(); continue; }
            if (!(ravager.level() instanceof ServerLevel)) continue;
            long now = ravager.level().getGameTime();
            long chargeUntil = ravager.getPersistentData().getLong("VSChargeUntil");
            if (now < chargeUntil) {
                // Mid-charge: bowl over soldiers in the way (once per soldier
                // per charge, tracked on the soldier).
                for (VillagerSoldierEntity s : ravager.level().getEntitiesOfClass(
                        VillagerSoldierEntity.class, ravager.getBoundingBox().inflate(1.6),
                        LivingEntity::isAlive)) {
                    if (s.getPersistentData().getLong("VSChargedAt") == chargeUntil) continue;
                    s.getPersistentData().putLong("VSChargedAt", chargeUntil);
                    Vec3 push = s.position().subtract(ravager.position());
                    if (push.lengthSqr() < 0.01) push = ravager.getLookAngle();
                    push = push.normalize().scale(1.1);
                    s.setDeltaMovement(push.x, 0.45, push.z);
                    s.hurt(ravager.damageSources().mobAttack(ravager), 4.0f);
                }
                continue;
            }
            LivingEntity target = ravager.getTarget();
            if (target == null || !target.isAlive()) continue;
            double dist = ravager.distanceTo(target);
            long cooldownUntil = ravager.getPersistentData().getLong("VSChargeCd");
            if (dist < 6 || dist > 18 || now < cooldownUntil) continue;
            Vec3 dir = target.position().subtract(ravager.position());
            dir = new Vec3(dir.x, 0, dir.z).normalize();
            ravager.setDeltaMovement(dir.x * 1.15, ravager.getDeltaMovement().y, dir.z * 1.15);
            ravager.getPersistentData().putLong("VSChargeUntil", now + 24);
            ravager.getPersistentData().putLong("VSChargeCd", now + 160); // 8s cooldown
            ravager.playSound(SoundEvents.RAVAGER_ROAR, 1.0f, 0.9f);
        }
    }

    /** Witch: splash the densest soldier cluster, heal wounded vindicators. */
    private static void witchSupport() {
        Iterator<Witch> it = WITCHES.iterator();
        while (it.hasNext()) {
            Witch witch = it.next();
            if (witch.isRemoved() || !witch.isAlive()) { it.remove(); continue; }
            if (!(witch.level() instanceof ServerLevel)) continue;
            // Retarget to the soldier with the most allies around (splash value).
            List<VillagerSoldierEntity> soldiers = witch.level().getEntitiesOfClass(
                    VillagerSoldierEntity.class, witch.getBoundingBox().inflate(18),
                    LivingEntity::isAlive);
            if (!soldiers.isEmpty()) {
                VillagerSoldierEntity densest = soldiers.stream()
                        .max(Comparator.comparingInt(s -> (int) soldiers.stream()
                                .filter(o -> o.distanceToSqr(s) < 16).count()))
                        .orElse(null);
                if (densest != null && witch.getTarget() != densest) witch.setTarget(densest);
            }
            // Heal the most wounded vindicator nearby (8s cooldown).
            long now = witch.level().getGameTime();
            if (now < witch.getPersistentData().getLong("VSHealCd")) continue;
            Vindicator wounded = witch.level().getEntitiesOfClass(Vindicator.class,
                            witch.getBoundingBox().inflate(14), LivingEntity::isAlive).stream()
                    .filter(v -> v.getHealth() < v.getMaxHealth() * 0.55f)
                    .min(Comparator.comparingDouble(v -> v.getHealth() / v.getMaxHealth()))
                    .orElse(null);
            if (wounded != null) {
                witch.getPersistentData().putLong("VSHealCd", now + 160);
                var tp = new net.minecraft.world.entity.projectile.ThrownPotion(witch.level(), witch);
                tp.setItem(PotionUtils.setPotion(new ItemStack(Items.SPLASH_POTION), Potions.HEALING));
                Vec3 from = witch.position().add(0, witch.getEyeHeight(), 0);
                Vec3 dir = wounded.position().add(0, 1, 0).subtract(from);
                tp.shoot(dir.x, dir.y + dir.horizontalDistance() * 0.18, dir.z, 0.75f, 2.0f);
                witch.level().addFreshEntity(tp);
                witch.playSound(SoundEvents.WITCH_THROW, 1.0f, 1.1f);
            }
        }
    }

    // ---------------- morale collapse ----------------

    /** Short flee goal added to illagers when their captain dies. */
    static class MoraleFleeGoal extends Goal {
        private final Mob mob;
        private int ticksLeft = 100; // 5 seconds
        private int repath = 0;

        MoraleFleeGoal(Mob mob) {
            this.mob = mob;
            setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override public boolean canUse() { return ticksLeft > 0; }
        @Override public boolean canContinueToUse() { return ticksLeft > 0; }

        @Override
        public void tick() {
            ticksLeft--;
            mob.setTarget(null);
            if (--repath > 0) return;
            repath = 10;
            VillagerSoldierEntity nearest = mob.level().getEntitiesOfClass(
                            VillagerSoldierEntity.class, mob.getBoundingBox().inflate(32),
                            LivingEntity::isAlive).stream()
                    .min(Comparator.comparingDouble(mob::distanceToSqr)).orElse(null);
            Vec3 away;
            if (nearest != null) {
                away = mob.position().subtract(nearest.position());
                away = new Vec3(away.x, 0, away.z);
                if (away.lengthSqr() < 0.01) away = new Vec3(1, 0, 0);
                away = away.normalize().scale(16).add(mob.position());
            } else {
                away = mob.position().add(mob.getLookAngle().scale(-16));
            }
            mob.getNavigation().moveTo(away.x, away.y, away.z, 1.35);
        }

        @Override
        public void stop() {
            mob.goalSelector.removeGoal(this);
        }
    }


    /** Vanilla ominous banner (pattern NBT), worn by the captain. */
    static ItemStack ominousBanner() {
        ItemStack banner = new ItemStack(Items.WHITE_BANNER);
        CompoundTag blockTag = new CompoundTag();
        net.minecraft.nbt.ListTag patterns = new net.minecraft.nbt.ListTag();
        String[][] recipe = {
                {"mr", "7"}, {"bs", "8"}, {"cs", "7"}, {"bo", "8"},
                {"ms", "15"}, {"hh", "8"}, {"mc", "7"}, {"bo", "15"}};
        for (String[] pat : recipe) {
            CompoundTag entry = new CompoundTag();
            entry.putString("Pattern", pat[0]);
            entry.putInt("Color", Integer.parseInt(pat[1]));
            patterns.add(entry);
        }
        blockTag.put("Patterns", patterns);
        banner.getOrCreateTag().put("BlockEntityTag", blockTag);
        banner.setHoverName(Component.translatable("block.minecraft.ominous_banner"));
        return banner;
    }

    // ---------------- Pillager Captain ----------------

    public static class PillagerCaptain extends Pillager {
        private int blockTicks = 0;
        private int blockCooldown = 0;

        public PillagerCaptain(EntityType<? extends Pillager> type, Level level) {
            super(type, level);
            // Melee captain, not a crossbowman.
            goalSelector.getAvailableGoals().removeIf(g ->
                    g.getGoal() instanceof RangedCrossbowAttackGoal);
            goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.05, false));
            ItemStack axe = UndeadLegion.worn(Items.DIAMOND_AXE, 0.05);
            setItemSlot(EquipmentSlot.MAINHAND, axe);
            setItemSlot(EquipmentSlot.OFFHAND, UndeadLegion.worn(Items.SHIELD, 0.05));
            // Ominous banner worn like a vanilla raid captain; iron armor below.
            setItemSlot(EquipmentSlot.HEAD, ominousBanner());
            setItemSlot(EquipmentSlot.CHEST, UndeadLegion.worn(Items.IRON_CHESTPLATE, 0.05));
            setItemSlot(EquipmentSlot.LEGS, UndeadLegion.worn(Items.IRON_LEGGINGS, 0.05));
            setItemSlot(EquipmentSlot.FEET, UndeadLegion.worn(Items.IRON_BOOTS, 0.05));
            noDrop(this);
            setCustomName(Component.translatable("entity.villagersoldiers.pillager_captain"));
            setCustomNameVisible(true);
            setPersistenceRequired();
        }

        public static AttributeSupplier.Builder createAttributes() {
            return Pillager.createAttributes()
                    .add(Attributes.MAX_HEALTH, 50.0)
                    .add(Attributes.ATTACK_DAMAGE, 4.0) // + diamond axe modifier = 12/hit
                    .add(Attributes.MOVEMENT_SPEED, 0.32)
                    .add(Attributes.FOLLOW_RANGE, 48.0)
                    .add(Attributes.KNOCKBACK_RESISTANCE, 0.3);
        }

        @Nullable
        @Override
        public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance diff,
                                            MobSpawnType reason, @Nullable SpawnGroupData data,
                                            @Nullable CompoundTag tag) {
            SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data, tag);
            // finalizeSpawn may swap the main hand for a crossbow; restore kit.
            setItemSlot(EquipmentSlot.MAINHAND, UndeadLegion.worn(Items.DIAMOND_AXE, 0.05));
            setItemSlot(EquipmentSlot.HEAD, ominousBanner());
            return d;
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            // Raise the shield before the hit lands (same trick as zombie elite).
            if (!level().isClientSide && blockTicks <= 0 && blockCooldown <= 0
                    && source.getEntity() instanceof LivingEntity attacker
                    && attacker.isAlive() && distanceTo(attacker) < 8
                    && random.nextFloat() < 0.6f) {
                double dx = attacker.getX() - getX(), dz = attacker.getZ() - getZ();
                setYRot((float) (Math.atan2(-dx, dz) * 180.0 / Math.PI));
                yBodyRot = getYRot();
                startUsingItem(InteractionHand.OFF_HAND);
                blockTicks = 20;
                blockCooldown = 80;
            }
            return super.hurt(source, amount);
        }

        @Override
        public void tick() {
            super.tick();
            if (level().isClientSide) return;
            if (blockCooldown > 0) blockCooldown--;
            if (blockTicks > 0) {
                getNavigation().stop();
                if (--blockTicks == 0) stopUsingItem();
            }
            // Command aura: nearby illagers (and the witch) get Strength I.
            if (tickCount % 20 == 0 && level() instanceof ServerLevel sl) {
                List<Mob> squad = sl.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(16),
                        m -> m != this && m.isAlive()
                                && (m instanceof AbstractIllager || m instanceof Witch)
                                && !(m instanceof UndeadLegion.WitchPriest));
                for (Mob m : squad) {
                    m.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 60, 0, false, false));
                }
                if (!squad.isEmpty()) {
                    sl.sendParticles(ParticleTypes.ANGRY_VILLAGER, getX(), getY() + 2.3, getZ(),
                            3, 0.3, 0.2, 0.3, 0.02);
                }
            }
        }

        @Override
        public void die(DamageSource cause) {
            if (!level().isClientSide && level() instanceof ServerLevel sl) {
                // Morale collapse: the squad flees briefly.
                List<Mob> squad = sl.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(32),
                        m -> m != this && m.isAlive()
                                && (m instanceof AbstractIllager || m instanceof Witch)
                                && !(m instanceof UndeadLegion.WitchPriest));
                for (Mob m : squad) {
                    m.setTarget(null);
                    m.goalSelector.addGoal(0, new MoraleFleeGoal(m));
                    sl.sendParticles(ParticleTypes.SMOKE, m.getX(), m.getY() + 2.0, m.getZ(),
                            5, 0.3, 0.3, 0.3, 0.02);
                }
                if (!squad.isEmpty()) {
                    sl.players().stream()
                            .filter(p -> p.distanceToSqr(this) < 64 * 64)
                            .forEach(p -> p.displayClientMessage(Component.translatable(
                                    "message.villagersoldiers.captain_dead"), true));
                }
                playSound(SoundEvents.RAVAGER_ROAR, 1.0f, 0.5f);
            }
            super.die(cause);
        }

        @Override
        protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            spawnAtLocation(Items.EMERALD, 3);
            if (random.nextFloat() < 0.5f) spawnAtLocation(Items.GOLDEN_APPLE);
        }
    }
}
