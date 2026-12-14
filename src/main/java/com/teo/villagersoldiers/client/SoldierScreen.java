package com.teo.villagersoldiers.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.teo.villagersoldiers.entity.VillagerSoldierEntity;
import com.teo.villagersoldiers.menu.SoldierMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

public class SoldierScreen extends AbstractContainerScreen<SoldierMenu> {
    private static final ResourceLocation BG = new ResourceLocation("minecraft", "textures/gui/container/generic_54.png");

    public SoldierScreen(SoldierMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 202;
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos, y = topPos;
        String[] modes = {"gui.villagersoldiers.mode.guard", "gui.villagersoldiers.mode.follow", "gui.villagersoldiers.mode.stay", "gui.villagersoldiers.mode.patrol"};
        for (int i = 0; i < 4; i++) {
            final int mode = i;
            addRenderableWidget(Button.builder(Component.translatable(modes[i]), b -> {
                if (minecraft != null && minecraft.gameMode != null)
                    minecraft.gameMode.handleInventoryButtonClick(menu.containerId, mode);
            }).bounds(x + 104, y + 28 + i * 20, 64, 18).build());
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        RenderSystem.setShaderColor(1, 1, 1, 1);
        g.blit(BG, leftPos, topPos, 0, 0, imageWidth, 114);
        g.blit(BG, leftPos, topPos + 114, 0, 126, imageWidth, 88);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        VillagerSoldierEntity s = menu.getSoldier();
        g.drawString(font, title, 8, 6, 0x404040, false);
        if (s != null) {
            String info = "Lv." + s.getLevel() + "  XP " + s.getXp() + "/" +
                    (s.getLevel() >= VillagerSoldierEntity.MAX_LEVEL ? "MAX" : s.xpForNextLevel()) +
                    "  HP " + (int) Math.ceil(s.getHealth()) + "/" + (int) s.getMaxHealth();
            g.drawString(font, info, 44, 18, 0x404040, false);
            String[] modeKeys = {"gui.villagersoldiers.mode.guard", "gui.villagersoldiers.mode.follow", "gui.villagersoldiers.mode.stay", "gui.villagersoldiers.mode.patrol"};
            g.drawString(font, Component.translatable("gui.villagersoldiers.current_mode")
                    .append(Component.translatable(modeKeys[s.getMode()])), 44, 96, 0x404040, false);
        }
        g.drawString(font, Component.translatable("gui.villagersoldiers.weapon"), 8, 108, 0x404040, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partial);
        renderTooltip(g, mouseX, mouseY);
    }
}
