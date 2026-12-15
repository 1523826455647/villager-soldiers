package com.teo.villagersoldiers.client;

import com.teo.villagersoldiers.menu.ArrowTowerMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * Arrow tower GUI: 6 arrow slots (layout in ArrowTowerMenu: one row at
 * x=34+i*18, y=20) above the player inventory, with a live arrow count.
 * Background slot frames are drawn from menu slot coordinates (GuiBackground).
 */
public class ArrowTowerScreen extends AbstractContainerScreen<ArrowTowerMenu> {
    /** Arrow slots in the menu (6 slots x 64 = 384 arrows max). */
    private static final int ARROW_SLOTS = 6;

    public ArrowTowerScreen(ArrowTowerMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 140;
        inventoryLabelY = 44;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        GuiBackground.draw(g, leftPos, topPos, imageWidth, imageHeight, menu.slots);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, titleLabelX, titleLabelY, 0x404040, false);
        g.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0x404040, false);

        int arrows = 0;
        for (int i = 0; i < ARROW_SLOTS && i < menu.slots.size(); i++) {
            arrows += menu.slots.get(i).getItem().getCount();
        }
        String count = arrows + " / " + (ARROW_SLOTS * 64);
        g.drawString(font, count, imageWidth - 8 - font.width(count), 40, 0x404040, false);
    }
}
