package plz.lizi.supersteve.client.renderer.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

public final class ActivityBar {

    public static final int WIDTH = 21;
    public static final int JE = 0;
    public static final int AI = 1;
    private static final int ITEM_COUNT = 2;
    private static final int ITEM_H = 34;
    private static final int FIRST_Y = 6;
    private static final int GAP = 2;
    private static final int C_BG = 0xFF333333;
    private static final int C_BORDER = 0xFF1F1F1F;
    private static final int C_ACCENT = 0xFF007ACC;
    private static final int C_ICON_ACTIVE = 0xFFFFFFFF;
    private static final int C_ICON_IDLE = 0xFF858585;
    private static final int C_ACTIVE_BG = 0x1FFFFFFF;
    private static final int C_HOVER_BG = 0x14FFFFFF;

    private ActivityBar() {
    }

    public static int itemY(int index) {
        return FIRST_Y + index * (ITEM_H + GAP);
    }

    public static int hitTest(double mouseX, double mouseY) {
        if (mouseX < 0 || mouseX > WIDTH)
            return -1;
        for (int i = 0; i < ITEM_COUNT; i++) {
            int y = itemY(i);
            if (mouseY >= y && mouseY <= y + ITEM_H)
                return i;
        }
        return -1;
    }

    public static void render(GuiGraphics guiGraphics, Font font, int mouseX, int mouseY, int height, int active) {
        guiGraphics.fill(0, 0, WIDTH, height, C_BG);
        for (int i = 0; i < ITEM_COUNT; i++) {
            int y = itemY(i);
            boolean isActive = i == active;
            boolean hover = mouseX >= 0 && mouseX <= WIDTH && mouseY >= y && mouseY <= y + ITEM_H;
            if (isActive) {
                guiGraphics.fill(0, y, WIDTH, y + ITEM_H, C_ACTIVE_BG);
                guiGraphics.fill(0, y, 2, y + ITEM_H, C_ACCENT);
            } else if (hover) {
                guiGraphics.fill(0, y, WIDTH, y + ITEM_H, C_HOVER_BG);
            }
            int color = (isActive || hover) ? C_ICON_ACTIVE : C_ICON_IDLE;
            if (i == JE)
                drawEditorIcon(guiGraphics, y, color);
            else
                drawChatIcon(guiGraphics, y, color);
            String label = i == JE ? "JE" : "AI";
            guiGraphics.drawString(font, label, (WIDTH - font.width(label)) / 2, y + ITEM_H - 11, color, false);
        }
        guiGraphics.vLine(WIDTH, 0, height, C_BORDER);
    }

    private static void drawEditorIcon(GuiGraphics guiGraphics, int itemY, int color) {
        int x = WIDTH / 2 - 6;
        int y = itemY + 4;
        int w = 12;
        int h = 14;
        guiGraphics.fill(x + 1, y, x + w - 1, y + 1, color);
        guiGraphics.fill(x + 1, y + h - 1, x + w - 1, y + h, color);
        guiGraphics.fill(x, y + 1, x + 1, y + h - 1, color);
        guiGraphics.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
        guiGraphics.fill(x + 3, y + 4, x + w - 3, y + 5, color);
        guiGraphics.fill(x + 3, y + 7, x + w - 3, y + 8, color);
        guiGraphics.fill(x + 3, y + 10, x + w - 5, y + 11, color);
    }

    private static void drawChatIcon(GuiGraphics guiGraphics, int itemY, int color) {
        int x = WIDTH / 2 - 6;
        int y = itemY + 4;
        int w = 12;
        int h = 9;
        guiGraphics.fill(x + 1, y, x + w - 1, y + 1, color);
        guiGraphics.fill(x, y + 1, x + 1, y + h - 1, color);
        guiGraphics.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
        guiGraphics.fill(x + 1, y + h - 1, x + 4, y + h, color);
        guiGraphics.fill(x + 8, y + h - 1, x + w - 1, y + h, color);
        guiGraphics.fill(x + 3, y + h, x + 5, y + h + 1, color);
        guiGraphics.fill(x + 3, y + h + 1, x + 4, y + h + 2, color);
        guiGraphics.fill(x + 3, y + 4, x + 4, y + 5, color);
        guiGraphics.fill(x + 5, y + 4, x + 6, y + 5, color);
        guiGraphics.fill(x + 7, y + 4, x + 8, y + 5, color);
    }
}
