package com.teo.villagersoldiers;

import com.mojang.logging.LogUtils;
import com.teo.villagersoldiers.client.ClientSetup;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.entity.UndeadLegion;
import com.teo.villagersoldiers.entity.TankEntity;
import com.teo.villagersoldiers.entity.PillagerFaction;
import com.teo.villagersoldiers.entity.RoutResolution;
import com.teo.villagersoldiers.invasion.InvasionManager;
import com.teo.villagersoldiers.menu.SoldierMenu;
import com.teo.villagersoldiers.block.ArrowTowerBlock;
import com.teo.villagersoldiers.block.ArrowTowerBlockEntity;
import com.teo.villagersoldiers.block.BarracksBlock;
import com.teo.villagersoldiers.block.BarracksBlockEntity;
import com.teo.villagersoldiers.block.ChevalDeFriseBlock;
import com.teo.villagersoldiers.block.ChevalDeFriseBlockEntity;
import com.teo.villagersoldiers.block.SupplyCrateBlock;
import com.teo.villagersoldiers.entity.ChevalBashGoal;
import com.teo.villagersoldiers.village.VillageLifeHandler;
import com.teo.villagersoldiers.world.WildMonsterSpawner;
import com.teo.villagersoldiers.world.FortressVillage;
import com.teo.villagersoldiers.block.SupplyCrateBlockEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.item.BlockItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.monster.*;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

@Mod(VillagerSoldiers.MODID)
public class VillagerSoldiers {
    public static final String MODID = "villagersoldiers";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, MODID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, MODID);
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);

    private static RegistryObject<EntityType<VillagerSoldierEntity>> regEntity(String name, SoldierClass cls) {
        return ENTITIES.register(name, () -> EntityType.Builder
                .<VillagerSoldierEntity>of((t, l) -> new VillagerSoldierEntity(t, l, cls), MobCategory.CREATURE)
                .sized(0.6f, 1.95f).clientTrackingRange(10).build(name));
    }

    public static final RegistryObject<EntityType<VillagerSoldierEntity>> SOLDIER = regEntity("soldier", SoldierClass.SOLDIER);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> ARCHER = regEntity("archer", SoldierClass.ARCHER);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> CAVALRY = regEntity("cavalry", SoldierClass.CAVALRY);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> HEALER = regEntity("healer", SoldierClass.HEALER);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> ELITE = regEntity("elite", SoldierClass.ELITE);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> PATROL = regEntity("patrol", SoldierClass.PATROL);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> KNIGHT = regEntity("knight", SoldierClass.KNIGHT);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> AMMO_RUNNER = regEntity("ammo_runner", SoldierClass.AMMO_RUNNER);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> CROSSBOWMAN = regEntity("crossbowman", SoldierClass.CROSSBOWMAN);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> PRIEST = regEntity("priest", SoldierClass.PRIEST);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> CRAFTSMAN = regEntity("craftsman", SoldierClass.CRAFTSMAN);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> MINER = regEntity("miner", SoldierClass.MINER);
    public static final RegistryObject<EntityType<VillagerSoldierEntity>> FARMER = regEntity("farmer", SoldierClass.FARMER);

    // Undead Legion (v2.0)
    public static final RegistryObject<EntityType<UndeadLegion.ZombieInfantry>> ZOMBIE_INFANTRY =
            ENTITIES.register("zombie_infantry", () -> EntityType.Builder
                    .<UndeadLegion.ZombieInfantry>of(UndeadLegion.ZombieInfantry::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.95f).clientTrackingRange(10).build("zombie_infantry"));
    public static final RegistryObject<EntityType<UndeadLegion.SkeletonCrossbowman>> SKELETON_CROSSBOWMAN =
            ENTITIES.register("skeleton_crossbowman", () -> EntityType.Builder
                    .<UndeadLegion.SkeletonCrossbowman>of(UndeadLegion.SkeletonCrossbowman::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.99f).clientTrackingRange(10).build("skeleton_crossbowman"));
    public static final RegistryObject<EntityType<UndeadLegion.WitchPriest>> WITCH_PRIEST =
            ENTITIES.register("witch_priest", () -> EntityType.Builder
                    .<UndeadLegion.WitchPriest>of(UndeadLegion.WitchPriest::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.95f).clientTrackingRange(10).build("witch_priest"));
    // Undead Legion phase 2 (v2.2)
    public static final RegistryObject<EntityType<UndeadLegion.CreeperBomber>> CREEPER_BOMBER =
            ENTITIES.register("creeper_bomber", () -> EntityType.Builder
                    .<UndeadLegion.CreeperBomber>of(UndeadLegion.CreeperBomber::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.7f).clientTrackingRange(10).build("creeper_bomber"));
    public static final RegistryObject<EntityType<UndeadLegion.SkeletonRider>> SKELETON_RIDER =
            ENTITIES.register("skeleton_rider", () -> EntityType.Builder
                    .<UndeadLegion.SkeletonRider>of(UndeadLegion.SkeletonRider::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.99f).clientTrackingRange(10).build("skeleton_rider"));
    public static final RegistryObject<EntityType<UndeadLegion.SpiderScout>> SPIDER_SCOUT =
            ENTITIES.register("spider_scout", () -> EntityType.Builder
                    .<UndeadLegion.SpiderScout>of(UndeadLegion.SpiderScout::new, MobCategory.MONSTER)
                    .sized(1.4f, 0.9f).clientTrackingRange(10).build("spider_scout"));
    // Undead Legion phase 3 (v2.4): zombie elite + lich king boss
    public static final RegistryObject<EntityType<UndeadLegion.ZombieElite>> ZOMBIE_ELITE =
            ENTITIES.register("zombie_elite", () -> EntityType.Builder
                    .<UndeadLegion.ZombieElite>of(UndeadLegion.ZombieElite::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.95f).clientTrackingRange(10).build("zombie_elite"));
    public static final RegistryObject<EntityType<UndeadLegion.LichKing>> LICH_KING =
            ENTITIES.register("lich_king", () -> EntityType.Builder
                    .<UndeadLegion.LichKing>of(UndeadLegion.LichKing::new, MobCategory.MONSTER)
                    .sized(0.84f, 2.79f).clientTrackingRange(10).build("lich_king"));
    // Pillager faction refit (v2.5): captain
    // Siege update (v2.8): sapper, witch mage, stone golem
    public static final RegistryObject<EntityType<UndeadLegion.ZombieSapper>> ZOMBIE_SAPPER =
            ENTITIES.register("zombie_sapper", () -> EntityType.Builder
                    .<UndeadLegion.ZombieSapper>of(UndeadLegion.ZombieSapper::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.95f).clientTrackingRange(10).build("zombie_sapper"));
    public static final RegistryObject<EntityType<UndeadLegion.WitchMage>> WITCH_MAGE =
            ENTITIES.register("witch_mage", () -> EntityType.Builder
                    .<UndeadLegion.WitchMage>of(UndeadLegion.WitchMage::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.95f).clientTrackingRange(10).build("witch_mage"));
    public static final RegistryObject<EntityType<UndeadLegion.StoneGolem>> STONE_GOLEM =
            ENTITIES.register("stone_golem", () -> EntityType.Builder
                    .<UndeadLegion.StoneGolem>of(UndeadLegion.StoneGolem::new, MobCategory.MONSTER)
                    .sized(1.4f, 2.7f).clientTrackingRange(10).build("stone_golem"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieShieldbearer>> ZOMBIE_SHIELDBEARER =
            ENTITIES.register("zombie_shieldbearer", () -> EntityType.Builder
                    .<UndeadLegion.ZombieShieldbearer>of(UndeadLegion.ZombieShieldbearer::new, MobCategory.MONSTER)
                    .sized(0.65f, 2.05f).clientTrackingRange(10).build("zombie_shieldbearer"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombiePlaguebearer>> ZOMBIE_PLAGUEBEARER =
            ENTITIES.register("zombie_plaguebearer", () -> EntityType.Builder
                    .<UndeadLegion.ZombiePlaguebearer>of(UndeadLegion.ZombiePlaguebearer::new, MobCategory.MONSTER)
                    .sized(0.65f, 1.98f).clientTrackingRange(10).build("zombie_plaguebearer"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieSprinter>> ZOMBIE_SPRINTER =
            ENTITIES.register("zombie_sprinter", () -> EntityType.Builder
                    .<UndeadLegion.ZombieSprinter>of(UndeadLegion.ZombieSprinter::new, MobCategory.MONSTER)
                    .sized(0.56f, 1.82f).clientTrackingRange(10).build("zombie_sprinter"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieJuggernaut>> ZOMBIE_JUGGERNAUT =
            ENTITIES.register("zombie_juggernaut", () -> EntityType.Builder
                    .<UndeadLegion.ZombieJuggernaut>of(UndeadLegion.ZombieJuggernaut::new, MobCategory.MONSTER)
                    .sized(0.85f, 2.65f).clientTrackingRange(10).build("zombie_juggernaut"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieBannerman>> ZOMBIE_BANNERMAN =
            ENTITIES.register("zombie_bannerman", () -> EntityType.Builder
                    .<UndeadLegion.ZombieBannerman>of(UndeadLegion.ZombieBannerman::new, MobCategory.MONSTER)
                    .sized(0.62f, 1.98f).clientTrackingRange(10).build("zombie_bannerman"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieHurler>> ZOMBIE_HURLER =
            ENTITIES.register("zombie_hurler", () -> EntityType.Builder
                    .<UndeadLegion.ZombieHurler>of(UndeadLegion.ZombieHurler::new, MobCategory.MONSTER)
                    .sized(0.65f, 2.05f).clientTrackingRange(10).build("zombie_hurler"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieBerserker>> ZOMBIE_BERSERKER =
            ENTITIES.register("zombie_berserker", () -> EntityType.Builder
                    .<UndeadLegion.ZombieBerserker>of(UndeadLegion.ZombieBerserker::new, MobCategory.MONSTER)
                    .sized(0.62f, 1.98f).clientTrackingRange(10).build("zombie_berserker"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieHalberdier>> ZOMBIE_HALBERDIER =
            ENTITIES.register("zombie_halberdier", () -> EntityType.Builder
                    .<UndeadLegion.ZombieHalberdier>of(UndeadLegion.ZombieHalberdier::new, MobCategory.MONSTER)
                    .sized(0.62f, 2.0f).clientTrackingRange(10).build("zombie_halberdier"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieCinder>> ZOMBIE_CINDER =
            ENTITIES.register("zombie_cinder", () -> EntityType.Builder
                    .<UndeadLegion.ZombieCinder>of(UndeadLegion.ZombieCinder::new, MobCategory.MONSTER)
                    .sized(0.60f, 1.95f).clientTrackingRange(10).build("zombie_cinder"));
    public static final RegistryObject<EntityType<UndeadLegion.ZombieFrostbitten>> ZOMBIE_FROSTBITTEN =
            ENTITIES.register("zombie_frostbitten", () -> EntityType.Builder
                    .<UndeadLegion.ZombieFrostbitten>of(UndeadLegion.ZombieFrostbitten::new, MobCategory.MONSTER)
                    .sized(0.62f, 1.98f).clientTrackingRange(10).build("zombie_frostbitten"));
    public static final RegistryObject<EntityType<TankEntity>> TANK =
            ENTITIES.register("tank", () -> EntityType.Builder
                    .<TankEntity>of(TankEntity::new, MobCategory.CREATURE)
                    .sized(2.4f, 1.9f).clientTrackingRange(12).build("tank"));
    public static final RegistryObject<EntityType<PillagerFaction.PillagerCaptain>> PILLAGER_CAPTAIN =
            ENTITIES.register("pillager_captain", () -> EntityType.Builder
                    .<PillagerFaction.PillagerCaptain>of(PillagerFaction.PillagerCaptain::new, MobCategory.MONSTER)
                    .sized(0.6f, 1.95f).clientTrackingRange(10).build("pillager_captain"));
    public static final RegistryObject<EntityType<com.teo.villagersoldiers.entity.HookProjectileEntity>> HOOK_PROJECTILE =
            ENTITIES.register("hook_projectile", () -> EntityType.Builder
                    .<com.teo.villagersoldiers.entity.HookProjectileEntity>of(
                            com.teo.villagersoldiers.entity.HookProjectileEntity::new, MobCategory.MISC)
                    .sized(0.35f, 0.35f).clientTrackingRange(6).updateInterval(2).build("hook_projectile"));

    public static final RegistryObject<Block> SUPPLY_CRATE = BLOCKS.register("supply_crate",
            () -> new SupplyCrateBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0f).sound(SoundType.WOOD)));
    public static final RegistryObject<Item> SUPPLY_CRATE_ITEM = ITEMS.register("supply_crate",
            () -> new BlockItem(SUPPLY_CRATE.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<SupplyCrateBlockEntity>> SUPPLY_CRATE_BE = BLOCK_ENTITIES.register("supply_crate",
            () -> BlockEntityType.Builder.of(SupplyCrateBlockEntity::new, SUPPLY_CRATE.get()).build(null));

    public static final RegistryObject<Block> BARRACKS = BLOCKS.register("barracks",
            () -> new BarracksBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD)));
    public static final RegistryObject<Item> BARRACKS_ITEM = ITEMS.register("barracks",
            () -> new BlockItem(BARRACKS.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<BarracksBlockEntity>> BARRACKS_BE = BLOCK_ENTITIES.register("barracks",
            () -> BlockEntityType.Builder.of(BarracksBlockEntity::new, BARRACKS.get()).build(null));

    public static final RegistryObject<Block> ARROW_TOWER = BLOCKS.register("arrow_tower",
            () -> new ArrowTowerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(3.0f).sound(SoundType.WOOD)));
    public static final RegistryObject<Item> ARROW_TOWER_ITEM = ITEMS.register("arrow_tower",
            () -> new BlockItem(ARROW_TOWER.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<ArrowTowerBlockEntity>> ARROW_TOWER_BE = BLOCK_ENTITIES.register("arrow_tower",
            () -> BlockEntityType.Builder.of(ArrowTowerBlockEntity::new, ARROW_TOWER.get()).build(null));
    // Cheval de frise (v2.6): wooden 50 HP, iron triple (150 HP)
    public static final RegistryObject<Block> CHEVAL = BLOCKS.register("cheval_de_frise",
            () -> new ChevalDeFriseBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                    .strength(2.0f).sound(SoundType.WOOD).noOcclusion(), 50, false));
    public static final RegistryObject<Item> CHEVAL_ITEM = ITEMS.register("cheval_de_frise",
            () -> new BlockItem(CHEVAL.get(), new Item.Properties()));
    public static final RegistryObject<Block> IRON_CHEVAL = BLOCKS.register("iron_cheval_de_frise",
            () -> new ChevalDeFriseBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                    .strength(3.5f).sound(SoundType.METAL).noOcclusion(), 150, true));
    public static final RegistryObject<Item> IRON_CHEVAL_ITEM = ITEMS.register("iron_cheval_de_frise",
            () -> new BlockItem(IRON_CHEVAL.get(), new Item.Properties()));
    public static final RegistryObject<Block> DIAMOND_CHEVAL = BLOCKS.register("diamond_cheval_de_frise",
            () -> new ChevalDeFriseBlock(BlockBehaviour.Properties.of().mapColor(MapColor.DIAMOND)
                    .strength(5.0f, 1200.0f).sound(SoundType.METAL).noOcclusion(), 450, 2));
    public static final RegistryObject<Item> DIAMOND_CHEVAL_ITEM = ITEMS.register("diamond_cheval_de_frise",
            () -> new BlockItem(DIAMOND_CHEVAL.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<ChevalDeFriseBlockEntity>> CHEVAL_BE =
            BLOCK_ENTITIES.register("cheval_de_frise",
                    () -> BlockEntityType.Builder.of(ChevalDeFriseBlockEntity::new,
                            CHEVAL.get(), IRON_CHEVAL.get(), DIAMOND_CHEVAL.get()).build(null));
    // Wall brick (v2.8): 600 durability reinforced masonry
    public static final RegistryObject<Block> WALL_BRICK = BLOCKS.register("wall_brick",
            () -> new com.teo.villagersoldiers.block.WallBrickBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.STONE)
                            .strength(6.0f, 1200.0f).sound(SoundType.STONE)
                            .requiresCorrectToolForDrops()));
    public static final RegistryObject<Item> WALL_BRICK_ITEM = ITEMS.register("wall_brick",
            () -> new BlockItem(WALL_BRICK.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<com.teo.villagersoldiers.block.WallBrickBlockEntity>> WALL_BRICK_BE =
            BLOCK_ENTITIES.register("wall_brick",
                    () -> BlockEntityType.Builder.of(
                            com.teo.villagersoldiers.block.WallBrickBlockEntity::new,
                            WALL_BRICK.get()).build(null));

    // Portcullis (v3.2.2, upgraded v3.3): fortress gate, 450 durability per segment
    public static final RegistryObject<Block> PORTCULLIS = BLOCKS.register("portcullis",
            () -> new com.teo.villagersoldiers.block.PortcullisBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(5.0f, 1200.0f).sound(SoundType.METAL).noOcclusion()
                            .requiresCorrectToolForDrops()));
    public static final RegistryObject<Item> PORTCULLIS_ITEM = ITEMS.register("portcullis",
            () -> new BlockItem(PORTCULLIS.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<com.teo.villagersoldiers.block.PortcullisBlockEntity>> PORTCULLIS_BE =
            BLOCK_ENTITIES.register("portcullis",
                    () -> BlockEntityType.Builder.of(
                            com.teo.villagersoldiers.block.PortcullisBlockEntity::new,
                            PORTCULLIS.get()).build(null));

    // Heavy Ironclad Fortress Gate (v3.3): 350 durability per segment
    public static final RegistryObject<Block> FORTRESS_GATE = BLOCKS.register("fortress_gate",
            () -> new com.teo.villagersoldiers.block.FortressGateBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                            .strength(4.5f, 1200.0f).sound(SoundType.WOOD).noOcclusion()));
    public static final RegistryObject<Item> FORTRESS_GATE_ITEM = ITEMS.register("fortress_gate",
            () -> new BlockItem(FORTRESS_GATE.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<com.teo.villagersoldiers.block.FortressGateBlockEntity>> FORTRESS_GATE_BE =
            BLOCK_ENTITIES.register("fortress_gate",
                    () -> BlockEntityType.Builder.of(
                            com.teo.villagersoldiers.block.FortressGateBlockEntity::new,
                            FORTRESS_GATE.get()).build(null));

    // Gate Winch (v3.3): operates nearby portcullis & fortress gates
    public static final RegistryObject<Block> GATE_WINCH = BLOCKS.register("gate_winch",
            () -> new com.teo.villagersoldiers.block.GateWinchBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                            .strength(3.0f, 6.0f).sound(SoundType.WOOD).noOcclusion()));
    public static final RegistryObject<Item> GATE_WINCH_ITEM = ITEMS.register("gate_winch",
            () -> new BlockItem(GATE_WINCH.get(), new Item.Properties()));

    // Fortress Brazier Lamp (v3.3): medieval iron streetlamp, light level 15
    public static final RegistryObject<Block> FORTRESS_LAMP = BLOCKS.register("fortress_lamp",
            () -> new com.teo.villagersoldiers.block.FortressLampBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                            .strength(3.0f, 6.0f).sound(SoundType.LANTERN).noOcclusion()
                            .lightLevel(state -> 15)));
    public static final RegistryObject<Item> FORTRESS_LAMP_ITEM = ITEMS.register("fortress_lamp",
            () -> new BlockItem(FORTRESS_LAMP.get(), new Item.Properties()));

    // Arrow Slit Masonry (v3.3): reinforced 450 HP embrasure block
    public static final RegistryObject<Block> ARROW_SLIT = BLOCKS.register("arrow_slit",
            () -> new com.teo.villagersoldiers.block.ArrowSlitBlock(
                    BlockBehaviour.Properties.of().mapColor(MapColor.STONE)
                            .strength(5.5f, 1200.0f).sound(SoundType.STONE).noOcclusion()
                            .requiresCorrectToolForDrops()));
    public static final RegistryObject<Item> ARROW_SLIT_ITEM = ITEMS.register("arrow_slit",
            () -> new BlockItem(ARROW_SLIT.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<com.teo.villagersoldiers.block.ArrowSlitBlockEntity>> ARROW_SLIT_BE =
            BLOCK_ENTITIES.register("arrow_slit",
                    () -> BlockEntityType.Builder.of(
                            com.teo.villagersoldiers.block.ArrowSlitBlockEntity::new,
                            ARROW_SLIT.get()).build(null));

    // Watchtower Beacon: 3-tier early-warning radar brazier
    public static final RegistryObject<Block> WATCHTOWER_BEACON = BLOCKS.register("watchtower_beacon",
            com.teo.villagersoldiers.block.WatchtowerBeaconBlock::new);
    public static final RegistryObject<Item> WATCHTOWER_BEACON_ITEM = ITEMS.register("watchtower_beacon",
            () -> new BlockItem(WATCHTOWER_BEACON.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity>> WATCHTOWER_BEACON_BE =
            BLOCK_ENTITIES.register("watchtower_beacon",
                    () -> BlockEntityType.Builder.of(
                            com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity::new,
                            WATCHTOWER_BEACON.get()).build(null));

    public static final RegistryObject<MenuType<com.teo.villagersoldiers.menu.ArrowTowerMenu>> ARROW_TOWER_MENU =
            MENUS.register("arrow_tower_menu", () -> IForgeMenuType.create(com.teo.villagersoldiers.menu.ArrowTowerMenu::new));

    public static final RegistryObject<MenuType<SoldierMenu>> SOLDIER_MENU =
            MENUS.register("soldier_menu", () -> IForgeMenuType.create(SoldierMenu::new));

    private static RegistryObject<Item> egg(String name, RegistryObject<EntityType<VillagerSoldierEntity>> type, int bg, int spot) {
        return ITEMS.register(name, () -> new net.minecraftforge.common.ForgeSpawnEggItem(type, bg, spot, new Item.Properties()));
    }
    public static final RegistryObject<Item> SOLDIER_EGG = egg("soldier_spawn_egg", SOLDIER, 0x5B4A2F, 0xC0C0C0);
    public static final RegistryObject<Item> ARCHER_EGG = egg("archer_spawn_egg", ARCHER, 0x3F5A2F, 0x8B5A2B);
    public static final RegistryObject<Item> CAVALRY_EGG = egg("cavalry_spawn_egg", CAVALRY, 0x4A2F5B, 0xC0C0C0);
    public static final RegistryObject<Item> HEALER_EGG = egg("healer_spawn_egg", HEALER, 0xE8E0C8, 0xD4AF37);
    public static final RegistryObject<Item> ELITE_EGG = egg("elite_spawn_egg", ELITE, 0x4AEDD9, 0xD4AF37);
    public static final RegistryObject<Item> PATROL_EGG = egg("patrol_spawn_egg", PATROL, 0x2F5D8A, 0xC0C0C0);
    public static final RegistryObject<Item> KNIGHT_EGG = egg("knight_spawn_egg", KNIGHT, 0x2A2A32, 0xD4AF37);
    public static final RegistryObject<Item> AMMO_RUNNER_EGG = egg("ammo_runner_spawn_egg", AMMO_RUNNER, 0x8A6B3A, 0xE8E0C8);
    public static final RegistryObject<Item> CROSSBOWMAN_EGG = egg("crossbowman_spawn_egg", CROSSBOWMAN, 0x5A3A2A, 0xC0392B);
    public static final RegistryObject<Item> PRIEST_EGG = egg("priest_spawn_egg", PRIEST, 0xF8F4E8, 0xB8860B);
    public static final RegistryObject<Item> CRAFTSMAN_EGG = egg("craftsman_spawn_egg", CRAFTSMAN, 0x6B4A2A, 0xD97B29);
    public static final RegistryObject<Item> MINER_EGG = egg("miner_spawn_egg", MINER, 0x3A3A42, 0xF2C230);
    public static final RegistryObject<Item> FARMER_EGG = egg("farmer_spawn_egg", FARMER, 0x6B8E3A, 0xE8D44D);
    public static final RegistryObject<Item> ZOMBIE_INFANTRY_EGG = ITEMS.register("zombie_infantry_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_INFANTRY, 0x2E4A2E, 0x8A8A8A, new Item.Properties()));
    public static final RegistryObject<Item> SKELETON_CROSSBOWMAN_EGG = ITEMS.register("skeleton_crossbowman_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(SKELETON_CROSSBOWMAN, 0xC8C8C8, 0x3A3A3A, new Item.Properties()));
    public static final RegistryObject<Item> WITCH_PRIEST_EGG = ITEMS.register("witch_priest_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(WITCH_PRIEST, 0x3B2A4A, 0x7A4A9A, new Item.Properties()));
    public static final RegistryObject<Item> CREEPER_BOMBER_EGG = ITEMS.register("creeper_bomber_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(CREEPER_BOMBER, 0x3A6B2A, 0xC0392B, new Item.Properties()));
    public static final RegistryObject<Item> SKELETON_RIDER_EGG = ITEMS.register("skeleton_rider_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(SKELETON_RIDER, 0xC8C8C8, 0x2A2A32, new Item.Properties()));
    public static final RegistryObject<Item> SPIDER_SCOUT_EGG = ITEMS.register("spider_scout_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(SPIDER_SCOUT, 0x2A1A3A, 0xC0392B, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_ELITE_EGG = ITEMS.register("zombie_elite_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_ELITE, 0x2E4A2E, 0x4AEDD9, new Item.Properties()));
    public static final RegistryObject<Item> LICH_KING_EGG = ITEMS.register("lich_king_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(LICH_KING, 0x1A1A22, 0xD4AF37, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_SAPPER_EGG = ITEMS.register("zombie_sapper_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_SAPPER, 0x2E4A2E, 0xE67E22, new Item.Properties()));
    public static final RegistryObject<Item> WITCH_MAGE_EGG = ITEMS.register("witch_mage_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(WITCH_MAGE, 0x2A1A4A, 0x9B59B6, new Item.Properties()));
    public static final RegistryObject<Item> STONE_GOLEM_EGG = ITEMS.register("stone_golem_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(STONE_GOLEM, 0x6E6E72, 0x3A3A3A, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_SHIELDBEARER_EGG = ITEMS.register("zombie_shieldbearer_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_SHIELDBEARER, 0x2F4632, 0x8E9BA8, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_PLAGUEBEARER_EGG = ITEMS.register("zombie_plaguebearer_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_PLAGUEBEARER, 0x3A4F2B, 0x8BD43C, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_SPRINTER_EGG = ITEMS.register("zombie_sprinter_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_SPRINTER, 0x453030, 0xD12E2E, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_JUGGERNAUT_EGG = ITEMS.register("zombie_juggernaut_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_JUGGERNAUT, 0x26262C, 0xA83226, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_BANNERMAN_EGG = ITEMS.register("zombie_bannerman_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_BANNERMAN, 0x382848, 0xC99E38, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_HURLER_EGG = ITEMS.register("zombie_hurler_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_HURLER, 0x8B7550, 0xB89B6A, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_BERSERKER_EGG = ITEMS.register("zombie_berserker_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_BERSERKER, 0x4E3228, 0xE63B2E, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_HALBERDIER_EGG = ITEMS.register("zombie_halberdier_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_HALBERDIER, 0x3A4B3C, 0xB07346, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_CINDER_EGG = ITEMS.register("zombie_cinder_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_CINDER, 0x282120, 0xFF6B1A, new Item.Properties()));
    public static final RegistryObject<Item> ZOMBIE_FROSTBITTEN_EGG = ITEMS.register("zombie_frostbitten_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(ZOMBIE_FROSTBITTEN, 0x4E6E85, 0xAEE8FF, new Item.Properties()));
    public static final RegistryObject<Item> TANK_EGG = ITEMS.register("tank_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(TANK, 0x4A5234, 0x222226, new Item.Properties()));
    public static final RegistryObject<Item> PILLAGER_CAPTAIN_EGG = ITEMS.register("pillager_captain_spawn_egg",
            () -> new net.minecraftforge.common.ForgeSpawnEggItem(PILLAGER_CAPTAIN, 0x4A4A4A, 0x8A2A2A, new Item.Properties()));
    public static final RegistryObject<Item> UNDEAD_CORE = ITEMS.register("undead_core",
            () -> new Item(new Item.Properties().rarity(net.minecraft.world.item.Rarity.RARE)));
    public static final RegistryObject<Item> XP_CRYSTAL = ITEMS.register("xp_crystal",
            () -> new Item(new Item.Properties().rarity(net.minecraft.world.item.Rarity.UNCOMMON)));
    public static final RegistryObject<Item> WAR_BANNER = ITEMS.register("war_banner",
            () -> new com.teo.villagersoldiers.item.WarBannerItem(new Item.Properties().stacksTo(1)));
    // Special villager weapons (v2.7)
    public static final RegistryObject<Item> HUNTER_LONGBOW = ITEMS.register("hunter_longbow",
            () -> new com.teo.villagersoldiers.item.HunterLongbowItem(
                    new Item.Properties().stacksTo(1).durability(576)
                            .rarity(net.minecraft.world.item.Rarity.UNCOMMON)));
    public static final RegistryObject<Item> REPEATING_CROSSBOW = ITEMS.register("repeating_crossbow",
            () -> new com.teo.villagersoldiers.item.RepeatingCrossbowItem(
                    new Item.Properties().stacksTo(1).durability(465)
                            .rarity(net.minecraft.world.item.Rarity.UNCOMMON)));
    public static final RegistryObject<Item> HOOK_ROD = ITEMS.register("hook_rod",
            () -> new com.teo.villagersoldiers.item.HookRodItem(
                    new Item.Properties().stacksTo(1).durability(128)
                            .rarity(net.minecraft.world.item.Rarity.UNCOMMON)));
    public static final RegistryObject<Item> HEALER_STAFF = ITEMS.register("healer_staff",
            () -> new com.teo.villagersoldiers.item.HealerStaffItem(
                    new Item.Properties().stacksTo(1)
                            .rarity(net.minecraft.world.item.Rarity.UNCOMMON)));
    // Priest (v3.0.0): magic book + Goddess's Blessing armor set (defense 12 total)
    public static final RegistryObject<Item> MAGIC_BOOK = ITEMS.register("magic_book",
            () -> new com.teo.villagersoldiers.item.MagicBookItem(
                    new Item.Properties().stacksTo(1)
                            .rarity(net.minecraft.world.item.Rarity.RARE)));
    public static final RegistryObject<Item> GODDESS_MITRE = ITEMS.register("goddess_mitre",
            () -> new com.teo.villagersoldiers.item.GoddessArmorItem(
                    net.minecraft.world.item.ArmorItem.Type.HELMET,
                    new Item.Properties().rarity(net.minecraft.world.item.Rarity.RARE)));
    public static final RegistryObject<Item> GODDESS_ROBE = ITEMS.register("goddess_robe",
            () -> new com.teo.villagersoldiers.item.GoddessArmorItem(
                    net.minecraft.world.item.ArmorItem.Type.CHESTPLATE,
                    new Item.Properties().rarity(net.minecraft.world.item.Rarity.RARE)));
    public static final RegistryObject<Item> GODDESS_LEGGINGS = ITEMS.register("goddess_leggings",
            () -> new com.teo.villagersoldiers.item.GoddessArmorItem(
                    net.minecraft.world.item.ArmorItem.Type.LEGGINGS,
                    new Item.Properties().rarity(net.minecraft.world.item.Rarity.RARE)));
    public static final RegistryObject<Item> GODDESS_BOOTS = ITEMS.register("goddess_boots",
            () -> new com.teo.villagersoldiers.item.GoddessArmorItem(
                    net.minecraft.world.item.ArmorItem.Type.BOOTS,
                    new Item.Properties().rarity(net.minecraft.world.item.Rarity.RARE)));

    public static final RegistryObject<CreativeModeTab> TAB = TABS.register("villager_soldiers", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.villagersoldiers"))
            .icon(() -> new ItemStack(SOLDIER_EGG.get()))
            .displayItems((params, out) -> {
                out.accept(SOLDIER_EGG.get()); out.accept(ARCHER_EGG.get());
                out.accept(CAVALRY_EGG.get()); out.accept(HEALER_EGG.get()); out.accept(ELITE_EGG.get()); out.accept(PATROL_EGG.get()); out.accept(KNIGHT_EGG.get()); out.accept(AMMO_RUNNER_EGG.get()); out.accept(CROSSBOWMAN_EGG.get()); out.accept(PRIEST_EGG.get()); out.accept(CRAFTSMAN_EGG.get()); out.accept(MINER_EGG.get()); out.accept(FARMER_EGG.get()); out.accept(SUPPLY_CRATE_ITEM.get()); out.accept(BARRACKS_ITEM.get()); out.accept(ARROW_TOWER_ITEM.get()); out.accept(CHEVAL_ITEM.get()); out.accept(IRON_CHEVAL_ITEM.get()); out.accept(DIAMOND_CHEVAL_ITEM.get()); out.accept(WALL_BRICK_ITEM.get()); out.accept(PORTCULLIS_ITEM.get()); out.accept(FORTRESS_GATE_ITEM.get()); out.accept(GATE_WINCH_ITEM.get()); out.accept(FORTRESS_LAMP_ITEM.get()); out.accept(ARROW_SLIT_ITEM.get()); out.accept(WATCHTOWER_BEACON_ITEM.get());
                out.accept(ZOMBIE_INFANTRY_EGG.get()); out.accept(SKELETON_CROSSBOWMAN_EGG.get());
                out.accept(WITCH_PRIEST_EGG.get()); out.accept(CREEPER_BOMBER_EGG.get());
                out.accept(SKELETON_RIDER_EGG.get()); out.accept(SPIDER_SCOUT_EGG.get());
                out.accept(ZOMBIE_ELITE_EGG.get()); out.accept(LICH_KING_EGG.get()); out.accept(PILLAGER_CAPTAIN_EGG.get());
                out.accept(ZOMBIE_SAPPER_EGG.get()); out.accept(WITCH_MAGE_EGG.get()); out.accept(STONE_GOLEM_EGG.get()); out.accept(TANK_EGG.get());
                out.accept(ZOMBIE_SHIELDBEARER_EGG.get()); out.accept(ZOMBIE_PLAGUEBEARER_EGG.get());
                out.accept(ZOMBIE_SPRINTER_EGG.get()); out.accept(ZOMBIE_JUGGERNAUT_EGG.get());
                out.accept(ZOMBIE_BANNERMAN_EGG.get()); out.accept(ZOMBIE_HURLER_EGG.get());
                out.accept(ZOMBIE_BERSERKER_EGG.get()); out.accept(ZOMBIE_HALBERDIER_EGG.get());
                out.accept(ZOMBIE_CINDER_EGG.get()); out.accept(ZOMBIE_FROSTBITTEN_EGG.get());
                out.accept(UNDEAD_CORE.get());
                out.accept(XP_CRYSTAL.get()); out.accept(WAR_BANNER.get());
                out.accept(HUNTER_LONGBOW.get()); out.accept(REPEATING_CROSSBOW.get()); out.accept(HOOK_ROD.get()); out.accept(HEALER_STAFF.get());
                out.accept(MAGIC_BOOK.get()); out.accept(GODDESS_MITRE.get());
                out.accept(GODDESS_ROBE.get()); out.accept(GODDESS_LEGGINGS.get()); out.accept(GODDESS_BOOTS.get());
            }).build());

    public VillagerSoldiers() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        ENTITIES.register(bus); ITEMS.register(bus); MENUS.register(bus); TABS.register(bus); BLOCKS.register(bus); BLOCK_ENTITIES.register(bus);
        bus.addListener(this::onAttributes);
        bus.addListener(this::onSpawnPlacements);
        MinecraftForge.EVENT_BUS.addListener(this::onInteract);
        MinecraftForge.EVENT_BUS.addListener(this::onDeath);
        MinecraftForge.EVENT_BUS.addListener(this::onEntityJoin);
        MinecraftForge.EVENT_BUS.addListener(this::onLivingHurt);
        MinecraftForge.EVENT_BUS.addListener(this::onPlayerAggression);
        MinecraftForge.EVENT_BUS.addListener(InvasionManager::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(PillagerFaction::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(PillagerFaction::onLivingHurt);
        MinecraftForge.EVENT_BUS.addListener(RoutResolution::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(RoutResolution::onLivingHurt);
        MinecraftForge.EVENT_BUS.addListener(
                com.teo.villagersoldiers.village.GarrisonHandler::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(VillageLifeHandler::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(VillageLifeHandler::onLivingHurt);
        MinecraftForge.EVENT_BUS.addListener(VillageLifeHandler::onEntityJoin);
        MinecraftForge.EVENT_BUS.addListener(WildMonsterSpawner::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(FortressVillage::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(com.teo.villagersoldiers.world.WatchtowerStructure::onServerTick);
        MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.server.ServerStoppingEvent e) -> {
            FortressVillage.resetRuntime();
            com.teo.villagersoldiers.world.WatchtowerStructure.resetRuntime();
        });
        MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.RegisterCommandsEvent e) -> {
            InvasionManager.registerCommands(e.getDispatcher());
            FortressVillage.registerCommands(e.getDispatcher());
            com.teo.villagersoldiers.world.WatchtowerStructure.registerCommands(e.getDispatcher());
        });
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientSetup::init);
        LOGGER.info("Villager Soldiers loaded");
    }

    private void onAttributes(EntityAttributeCreationEvent event) {
        event.put(SOLDIER.get(), VillagerSoldierEntity.createAttributes(SoldierClass.SOLDIER).build());
        event.put(ARCHER.get(), VillagerSoldierEntity.createAttributes(SoldierClass.ARCHER).build());
        event.put(CAVALRY.get(), VillagerSoldierEntity.createAttributes(SoldierClass.CAVALRY).build());
        event.put(HEALER.get(), VillagerSoldierEntity.createAttributes(SoldierClass.HEALER).build());
        event.put(ELITE.get(), VillagerSoldierEntity.createAttributes(SoldierClass.ELITE).build());
        event.put(PATROL.get(), VillagerSoldierEntity.createAttributes(SoldierClass.PATROL).build());
        event.put(KNIGHT.get(), VillagerSoldierEntity.createAttributes(SoldierClass.KNIGHT).build());
        event.put(AMMO_RUNNER.get(), VillagerSoldierEntity.createAttributes(SoldierClass.AMMO_RUNNER).build());
        event.put(CROSSBOWMAN.get(), VillagerSoldierEntity.createAttributes(SoldierClass.CROSSBOWMAN).build());
        event.put(PRIEST.get(), VillagerSoldierEntity.createAttributes(SoldierClass.PRIEST).build());
        event.put(CRAFTSMAN.get(), VillagerSoldierEntity.createAttributes(SoldierClass.CRAFTSMAN).build());
        event.put(MINER.get(), VillagerSoldierEntity.createAttributes(SoldierClass.MINER).build());
        event.put(FARMER.get(), VillagerSoldierEntity.createAttributes(SoldierClass.FARMER).build());
        event.put(ZOMBIE_INFANTRY.get(), UndeadLegion.ZombieInfantry.createAttributes().build());
        event.put(SKELETON_CROSSBOWMAN.get(), UndeadLegion.SkeletonCrossbowman.createAttributes().build());
        event.put(WITCH_PRIEST.get(), UndeadLegion.WitchPriest.createAttributes().build());
        event.put(CREEPER_BOMBER.get(), UndeadLegion.CreeperBomber.createAttributes().build());
        event.put(SKELETON_RIDER.get(), UndeadLegion.SkeletonRider.createAttributes().build());
        event.put(SPIDER_SCOUT.get(), UndeadLegion.SpiderScout.createAttributes().build());
        event.put(ZOMBIE_ELITE.get(), UndeadLegion.ZombieElite.createAttributes().build());
        event.put(LICH_KING.get(), UndeadLegion.LichKing.createAttributes().build());
        event.put(PILLAGER_CAPTAIN.get(), PillagerFaction.PillagerCaptain.createAttributes().build());
        event.put(ZOMBIE_SAPPER.get(), UndeadLegion.ZombieSapper.createAttributes().build());
        event.put(WITCH_MAGE.get(), UndeadLegion.WitchMage.createAttributes().build());
        event.put(STONE_GOLEM.get(), UndeadLegion.StoneGolem.createAttributes().build());
        event.put(ZOMBIE_SHIELDBEARER.get(), UndeadLegion.ZombieShieldbearer.createAttributes().build());
        event.put(ZOMBIE_PLAGUEBEARER.get(), UndeadLegion.ZombiePlaguebearer.createAttributes().build());
        event.put(ZOMBIE_SPRINTER.get(), UndeadLegion.ZombieSprinter.createAttributes().build());
        event.put(ZOMBIE_JUGGERNAUT.get(), UndeadLegion.ZombieJuggernaut.createAttributes().build());
        event.put(ZOMBIE_BANNERMAN.get(), UndeadLegion.ZombieBannerman.createAttributes().build());
        event.put(ZOMBIE_HURLER.get(), UndeadLegion.ZombieHurler.createAttributes().build());
        event.put(ZOMBIE_BERSERKER.get(), UndeadLegion.ZombieBerserker.createAttributes().build());
        event.put(ZOMBIE_HALBERDIER.get(), UndeadLegion.ZombieHalberdier.createAttributes().build());
        event.put(ZOMBIE_CINDER.get(), UndeadLegion.ZombieCinder.createAttributes().build());
        event.put(ZOMBIE_FROSTBITTEN.get(), UndeadLegion.ZombieFrostbitten.createAttributes().build());
        event.put(TANK.get(), TankEntity.createAttributes().build());
    }

    private void onSpawnPlacements(net.minecraftforge.event.entity.SpawnPlacementRegisterEvent event) {
        var op = net.minecraftforge.event.entity.SpawnPlacementRegisterEvent.Operation.REPLACE;
        var type = net.minecraft.world.entity.SpawnPlacements.Type.ON_GROUND;
        var hm = net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
        event.register(ZOMBIE_SHIELDBEARER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_PLAGUEBEARER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_SPRINTER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_JUGGERNAUT.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_BANNERMAN.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_HURLER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_BERSERKER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_HALBERDIER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_CINDER.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
        event.register(ZOMBIE_FROSTBITTEN.get(), type, hm, UndeadLegion::checkZombieVariantSpawnRules, op);
    }

    private void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide()) return;
        // Knight promotion: netherite ingot right-click a Lv.15+ elite -> knight
        if (event.getTarget() instanceof VillagerSoldierEntity eliteSoldier
                && eliteSoldier.getSoldierClass() == SoldierClass.ELITE
                && event.getItemStack().is(Items.NETHERITE_INGOT)) {
            Player player = event.getEntity();
            if (eliteSoldier.getLevel() < 15) {
                player.displayClientMessage(Component.translatable(
                        "message.villagersoldiers.knight_need_level", eliteSoldier.getLevel()), true);
            } else {
                VillagerSoldierEntity knight = promoteToKnight(eliteSoldier);
                if (knight != null) {
                    if (!player.getAbilities().instabuild) event.getItemStack().shrink(1);
                    player.displayClientMessage(Component.translatable(
                            "message.villagersoldiers.knight_promoted", knight.getLevel()), true);
                }
            }
            event.setCanceled(true);
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        // XP crystal: feed a soldier +50 xp
        if (event.getTarget() instanceof VillagerSoldierEntity fed
                && event.getItemStack().is(XP_CRYSTAL.get())) {
            fed.addXp(50);
            if (!event.getEntity().getAbilities().instabuild) event.getItemStack().shrink(1);
            event.getEntity().displayClientMessage(Component.translatable(
                    "message.villagersoldiers.xp_fed", fed.getLevel()), true);
            event.setCanceled(true);
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        // Promotion: diamond or undead core right-click a Lv.10+ swordsman -> elite
        if (event.getTarget() instanceof VillagerSoldierEntity soldier
                && soldier.getSoldierClass() == SoldierClass.SOLDIER
                && (event.getItemStack().is(Items.DIAMOND) || event.getItemStack().is(UNDEAD_CORE.get()))) {
            Player player = event.getEntity();
            if (soldier.getLevel() < 10) {
                player.displayClientMessage(Component.translatable("message.villagersoldiers.promote_need_level", soldier.getLevel()), true);
            } else {
                VillagerSoldierEntity elite = promoteToElite(soldier);
                if (elite != null) {
                    if (!player.getAbilities().instabuild) event.getItemStack().shrink(1);
                    player.displayClientMessage(Component.translatable("message.villagersoldiers.promoted", elite.getLevel()), true);
                }
            }
            event.setCanceled(true);
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        if (!(event.getTarget() instanceof Villager villager)) return;
        ItemStack held = event.getItemStack();
        // Worker recruitment (v3.1.1): profession-gated, adult only.
        // Iron hoe + vanilla farmer -> farmer; iron axe + smith/mason -> craftsman;
        // iron pickaxe + unemployed -> miner. Mismatch: hint, no consume, no trade UI.
        if (held.is(Items.IRON_HOE) || held.is(Items.IRON_AXE) || held.is(Items.IRON_PICKAXE)) {
            Player player = event.getEntity();
            VillagerProfession prof = villager.getVillagerData().getProfession();
            RegistryObject<EntityType<VillagerSoldierEntity>> worker = null;
            String hint = null;
            if (held.is(Items.IRON_HOE)) {
                if (prof == VillagerProfession.FARMER) worker = FARMER;
                else hint = "message.villagersoldiers.recruit_farmer_hint";
            } else if (held.is(Items.IRON_AXE)) {
                if (prof == VillagerProfession.WEAPONSMITH || prof == VillagerProfession.TOOLSMITH
                        || prof == VillagerProfession.ARMORER || prof == VillagerProfession.MASON) worker = CRAFTSMAN;
                else hint = "message.villagersoldiers.recruit_craftsman_hint";
            } else {
                if (prof == VillagerProfession.NONE) worker = MINER;
                else hint = "message.villagersoldiers.recruit_miner_hint";
            }
            if (villager.isBaby()) { worker = null; hint = "message.villagersoldiers.recruit_adult_hint"; }
            if (worker == null) {
                player.displayClientMessage(Component.translatable(hint), true);
                event.setCanceled(true);
                event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
                return;
            }
            VillagerSoldierEntity soldier = worker.get().create(event.getLevel());
            if (soldier == null) return;
            soldier.moveTo(villager.getX(), villager.getY(), villager.getZ(), villager.getYRot(), 0);
            soldier.setOwnerUUID(player.getUUID());
            soldier.finalizeSpawn((net.minecraft.server.level.ServerLevel) event.getLevel(),
                    event.getLevel().getCurrentDifficultyAt(villager.blockPosition()),
                    net.minecraft.world.entity.MobSpawnType.CONVERSION, null, null);
            event.getLevel().addFreshEntity(soldier);
            villager.discard();
            if (!player.getAbilities().instabuild) held.shrink(1);
            player.displayClientMessage(Component.translatable("message.villagersoldiers.recruited",
                    Component.translatable("entity.villagersoldiers." + soldier.getSoldierClass().id)), true);
            event.setCanceled(true);
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        RegistryObject<EntityType<VillagerSoldierEntity>> type = null;
        if (held.is(Items.NETHERITE_SWORD)) type = KNIGHT;
        else if (held.is(Items.DIAMOND_SWORD)) type = ELITE;
        else if (held.is(Items.IRON_SWORD)) type = SOLDIER;
        else if (held.is(Items.BOW) || held.is(HUNTER_LONGBOW.get())) type = ARCHER;
        else if (held.is(Items.SADDLE)) type = CAVALRY;
        else if (held.is(Items.GOLDEN_APPLE) || held.is(HEALER_STAFF.get())) type = HEALER;
        else if (held.is(Items.COMPASS)) type = PATROL;
        else if (held.is(Items.ARROW)) type = AMMO_RUNNER;
        else if (held.is(Items.CROSSBOW) || held.is(REPEATING_CROSSBOW.get())) type = CROSSBOWMAN;
        else if (held.is(MAGIC_BOOK.get())) type = PRIEST;
        if (type == null) return;
        Player player = event.getEntity();
        VillagerSoldierEntity soldier = type.get().create(event.getLevel());
        if (soldier == null) return;
        soldier.moveTo(villager.getX(), villager.getY(), villager.getZ(), villager.getYRot(), 0);
        soldier.setOwnerUUID(player.getUUID());
        soldier.finalizeSpawn((net.minecraft.server.level.ServerLevel) event.getLevel(),
                event.getLevel().getCurrentDifficultyAt(villager.blockPosition()),
                net.minecraft.world.entity.MobSpawnType.CONVERSION, null, null);
        if (held.is(REPEATING_CROSSBOW.get())) {
            soldier.equipRepeatingCrossbow(held.copyWithCount(1));
        }
        event.getLevel().addFreshEntity(soldier);
        villager.discard();
        if (!player.getAbilities().instabuild) held.shrink(1);
        player.displayClientMessage(Component.translatable("message.villagersoldiers.recruited",
                Component.translatable("entity.villagersoldiers." + soldier.getSoldierClass().id)), true);
        event.setCanceled(true);
        event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
    }

    /** Hostile mobs should treat soldiers (incl. healers) as targets, like villagers. */
    public static class SoldierTargetGoal extends net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal<VillagerSoldierEntity> {
        public SoldierTargetGoal(net.minecraft.world.entity.Mob mob) {
            super(mob, VillagerSoldierEntity.class, true);
        }
    }

    private void onEntityJoin(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        RoutResolution.onJoin(event.getEntity());
        com.teo.villagersoldiers.village.GarrisonHandler.onJoin(event.getEntity());
        if (PillagerFaction.onJoin(event.getEntity(), event.loadedFromDisk())) {
            event.setCanceled(true); // vex over per-evoker cap / summon cooldown
            return;
        }
        if (event.getEntity() instanceof net.minecraft.world.entity.monster.Monster monster) {
            boolean already = monster.targetSelector.getAvailableGoals().stream()
                    .anyMatch(g -> g.getGoal() instanceof SoldierTargetGoal);
            if (!already) monster.targetSelector.addGoal(3, new SoldierTargetGoal(monster));
            // Cheval bashing (v2.6): ground monsters stop and smash a cheval
            // de frise blocking their path. Excluded: the bomber (it blows
            // defensive works up instead), flyers, wall-climbers, teleporters
            // and the mounted skeleton rider (chevals counter cavalry).
            boolean canBash = !(monster instanceof UndeadLegion.CreeperBomber)
                    && !(monster instanceof UndeadLegion.ZombieSapper) // has its own siege goal
                    && !(monster instanceof UndeadLegion.ZombieJuggernaut)
                    && !(monster instanceof UndeadLegion.SkeletonRider)
                    && !(monster instanceof net.minecraft.world.entity.monster.Vex)
                    && !(monster instanceof net.minecraft.world.entity.monster.Blaze)
                    && !(monster instanceof net.minecraft.world.entity.monster.Spider)
                    && !(monster instanceof net.minecraft.world.entity.monster.EnderMan);
            boolean hasBash = monster.goalSelector.getAvailableGoals().stream()
                    .anyMatch(g -> g.getGoal() instanceof ChevalBashGoal);
            if (canBash && !hasBash) monster.goalSelector.addGoal(1, new ChevalBashGoal(monster));
        }
    }

    private void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof VillagerSoldierEntity deadSoldier
                && event.getEntity().level() instanceof net.minecraft.server.level.ServerLevel sl) {
            com.teo.villagersoldiers.block.WatchtowerBeaconBlockEntity.onNearbySoldierDeath(
                    sl, deadSoldier.blockPosition(), deadSoldier.getName());
        }
        if (event.getSource().getEntity() instanceof VillagerSoldierEntity soldier) {
            var victim = event.getEntity();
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
    }


    /** Convert a Lv.10+ swordsman to elite, keeping level/xp/backpack/mode/owner. */
    public static VillagerSoldierEntity promoteToElite(VillagerSoldierEntity soldier) {
        if (soldier.getSoldierClass() != SoldierClass.SOLDIER || soldier.getLevel() < 10) return null;
        VillagerSoldierEntity elite = ELITE.get().create(soldier.level());
        if (elite == null) return null;
        float ratio = soldier.getHealth() / soldier.getMaxHealth();
        net.minecraft.nbt.CompoundTag tag = soldier.saveWithoutId(new net.minecraft.nbt.CompoundTag());
        tag.remove("UUID");
        elite.load(tag);
        elite.moveTo(soldier.getX(), soldier.getY(), soldier.getZ(), soldier.getYRot(), 0);
        soldier.level().addFreshEntity(elite);
        soldier.discard();
        elite.finishPromotion(ratio);
        return elite;
    }

    /** Convert a Lv.15+ elite to knight, keeping level/xp/backpack/mode/owner. */
    public static VillagerSoldierEntity promoteToKnight(VillagerSoldierEntity elite) {
        if (elite.getSoldierClass() != SoldierClass.ELITE || elite.getLevel() < 15) return null;
        VillagerSoldierEntity knight = KNIGHT.get().create(elite.level());
        if (knight == null) return null;
        float ratio = elite.getHealth() / elite.getMaxHealth();
        net.minecraft.nbt.CompoundTag tag = elite.saveWithoutId(new net.minecraft.nbt.CompoundTag());
        tag.remove("UUID");
        knight.load(tag);
        knight.moveTo(elite.getX(), elite.getY(), elite.getZ(), elite.getYRot(), 0);
        elite.level().addFreshEntity(knight);
        elite.discard();
        knight.finishKnightPromotion(ratio);
        return knight;
    }

    /**
     * Player aggression (v2.5.1, revised v2.6): damaging a villager or a
     * soldier (not just killing) turns every soldier within 48 blocks
     * hostile to that player until the player dies - no timer fade.
     * Creative/spectator players are ignored. Anti gear-farming: killing
     * a soldier for his kit means fighting the whole squad to the death,
     * and since v2.6.1 the kit does not drop at all. Broadcast once per trigger.
     */
    private void onPlayerAggression(net.minecraftforge.event.entity.living.LivingHurtEvent event) {
        if (event.getAmount() <= 0) return;
        var victim = event.getEntity();
        if (victim.level().isClientSide()) return;
        if (!(victim instanceof Villager) && !(victim instanceof VillagerSoldierEntity)) return;
        if (!(event.getSource().getEntity() instanceof Player attacker)) return;
        if (attacker.isCreative() || attacker.isSpectator()) return; // ignored
        var soldiers = victim.level().getEntitiesOfClass(VillagerSoldierEntity.class,
                victim.getBoundingBox().inflate(48),
                net.minecraft.world.entity.LivingEntity::isAlive);
        boolean newly = false;
        for (VillagerSoldierEntity s : soldiers) {
            if (!s.isHostileTo(attacker)) newly = true;
            s.setHostileToPlayer(attacker);
        }
        if (!soldiers.isEmpty() && newly
                && victim.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            sl.playSound(null, victim.blockPosition(),
                    net.minecraft.sounds.SoundEvents.RAID_HORN.value(),
                    net.minecraft.sounds.SoundSource.NEUTRAL, 2.0f, 0.8f);
            Component msg = Component.translatable(
                    "message.villagersoldiers.player_aggression", attacker.getDisplayName());
            sl.players().stream()
                    .filter(p -> p.distanceToSqr(victim.position()) < 64 * 64)
                    .forEach(p -> p.displayClientMessage(msg, false));
        }
    }

    /** Crossbow bolts pierce shields: blocking only halves the damage. */
    private void onLivingHurt(net.minecraftforge.event.entity.living.LivingHurtEvent event) {
        // Friendly fire off: soldier and arrow-tower arrows never hurt soldiers or villagers
        if ((event.getEntity() instanceof VillagerSoldierEntity || event.getEntity() instanceof Villager)
                && event.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow
                && (event.getSource().getEntity() instanceof VillagerSoldierEntity
                    || arrow.getPersistentData().getBoolean("VSTowerArrow"))) {
            event.setCanceled(true);
            return;
        }
        // Husk hurler spear applies brief Hunger on hit
        if (event.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.ThrownTrident spear
                && spear.getPersistentData().getBoolean("VSHurlerSpear")) {
            event.getEntity().addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.HUNGER, 80, 0));
        }
        // Goddess's Blessing full set (v3.0.0): -25% damage from undead attackers
        if (event.getSource().getEntity() instanceof net.minecraft.world.entity.LivingEntity attacker
                && attacker.getMobType() == net.minecraft.world.entity.MobType.UNDEAD
                && com.teo.villagersoldiers.item.GoddessArmorItem.hasFullSet(event.getEntity())) {
            event.setAmount(event.getAmount() * 0.75f);
        }
        // Arrow tower arrows deal a fixed 6 damage at any range
        if (event.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.AbstractArrow towerArrow
                && towerArrow.getPersistentData().getBoolean("VSTowerArrow")) {
            event.setAmount(6.0f);
        }
        if (event.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.Arrow arrow
                && arrow.getPersistentData().getBoolean("VSPierce")
                && event.getEntity().isBlocking()) {
            float pierce = arrow.getPersistentData().getFloat("VSPierceDamage") * 0.5f;
            if (event.getAmount() < pierce) {
                event.setAmount(pierce);
                var blocker = event.getEntity();
                blocker.getUseItem().hurtAndBreak((int) Math.ceil(pierce), blocker,
                        e -> e.broadcastBreakEvent(blocker.getUsedItemHand()));
            }
        }
    }

}
