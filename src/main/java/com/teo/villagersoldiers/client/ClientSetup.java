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
import net.minecraft.resources.ResourceLocation;
import com.teo.villagersoldiers.entity.UndeadLegion;

public class ClientSetup {
    public static void init() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        bus.addListener(ClientSetup::onClientSetup);
        bus.addListener(ClientSetup::onRenderers);
    }
    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> MenuScreens.register(VillagerSoldiers.SOLDIER_MENU.get(), SoldierScreen::new));
    }
    private static void onRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(VillagerSoldiers.SOLDIER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ARCHER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.CAVALRY.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.HEALER.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ELITE.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.PATROL.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.KNIGHT.get(), SoldierRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.ZOMBIE_INFANTRY.get(), ZombieInfantryRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.SKELETON_CROSSBOWMAN.get(), SkeletonCrossbowmanRenderer::new);
        event.registerEntityRenderer(VillagerSoldiers.WITCH_PRIEST.get(), WitchPriestRenderer::new);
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
}
