package com.teo.villagersoldiers;

import com.teo.villagersoldiers.entity.RoutResolution;
import com.teo.villagersoldiers.event.ModEvents;
import com.teo.villagersoldiers.village.VillageLifeHandler;
import com.teo.villagersoldiers.world.WildMonsterSpawner;
import com.teo.villagersoldiers.world.FortressVillage;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fabric 1.21.1 entrypoint (Mojang mappings).
 * Registration order per INTERFACE.md: registries/attributes/tab first,
 * then gameplay events, then the wild-monster spawner.
 */
public class VillagerSoldiersFabric implements ModInitializer {
    public static final String MODID = "villagersoldiers";
    public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

    @Override
    public void onInitialize() {
        Reg.register();
        ModEvents.register();
        WildMonsterSpawner.register();
        VillageLifeHandler.register();
        RoutResolution.register();
        FortressVillage.register();
        com.teo.villagersoldiers.world.WatchtowerStructure.register();
        LOGGER.info("[VillagerSoldiers] Fabric init complete");
    }
}
