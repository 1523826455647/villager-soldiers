package com.teo.villagersoldiers.client;

import com.teo.villagersoldiers.menu.SoldierMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/**
 * Soldier GUI: weapon/armor/offhand/backpack slots (layout in SoldierMenu),
 * four mode buttons (guard/follow/stay/patrol -> handleInventoryButtonClick
 * ids 0..3) and level/XP/HP/current-mode text from the menu's synced data.
 * Background reuses the vanilla generic container texture, as in Forge.
 */
public class SoldierScreen extends AbstractContainerScreen<SoldierMenu> {
    private static final ResourceLocation BG =
            ResourceLocation.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final String[] MODE_KEYS = {
            "gui.villagersoldiers.mode.guard",
            "gui.villagersoldiers.mode.follow",
            "gui.villagersoldiers.mode.stay",
            "gui.villagersoldiers.mode.patrol"};

    private final Button[] modeButtons = new Button[4];

    public SoldierScreen(SoldierMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 202;
    }

    @Override
    protected void init() {
        super.init();
        for (int i = 0; i < 4; i++) {
            final int mode = i;
            modeButtons[i] = addRenderableWidget(Button.builder(
                    Component.translatable(MODE_KEYS[i]),
                    b -> {
                        if (minecraft != null && minecraft.gameMode != null) {
                            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, mode);
                        }
                    }).bounds(leftPos + 104, topPos + 28 + i * 20, 64, 18).build());
        }
        updateModeButtons();
    }

    /** Grey out the button for the mode the soldier is already in. */
    private void updateModeButtons() {
        int current = menu.getMode();
        for (int i = 0; i < modeButtons.length; i++) {
            if (modeButtons[i] != null) modeButtons[i].active = i != current;
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateModeButtons();
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        g.blit(BG, leftPos, topPos, 0, 0, imageWidth, 114);
        g.blit(BG, leftPos, topPos + 114, 0, 126, imageWidth, 88);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 8, 6, 0x404040, false);

        int level = menu.getSoldierLevel();
        String xp = level >= SoldierMenu.MAX_LEVEL
                ? "MAX"
                : menu.getXp() + "/" + menu.getXpForNextLevel();
        String info = "Lv." + level + "  XP " + xp
                + "  HP " + menu.getHealth() + "/" + menu.getMaxHealth();
        g.drawString(font, info, 44, 18, 0x404040, false);

        g.drawString(font, Component.translatable("gui.villagersoldiers.current_mode")
                .append(Component.translatable(MODE_KEYS[menu.getMode()])), 44, 96, 0x404040, false);
        g.drawString(font, Component.translatable("gui.villagersoldiers.weapon"), 8, 108, 0x404040, false);
    }
}
