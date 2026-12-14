package com.teo.villagersoldiers;

import com.mojang.logging.LogUtils;
import com.teo.villagersoldiers.client.ClientSetup;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.menu.SoldierMenu;
import com.teo.villagersoldiers.block.SupplyCrateBlock;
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
    private static final Logger LOGGER = LogUtils.getLogger();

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

    public static final RegistryObject<Block> SUPPLY_CRATE = BLOCKS.register("supply_crate",
            () -> new SupplyCrateBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0f).sound(SoundType.WOOD)));
    public static final RegistryObject<Item> SUPPLY_CRATE_ITEM = ITEMS.register("supply_crate",
            () -> new BlockItem(SUPPLY_CRATE.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<SupplyCrateBlockEntity>> SUPPLY_CRATE_BE = BLOCK_ENTITIES.register("supply_crate",
            () -> BlockEntityType.Builder.of(SupplyCrateBlockEntity::new, SUPPLY_CRATE.get()).build(null));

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

    public static final RegistryObject<CreativeModeTab> TAB = TABS.register("villager_soldiers", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.villagersoldiers"))
            .icon(() -> new ItemStack(SOLDIER_EGG.get()))
            .displayItems((params, out) -> {
                out.accept(SOLDIER_EGG.get()); out.accept(ARCHER_EGG.get());
                out.accept(CAVALRY_EGG.get()); out.accept(HEALER_EGG.get()); out.accept(ELITE_EGG.get()); out.accept(PATROL_EGG.get()); out.accept(SUPPLY_CRATE_ITEM.get());
            }).build());

    public VillagerSoldiers() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        ENTITIES.register(bus); ITEMS.register(bus); MENUS.register(bus); TABS.register(bus); BLOCKS.register(bus); BLOCK_ENTITIES.register(bus);
        bus.addListener(this::onAttributes);
        MinecraftForge.EVENT_BUS.addListener(this::onInteract);
        MinecraftForge.EVENT_BUS.addListener(this::onDeath);
        MinecraftForge.EVENT_BUS.addListener(this::onEntityJoin);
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
    }

    private void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide()) return;
        // Promotion: diamond right-click a Lv.10+ ordinary swordsman -> elite, keeping level/xp/backpack
        if (event.getTarget() instanceof VillagerSoldierEntity soldier
                && soldier.getSoldierClass() == SoldierClass.SOLDIER
                && event.getItemStack().is(Items.DIAMOND)) {
            Player player = event.getEntity();
            if (soldier.getLevel() < 10) {
                player.displayClientMessage(Component.translatable("message.villagersoldiers.promote_need_level", soldier.getLevel()), true);
            } else {
                VillagerSoldierEntity elite = ELITE.get().create(event.getLevel());
                if (elite != null) {
                    float ratio = soldier.getHealth() / soldier.getMaxHealth();
                    net.minecraft.nbt.CompoundTag tag = soldier.saveWithoutId(new net.minecraft.nbt.CompoundTag());
                    tag.remove("UUID");
                    elite.load(tag);
                    elite.moveTo(soldier.getX(), soldier.getY(), soldier.getZ(), soldier.getYRot(), 0);
                    event.getLevel().addFreshEntity(elite);
                    soldier.discard();
                    elite.finishPromotion(ratio);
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
        RegistryObject<EntityType<VillagerSoldierEntity>> type = null;
        if (held.is(Items.DIAMOND_SWORD)) type = ELITE;
        else if (held.is(Items.IRON_SWORD)) type = SOLDIER;
        else if (held.is(Items.BOW)) type = ARCHER;
        else if (held.is(Items.SADDLE)) type = CAVALRY;
        else if (held.is(Items.GOLDEN_APPLE)) type = HEALER;
        else if (held.is(Items.COMPASS)) type = PATROL;
        if (type == null) return;
        Player player = event.getEntity();
        VillagerSoldierEntity soldier = type.get().create(event.getLevel());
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
    }

    /** Hostile mobs should treat soldiers (incl. healers) as targets, like villagers. */
    public static class SoldierTargetGoal extends net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal<VillagerSoldierEntity> {
        public SoldierTargetGoal(net.minecraft.world.entity.Mob mob) {
            super(mob, VillagerSoldierEntity.class, true);
        }
    }

    private void onEntityJoin(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        if (event.getEntity() instanceof net.minecraft.world.entity.monster.Monster monster) {
            boolean already = monster.targetSelector.getAvailableGoals().stream()
                    .anyMatch(g -> g.getGoal() instanceof SoldierTargetGoal);
            if (!already) monster.targetSelector.addGoal(3, new SoldierTargetGoal(monster));
        }
    }

    private void onDeath(LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof VillagerSoldierEntity soldier) {
            var victim = event.getEntity();
            int xp;
            if (victim instanceof Zombie) xp = 10;
            else if (victim instanceof AbstractSkeleton) xp = 15;
            else if (victim instanceof Creeper) xp = 20;
            else if (victim instanceof Enemy) xp = Math.max(5, (int) (victim.getMaxHealth() / 2));
            else return;
            soldier.addXp(xp);
        }
    }

}
