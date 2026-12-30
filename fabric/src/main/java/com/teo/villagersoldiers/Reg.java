package com.teo.villagersoldiers;

import com.teo.villagersoldiers.block.ArrowTowerBlock;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
import com.teo.villagersoldiers.block.BarracksBlock;
import com.teo.villagersoldiers.block.BarracksBlockEntity;
import com.teo.villagersoldiers.block.ChevalDeFriseBlock;
import com.teo.villagersoldiers.block.ChevalDeFriseBlockEntity;
import com.teo.villagersoldiers.block.SupplyCrateBlock;
import com.teo.villagersoldiers.block.WallBrickBlock;
import com.teo.villagersoldiers.block.WallBrickBlockEntity;
import com.teo.villagersoldiers.block.SupplyCrateBlockEntity;
import com.teo.villagersoldiers.entity.PillagerFaction;
import com.teo.villagersoldiers.entity.UndeadLegion;
import com.teo.villagersoldiers.entity.TankEntity;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.item.GoddessArmorItem;
import com.teo.villagersoldiers.item.HealerStaffItem;
import com.teo.villagersoldiers.item.MagicBookItem;
import com.teo.villagersoldiers.item.HunterLongbowItem;
import com.teo.villagersoldiers.item.WarBannerItem;
import com.teo.villagersoldiers.menu.ArrowTowerMenu;
import com.teo.villagersoldiers.menu.SoldierMenu;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

/**
 * All registry objects for the Fabric 1.21.1 port (Mojang mappings).
 * Fields are constructed here; {@link #register()} performs the actual
 * registry insertion, default-attribute registration and creative-tab
 * registration, and must be called first thing from the mod initializer.
 * Sizes, egg colours and block properties are copied from the Forge v2.6.0
 * registration code.
 */
public final class Reg {
    public static final String MODID = "villagersoldiers";

    private Reg() {
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MODID, path);
    }

    // ------------------------------------------------------------------
    // Entities: villager soldiers (10 classes, all VillagerSoldierEntity)
    // ------------------------------------------------------------------
    private static EntityType<VillagerSoldierEntity> soldierType(String name, SoldierClass cls) {
        return EntityType.Builder
                .<VillagerSoldierEntity>of((type, level) -> new VillagerSoldierEntity(type, level, cls),
                        MobCategory.CREATURE)
                .sized(0.6f, 1.95f)
                // Sit on the saddle like a player (Player.DEFAULT_VEHICLE_ATTACHMENT);
                // the default feet attachment left cavalry hovering above the horse.
                .vehicleAttachment(new Vec3(0.0, 0.6, 0.0))
                .clientTrackingRange(10)
                .build(name);
    }

    public static final EntityType<VillagerSoldierEntity> SOLDIER = soldierType("soldier", SoldierClass.SOLDIER);
    public static final EntityType<VillagerSoldierEntity> ARCHER = soldierType("archer", SoldierClass.ARCHER);
    public static final EntityType<VillagerSoldierEntity> CAVALRY = soldierType("cavalry", SoldierClass.CAVALRY);
    public static final EntityType<VillagerSoldierEntity> HEALER = soldierType("healer", SoldierClass.HEALER);
    public static final EntityType<VillagerSoldierEntity> ELITE = soldierType("elite", SoldierClass.ELITE);
    public static final EntityType<VillagerSoldierEntity> PATROL = soldierType("patrol", SoldierClass.PATROL);
    public static final EntityType<VillagerSoldierEntity> KNIGHT = soldierType("knight", SoldierClass.KNIGHT);
    public static final EntityType<VillagerSoldierEntity> AMMO_RUNNER = soldierType("ammo_runner", SoldierClass.AMMO_RUNNER);
    public static final EntityType<VillagerSoldierEntity> CROSSBOWMAN = soldierType("crossbowman", SoldierClass.CROSSBOWMAN);
    public static final EntityType<VillagerSoldierEntity> PRIEST = soldierType("priest", SoldierClass.PRIEST);
    public static final EntityType<VillagerSoldierEntity> CRAFTSMAN = soldierType("craftsman", SoldierClass.CRAFTSMAN);
    public static final EntityType<VillagerSoldierEntity> MINER = soldierType("miner", SoldierClass.MINER);
    public static final EntityType<VillagerSoldierEntity> FARMER = soldierType("farmer", SoldierClass.FARMER);

    // ------------------------------------------------------------------
    // Entities: undead legion + pillager captain (monsters)
    // ------------------------------------------------------------------
    private static <T extends Mob> EntityType<T> monsterType(EntityType.EntityFactory<T> factory,
                                                             float width, float height, String name) {
        return EntityType.Builder.of(factory, MobCategory.MONSTER)
                .sized(width, height)
                .clientTrackingRange(10)
                .build(name);
    }

    public static final EntityType<UndeadLegion.ZombieInfantry> ZOMBIE_INFANTRY =
            Reg.<UndeadLegion.ZombieInfantry>monsterType(UndeadLegion.ZombieInfantry::new, 0.6f, 1.95f, "zombie_infantry");
    public static final EntityType<UndeadLegion.SkeletonCrossbowman> SKELETON_CROSSBOWMAN =
            Reg.<UndeadLegion.SkeletonCrossbowman>monsterType(UndeadLegion.SkeletonCrossbowman::new, 0.6f, 1.99f, "skeleton_crossbowman");
    public static final EntityType<UndeadLegion.WitchPriest> WITCH_PRIEST =
            Reg.<UndeadLegion.WitchPriest>monsterType(UndeadLegion.WitchPriest::new, 0.6f, 1.95f, "witch_priest");
    public static final EntityType<UndeadLegion.CreeperBomber> CREEPER_BOMBER =
            Reg.<UndeadLegion.CreeperBomber>monsterType(UndeadLegion.CreeperBomber::new, 0.6f, 1.7f, "creeper_bomber");
    // Vehicle attachment matches the player default, as with villager
    // cavalry in 2.6.3; the default feet attachment left the skeleton
    // rider hovering above its skeleton horse.
    public static final EntityType<UndeadLegion.SkeletonRider> SKELETON_RIDER =
            EntityType.Builder.of(UndeadLegion.SkeletonRider::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.99f)
                    .vehicleAttachment(new Vec3(0.0, 0.6, 0.0))
                    .clientTrackingRange(10)
                    .build("skeleton_rider");
    public static final EntityType<UndeadLegion.SpiderScout> SPIDER_SCOUT =
            Reg.<UndeadLegion.SpiderScout>monsterType(UndeadLegion.SpiderScout::new, 1.4f, 0.9f, "spider_scout");
    public static final EntityType<UndeadLegion.ZombieElite> ZOMBIE_ELITE =
            Reg.<UndeadLegion.ZombieElite>monsterType(UndeadLegion.ZombieElite::new, 0.6f, 1.95f, "zombie_elite");
    // Forge size (0.84 x 2.79); interface contract says approx. 0.72 x 2.8.
    public static final EntityType<UndeadLegion.LichKing> LICH_KING =
            Reg.<UndeadLegion.LichKing>monsterType(UndeadLegion.LichKing::new, 0.84f, 2.79f, "lich_king");
    // Siege update (v2.8)
    public static final EntityType<UndeadLegion.ZombieSapper> ZOMBIE_SAPPER =
            Reg.<UndeadLegion.ZombieSapper>monsterType(UndeadLegion.ZombieSapper::new, 0.6f, 1.95f, "zombie_sapper");
    public static final EntityType<UndeadLegion.WitchMage> WITCH_MAGE =
            Reg.<UndeadLegion.WitchMage>monsterType(UndeadLegion.WitchMage::new, 0.6f, 1.95f, "witch_mage");
    public static final EntityType<UndeadLegion.StoneGolem> STONE_GOLEM =
            Reg.<UndeadLegion.StoneGolem>monsterType(UndeadLegion.StoneGolem::new, 1.4f, 2.7f, "stone_golem");
    public static final EntityType<UndeadLegion.ZombieShieldbearer> ZOMBIE_SHIELDBEARER =
            Reg.<UndeadLegion.ZombieShieldbearer>monsterType(UndeadLegion.ZombieShieldbearer::new, 0.65f, 2.05f, "zombie_shieldbearer");
    public static final EntityType<UndeadLegion.ZombiePlaguebearer> ZOMBIE_PLAGUEBEARER =
            Reg.<UndeadLegion.ZombiePlaguebearer>monsterType(UndeadLegion.ZombiePlaguebearer::new, 0.65f, 1.98f, "zombie_plaguebearer");
    public static final EntityType<UndeadLegion.ZombieSprinter> ZOMBIE_SPRINTER =
            Reg.<UndeadLegion.ZombieSprinter>monsterType(UndeadLegion.ZombieSprinter::new, 0.56f, 1.82f, "zombie_sprinter");
    public static final EntityType<UndeadLegion.ZombieJuggernaut> ZOMBIE_JUGGERNAUT =
            Reg.<UndeadLegion.ZombieJuggernaut>monsterType(UndeadLegion.ZombieJuggernaut::new, 0.85f, 2.65f, "zombie_juggernaut");
    public static final EntityType<UndeadLegion.ZombieBannerman> ZOMBIE_BANNERMAN =
            Reg.<UndeadLegion.ZombieBannerman>monsterType(UndeadLegion.ZombieBannerman::new, 0.62f, 1.98f, "zombie_bannerman");
    public static final EntityType<UndeadLegion.ZombieHurler> ZOMBIE_HURLER =
            Reg.<UndeadLegion.ZombieHurler>monsterType(UndeadLegion.ZombieHurler::new, 0.65f, 2.05f, "zombie_hurler");
    public static final EntityType<UndeadLegion.ZombieBerserker> ZOMBIE_BERSERKER =
            Reg.<UndeadLegion.ZombieBerserker>monsterType(UndeadLegion.ZombieBerserker::new, 0.62f, 1.98f, "zombie_berserker");
    public static final EntityType<UndeadLegion.ZombieHalberdier> ZOMBIE_HALBERDIER =
            Reg.<UndeadLegion.ZombieHalberdier>monsterType(UndeadLegion.ZombieHalberdier::new, 0.62f, 2.0f, "zombie_halberdier");
    public static final EntityType<UndeadLegion.ZombieCinder> ZOMBIE_CINDER =
            Reg.<UndeadLegion.ZombieCinder>monsterType(UndeadLegion.ZombieCinder::new, 0.60f, 1.95f, "zombie_cinder");
    public static final EntityType<UndeadLegion.ZombieFrostbitten> ZOMBIE_FROSTBITTEN =
            Reg.<UndeadLegion.ZombieFrostbitten>monsterType(UndeadLegion.ZombieFrostbitten::new, 0.62f, 1.98f, "zombie_frostbitten");
    public static final EntityType<TankEntity> TANK =
            Reg.<TankEntity>monsterType(TankEntity::new, 2.4f, 1.9f, "tank");
    public static final EntityType<PillagerFaction.PillagerCaptain> PILLAGER_CAPTAIN =
            Reg.<PillagerFaction.PillagerCaptain>monsterType(PillagerFaction.PillagerCaptain::new, 0.6f, 1.95f, "pillager_captain");
    public static final EntityType<com.teo.villagersoldiers.entity.HookProjectileEntity> HOOK_PROJECTILE =
            EntityType.Builder.<com.teo.villagersoldiers.entity.HookProjectileEntity>of(
                            com.teo.villagersoldiers.entity.HookProjectileEntity::new, MobCategory.MISC)
                    .sized(0.35f, 0.35f).clientTrackingRange(6).updateInterval(2).build("hook_projectile");

    // ------------------------------------------------------------------
    // Blocks + block items
    // ------------------------------------------------------------------
    public static final SupplyCrateBlock SUPPLY_CRATE = new SupplyCrateBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0f).sound(SoundType.WOOD));
    public static final Item SUPPLY_CRATE_ITEM = new BlockItem(SUPPLY_CRATE, new Item.Properties());

    public static final BarracksBlock BARRACKS = new BarracksBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD));
    public static final Item BARRACKS_ITEM = new BlockItem(BARRACKS, new Item.Properties());

    public static final ArrowTowerBlock ARROW_TOWER = new ArrowTowerBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(3.0f).sound(SoundType.WOOD));
    public static final Item ARROW_TOWER_ITEM = new BlockItem(ARROW_TOWER, new Item.Properties());

    // Contract: ChevalDeFriseBlock(boolean iron); the block defines its own
    // properties (Forge: wood strength 2.0 / iron 3.5, noOcclusion).
    public static final ChevalDeFriseBlock CHEVAL = new ChevalDeFriseBlock(false);
    public static final Item CHEVAL_ITEM = new BlockItem(CHEVAL, new Item.Properties());
    public static final ChevalDeFriseBlock IRON_CHEVAL = new ChevalDeFriseBlock(true);
    public static final Item IRON_CHEVAL_ITEM = new BlockItem(IRON_CHEVAL, new Item.Properties());
    public static final ChevalDeFriseBlock DIAMOND_CHEVAL = new ChevalDeFriseBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.DIAMOND)
                    .strength(5.0f, 1200.0f).sound(SoundType.METAL).noOcclusion(),
            ChevalDeFriseBlock.DIAMOND_HEALTH, 2);
    public static final Item DIAMOND_CHEVAL_ITEM = new BlockItem(DIAMOND_CHEVAL, new Item.Properties());
    public static final WallBrickBlock WALL_BRICK = new WallBrickBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.STONE)
                    .strength(6.0f, 1200.0f).sound(SoundType.STONE)
                    .requiresCorrectToolForDrops());
    public static final Item WALL_BRICK_ITEM = new BlockItem(WALL_BRICK, new Item.Properties());

    public static final com.teo.villagersoldiers.block.PortcullisBlock PORTCULLIS =
            new com.teo.villagersoldiers.block.PortcullisBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(5.0f, 1200.0f).sound(SoundType.METAL).noOcclusion()
                            .requiresCorrectToolForDrops());
    public static final Item PORTCULLIS_ITEM = new BlockItem(PORTCULLIS, new Item.Properties());

    public static final com.teo.villagersoldiers.block.FortressGateBlock FORTRESS_GATE =
            new com.teo.villagersoldiers.block.FortressGateBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                            .strength(4.5f, 1200.0f).sound(SoundType.WOOD).noOcclusion());
    public static final Item FORTRESS_GATE_ITEM = new BlockItem(FORTRESS_GATE, new Item.Properties());

    public static final com.teo.villagersoldiers.block.GateWinchBlock GATE_WINCH =
            new com.teo.villagersoldiers.block.GateWinchBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                            .strength(3.0f, 6.0f).sound(SoundType.WOOD).noOcclusion());
    public static final Item GATE_WINCH_ITEM = new BlockItem(GATE_WINCH, new Item.Properties());

    public static final com.teo.villagersoldiers.block.FortressLampBlock FORTRESS_LAMP =
            new com.teo.villagersoldiers.block.FortressLampBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(3.0f, 6.0f).sound(SoundType.LANTERN).noOcclusion()
                            .lightLevel(state -> 15));
    public static final Item FORTRESS_LAMP_ITEM = new BlockItem(FORTRESS_LAMP, new Item.Properties());

    public static final com.teo.villagersoldiers.block.ArrowSlitBlock ARROW_SLIT =
            new com.teo.villagersoldiers.block.ArrowSlitBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.STONE)
                            .strength(5.5f, 1200.0f).sound(SoundType.STONE).noOcclusion()
                            .requiresCorrectToolForDrops());
    public static final Item ARROW_SLIT_ITEM = new BlockItem(ARROW_SLIT, new Item.Properties());

    public static final com.teo.villagersoldiers.block.WatchtowerBeaconBlock WATCHTOWER_BEACON =
            new com.teo.villagersoldiers.block.WatchtowerBeaconBlock();
    public static final Item WATCHTOWER_BEACON_ITEM = new BlockItem(WATCHTOWER_BEACON, new Item.Properties());

    // ------------------------------------------------------------------
    // Block entities
    // ------------------------------------------------------------------
    public static final BlockEntityType<SupplyCrateBlockEntity> SUPPLY_CRATE_BE =
            BlockEntityType.Builder.of(SupplyCrateBlockEntity::new, SUPPLY_CRATE).build(null);
    public static final BlockEntityType<BarracksBlockEntity> BARRACKS_BE =
            BlockEntityType.Builder.of(BarracksBlockEntity::new, BARRACKS).build(null);
    public static final BlockEntityType<ArrowTowerBlockEntity> ARROW_TOWER_BE =
            BlockEntityType.Builder.of(ArrowTowerBlockEntity::new, ARROW_TOWER).build(null);
    public static final BlockEntityType<ChevalDeFriseBlockEntity> CHEVAL_BE =
            BlockEntityType.Builder.of(ChevalDeFriseBlockEntity::new, CHEVAL, IRON_CHEVAL, DIAMOND_CHEVAL).build(null);
    public static final BlockEntityType<WallBrickBlockEntity> WALL_BRICK_BE =
            BlockEntityType.Builder.of(WallBrickBlockEntity::new, WALL_BRICK).build(null);
    public static final BlockEntityType<com.teo.villagersoldiers.block.PortcullisBlockEntity> PORTCULLIS_BE =
            BlockEntityType.Builder.of(com.teo.villagersoldiers.block.PortcullisBlockEntity::new, PORTCULLIS).build(null);
    public static final BlockEntityType<com.teo.villagersoldiers.block.FortressGateBlockEntity> FORTRESS_GATE_BE =
            BlockEntityType.Builder.of(com.teo.villagersoldiers.block.FortressGateBlockEntity::new, FORTRESS_GATE).build(null);
    public static final BlockEntityType<com.teo.villagersoldiers.block.ArrowSlitBlockEntity> ARROW_SLIT_BE =
            BlockEntityType.Builder.of(com.teo.villagersoldiers.block.ArrowSlitBlockEntity::new, ARROW_SLIT).build(null);
    public static final BlockEntityType<com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity> WATCHTOWER_BEACON_BE =
            BlockEntityType.Builder.of(com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity::new, WATCHTOWER_BEACON).build(null);

    // ------------------------------------------------------------------
    // Spawn eggs (colours copied from Forge) + misc items
    // ------------------------------------------------------------------
    private static Item egg(EntityType<? extends Mob> type, int background, int highlight) {
        return new SpawnEggItem(type, background, highlight, new Item.Properties());
    }

    public static final Item SOLDIER_EGG = egg(SOLDIER, 0x5B4A2F, 0xC0C0C0);
    public static final Item ARCHER_EGG = egg(ARCHER, 0x3F5A2F, 0x8B5A2B);
    public static final Item CAVALRY_EGG = egg(CAVALRY, 0x4A2F5B, 0xC0C0C0);
    public static final Item HEALER_EGG = egg(HEALER, 0xE8E0C8, 0xD4AF37);
    public static final Item ELITE_EGG = egg(ELITE, 0x4AEDD9, 0xD4AF37);
    public static final Item PATROL_EGG = egg(PATROL, 0x2F5D8A, 0xC0C0C0);
    public static final Item KNIGHT_EGG = egg(KNIGHT, 0x2A2A32, 0xD4AF37);
    public static final Item AMMO_RUNNER_EGG = egg(AMMO_RUNNER, 0x8A6B3A, 0xE8E0C8);
    public static final Item CROSSBOWMAN_EGG = egg(CROSSBOWMAN, 0x5A3A2A, 0xC0392B);
    public static final Item PRIEST_EGG = egg(PRIEST, 0xF2EDE0, 0xD4AF37);
    public static final Item CRAFTSMAN_EGG = egg(CRAFTSMAN, 0x6B4A2A, 0xD97B29);
    public static final Item MINER_EGG = egg(MINER, 0x3A3A42, 0xF2C230);
    public static final Item FARMER_EGG = egg(FARMER, 0x6B8E3A, 0xE8D44D);
    public static final Item ZOMBIE_INFANTRY_EGG = egg(ZOMBIE_INFANTRY, 0x2E4A2E, 0x8A8A8A);
    public static final Item SKELETON_CROSSBOWMAN_EGG = egg(SKELETON_CROSSBOWMAN, 0xC8C8C8, 0x3A3A3A);
    public static final Item WITCH_PRIEST_EGG = egg(WITCH_PRIEST, 0x3B2A4A, 0x7A4A9A);
    public static final Item CREEPER_BOMBER_EGG = egg(CREEPER_BOMBER, 0x3A6B2A, 0xC0392B);
    public static final Item SKELETON_RIDER_EGG = egg(SKELETON_RIDER, 0xC8C8C8, 0x2A2A32);
    public static final Item SPIDER_SCOUT_EGG = egg(SPIDER_SCOUT, 0x2A1A3A, 0xC0392B);
    public static final Item ZOMBIE_ELITE_EGG = egg(ZOMBIE_ELITE, 0x2E4A2E, 0x4AEDD9);
    public static final Item LICH_KING_EGG = egg(LICH_KING, 0x1A1A22, 0xD4AF37);
    public static final Item PILLAGER_CAPTAIN_EGG = egg(PILLAGER_CAPTAIN, 0x4A4A4A, 0x8A2A2A);
    public static final Item ZOMBIE_SAPPER_EGG = egg(ZOMBIE_SAPPER, 0x2E4A2E, 0xE67E22);
    public static final Item WITCH_MAGE_EGG = egg(WITCH_MAGE, 0x2A1A4A, 0x9B59B6);
    public static final Item STONE_GOLEM_EGG = egg(STONE_GOLEM, 0x6E6E72, 0x3A3A3A);
    public static final Item ZOMBIE_SHIELDBEARER_EGG = egg(ZOMBIE_SHIELDBEARER, 0x2F4632, 0x8E9BA8);
    public static final Item ZOMBIE_PLAGUEBEARER_EGG = egg(ZOMBIE_PLAGUEBEARER, 0x3A4F2B, 0x8BD43C);
    public static final Item ZOMBIE_SPRINTER_EGG = egg(ZOMBIE_SPRINTER, 0x453030, 0xD12E2E);
    public static final Item ZOMBIE_JUGGERNAUT_EGG = egg(ZOMBIE_JUGGERNAUT, 0x26262C, 0xA83226);
    public static final Item ZOMBIE_BANNERMAN_EGG = egg(ZOMBIE_BANNERMAN, 0x382848, 0xC99E38);
    public static final Item ZOMBIE_HURLER_EGG = egg(ZOMBIE_HURLER, 0x8B7550, 0xB89B6A);
    public static final Item ZOMBIE_BERSERKER_EGG = egg(ZOMBIE_BERSERKER, 0x4E3228, 0xE63B2E);
    public static final Item ZOMBIE_HALBERDIER_EGG = egg(ZOMBIE_HALBERDIER, 0x3A4B3C, 0xB07346);
    public static final Item ZOMBIE_CINDER_EGG = egg(ZOMBIE_CINDER, 0x282120, 0xFF6B1A);
    public static final Item ZOMBIE_FROSTBITTEN_EGG = egg(ZOMBIE_FROSTBITTEN, 0x4E6E85, 0xAEE8FF);
    public static final Item TANK_EGG = egg(TANK, 0x4A5234, 0x222226);

    public static final Item UNDEAD_CORE = new Item(new Item.Properties().rarity(Rarity.RARE));
    public static final Item XP_CRYSTAL = new Item(new Item.Properties().rarity(Rarity.UNCOMMON));
    public static final WarBannerItem WAR_BANNER = new WarBannerItem(new Item.Properties().stacksTo(1));
    // Special villager weapons (v2.7)
    public static final Item HUNTER_LONGBOW = new HunterLongbowItem(
            new Item.Properties().stacksTo(1).durability(576).rarity(Rarity.UNCOMMON));
    public static final Item REPEATING_CROSSBOW = new com.teo.villagersoldiers.item.RepeatingCrossbowItem(
            new Item.Properties().stacksTo(1).durability(465).rarity(Rarity.UNCOMMON));
    public static final Item HOOK_ROD = new com.teo.villagersoldiers.item.HookRodItem(
            new Item.Properties().stacksTo(1).durability(128).rarity(Rarity.UNCOMMON));
    public static final Item HEALER_STAFF = new HealerStaffItem(
            new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON));
    // Priest (v3.0.0): magic book weapon + Goddess's Blessing armor set.
    // Set defense totals 12 (mitre 2 + robe 5 + leggings 3 + boots 2);
    // layer textures resolve to textures/models/armor/goddess_layer_1/2.png.
    public static final Item MAGIC_BOOK = new MagicBookItem(
            new Item.Properties().stacksTo(1).rarity(Rarity.RARE));
    public static final Holder<ArmorMaterial> GODDESS_MATERIAL = Registry.registerForHolder(
            BuiltInRegistries.ARMOR_MATERIAL, id("goddess"),
            new ArmorMaterial(
                    java.util.Map.of(
                            ArmorItem.Type.HELMET, 2,
                            ArmorItem.Type.CHESTPLATE, 5,
                            ArmorItem.Type.LEGGINGS, 3,
                            ArmorItem.Type.BOOTS, 2),
                    15, SoundEvents.ARMOR_EQUIP_GOLD,
                    () -> Ingredient.of(Items.GOLD_INGOT),
                    java.util.List.of(new ArmorMaterial.Layer(id("goddess"))),
                    0.0f, 0.0f));
    public static final Item GODDESS_MITRE = new GoddessArmorItem(GODDESS_MATERIAL,
            ArmorItem.Type.HELMET, new Item.Properties()
                    .durability(ArmorItem.Type.HELMET.getDurability(15)).rarity(Rarity.RARE));
    public static final Item GODDESS_ROBE = new GoddessArmorItem(GODDESS_MATERIAL,
            ArmorItem.Type.CHESTPLATE, new Item.Properties()
                    .durability(ArmorItem.Type.CHESTPLATE.getDurability(15)).rarity(Rarity.RARE));
    public static final Item GODDESS_LEGGINGS = new GoddessArmorItem(GODDESS_MATERIAL,
            ArmorItem.Type.LEGGINGS, new Item.Properties()
                    .durability(ArmorItem.Type.LEGGINGS.getDurability(15)).rarity(Rarity.RARE));
    public static final Item GODDESS_BOOTS = new GoddessArmorItem(GODDESS_MATERIAL,
            ArmorItem.Type.BOOTS, new Item.Properties()
                    .durability(ArmorItem.Type.BOOTS.getDurability(15)).rarity(Rarity.RARE));

    /** Full Goddess's Blessing set worn (all four pieces). */
    public static boolean hasFullGoddessSet(LivingEntity entity) {
        return entity.getItemBySlot(EquipmentSlot.HEAD).is(GODDESS_MITRE)
                && entity.getItemBySlot(EquipmentSlot.CHEST).is(GODDESS_ROBE)
                && entity.getItemBySlot(EquipmentSlot.LEGS).is(GODDESS_LEGGINGS)
                && entity.getItemBySlot(EquipmentSlot.FEET).is(GODDESS_BOOTS);
    }

    /**
     * Undead for priest spear damage / set reduction: vanilla undead tag
     * plus zombie/skeleton subclasses (the custom undead-legion types are
     * not in the vanilla tag). The witch priest counts as undead legion,
     * matching UndeadLegion.isUndeadAlly.
     */
    public static boolean isUndead(LivingEntity entity) {
        return entity.getType().is(EntityTypeTags.UNDEAD)
                || entity instanceof net.minecraft.world.entity.monster.Zombie
                || entity instanceof net.minecraft.world.entity.monster.AbstractSkeleton
                || entity instanceof UndeadLegion.WitchPriest;
    }

    // ------------------------------------------------------------------
    // Menus
    // ------------------------------------------------------------------
    /** Client factory receives the soldier entity id (Integer) as opening data. */
    public static final ExtendedScreenHandlerType<SoldierMenu, Integer> SOLDIER_MENU =
            new ExtendedScreenHandlerType<>(SoldierMenu::new, ByteBufCodecs.VAR_INT);
    public static final MenuType<ArrowTowerMenu> ARROW_TOWER_MENU =
            new MenuType<>(ArrowTowerMenu::new, FeatureFlags.DEFAULT_FLAGS);

    /** Creative tab; assigned in {@link #register()}. */
    public static CreativeModeTab TAB;

    private static boolean registered;

    private static <T> void reg(Registry<T> registry, String name, T value) {
        Registry.register(registry, id(name), value);
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;

        // Entities
        reg(BuiltInRegistries.ENTITY_TYPE, "soldier", SOLDIER);
        reg(BuiltInRegistries.ENTITY_TYPE, "archer", ARCHER);
        reg(BuiltInRegistries.ENTITY_TYPE, "cavalry", CAVALRY);
        reg(BuiltInRegistries.ENTITY_TYPE, "healer", HEALER);
        reg(BuiltInRegistries.ENTITY_TYPE, "elite", ELITE);
        reg(BuiltInRegistries.ENTITY_TYPE, "patrol", PATROL);
        reg(BuiltInRegistries.ENTITY_TYPE, "knight", KNIGHT);
        reg(BuiltInRegistries.ENTITY_TYPE, "ammo_runner", AMMO_RUNNER);
        reg(BuiltInRegistries.ENTITY_TYPE, "crossbowman", CROSSBOWMAN);
        reg(BuiltInRegistries.ENTITY_TYPE, "priest", PRIEST);
        reg(BuiltInRegistries.ENTITY_TYPE, "craftsman", CRAFTSMAN);
        reg(BuiltInRegistries.ENTITY_TYPE, "miner", MINER);
        reg(BuiltInRegistries.ENTITY_TYPE, "farmer", FARMER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_infantry", ZOMBIE_INFANTRY);
        reg(BuiltInRegistries.ENTITY_TYPE, "skeleton_crossbowman", SKELETON_CROSSBOWMAN);
        reg(BuiltInRegistries.ENTITY_TYPE, "witch_priest", WITCH_PRIEST);
        reg(BuiltInRegistries.ENTITY_TYPE, "creeper_bomber", CREEPER_BOMBER);
        reg(BuiltInRegistries.ENTITY_TYPE, "skeleton_rider", SKELETON_RIDER);
        reg(BuiltInRegistries.ENTITY_TYPE, "spider_scout", SPIDER_SCOUT);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_elite", ZOMBIE_ELITE);
        reg(BuiltInRegistries.ENTITY_TYPE, "lich_king", LICH_KING);
        reg(BuiltInRegistries.ENTITY_TYPE, "pillager_captain", PILLAGER_CAPTAIN);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_sapper", ZOMBIE_SAPPER);
        reg(BuiltInRegistries.ENTITY_TYPE, "witch_mage", WITCH_MAGE);
        reg(BuiltInRegistries.ENTITY_TYPE, "stone_golem", STONE_GOLEM);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_shieldbearer", ZOMBIE_SHIELDBEARER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_plaguebearer", ZOMBIE_PLAGUEBEARER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_sprinter", ZOMBIE_SPRINTER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_juggernaut", ZOMBIE_JUGGERNAUT);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_bannerman", ZOMBIE_BANNERMAN);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_hurler", ZOMBIE_HURLER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_berserker", ZOMBIE_BERSERKER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_halberdier", ZOMBIE_HALBERDIER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_cinder", ZOMBIE_CINDER);
        reg(BuiltInRegistries.ENTITY_TYPE, "zombie_frostbitten", ZOMBIE_FROSTBITTEN);
        reg(BuiltInRegistries.ENTITY_TYPE, "tank", TANK);
        reg(BuiltInRegistries.ENTITY_TYPE, "hook_projectile", HOOK_PROJECTILE);

        // Blocks
        reg(BuiltInRegistries.BLOCK, "supply_crate", SUPPLY_CRATE);
        reg(BuiltInRegistries.BLOCK, "barracks", BARRACKS);
        reg(BuiltInRegistries.BLOCK, "arrow_tower", ARROW_TOWER);
        reg(BuiltInRegistries.BLOCK, "cheval_de_frise", CHEVAL);
        reg(BuiltInRegistries.BLOCK, "iron_cheval_de_frise", IRON_CHEVAL);
        reg(BuiltInRegistries.BLOCK, "diamond_cheval_de_frise", DIAMOND_CHEVAL);
        reg(BuiltInRegistries.BLOCK, "wall_brick", WALL_BRICK);
        reg(BuiltInRegistries.BLOCK, "portcullis", PORTCULLIS);
        reg(BuiltInRegistries.BLOCK, "fortress_gate", FORTRESS_GATE);
        reg(BuiltInRegistries.BLOCK, "gate_winch", GATE_WINCH);
        reg(BuiltInRegistries.BLOCK, "fortress_lamp", FORTRESS_LAMP);
        reg(BuiltInRegistries.BLOCK, "arrow_slit", ARROW_SLIT);
        reg(BuiltInRegistries.BLOCK, "watchtower_beacon", WATCHTOWER_BEACON);

        // Block entities
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "supply_crate", SUPPLY_CRATE_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "barracks", BARRACKS_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "arrow_tower", ARROW_TOWER_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "cheval_de_frise", CHEVAL_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "wall_brick", WALL_BRICK_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "portcullis", PORTCULLIS_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "fortress_gate", FORTRESS_GATE_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "arrow_slit", ARROW_SLIT_BE);
        reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, "watchtower_beacon", WATCHTOWER_BEACON_BE);

        // Items: block items share the block id
        reg(BuiltInRegistries.ITEM, "supply_crate", SUPPLY_CRATE_ITEM);
        reg(BuiltInRegistries.ITEM, "barracks", BARRACKS_ITEM);
        reg(BuiltInRegistries.ITEM, "arrow_tower", ARROW_TOWER_ITEM);
        reg(BuiltInRegistries.ITEM, "cheval_de_frise", CHEVAL_ITEM);
        reg(BuiltInRegistries.ITEM, "iron_cheval_de_frise", IRON_CHEVAL_ITEM);
        reg(BuiltInRegistries.ITEM, "diamond_cheval_de_frise", DIAMOND_CHEVAL_ITEM);
        reg(BuiltInRegistries.ITEM, "wall_brick", WALL_BRICK_ITEM);
        reg(BuiltInRegistries.ITEM, "portcullis", PORTCULLIS_ITEM);
        reg(BuiltInRegistries.ITEM, "fortress_gate", FORTRESS_GATE_ITEM);
        reg(BuiltInRegistries.ITEM, "gate_winch", GATE_WINCH_ITEM);
        reg(BuiltInRegistries.ITEM, "fortress_lamp", FORTRESS_LAMP_ITEM);
        reg(BuiltInRegistries.ITEM, "arrow_slit", ARROW_SLIT_ITEM);
        reg(BuiltInRegistries.ITEM, "watchtower_beacon", WATCHTOWER_BEACON_ITEM);
        // Items: spawn eggs
        reg(BuiltInRegistries.ITEM, "soldier_spawn_egg", SOLDIER_EGG);
        reg(BuiltInRegistries.ITEM, "archer_spawn_egg", ARCHER_EGG);
        reg(BuiltInRegistries.ITEM, "cavalry_spawn_egg", CAVALRY_EGG);
        reg(BuiltInRegistries.ITEM, "healer_spawn_egg", HEALER_EGG);
        reg(BuiltInRegistries.ITEM, "elite_spawn_egg", ELITE_EGG);
        reg(BuiltInRegistries.ITEM, "patrol_spawn_egg", PATROL_EGG);
        reg(BuiltInRegistries.ITEM, "knight_spawn_egg", KNIGHT_EGG);
        reg(BuiltInRegistries.ITEM, "ammo_runner_spawn_egg", AMMO_RUNNER_EGG);
        reg(BuiltInRegistries.ITEM, "crossbowman_spawn_egg", CROSSBOWMAN_EGG);
        reg(BuiltInRegistries.ITEM, "priest_spawn_egg", PRIEST_EGG);
        reg(BuiltInRegistries.ITEM, "craftsman_spawn_egg", CRAFTSMAN_EGG);
        reg(BuiltInRegistries.ITEM, "miner_spawn_egg", MINER_EGG);
        reg(BuiltInRegistries.ITEM, "farmer_spawn_egg", FARMER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_infantry_spawn_egg", ZOMBIE_INFANTRY_EGG);
        reg(BuiltInRegistries.ITEM, "skeleton_crossbowman_spawn_egg", SKELETON_CROSSBOWMAN_EGG);
        reg(BuiltInRegistries.ITEM, "witch_priest_spawn_egg", WITCH_PRIEST_EGG);
        reg(BuiltInRegistries.ITEM, "creeper_bomber_spawn_egg", CREEPER_BOMBER_EGG);
        reg(BuiltInRegistries.ITEM, "skeleton_rider_spawn_egg", SKELETON_RIDER_EGG);
        reg(BuiltInRegistries.ITEM, "spider_scout_spawn_egg", SPIDER_SCOUT_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_elite_spawn_egg", ZOMBIE_ELITE_EGG);
        reg(BuiltInRegistries.ITEM, "lich_king_spawn_egg", LICH_KING_EGG);
        reg(BuiltInRegistries.ITEM, "pillager_captain_spawn_egg", PILLAGER_CAPTAIN_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_sapper_spawn_egg", ZOMBIE_SAPPER_EGG);
        reg(BuiltInRegistries.ITEM, "witch_mage_spawn_egg", WITCH_MAGE_EGG);
        reg(BuiltInRegistries.ITEM, "stone_golem_spawn_egg", STONE_GOLEM_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_shieldbearer_spawn_egg", ZOMBIE_SHIELDBEARER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_plaguebearer_spawn_egg", ZOMBIE_PLAGUEBEARER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_sprinter_spawn_egg", ZOMBIE_SPRINTER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_juggernaut_spawn_egg", ZOMBIE_JUGGERNAUT_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_bannerman_spawn_egg", ZOMBIE_BANNERMAN_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_hurler_spawn_egg", ZOMBIE_HURLER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_berserker_spawn_egg", ZOMBIE_BERSERKER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_halberdier_spawn_egg", ZOMBIE_HALBERDIER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_cinder_spawn_egg", ZOMBIE_CINDER_EGG);
        reg(BuiltInRegistries.ITEM, "zombie_frostbitten_spawn_egg", ZOMBIE_FROSTBITTEN_EGG);
        reg(BuiltInRegistries.ITEM, "tank_spawn_egg", TANK_EGG);
        // Items: misc
        reg(BuiltInRegistries.ITEM, "undead_core", UNDEAD_CORE);
        reg(BuiltInRegistries.ITEM, "xp_crystal", XP_CRYSTAL);
        reg(BuiltInRegistries.ITEM, "war_banner", WAR_BANNER);
        reg(BuiltInRegistries.ITEM, "hunter_longbow", HUNTER_LONGBOW);
        reg(BuiltInRegistries.ITEM, "repeating_crossbow", REPEATING_CROSSBOW);
        reg(BuiltInRegistries.ITEM, "hook_rod", HOOK_ROD);
        reg(BuiltInRegistries.ITEM, "healer_staff", HEALER_STAFF);
        reg(BuiltInRegistries.ITEM, "magic_book", MAGIC_BOOK);
        reg(BuiltInRegistries.ITEM, "goddess_mitre", GODDESS_MITRE);
        reg(BuiltInRegistries.ITEM, "goddess_robe", GODDESS_ROBE);
        reg(BuiltInRegistries.ITEM, "goddess_leggings", GODDESS_LEGGINGS);
        reg(BuiltInRegistries.ITEM, "goddess_boots", GODDESS_BOOTS);

        // Menus
        reg(BuiltInRegistries.MENU, "soldier_menu", SOLDIER_MENU);
        reg(BuiltInRegistries.MENU, "arrow_tower_menu", ARROW_TOWER_MENU);

        // Default attributes for every entity. The 10 soldier types share
        // VillagerSoldierEntity.createAttributes(); per-class base values are
        // applied by the entity itself.
        FabricDefaultAttributeRegistry.register(SOLDIER, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(ARCHER, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(CAVALRY, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(HEALER, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(ELITE, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(PATROL, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(KNIGHT, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(AMMO_RUNNER, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(CROSSBOWMAN, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(PRIEST, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(CRAFTSMAN, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(MINER, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(FARMER, VillagerSoldierEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_INFANTRY, UndeadLegion.ZombieInfantry.createAttributes());
        FabricDefaultAttributeRegistry.register(SKELETON_CROSSBOWMAN, UndeadLegion.SkeletonCrossbowman.createAttributes());
        FabricDefaultAttributeRegistry.register(WITCH_PRIEST, UndeadLegion.WitchPriest.createAttributes());
        FabricDefaultAttributeRegistry.register(CREEPER_BOMBER, UndeadLegion.CreeperBomber.createAttributes());
        FabricDefaultAttributeRegistry.register(SKELETON_RIDER, UndeadLegion.SkeletonRider.createAttributes());
        FabricDefaultAttributeRegistry.register(SPIDER_SCOUT, UndeadLegion.SpiderScout.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_ELITE, UndeadLegion.ZombieElite.createAttributes());
        FabricDefaultAttributeRegistry.register(LICH_KING, UndeadLegion.LichKing.createAttributes());
        FabricDefaultAttributeRegistry.register(PILLAGER_CAPTAIN, PillagerFaction.PillagerCaptain.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_SAPPER, UndeadLegion.ZombieSapper.createAttributes());
        FabricDefaultAttributeRegistry.register(WITCH_MAGE, UndeadLegion.WitchMage.createAttributes());
        FabricDefaultAttributeRegistry.register(STONE_GOLEM, UndeadLegion.StoneGolem.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_SHIELDBEARER, UndeadLegion.ZombieShieldbearer.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_PLAGUEBEARER, UndeadLegion.ZombiePlaguebearer.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_SPRINTER, UndeadLegion.ZombieSprinter.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_JUGGERNAUT, UndeadLegion.ZombieJuggernaut.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_BANNERMAN, UndeadLegion.ZombieBannerman.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_HURLER, UndeadLegion.ZombieHurler.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_BERSERKER, UndeadLegion.ZombieBerserker.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_HALBERDIER, UndeadLegion.ZombieHalberdier.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_CINDER, UndeadLegion.ZombieCinder.createAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_FROSTBITTEN, UndeadLegion.ZombieFrostbitten.createAttributes());
        FabricDefaultAttributeRegistry.register(TANK, TankEntity.createAttributes());

        // Spawn placements & natural Overworld night spawns (mirrors Forge biome modifiers).
        var ground = net.minecraft.world.entity.SpawnPlacementTypes.ON_GROUND;
        var hm = net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_SHIELDBEARER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_PLAGUEBEARER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_SPRINTER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_JUGGERNAUT, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_BANNERMAN, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_HURLER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_BERSERKER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_HALBERDIER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_CINDER, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);
        net.minecraft.world.entity.SpawnPlacements.register(ZOMBIE_FROSTBITTEN, ground, hm, UndeadLegion::checkZombieVariantSpawnRules);

        var overworldZombieBiomes = net.fabricmc.fabric.api.biome.v1.BiomeSelectors.foundInOverworld()
                .and(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.spawnsOneOf(EntityType.ZOMBIE));
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_SHIELDBEARER, 12, 1, 2);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_HALBERDIER, 12, 1, 2);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_SPRINTER, 12, 1, 2);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_BERSERKER, 10, 1, 1);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_PLAGUEBEARER, 10, 1, 2);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_BANNERMAN, 5, 1, 1);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_CINDER, 6, 1, 1);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_JUGGERNAUT, 3, 1, 1);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_HURLER, 4, 1, 1);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(overworldZombieBiomes, MobCategory.MONSTER, ZOMBIE_FROSTBITTEN, 4, 1, 1);

        var dryBiomes = net.fabricmc.fabric.api.biome.v1.BiomeSelectors.includeByKey(
                net.minecraft.world.level.biome.Biomes.DESERT,
                net.minecraft.world.level.biome.Biomes.SAVANNA,
                net.minecraft.world.level.biome.Biomes.SAVANNA_PLATEAU,
                net.minecraft.world.level.biome.Biomes.WINDSWEPT_SAVANNA,
                net.minecraft.world.level.biome.Biomes.BADLANDS,
                net.minecraft.world.level.biome.Biomes.WOODED_BADLANDS,
                net.minecraft.world.level.biome.Biomes.ERODED_BADLANDS);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(dryBiomes, MobCategory.MONSTER, ZOMBIE_HURLER, 16, 1, 2);

        var coldBiomes = net.fabricmc.fabric.api.biome.v1.BiomeSelectors.includeByKey(
                net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS,
                net.minecraft.world.level.biome.Biomes.ICE_SPIKES,
                net.minecraft.world.level.biome.Biomes.SNOWY_TAIGA,
                net.minecraft.world.level.biome.Biomes.TAIGA,
                net.minecraft.world.level.biome.Biomes.OLD_GROWTH_PINE_TAIGA,
                net.minecraft.world.level.biome.Biomes.OLD_GROWTH_SPRUCE_TAIGA,
                net.minecraft.world.level.biome.Biomes.GROVE,
                net.minecraft.world.level.biome.Biomes.SNOWY_SLOPES);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addSpawn(coldBiomes, MobCategory.MONSTER, ZOMBIE_FROSTBITTEN, 16, 1, 2);

        // Creative tab (id villagersoldiers:villagersoldiers per contract)
        TAB = FabricItemGroup.builder()
                .icon(() -> new ItemStack(SOLDIER_EGG))
                .title(Component.translatable("itemGroup.villagersoldiers"))
                .displayItems((params, output) -> {
                    output.accept(SOLDIER_EGG);
                    output.accept(ARCHER_EGG);
                    output.accept(CAVALRY_EGG);
                    output.accept(HEALER_EGG);
                    output.accept(ELITE_EGG);
                    output.accept(PATROL_EGG);
                    output.accept(KNIGHT_EGG);
                    output.accept(AMMO_RUNNER_EGG);
                    output.accept(CROSSBOWMAN_EGG);
                    output.accept(PRIEST_EGG);
                    output.accept(CRAFTSMAN_EGG);
                    output.accept(MINER_EGG);
                    output.accept(FARMER_EGG);
                    output.accept(SUPPLY_CRATE_ITEM);
                    output.accept(BARRACKS_ITEM);
                    output.accept(ARROW_TOWER_ITEM);
                    output.accept(CHEVAL_ITEM);
                    output.accept(IRON_CHEVAL_ITEM);
                    output.accept(DIAMOND_CHEVAL_ITEM);
                    output.accept(WALL_BRICK_ITEM);
                    output.accept(PORTCULLIS_ITEM);
                    output.accept(FORTRESS_GATE_ITEM);
                    output.accept(GATE_WINCH_ITEM);
                    output.accept(FORTRESS_LAMP_ITEM);
                    output.accept(ARROW_SLIT_ITEM);
                    output.accept(WATCHTOWER_BEACON_ITEM);
                    output.accept(ZOMBIE_INFANTRY_EGG);
                    output.accept(SKELETON_CROSSBOWMAN_EGG);
                    output.accept(WITCH_PRIEST_EGG);
                    output.accept(CREEPER_BOMBER_EGG);
                    output.accept(SKELETON_RIDER_EGG);
                    output.accept(SPIDER_SCOUT_EGG);
                    output.accept(ZOMBIE_ELITE_EGG);
                    output.accept(LICH_KING_EGG);
                    output.accept(PILLAGER_CAPTAIN_EGG);
                    output.accept(ZOMBIE_SAPPER_EGG);
                    output.accept(WITCH_MAGE_EGG);
                    output.accept(STONE_GOLEM_EGG);
                    output.accept(ZOMBIE_SHIELDBEARER_EGG);
                    output.accept(ZOMBIE_PLAGUEBEARER_EGG);
                    output.accept(ZOMBIE_SPRINTER_EGG);
                    output.accept(ZOMBIE_JUGGERNAUT_EGG);
                    output.accept(ZOMBIE_BANNERMAN_EGG);
                    output.accept(ZOMBIE_HURLER_EGG);
                    output.accept(ZOMBIE_BERSERKER_EGG);
                    output.accept(ZOMBIE_HALBERDIER_EGG);
                    output.accept(ZOMBIE_CINDER_EGG);
                    output.accept(ZOMBIE_FROSTBITTEN_EGG);
                    output.accept(TANK_EGG);
                    output.accept(UNDEAD_CORE);
                    output.accept(XP_CRYSTAL);
                    output.accept(WAR_BANNER);
                    output.accept(HUNTER_LONGBOW);
                    output.accept(REPEATING_CROSSBOW);
                    output.accept(HOOK_ROD);
                    output.accept(HEALER_STAFF);
                    output.accept(MAGIC_BOOK);
                    output.accept(GODDESS_MITRE);
                    output.accept(GODDESS_ROBE);
                    output.accept(GODDESS_LEGGINGS);
                    output.accept(GODDESS_BOOTS);
                })
                .build();
        reg(BuiltInRegistries.CREATIVE_MODE_TAB, "villagersoldiers", TAB);
    }
}
