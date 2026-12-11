package plz.lizi.supersteve.client.renderer.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

public class ThemedBox extends EditBox {
    private static final int PAD = 4;
    private final Font fontRenderer;
    private final int boxX;
    private final int boxY;
    private final int boxW;
    private final int boxH;
    private final int fillColor = 0xFF2A2A2A;
    private final int borderColor = 0xFF3C3C3C;
    private final int focusColor = 0xFF007ACC;
    private final String hintText;

    public ThemedBox(Font font, int x, int y, int w, int h, Component message, String hintText) {
        super(font, x + PAD, y + Math.max(0, (h - 8) / 2), Math.max(8, w - PAD * 2), 9, message);
        this.fontRenderer = font;
        this.boxX = x;
        this.boxY = y;
        this.boxW = w;
        this.boxH = h;
        this.hintText = hintText;
        this.setBordered(false);
    }

    @Override
    public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.isVisible())
            return;
        int border = this.isFocused() ? focusColor : borderColor;
        guiGraphics.fill(boxX - 1, boxY - 1, boxX + boxW + 1, boxY + boxH + 1, border);
        guiGraphics.fill(boxX, boxY, boxX + boxW, boxY + boxH, fillColor);
        if (hintText != null && this.getValue().isEmpty() && !this.isFocused())
            guiGraphics.drawString(this.fontRenderer, hintText, this.getX() + 1, this.getY(), 0xFF808080, false);
        super.renderWidget(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        return this.visible && mouseX >= boxX && mouseX < boxX + boxW && mouseY >= boxY && mouseY < boxY + boxH;
    }
}
