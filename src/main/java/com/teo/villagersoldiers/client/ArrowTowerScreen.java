package com.teo.villagersoldiers.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.teo.villagersoldiers.menu.ArrowTowerMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public class ArrowTowerScreen extends AbstractContainerScreen<ArrowTowerMenu> {

    public ArrowTowerScreen(ArrowTowerMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 140;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        RenderSystem.setShaderColor(1, 1, 1, 1);
        GuiBackground.draw(g, leftPos, topPos, imageWidth, imageHeight, menu.slots);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partial);
        renderTooltip(g, mouseX, mouseY);
    }
}
