package com.teo.villagersoldiers.client;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.SkeletonRenderer;
import net.minecraft.client.renderer.entity.WitchRenderer;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.renderer.entity.CreeperRenderer;
import net.minecraft.client.renderer.entity.SpiderRenderer;
import net.minecraft.client.renderer.entity.ZombieVillagerRenderer;
import net.minecraft.client.renderer.entity.WitherSkeletonRenderer;
import net.minecraft.client.renderer.entity.PillagerRenderer;
import net.minecraft.client.renderer.entity.IronGolemRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.resources.ResourceLocation;
import com.teo.villagersoldiers.entity.UndeadLegion;

public class ClientSetup {
    public static void init() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        bus.addListener(ClientSetup::onClientSetup);
        bus.addListener(ClientSetup::onRenderers);
        bus.addListener(ClientSetup::onLayerDefinitions);
    }
    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(VillagerSoldiers.SOLDIER_MENU.get(), SoldierScreen::new);
            MenuScreens.register(VillagerSoldiers.ARROW_TOWER_MENU.get(), ArrowTowerScreen::new);
            net.minecraft.client.renderer.item.ItemProperties.register(
                    VillagerSoldiers.REPEATING_CROSSBOW.get(),
                    new ResourceLocation("pull"),
                    (stack, level, entity, seed) -> {
                        if (entity == null || com.teo.villagersoldiers.item.RepeatingCrossbowItem.getLoadedAmmo(stack) > 0) return 0.0f;
                        int charge = com.teo.villagersoldiers.item.RepeatingCrossbowItem.getReloadDuration(stack, entity);
                        return (float) (stack.getUseDuration() - entity.getUseItemRemainingTicks()) / (float) charge;
                    });
            net.minecraft.client.renderer.item.ItemProperties.register(
                    VillagerSoldiers.REPEATING_CROSSBOW.get(),
                    new ResourceLocation("pulling"),
                    (stack, level, entity, seed) ->
                            entity != null && entity.isUsingItem() && entity.getUseItem() == stack
                                    && com.teo.villagersoldiers.item.RepeatingCrossbowItem.getLoadedAmmo(stack) == 0 ? 1.0f : 0.0f);
            net.minecraft.client.renderer.item.ItemProperties.register(
                    VillagerSoldiers.REPEATING_CROSSBOW.get(),
                    new ResourceLocation("charged"),
                    (stack, level, entity, seed) ->
                            com.teo.villagersoldiers.item.RepeatingCrossbowItem.getLoadedAmmo(stack) > 0 ? 1.0f : 0.0f);
        });
    }
    private static void onRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(VillagerSoldiers.SOLDIER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ARCHER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.CAVALRY.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.HEALER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ELITE.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.PATROL.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.KNIGHT.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.AMMO_RUNNER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.CROSSBOWMAN.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.PRIEST.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.CRAFTSMAN.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.MINER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.FARMER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_INFANTRY.get(), ZombieInfantryRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.SKELETON_CROSSBOWMAN.get(), SkeletonCrossbowmanRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.WITCH_PRIEST.get(), WitchPriestRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.CREEPER_BOMBER.get(), CreeperBomberRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.SKELETON_RIDER.get(), SkeletonRiderRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.SPIDER_SCOUT.get(), SpiderScoutRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_ELITE.get(), ZombieEliteRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.LICH_KING.get(), LichKingRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.PILLAGER_CAPTAIN.get(), PillagerCaptainRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_SAPPER.get(), ZombieSapperRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.WITCH_MAGE.get(), WitchMageRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.STONE_GOLEM.get(), StoneGolemRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_SHIELDBEARER.get(), ZombieShieldbearerRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_PLAGUEBEARER.get(), ZombiePlaguebearerRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_SPRINTER.get(), ZombieSprinterRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_JUGGERNAUT.get(), ZombieJuggernautRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_BANNERMAN.get(), ZombieBannermanRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_HURLER.get(), ZombieHurlerRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_BERSERKER.get(), ZombieBerserkerRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_HALBERDIER.get(), ZombieHalberdierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_CINDER.get(), ZombieCinderRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_FROSTBITTEN.get(), ZombieFrostbittenRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.TANK.get(), TankRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.HOOK_PROJECTILE.get(), HookProjectileRenderer::new);
    }

    private static void onLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(TankRenderer.LAYER, TankRenderer.TankModel::createBodyLayer);
    }

    static class ZombieInfantryRenderer extends ZombieRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/zombie_infantry.png");
        ZombieInfantryRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Zombie e) { return TEX; }
    }
    static class SkeletonCrossbowmanRenderer extends SkeletonRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/skeleton_crossbowman.png");
        SkeletonCrossbowmanRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.AbstractSkeleton e) { return TEX; }
    }
    static class WitchPriestRenderer extends WitchRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/witch_priest.png");
        WitchPriestRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Witch e) { return TEX; }
    }

    static class CreeperBomberRenderer extends CreeperRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/creeper_bomber.png");
        CreeperBomberRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Creeper e) { return TEX; }
    }
    static class SkeletonRiderRenderer extends SkeletonRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/skeleton_rider.png");
        SkeletonRiderRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.AbstractSkeleton e) { return TEX; }
    }
    static class ZombieEliteRenderer extends ZombieVillagerRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/zombie_elite.png");
        ZombieEliteRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.ZombieVillager e) { return TEX; }
    }
    static class LichKingRenderer extends WitherSkeletonRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/lich_king.png");
        LichKingRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.AbstractSkeleton e) { return TEX; }
        @Override protected void scale(net.minecraft.world.entity.monster.AbstractSkeleton e, PoseStack pose, float partial) {
            pose.scale(1.4f, 1.4f, 1.4f);
        }
    }
    static class PillagerCaptainRenderer extends PillagerRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/pillager_captain.png");
        PillagerCaptainRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Pillager e) { return TEX; }
    }
    static class ZombieSapperRenderer extends ZombieRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/zombie_sapper.png");
        ZombieSapperRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Zombie e) { return TEX; }
    }
    static class WitchMageRenderer extends WitchRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/witch_mage.png");
        WitchMageRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Witch e) { return TEX; }
    }
    static class StoneGolemRenderer extends IronGolemRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/stone_golem.png");
        StoneGolemRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.animal.IronGolem e) { return TEX; }
    }
    static class SpiderScoutRenderer extends SpiderRenderer {
        private static final ResourceLocation TEX =
                new ResourceLocation("villagersoldiers", "textures/entity/spider_scout.png");
        SpiderScoutRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Spider e) { return TEX; }
    }
    static class ScaledZombieRenderer extends ZombieRenderer {
        private final ResourceLocation tex;
        private final float sc;
        ScaledZombieRenderer(EntityRendererProvider.Context ctx, String name, float scale) {
            super(ctx);
            this.tex = new ResourceLocation("villagersoldiers", "textures/entity/" + name + ".png");
            this.sc = scale;
        }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Zombie e) { return tex; }
        @Override protected void scale(net.minecraft.world.entity.monster.Zombie e, PoseStack pose, float partial) {
            pose.scale(sc, sc, sc);
        }
    }
    static class ZombieShieldbearerRenderer extends ScaledZombieRenderer {
        ZombieShieldbearerRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_shieldbearer", 1.08f); }
    }
    static class ZombiePlaguebearerRenderer extends ScaledZombieRenderer {
        ZombiePlaguebearerRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_plaguebearer", 1.04f); }
    }
    static class ZombieSprinterRenderer extends ScaledZombieRenderer {
        ZombieSprinterRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_sprinter", 0.92f); }
    }
    static class ZombieJuggernautRenderer extends ScaledZombieRenderer {
        ZombieJuggernautRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_juggernaut", 1.35f); }
    }
    static class ZombieBannermanRenderer extends ScaledZombieRenderer {
        ZombieBannermanRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_bannerman", 1.02f); }
    }
    static class ZombieHurlerRenderer extends ScaledZombieRenderer {
        ZombieHurlerRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_hurler", 1.06f); }
    }
    static class ZombieBerserkerRenderer extends ScaledZombieRenderer {
        ZombieBerserkerRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_berserker", 1.04f); }
    }
    static class ZombieHalberdierRenderer extends ScaledZombieRenderer {
        ZombieHalberdierRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_halberdier", 1.04f); }
    }
    static class ZombieCinderRenderer extends ScaledZombieRenderer {
        ZombieCinderRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_cinder", 1.00f); }
    }
    static class ZombieFrostbittenRenderer extends ScaledZombieRenderer {
        ZombieFrostbittenRenderer(EntityRendererProvider.Context ctx) { super(ctx, "zombie_frostbitten", 1.03f); }
    }
}
