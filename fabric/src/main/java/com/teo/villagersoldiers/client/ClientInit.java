package com.teo.villagersoldiers.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.teo.villagersoldiers.Reg;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityModelLayerRegistry;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.CreeperRenderer;
import net.minecraft.client.renderer.entity.IronGolemRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.PillagerRenderer;
import net.minecraft.client.renderer.entity.SkeletonRenderer;
import net.minecraft.client.renderer.entity.SpiderRenderer;
import net.minecraft.client.renderer.entity.WitchRenderer;
import net.minecraft.client.renderer.entity.WitherSkeletonRenderer;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.renderer.entity.ZombieVillagerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;

/**
 * Client entrypoint: entity renderers for every registered entity type plus
 * the two menu screens.
 *
 * Soldiers share SoldierRenderer (texture by class). Undead reuse the vanilla
 * renderer of their base mob with a custom texture from textures/entity/.
 * The pillager captain keeps the vanilla pillager texture (it reads via its
 * banner helmet, iron armor, axe and nameplate). The lich king is scaled up.
 */
public class ClientInit implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        // Soldiers (10 classes, one renderer, texture by soldierClass).
        EntityRendererRegistry.register(Reg.SOLDIER, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.ARCHER, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.CAVALRY, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.HEALER, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.ELITE, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.PATROL, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.KNIGHT, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.AMMO_RUNNER, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.CROSSBOWMAN, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.PRIEST, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.CRAFTSMAN, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.MINER, SoldierRenderer::new);
        EntityRendererRegistry.register(Reg.FARMER, SoldierRenderer::new);

        // Undead legion (vanilla base renderer + custom texture).
        EntityRendererRegistry.register(Reg.ZOMBIE_INFANTRY, ZombieInfantryRenderer::new);
        EntityRendererRegistry.register(Reg.SKELETON_CROSSBOWMAN, SkeletonCrossbowmanRenderer::new);
        EntityRendererRegistry.register(Reg.WITCH_PRIEST, WitchPriestRenderer::new);
        EntityRendererRegistry.register(Reg.CREEPER_BOMBER, CreeperBomberRenderer::new);
        EntityRendererRegistry.register(Reg.SKELETON_RIDER, SkeletonRiderRenderer::new);
        EntityRendererRegistry.register(Reg.SPIDER_SCOUT, SpiderScoutRenderer::new);
        EntityRendererRegistry.register(Reg.ZOMBIE_ELITE, ZombieEliteRenderer::new);
        EntityRendererRegistry.register(Reg.LICH_KING, LichKingRenderer::new);

        // Pillager captain: custom warlord texture.
        EntityRendererRegistry.register(Reg.PILLAGER_CAPTAIN, PillagerCaptainRenderer::new);
        EntityRendererRegistry.register(Reg.ZOMBIE_SAPPER, ZombieSapperRenderer::new);
        EntityRendererRegistry.register(Reg.WITCH_MAGE, WitchMageRenderer::new);
        EntityRendererRegistry.register(Reg.STONE_GOLEM, StoneGolemRenderer::new);
        EntityRendererRegistry.register(Reg.ZOMBIE_SHIELDBEARER, ctx -> new ScaledZombieRenderer(ctx, "zombie_shieldbearer", 1.08f));
        EntityRendererRegistry.register(Reg.ZOMBIE_PLAGUEBEARER, ctx -> new ScaledZombieRenderer(ctx, "zombie_plaguebearer", 1.04f));
        EntityRendererRegistry.register(Reg.ZOMBIE_SPRINTER, ctx -> new ScaledZombieRenderer(ctx, "zombie_sprinter", 0.92f));
        EntityRendererRegistry.register(Reg.ZOMBIE_JUGGERNAUT, ctx -> new ScaledZombieRenderer(ctx, "zombie_juggernaut", 1.35f));
        EntityRendererRegistry.register(Reg.ZOMBIE_BANNERMAN, ctx -> new ScaledZombieRenderer(ctx, "zombie_bannerman", 1.02f));
        EntityRendererRegistry.register(Reg.ZOMBIE_HURLER, ctx -> new ScaledZombieRenderer(ctx, "zombie_hurler", 1.06f));
        EntityRendererRegistry.register(Reg.ZOMBIE_BERSERKER, ctx -> new ScaledZombieRenderer(ctx, "zombie_berserker", 1.04f));
        EntityRendererRegistry.register(Reg.ZOMBIE_HALBERDIER, ctx -> new ScaledZombieRenderer(ctx, "zombie_halberdier", 1.04f));
        EntityRendererRegistry.register(Reg.ZOMBIE_CINDER, ctx -> new ScaledZombieRenderer(ctx, "zombie_cinder", 1.00f));
        EntityRendererRegistry.register(Reg.ZOMBIE_FROSTBITTEN, ctx -> new ScaledZombieRenderer(ctx, "zombie_frostbitten", 1.03f));
        EntityModelLayerRegistry.registerModelLayer(TankRenderer.LAYER,
                TankRenderer.TankModel::createBodyLayer);
        EntityRendererRegistry.register(Reg.TANK, TankRenderer::new);
        EntityRendererRegistry.register(Reg.HOOK_PROJECTILE, HookProjectileRenderer::new);

        // Menu screens.
        MenuScreens.register(Reg.SOLDIER_MENU, SoldierScreen::new);
        MenuScreens.register(Reg.ARROW_TOWER_MENU, ArrowTowerScreen::new);

        // Cutout render layers for transparent/non-full custom blocks (Fabric requires explicit registration).
        BlockRenderLayerMap.INSTANCE.putBlock(Reg.PORTCULLIS, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Reg.FORTRESS_LAMP, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Reg.WATCHTOWER_BEACON, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Reg.CHEVAL, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Reg.IRON_CHEVAL, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Reg.DIAMOND_CHEVAL, RenderType.cutout());

        net.minecraft.client.renderer.item.ItemProperties.register(
                Reg.REPEATING_CROSSBOW,
                ResourceLocation.withDefaultNamespace("pull"),
                (stack, level, entity, seed) -> {
                    if (entity == null || com.teo.villagersoldiers.item.RepeatingCrossbowItem.getLoadedAmmo(stack) > 0) return 0.0f;
                    int charge = com.teo.villagersoldiers.item.RepeatingCrossbowItem.getReloadDuration(stack, entity);
                    return (float) (stack.getUseDuration(entity) - entity.getUseItemRemainingTicks()) / (float) charge;
                });
        net.minecraft.client.renderer.item.ItemProperties.register(
                Reg.REPEATING_CROSSBOW,
                ResourceLocation.withDefaultNamespace("pulling"),
                (stack, level, entity, seed) ->
                        entity != null && entity.isUsingItem() && entity.getUseItem() == stack
                                && com.teo.villagersoldiers.item.RepeatingCrossbowItem.getLoadedAmmo(stack) == 0 ? 1.0f : 0.0f);
        net.minecraft.client.renderer.item.ItemProperties.register(
                Reg.REPEATING_CROSSBOW,
                ResourceLocation.withDefaultNamespace("charged"),
                (stack, level, entity, seed) ->
                        com.teo.villagersoldiers.item.RepeatingCrossbowItem.getLoadedAmmo(stack) > 0 ? 1.0f : 0.0f);
    }

    private static ResourceLocation tex(String name) {
        return Reg.id("textures/entity/" + name + ".png");
    }

    static class ZombieInfantryRenderer extends ZombieRenderer {
        private static final ResourceLocation TEX = tex("zombie_infantry");
        ZombieInfantryRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(Zombie entity) { return TEX; }
    }

    static class SkeletonCrossbowmanRenderer extends SkeletonRenderer {
        private static final ResourceLocation TEX = tex("skeleton_crossbowman");
        SkeletonCrossbowmanRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.AbstractSkeleton entity) { return TEX; }
    }

    static class WitchPriestRenderer extends WitchRenderer {
        private static final ResourceLocation TEX = tex("witch_priest");
        WitchPriestRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(Witch entity) { return TEX; }
    }

    static class CreeperBomberRenderer extends CreeperRenderer {
        private static final ResourceLocation TEX = tex("creeper_bomber");
        CreeperBomberRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(Creeper entity) { return TEX; }
    }

    static class SkeletonRiderRenderer extends SkeletonRenderer {
        private static final ResourceLocation TEX = tex("skeleton_rider");
        SkeletonRiderRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.AbstractSkeleton entity) { return TEX; }
    }

    static class SpiderScoutRenderer extends SpiderRenderer {
        private static final ResourceLocation TEX = tex("spider_scout");
        SpiderScoutRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(Spider entity) { return TEX; }
    }

    static class ZombieEliteRenderer extends ZombieVillagerRenderer {
        private static final ResourceLocation TEX = tex("zombie_elite");
        ZombieEliteRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(ZombieVillager entity) { return TEX; }
    }

    static class LichKingRenderer extends WitherSkeletonRenderer {
        private static final ResourceLocation TEX = tex("lich_king");
        LichKingRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.WitherSkeleton entity) { return TEX; }
        @Override protected void scale(net.minecraft.world.entity.monster.WitherSkeleton entity, PoseStack poseStack, float partialTick) {
            poseStack.scale(1.4f, 1.4f, 1.4f);
        }
    }

    static class PillagerCaptainRenderer extends PillagerRenderer {
        private static final ResourceLocation TEX = tex("pillager_captain");
        PillagerCaptainRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.monster.Pillager entity) { return TEX; }
    }

    static class ZombieSapperRenderer extends ZombieRenderer {
        private static final ResourceLocation TEX = tex("zombie_sapper");
        ZombieSapperRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(Zombie entity) { return TEX; }
    }

    static class WitchMageRenderer extends WitchRenderer {
        private static final ResourceLocation TEX = tex("witch_mage");
        WitchMageRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(Witch entity) { return TEX; }
    }

    static class StoneGolemRenderer extends IronGolemRenderer {
        private static final ResourceLocation TEX = tex("stone_golem");
        StoneGolemRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
        @Override public ResourceLocation getTextureLocation(net.minecraft.world.entity.animal.IronGolem entity) { return TEX; }
    }

    static class ScaledZombieRenderer extends ZombieRenderer {
        private final ResourceLocation tex;
        private final float sc;
        ScaledZombieRenderer(EntityRendererProvider.Context ctx, String name, float scale) {
            super(ctx);
            this.tex = tex(name);
            this.sc = scale;
        }
        @Override public ResourceLocation getTextureLocation(Zombie entity) { return tex; }
        @Override protected void scale(Zombie entity, PoseStack poseStack, float partialTick) {
            poseStack.scale(sc, sc, sc);
        }
    }
}
