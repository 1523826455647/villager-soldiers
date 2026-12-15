package com.teo.villagersoldiers.entity;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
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
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pillager faction refit: vanilla raid mobs get real equipment and roles,
 * mirroring the undead legion. Fabric 1.21.1 port of Forge v2.6.0.
 * {@link #modify(Mob)} is called from ENTITY_LOAD (server side); equipment
 * is applied exactly once per mob (scoreboard tag "vs_refit", persisted in
 * NBT), while the witch/ravager behaviour goals are re-added on every load
 * if missing (goals do not persist).
 *
 * - Pillager: leather chestplate + chainmail leggings, Quick Charge I crossbow.
 * - Vindicator: Sharpness II iron axe, chainmail chestplate + iron helmet
 *   (axe breaks shields, the faction's line-breaker).
 * - Evoker: offhand totem of undying, revives once at half health
 *   ({@link #tryTotemRevive(LivingEntity)}). Vex summoning is capped:
 *   at most 4 living vexes per evoker (vanilla stops at 8 nearby), 10s
 *   between summon batches, and the totem revive restarts that cooldown
 *   ({@link #vexOverLimit(Vex)}).
 * - Ravager: carries a pillager crossbow rider, charge attack with knockback.
 * - Witch: aims splash potions at the densest soldier cluster, throws
 *   healing potions at wounded vindicators.
 * - Pillager Captain (new): HP 50, diamond axe, iron armor, shield, ominous
 *   banner; nearby illagers gain Strength I while he lives; when he dies the
 *   whole squad's morale breaks and they flee briefly.
 */
public final class PillagerFaction {
    private PillagerFaction() {}

    private static final String REFIT_TAG = "vs_refit";
    private static final String RIDER_TAG = "vs_rider_spawned";
    private static final List<Ravager> PENDING_RIDERS = new ArrayList<>();
    private static boolean tickRegistered = false;

    // ---------------- refit hook ----------------

    /**
     * Refit a pillager-faction mob. Safe to call on every ENTITY_LOAD:
     * equipment only once (tag), goals re-added if absent. Non-faction mobs
     * and the captain (equips itself) are ignored.
     */
    public static void modify(Mob mob) {
        if (mob.level().isClientSide) return;
        if (mob instanceof PillagerCaptain) return; // equips itself
        if (mob instanceof Witch witch && !(witch instanceof UndeadLegion.WitchPriest)) {
            if (!hasGoal(witch, WitchSupportGoal.class))
                witch.goalSelector.addGoal(1, new WitchSupportGoal(witch));
            return;
        }
        if (mob instanceof Ravager ravager) {
            if (!hasGoal(ravager, RavagerChargeGoal.class))
                ravager.goalSelector.addGoal(1, new RavagerChargeGoal(ravager));
            if (!ravager.getTags().contains(RIDER_TAG)) {
                ravager.addTag(RIDER_TAG);
                // Spawn the rider one tick later: adding an entity inside
                // ENTITY_LOAD (chunk load) is unsafe.
                ensureTickRegistered();
                synchronized (PENDING_RIDERS) { PENDING_RIDERS.add(ravager); }
            }
            return;
        }
        if (mob.getTags().contains(REFIT_TAG)) return;
        if (mob instanceof Pillager pillager) {
            mob.addTag(REFIT_TAG);
            ItemStack crossbow = UndeadLegion.worn(Items.CROSSBOW, 0.1);
            UndeadLegion.enchant(crossbow, mob.level(), Enchantments.QUICK_CHARGE, 1);
            pillager.setItemSlot(EquipmentSlot.MAINHAND, crossbow);
            pillager.setItemSlot(EquipmentSlot.CHEST, UndeadLegion.worn(Items.LEATHER_CHESTPLATE, 0.1));
            pillager.setItemSlot(EquipmentSlot.LEGS, UndeadLegion.worn(Items.CHAINMAIL_LEGGINGS, 0.1));
            noDrop(pillager);
        } else if (mob instanceof Vindicator vindicator) {
            mob.addTag(REFIT_TAG);
            ItemStack axe = UndeadLegion.worn(Items.IRON_AXE, 0.1);
            UndeadLegion.enchant(axe, mob.level(), Enchantments.SHARPNESS, 2);
            vindicator.setItemSlot(EquipmentSlot.MAINHAND, axe);
            vindicator.setItemSlot(EquipmentSlot.CHEST, UndeadLegion.worn(Items.CHAINMAIL_CHESTPLATE, 0.1));
            vindicator.setItemSlot(EquipmentSlot.HEAD, UndeadLegion.worn(Items.IRON_HELMET, 0.1));
            noDrop(vindicator);
        } else if (mob instanceof Evoker evoker) {
            mob.addTag(REFIT_TAG);
            evoker.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            noDrop(evoker);
        }
    }

    private static boolean hasGoal(Mob mob, Class<? extends Goal> type) {
        return mob.goalSelector.getAvailableGoals().stream()
                .anyMatch(g -> type.isInstance(g.getGoal()));
    }

    private static void noDrop(Mob mob) {
        for (EquipmentSlot slot : EquipmentSlot.values()) mob.setDropChance(slot, 0.0f);
    }

    private static void ensureTickRegistered() {
        if (tickRegistered) return;
        tickRegistered = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            List<Ravager> pending;
            synchronized (PENDING_RIDERS) {
                if (PENDING_RIDERS.isEmpty()) return;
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
                sl.addFreshEntity(rider); // ENTITY_LOAD refits his equipment
                rider.startRiding(ravager, true);
            }
        });
    }

    // ---------------- vex summon cap ----------------

    private static final int VEX_CAP_PER_EVOKER = 4;      // vanilla: stops at 8 nearby
    private static final long VEX_SUMMON_COOLDOWN = 200;  // 10 seconds between batches
    /** Evoker UUID -> game time of its last accepted summon batch. */
    private static final Map<UUID, Long> VEX_LAST_SUMMON = new HashMap<>();

    /**
     * True if this freshly summoned vex must be discarded: its evoker
     * already has 4 living vexes, or the last summon batch was <10s ago.
     * Vanilla summons 3 per cast on the same tick, so the cooldown only
     * blocks a new batch. Vexes without an evoker owner are untouched.
     * Note: ENTITY_LOAD also fires on chunk reload, so a reloaded vex can
     * be counted/discarded the same way (Forge could tell them apart).
     */
    public static boolean vexOverLimit(Vex vex) {
        if (!(vex.getOwner() instanceof Evoker evoker)) return false;
        if (!(vex.level() instanceof ServerLevel sl)) return false;
        long now = sl.getGameTime();
        Long last = VEX_LAST_SUMMON.get(evoker.getUUID());
        if (last != null) {
            if (now != last && now - last < VEX_SUMMON_COOLDOWN) return true;
            if (now != last) VEX_LAST_SUMMON.put(evoker.getUUID(), now);
        } else {
            VEX_LAST_SUMMON.put(evoker.getUUID(), now);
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

    // ---------------- evoker totem (half-health revive) ----------------

    /**
     * If {@code entity} is an evoker holding the refit totem, consume it and
     * revive at half health (vanilla totem would revive at 1 HP); also
     * restarts the vex summon cooldown so there is no instant re-summon.
     * Returns true if revived — the caller (ALLOW_DEATH) must then cancel
     * the death. Once only: the totem is consumed.
     */
    public static boolean tryTotemRevive(LivingEntity entity) {
        if (!(entity instanceof Evoker evoker)) return false;
        if (evoker.level().isClientSide) return false;
        if (!evoker.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return false;
        VEX_LAST_SUMMON.put(evoker.getUUID(), evoker.level().getGameTime());
        evoker.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        evoker.setHealth(evoker.getMaxHealth() * 0.5f);
        evoker.removeAllEffects();
        evoker.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 1));
        evoker.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 100, 1));
        evoker.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 200, 0));
        evoker.level().broadcastEntityEvent(evoker, (byte) 35); // totem particles
        evoker.playSound(SoundEvents.TOTEM_USE, 1.0f, 1.0f);
        return true;
    }

    // ---------------- ravager charge ----------------

    /** Ravager charge: dash at the target formation, knock soldiers flying. */
    static class RavagerChargeGoal extends Goal {
        private final Ravager ravager;
        private long chargeUntil = -1;
        private long cooldownUntil = -1;
        private final Map<UUID, Long> chargedAt = new HashMap<>();

        RavagerChargeGoal(Ravager ravager) {
            this.ravager = ravager;
            // No flags: runs alongside vanilla melee movement.
        }

        @Override public boolean canUse() { return true; }
        @Override public boolean canContinueToUse() { return true; }
        @Override public boolean requiresUpdateEveryTick() { return true; }

        @Override
        public void tick() {
            if (!(ravager.level() instanceof ServerLevel)) return;
            if (ravager.tickCount % 10 != 0 && ravager.level().getGameTime() >= chargeUntil) return;
            long now = ravager.level().getGameTime();
            if (now < chargeUntil) {
                // Mid-charge: bowl over soldiers in the way (once per soldier
                // per charge).
                for (VillagerSoldierEntity s : ravager.level().getEntitiesOfClass(
                        VillagerSoldierEntity.class, ravager.getBoundingBox().inflate(1.6),
                        LivingEntity::isAlive)) {
                    if (chargedAt.getOrDefault(s.getUUID(), -1L) == chargeUntil) continue;
                    chargedAt.put(s.getUUID(), chargeUntil);
                    Vec3 push = s.position().subtract(ravager.position());
                    if (push.lengthSqr() < 0.01) push = ravager.getLookAngle();
                    push = push.normalize().scale(1.1);
                    s.setDeltaMovement(push.x, 0.45, push.z);
                    s.hurt(ravager.damageSources().mobAttack(ravager), 4.0f);
                }
                return;
            }
            if (ravager.tickCount % 10 != 0) return;
            LivingEntity target = ravager.getTarget();
            if (target == null || !target.isAlive()) return;
            double dist = ravager.distanceTo(target);
            if (dist < 6 || dist > 18 || now < cooldownUntil) return;
            Vec3 dir = target.position().subtract(ravager.position());
            dir = new Vec3(dir.x, 0, dir.z).normalize();
            ravager.setDeltaMovement(dir.x * 1.15, ravager.getDeltaMovement().y, dir.z * 1.15);
            chargeUntil = now + 24;
            cooldownUntil = now + 160; // 8s cooldown
            ravager.playSound(SoundEvents.RAVAGER_ROAR, 1.0f, 0.9f);
        }
    }

    // ---------------- witch support ----------------

    /** Witch: splash the densest soldier cluster, heal wounded vindicators. */
    static class WitchSupportGoal extends Goal {
        private final Witch witch;
        private long healCooldownUntil = -1;

        WitchSupportGoal(Witch witch) {
            this.witch = witch;
            // No flags: vanilla ranged goal still throws the potions.
        }

        @Override public boolean canUse() { return true; }
        @Override public boolean canContinueToUse() { return true; }
        @Override public boolean requiresUpdateEveryTick() { return true; }

        @Override
        public void tick() {
            if (witch.tickCount % 20 != 0) return;
            if (!(witch.level() instanceof ServerLevel)) return;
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
            if (now < healCooldownUntil) return;
            Vindicator wounded = witch.level().getEntitiesOfClass(Vindicator.class,
                            witch.getBoundingBox().inflate(14), LivingEntity::isAlive).stream()
                    .filter(v -> v.getHealth() < v.getMaxHealth() * 0.55f)
                    .min(Comparator.comparingDouble(v -> v.getHealth() / v.getMaxHealth()))
                    .orElse(null);
            if (wounded != null) {
                healCooldownUntil = now + 160;
                var tp = new net.minecraft.world.entity.projectile.ThrownPotion(witch.level(), witch);
                ItemStack stack = new ItemStack(Items.SPLASH_POTION);
                stack.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.HEALING));
                tp.setItem(stack);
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
        @Override public boolean requiresUpdateEveryTick() { return true; }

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

    /** Vanilla ominous banner (pattern layers), worn by the captain. */
    static ItemStack ominousBanner(Level level) {
        ItemStack banner = new ItemStack(Items.WHITE_BANNER);
        // Forge pattern recipe: mr gray, bs light-gray, cs gray, bo light-gray,
        // ms black, hh light-gray, mc gray, bo black.
        String[][] recipe = {
                {"rhombus", "GRAY"}, {"stripe_bottom", "LIGHT_GRAY"},
                {"stripe_center", "GRAY"}, {"border", "LIGHT_GRAY"},
                {"stripe_middle", "BLACK"}, {"half_horizontal", "LIGHT_GRAY"},
                {"circle", "GRAY"}, {"border", "BLACK"}};
        List<BannerPatternLayers.Layer> layers = new ArrayList<>();
        var registry = level.registryAccess().registryOrThrow(Registries.BANNER_PATTERN);
        for (String[] pat : recipe) {
            registry.getHolder(ResourceKey.create(Registries.BANNER_PATTERN,
                            ResourceLocation.withDefaultNamespace(pat[0])))
                    .ifPresent(h -> layers.add(new BannerPatternLayers.Layer(
                            h, DyeColor.valueOf(pat[1]))));
        }
        if (!layers.isEmpty())
            banner.set(DataComponents.BANNER_PATTERNS, new BannerPatternLayers(layers));
        banner.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.translatable("block.minecraft.ominous_banner"));
        return banner;
    }

    // ---------------- Pillager Captain ----------------

    public static class PillagerCaptain extends Pillager {
        private int blockTicks = 0;
        private int blockCooldown = 0;

        public PillagerCaptain(EntityType<? extends PillagerCaptain> type, Level level) {
            super(type, level);
            // Melee captain, not a crossbowman.
            goalSelector.getAvailableGoals().removeIf(g ->
                    g.getGoal() instanceof RangedCrossbowAttackGoal);
            goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.05, false));
            ItemStack axe = UndeadLegion.worn(Items.DIAMOND_AXE, 0.05);
            setItemSlot(EquipmentSlot.MAINHAND, axe);
            setItemSlot(EquipmentSlot.OFFHAND, UndeadLegion.worn(Items.SHIELD, 0.05));
            // Ominous banner worn like a vanilla raid captain; iron armor below.
            setItemSlot(EquipmentSlot.HEAD, ominousBanner(level));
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
                                            MobSpawnType reason, @Nullable SpawnGroupData data) {
            SpawnGroupData d = super.finalizeSpawn(level, diff, reason, data);
            // finalizeSpawn may swap the main hand for a crossbow; restore kit.
            setItemSlot(EquipmentSlot.MAINHAND, UndeadLegion.worn(Items.DIAMOND_AXE, 0.05));
            setItemSlot(EquipmentSlot.HEAD, ominousBanner(level.getLevel()));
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
        protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
            super.dropCustomDeathLoot(level, source, recentlyHit);
            spawnAtLocation(Items.EMERALD, 3);
            if (random.nextFloat() < 0.5f) spawnAtLocation(Items.GOLDEN_APPLE);
        }
    }
}
