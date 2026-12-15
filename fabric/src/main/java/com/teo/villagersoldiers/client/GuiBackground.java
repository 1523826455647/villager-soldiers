package com.teo.villagersoldiers.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.Slot;

import java.util.List;

/**
 * Vanilla-style container background drawn from the menu's actual slot
 * coordinates (v2.6.1 GUI alignment fix). The old screens spliced two
 * slices of generic_54.png whose slot grid did not line up with the
 * menu slots (player inventory 8-10px off, arrow-tower slots 8px off
 * horizontally), so items rendered outside their slot frames. Here
 * every slot frame is blitted at (slot.x - 1, slot.y - 1) using the
 * vanilla slot sprite from generic_54.png (u=7, v=17, 18x18), which
 * aligns with the item rendering by construction.
 */
final class GuiBackground {
    private static final ResourceLocation GENERIC =
            ResourceLocation.withDefaultNamespace("textures/gui/container/generic_54.png");

    private GuiBackground() {}

    static void draw(GuiGraphics g, int leftPos, int topPos, int width, int height, List<Slot> slots) {
        int x2 = leftPos + width;
        int y2 = topPos + height;
        // Panel: vanilla #C6C6C6 with light top/left and dark bottom/right edges.
        g.fill(leftPos, topPos, x2, y2, 0xFFC6C6C6);
        g.fill(leftPos, topPos, x2, topPos + 1, 0xFFFFFFFF);
        g.fill(leftPos, topPos, leftPos + 1, y2, 0xFFFFFFFF);
        g.fill(leftPos, y2 - 1, x2, y2, 0xFF555555);
        g.fill(x2 - 1, topPos, x2, y2, 0xFF555555);
        g.fill(leftPos + 1, y2 - 2, x2 - 1, y2 - 1, 0xFF8B8B8B);
        g.fill(x2 - 2, topPos + 1, x2 - 1, y2 - 1, 0xFF8B8B8B);
        // One vanilla slot frame per menu slot, exactly under its item.
        for (Slot slot : slots) {
            g.blit(GENERIC, leftPos + slot.x - 1, topPos + slot.y - 1, 7, 17, 18, 18);
        }
    }
}
