# Fabric 1.21.1 port interface contract (all agents follow exactly)
Project: ~/workspace/villager-soldiers-fabric  Forge ref: ~/workspace/villager-soldiers (v2.6.0)
MC 1.21.1, Fabric loader 0.16.9, fabric-api 0.102.0+1.21.1, Java 21, Mojang official mappings (loom.officialMojangMappings).
Mod id: villagersoldiers. Package: com.teo.villagersoldiers. Resources already copied (textures/lang/models/recipes singular/loot_table).
DO NOT run gradle build (coordinator integrates; dependency mirror iteration in progress). Only write your assigned files.

## Reg.java (skeleton agent) - public static final fields, static void register(), static ResourceLocation id(String)
EntityType<VillagerSoldierEntity>: SOLDIER ARCHER CAVALRY HEALER ELITE PATROL KNIGHT AMMO_RUNNER CROSSBOWMAN
EntityType<UndeadLegion.ZombieInfantry> ZOMBIE_INFANTRY; <UndeadLegion.SkeletonCrossbowman> SKELETON_CROSSBOWMAN;
<UndeadLegion.WitchPriest> WITCH_PRIEST; <UndeadLegion.CreeperBomber> CREEPER_BOMBER; <UndeadLegion.SkeletonRider> SKELETON_RIDER;
<UndeadLegion.SpiderScout> SPIDER_SCOUT; <UndeadLegion.ZombieElite> ZOMBIE_ELITE; <UndeadLegion.LichKing> LICH_KING;
<PillagerFaction.PillagerCaptain> PILLAGER_CAPTAIN
Block: SUPPLY_CRATE BARRACKS ARROW_TOWER CHEVAL IRON_CHEVAL
BlockEntityType<SupplyCrateBlockEntity> SUPPLY_CRATE_BE; <BarracksBlockEntity> BARRACKS_BE;
<ArrowTowerBlockEntity> ARROW_TOWER_BE; <ChevalDeFriseBlockEntity> CHEVAL_BE (both cheval blocks)
Item: block items SUPPLY_CRATE_ITEM BARRACKS_ITEM ARROW_TOWER_ITEM CHEVAL_ITEM IRON_CHEVAL_ITEM;
eggs SOLDIER_EGG ARCHER_EGG CAVALRY_EGG HEALER_EGG ELITE_EGG PATROL_EGG KNIGHT_EGG AMMO_RUNNER_EGG CROSSBOWMAN_EGG
ZOMBIE_INFANTRY_EGG SKELETON_CROSSBOWMAN_EGG WITCH_PRIEST_EGG CREEPER_BOMBER_EGG SKELETON_RIDER_EGG SPIDER_SCOUT_EGG
ZOMBIE_ELITE_EGG LICH_KING_EGG PILLAGER_CAPTAIN_EGG; UNDEAD_CORE XP_CRYSTAL WAR_BANNER (WarBannerItem)
ExtendedScreenHandlerType<SoldierMenu,Integer> SOLDIER_MENU; MenuType<ArrowTowerMenu> ARROW_TOWER_MENU
register(): all registries + FabricDefaultAttributeRegistry for every entity + creative tab (id villagersoldiers, icon iron sword or soldier egg) containing all items.
Soldier entity factory: (type,level)->new VillagerSoldierEntity(type,level,SoldierClass.X). Sizes: soldier-like 0.6x1.95; undead match vanilla bases; lich king 0.72x2.8 approx (1.4x wither skeleton).
Main VillagerSoldiersFabric.onInitialize: Reg.register(); ModEvents.register(); WildMonsterSpawner.register();

## SoldierClass.java (skeleton) - copy Forge enum values exactly.
## entity/VillagerSoldierEntity.java (soldier agent)
public VillagerSoldierEntity(EntityType<? extends VillagerSoldierEntity>, Level, SoldierClass)
public static AttributeSupplier.Builder createAttributes()
public SoldierClass soldierClass(); public int getSoldierLevel(); public int getXp(); public void addXp(int);
public SimpleContainer getInventory(); //15 slots: 0 weapon 1-4 armor 5 offhand 6-14 backpack
public static final int MODE_GUARD=0,MODE_FOLLOW=1,MODE_STAY=2,MODE_PATROL=3; public int getMode(); public void setMode(int);
public void setHostilePlayer(java.util.UUID); public java.util.UUID getHostilePlayer();
public void setGuardPos(BlockPos); public BlockPos getGuardPos(); public void setOwnerUuid(UUID); public UUID getOwnerUuid();
Behavior: 9 classes default equipment per Forge equipDefault (crossbowman piercing I NO shield bread8 arrows32; knight enchanted netherite etc),
leveling (kill xp via addXp called by events; 30xp first, x1.35, max20, hp/attack growth), auto-eat (<50% food, <30% golden apple buffs),
garrison/patrol/follow/stay, melee+sweep 2dmg 5s cd knockback cap, shield blocking, archer bow kite, crossbow 4s ~12dmg pierce shield half,
patrol/knight bow-sword switch at 8 blocks, cavalry horse+saddle+iron horse armor charge, healer 1hp/3s single target 12 blocks,
elite/knight skills simplified (block-counter, knight charge/war cry/last stand if feasible), alarm 48 blocks, supply-crate resupply + loot pickup/deposit simplified,
ammo runner haul arrows supply crate->arrow tower (<128 refill to 384, 64/trip), barracks night heal nearby, hostile player siege until death
(creative/spectator ignored, switching clears), death drops ALL equipment+backpack, mobInteract opens SoldierMenu (server, ExtendedScreenHandlerFactory<Integer> entity id),
promotion handled in events or mobInteract (diamond/undead core elite Lv10+, netherite ingot knight from elite Lv15+, xp crystal +50).
NBT persist class/level/xp/mode/guard/owner/inventory/hostile. Nameplate class+Lv via custom name update.
## entity/UndeadLegion.java, entity/PillagerFaction.java, entity/ChevalBashGoal.java (monster agent)
Nested public static classes each (EntityType<? extends X>,Level) ctor + public static AttributeSupplier.Builder createAttributes():
ZombieInfantry(Zombie HP24 iron sword broken iron armor), SkeletonCrossbowman(Skeleton HP16 crossbow chainmail volley-ish 5s, shield pierce half),
WitchPriest(Witch HP26 heal/strength undead, poison/slow soldiers, death poison cloud), CreeperBomber(Creeper HP20 march no explode,
only doors/fences/fence gates/cheval/arrow tower whitelist, NEVER supply crate/barracks; 3s fuse near work, knockback interrupts),
SkeletonRider(Skeleton HP20 chainmail iron sword, targets healer/archer backline; horse spawned by events/finalizeSpawn if feasible),
SpiderScout(Spider HP16 speed .36 climb, poison bite, targets villagers), ZombieElite(ZombieVillager HP45 diamond set+shield block-counter,
half-hp summon 2 infantry, cure easter egg vanilla), LichKing(WitherSkeleton HP220 crown texture, boss bar, 3 phases simplified, drops core x3 crystal x2 netherite scrap).
PillagerFaction: public static void modify(Mob) once-per-mob equipment (pillager leather/chain+quick charge I, vindicator sharpness II axe+chain+iron helm,
evoker totem offhand, ravager rider+charge simplified, witch heal vindicator/dense splash simplified);
public static boolean tryTotemRevive(LivingEntity) evoker half-hp once + vex cooldown reset;
public static boolean vexOverLimit(Vex) cap 4 per owner + 10s batch cooldown;
public static class PillagerCaptain extends Pillager (HP50 diamond axe shield iron armor banner helmet, strength I aura 16, death morale flee 5s 32 blocks, drops emeralds)
ChevalBashGoal(Mob): stuck chasing target -> bash adjacent cheval like zombie door, damage = attack damage, crack via BE.
Undead target soldiers/villagers/players, not each other/pillagers.
## block/* + menu/ArrowTowerMenu.java (block agent)
SupplyCrateBlock/BE: Container 27, right-click open ChestMenu generic 9x3, drop contents on break.
BarracksBlock/BE: marker, right-click message/bind nearby soldiers guard pos to barracks (setGuardPos).
ArrowTowerBlock/BE: Container 6 slots arrows only; tick every 2s shoot hostile monster within 40 spherical incl air (phantom/ghast/vex),
lead prediction approx, 6 dmg arrow, consume, no friendly fire; public int getArrowCount(); public int addArrows(int) returns accepted.
ChevalDeFriseBlock(boolean iron): durability wood50 iron150 in BE; soldiers/villagers/horses pass through (EntityCollisionContext),
player 1-high shape jump over, monsters 1.5 shape; right-click empty hand shows durability; drop sticks/iron nugget on bash-destroy handled in BE damage().
ChevalDeFriseBlockEntity: public boolean damage(int amount) true if destroyed (removes block, drops), public int getDurability(), NBT persist.
ArrowTowerMenu: (int,Inventory,Container) and (int,Inventory) client; 6 arrow slots + player inv; stillValid true-ish.
## world/WildMonsterSpawner.java + event/ModEvents.java + item/WarBannerItem.java (world/events agent)
WildMonsterSpawner.register(): server tick; per player 30s check, 48-64 blocks surface, avoid village/villagers 24, peaceful/underground no;
single wanderer day8% night15% ttl10min; team day2% night5% (undead patrol 4/2/1 20% elite; pillager 3/2 25% captain) ttl15min, notify players 96;
despawn expired if no player 32. Tag entities with persistent data / scoreboard tag + expiry in entity persistent NBT via getPersistentData? Fabric: use entity.getCustomData? 
Use scoreboard tags "vs_wild_<expiryGameTime>" parsed on tick scan or track in static map UUID->expiry (simpler, note restart loss).
ModEvents.register(): UseEntityCallback recruitment (iron sword soldier, bow archer, saddle cavalry, golden apple healer, diamond sword elite,
compass patrol, netherite sword knight, arrow ammo runner, crossbow crossbowman; consume item, replace villager, guard=villager pos, owner=player);
AttackEntityCallback + ServerLivingEntityEvents.ALLOW_DAMAGE: player damages villager/soldier -> nearby 48 soldiers hostile siege until death, creative/spectator ignored;
ServerLivingEntityEvents.AFTER_DEATH: kill xp to soldier attacker (zombie10 skeleton15 creeper20 undead infantry15 skel xbow20 priest30 elite40 lich150 captain50, else by maxhp);
ALLOW_DEATH evoker totem via PillagerFaction.tryTotemRevive; ServerEntityEvents.ENTITY_LOAD: PillagerFaction.modify for pillager faction mobs,
add ChevalBashGoal to monsters, vex limit discard excess; natural village garrison + wild patrol simplified if feasible (else note unported);
command /undeadinvasion start [difficulty] spawns undead wave around player (simplified invasion) + WarBannerItem right-click same.
## menu/SoldierMenu.java + client/* (client agent)
SoldierMenu extends AbstractContainerMenu: (int,Inventory,VillagerSoldierEntity) server; (int,Inventory,Integer entityId) client resolve;
slots: weapon, armor x4 (armor slot restriction approx), offhand, backpack 9 (3x3), player inv+hotbar; clickMenuButton ids 0..3 set mode guard/follow/stay/patrol;
quickMoveStack basic; stillValid soldier alive & close.
ClientInit: EntityRendererRegistry all entities (soldier renderer by class texture; undead textures; captain pillager texture; lich king scale),
MenuScreens SOLDIER_MENU->SoldierScreen, ARROW_TOWER_MENU->ArrowTowerScreen.
SoldierRenderer: MobRenderer with HumanoidModel (ModelLayers.PLAYER bake), texture by soldierClass id, arm poses approx (bow/crossbow/casting/blocking if feasible).
Screens: draw slots background, mode buttons (handleInventoryButtonClick), level/xp/hp text if accessible via menu data slots or entity.
