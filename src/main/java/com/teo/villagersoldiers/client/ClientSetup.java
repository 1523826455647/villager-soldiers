package com.teo.villagersoldiers.client;

import com.teo.villagersoldiers.VillagerSoldiers;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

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
    }
}
