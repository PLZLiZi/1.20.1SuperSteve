package plz.lizi.supersteve.client.renderer.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import plz.lizi.supersteve.SuperSteveMod;
import plz.lizi.supersteve.api.CfrBridge;
import plz.lizi.supersteve.api.LLMBridge;
import plz.lizi.supersteve.api.PLZBase;
import plz.lizi.supersteve.api.SSUtil;
import plz.lizi.supersteve.network.SSNetworks;
import plz.lizi.supersteve.power.Agt;
import plz.lizi.supersteve.power.HotCplr;
import plz.lizi.supersteve.power.MethodPatcher;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import com.google.common.base.Objects;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;

public class JEditScreen extends Screen {
    private static final String NLSTR = "\n";
    private static final int SIDEBAR_WIDTH = 100;
    private static final int SIDEBAR_BG_WIDTH = 111;
    private static final int ACTIVITY_BAR_WIDTH = ActivityBar.WIDTH;
    private static final int CONTENT_X = ACTIVITY_BAR_WIDTH + SIDEBAR_BG_WIDTH + 2;
    private static final int SEARCH_HEIGHT = 18;
    private static final int TAB_BAR_TOP = 4;
    private static final int TAB_BAR_HEIGHT = 20;
    private static final int EDITOR_TOP = TAB_BAR_TOP + TAB_BAR_HEIGHT;
    private static final int CONSOLE_HEADER_HEIGHT = 20;
    private static final int CONSOLE_PANEL_HEIGHT = 96;
    private static final int STATUS_BAR_HEIGHT = 8;
    private static final int PLUS_BUTTON_WIDTH = 24;
    private static final int CLEAR_BTN_WIDTH = 40;
    private static final int TAB_GAP = 3;
    private static final int TAB_PAD_L = 8;
    private static final int TAB_PAD_R = 6;
    private static final int TAB_ICON_W = 8;
    private static final int TAB_BTN_W = 16;
    private static final int C_EDITOR_BG = 0xFF1E1E1E;
    private static final int C_SIDEBAR_BG = 0xFF252526;
    private static final int C_TAB_INACTIVE_BG = 0xFF2D2D2D;
    private static final int C_TAB_HOVER_BG = 0xFF3A3A3A;
    private static final int C_TAB_ACTIVE_BG = 0xFF1E1E1E;
    private static final int C_TAB_SEPARATOR = 0xFF1F1F1F;
    private static final int C_ACCENT = 0xFF007ACC;
    private static final int C_PANEL_BG = 0xFF181818;
    private static final int C_PANEL_HEADER = 0xFF252526;
    private static final int C_BORDER = 0xFF1F1F1F;
    private static final int C_TEXT_SECONDARY = 0xFF969696;
    private static final int C_TEXT_DIM = 0xFF6E6E6E;
    private static final int C_RUN_GREEN = 0xFF4CAF50;
    private static final int C_STATUS_BG = 0xFF007ACC;
    private static final int C_STATUS_BORDER = 0xFF0061A3;
    private static final int C_ICON_EDITABLE = 0xFF4CAF50;
    private static final int C_ICON_READONLY = 0xFF9D9D9D;
    private static final int C_HIGHLIGHT_BG = 0x1AFFFFFF;
    private static final int TOGGLE_BTN_W = 40;
    private static final int TOGGLE_BTN_H = 14;
    private EditBox searchBox;
    private static String query = null;
    private MyObjectSelectionList classList;
    private MultiLineBoxEx codeEditor;
    private static final List<Tab> tabs = new ArrayList<>();
    private static int activeTabindex = -1;
    public MultiLineBoxEx consoleBox;
    private static String consoleText = "";
    private boolean isRemote;
    private static boolean remoteMode;
    private static boolean remoteModeInit;

    public static void appendConsole(String text) {
        if (text == null || text.isEmpty())
            return;
        if (text.indexOf('\u0001') >= 0)
            return;
        String clean = stripSectionCodes(text);
        if (clean.isEmpty())
            return;
        if (!clean.endsWith("\n"))
            clean += "\n";
        consoleText += clean;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof JEditScreen jes && jes.initialized && jes.consoleBox != null)
            jes.consoleBox.setValue(consoleText);
    }

    public static String stripSectionCodes(String text) {
        if (text == null)
            return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7') {
                i++;
                continue;
            }
            if (c == '\u0001')
                continue;
            sb.append(c);
        }
        return sb.toString();
    }

    public void setConsole(String text) {
        if (consoleBox == null)
            return;
        consoleText = stripSectionCodes(text);
        consoleBox.setValue(consoleText);
    }

    public JEditScreen() {
        super(Component.literal("JEdit"));
        this.isRemote = plz.lizi.supersteve.api.SSUtil.getServer() == null;
        if (!remoteModeInit) {
            remoteMode = isRemote;
            remoteModeInit = true;
        }
        LLMBridge.setServerMode(remoteMode);
    }

    public MultiLineBoxEx getCodeEditor() {
        return codeEditor;
    }

    public MultiLineBoxEx getConsoleBox() {
        return consoleBox;
    }

    public MyObjectSelectionList getClassList() {
        return classList;
    }

    @Override
    public void init() {
        List<ClassEntry> savedSearchQuery = (this.classList != null) ? this.classList.children() : new ArrayList<>();
        String savedEditorContent = (this.codeEditor != null) ? this.codeEditor.getValue() : null;
        super.init();
        this.clearWidgets();
        int rightAreaX = CONTENT_X;
        int rightAreaWidth = this.width - rightAreaX - 4;
        int consoleTop = this.height - STATUS_BAR_HEIGHT - CONSOLE_PANEL_HEIGHT;
        int editorY = EDITOR_TOP + 2;
        int editorHeight = consoleTop - editorY;
        this.searchBox = new ThemedBox(this.font, ACTIVITY_BAR_WIDTH + 5, 18, SIDEBAR_WIDTH - 10, SEARCH_HEIGHT, Component.literal("JEdit"), "Search classes...");
        this.searchBox.setMaxLength(Integer.MAX_VALUE);
        this.searchBox.setResponder(this::onSearchChanged);
        this.addRenderableWidget(this.searchBox);
        int listY = 18 + SEARCH_HEIGHT + 8;
        int listBottom = this.height - 4;
        this.classList = new MyObjectSelectionList(this.minecraft, SIDEBAR_BG_WIDTH, listBottom - listY, listY, listBottom, 18);
        this.classList.setLeftPos(ACTIVITY_BAR_WIDTH);
        this.addRenderableWidget(this.classList);
        this.codeEditor = new MultiLineBoxEx(this.font, rightAreaX, editorY, rightAreaWidth, editorHeight, Component.literal(""), Component.literal("Input"), C_EDITOR_BG);
        this.codeEditor.setSyntaxHighlight(true);
        this.codeEditor.setAutoGutter(true);
        this.codeEditor.setCharacterLimit(Integer.MAX_VALUE);
        this.codeEditor.setEdit(false);
        this.codeEditor.setValueListener(text -> {
            if (activeTabindex >= 0 && activeTabindex < tabs.size()) {
                tabs.get(activeTabindex).content = text;
            }
        });
        this.addRenderableWidget(this.codeEditor);
        int consoleY = consoleTop + CONSOLE_HEADER_HEIGHT;
        int consoleHeight = (consoleTop + CONSOLE_PANEL_HEIGHT - 4) - consoleY;
        this.consoleBox = new MultiLineBoxEx(this.font, rightAreaX, consoleY, rightAreaWidth, consoleHeight, Component.literal("Console"), Component.literal(""), C_PANEL_BG);
        this.consoleBox.setEdit(false);
        setConsole("");
        this.addRenderableWidget(this.consoleBox);
        if (savedEditorContent != null)
            this.codeEditor.setValue(savedEditorContent);
        Tab active = (activeTabindex >= 0 && activeTabindex < tabs.size()) ? tabs.get(activeTabindex) : null;
        if (active != null) {
            this.codeEditor.setValue(active.content);
            this.codeEditor.setEdit(active.editable);
        }
        this.consoleBox.setValueListener(text -> consoleText = text);
        this.consoleBox.setValue(consoleText);
        this.classList.children().clear();
        this.classList.children().addAll(savedSearchQuery);
        String persistedQuery = query == null ? "" : query;
        query = null;
        this.searchBox.setValue(persistedQuery);
        if (remoteMode)
            requestServerClassDump();
        this.setInitialFocus(this.codeEditor);
    }

    private void toggleRemoteMode() {
        remoteMode = !remoteMode;
        LLMBridge.setServerMode(remoteMode);
        if (remoteMode)
            requestServerClassDump();
    }

    private void onSearchChanged(String query) {
        if (Objects.equal(query, JEditScreen.query))
            return;
        JEditScreen.query = query;
        classList.clearEntries();
        Set<Class<?>> classes = new HashSet<>();
        for (ClassLoader cl = Minecraft.class.getClassLoader(); cl != null; cl = cl.getParent()) {
            classes.addAll(PLZBase.loadedClasses(cl));
        }
        for (ClassLoader cl = ILaunchPluginService.class.getClassLoader(); cl != null; cl = cl.getParent()) {
            classes.addAll(PLZBase.loadedClasses(cl));
        }
        List<Class<?>> sorted = new ArrayList<>(classes);
        sorted.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        int limit = (query == null || query.isEmpty()) ? 20 : Integer.MAX_VALUE;
        for (var clazz : sorted) {
            if (clazz == null || getClassS1plName(clazz).isEmpty() || !clazz.getName().contains(query))
                continue;
            classList.addEntry(new ClassEntry(clazz));
            if (classList.getItemCount() >= limit)
                break;
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics);
        int rightX = ACTIVITY_BAR_WIDTH + SIDEBAR_BG_WIDTH;
        int statusY = this.height - STATUS_BAR_HEIGHT;
        int consoleTop = statusY - CONSOLE_PANEL_HEIGHT;
        guiGraphics.fill(ACTIVITY_BAR_WIDTH, 0, rightX, this.height, C_SIDEBAR_BG);
        guiGraphics.drawString(this.font, "CLASSES", ACTIVITY_BAR_WIDTH + 10, 6, C_TEXT_DIM, false);
        {
            int tglX = ACTIVITY_BAR_WIDTH + SIDEBAR_WIDTH - TOGGLE_BTN_W - 4;
            int tglY = 4;
            boolean tglHover = mouseX >= tglX && mouseX <= tglX + TOGGLE_BTN_W && mouseY >= tglY && mouseY <= tglY + TOGGLE_BTN_H;
            int tglBg = tglHover ? C_TAB_HOVER_BG : C_SIDEBAR_BG;
            guiGraphics.fill(tglX, tglY, tglX + TOGGLE_BTN_W, tglY + TOGGLE_BTN_H, tglBg);
            guiGraphics.hLine(tglX, tglX + TOGGLE_BTN_W, tglY, C_BORDER);
            guiGraphics.hLine(tglX, tglX + TOGGLE_BTN_W, tglY + TOGGLE_BTN_H, C_BORDER);
            String label = remoteMode ? "SERVER" : "CLIENT";
            int lblC = remoteMode ? C_RUN_GREEN : C_TEXT_DIM;
            guiGraphics.drawString(this.font, label, tglX + (TOGGLE_BTN_W - this.font.width(label)) / 2, tglY + 3, lblC, false);
        }
        ActivityBar.render(guiGraphics, this.font, mouseX, mouseY, this.height, ActivityBar.JE);
        guiGraphics.vLine(rightX, 0, this.height, 0xFF1A1A1A);
        guiGraphics.fill(rightX, 0, this.width, statusY, C_EDITOR_BG);
        guiGraphics.fill(rightX, TAB_BAR_TOP, this.width, TAB_BAR_TOP + TAB_BAR_HEIGHT, C_TAB_INACTIVE_BG);
        guiGraphics.hLine(rightX, this.width, TAB_BAR_TOP + TAB_BAR_HEIGHT, C_BORDER);
        guiGraphics.fill(rightX, consoleTop, this.width, statusY, C_PANEL_BG);
        guiGraphics.fill(rightX, consoleTop, this.width, consoleTop + CONSOLE_HEADER_HEIGHT, C_PANEL_HEADER);
        guiGraphics.hLine(rightX, this.width, consoleTop + CONSOLE_HEADER_HEIGHT, C_BORDER);
        guiGraphics.drawString(this.font, "CONSOLE", rightX + 10, consoleTop + 6, C_TEXT_SECONDARY, false);
        boolean clearHover = mouseX >= this.width - CLEAR_BTN_WIDTH - 8 && mouseX <= this.width - 8 && mouseY >= consoleTop && mouseY <= consoleTop + CONSOLE_HEADER_HEIGHT;
        guiGraphics.drawString(this.font, "Clear", this.width - CLEAR_BTN_WIDTH - 6, consoleTop + 6, clearHover ? 0xFFFFFFFF : C_TEXT_DIM, false);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        renderTabBar(guiGraphics, mouseX, mouseY);
        renderStatusBar(guiGraphics);
    }

    private int tabWidth(int index) {
        Tab tab = tabs.get(index);
        return TAB_PAD_L + TAB_ICON_W + 4 + this.font.width(tab.title) + (tab.exec != null ? TAB_BTN_W : 0) + TAB_BTN_W + TAB_PAD_R;
    }

    private int tabStartX(int index) {
        int x = CONTENT_X;
        for (int i = 0; i < index; i++) {
            x += tabWidth(i) + TAB_GAP;
        }
        return x;
    }

    private boolean tabFits(int wx) {
        return wx <= this.width - 6;
    }

    private void renderTabBar(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        int tabY = TAB_BAR_TOP;
        int tabHeight = TAB_BAR_HEIGHT;
        for (int i = 0; i < tabs.size(); i++) {
            int tx = tabStartX(i);
            int tw = tabWidth(i);
            if (!tabFits(tx + tw)) {
                break;
            }
            Tab tab = tabs.get(i);
            boolean active = i == activeTabindex;
            boolean hovered = mouseX >= tx && mouseX <= tx + tw && mouseY >= tabY && mouseY <= tabY + tabHeight;
            int bg = active ? C_TAB_ACTIVE_BG : (hovered ? C_TAB_HOVER_BG : C_TAB_INACTIVE_BG);
            guiGraphics.fill(tx, tabY, tx + tw, tabY + tabHeight, bg);
            if (active) {
                guiGraphics.fill(tx, tabY, tx + tw, tabY + 2, C_ACCENT);
            } else {
                guiGraphics.vLine(tx + tw, tabY, tabY + tabHeight, C_TAB_SEPARATOR);
            }
            int iconColor = tab.exec != null ? C_ICON_EDITABLE : C_ICON_READONLY;
            guiGraphics.fill(tx + TAB_PAD_L, tabY + (tabHeight - 8) / 2, tx + TAB_PAD_L + TAB_ICON_W, tabY + (tabHeight - 8) / 2 + 8, iconColor);
            int textX = tx + TAB_PAD_L + TAB_ICON_W + 4;
            int textColor = active ? 0xFFFFFFFF : C_TEXT_SECONDARY;
            String label = this.font.plainSubstrByWidth(tab.title, tx + tw - TAB_PAD_R - TAB_BTN_W * 2 - (tab.exec != null ? TAB_BTN_W : 0) - 4 - TAB_PAD_L - TAB_ICON_W - 4);
            guiGraphics.drawString(this.font, label, textX, tabY + 5, textColor, false);
            int buttonsBottom = tx + tw - TAB_BTN_W;
            boolean showClose = active || hovered;
            if (tab.exec != null) {
                int runX = buttonsBottom - TAB_BTN_W;
                boolean runVisible = active || hovered;
                if (runVisible) {
                    boolean runHover = hovered && mouseX >= runX && mouseX <= runX + TAB_BTN_W;
                    if (runHover) {
                        guiGraphics.fill(runX, tabY + 2, runX + TAB_BTN_W, tabY + 2 + TAB_BTN_W, 0x334CAF50);
                    }
                    int gx = runX + (TAB_BTN_W - this.font.width(">")) / 2;
                    guiGraphics.drawString(this.font, ">", gx, tabY + 5, runHover ? 0xFFFFFFFF : C_RUN_GREEN, false);
                }
            }
            if (showClose) {
                boolean closeHover = hovered && mouseX >= buttonsBottom && mouseX <= tx + tw;
                if (closeHover) {
                    guiGraphics.fill(buttonsBottom, tabY + 2, buttonsBottom + TAB_BTN_W, tabY + 2 + TAB_BTN_W, 0x26E81123);
                }
                int cx = buttonsBottom + (TAB_BTN_W - this.font.width("\u00d7")) / 2;
                guiGraphics.drawString(this.font, "\u00d7", cx, tabY + 5, closeHover ? 0xFFFFFFFF : C_TEXT_SECONDARY, false);
            }
        }
        int px = tabs.isEmpty() ? CONTENT_X : tabStartX(tabs.size());
        if (tabFits(px + PLUS_BUTTON_WIDTH)) {
            boolean plusHover = mouseX >= px && mouseX <= px + PLUS_BUTTON_WIDTH && mouseY >= tabY && mouseY <= tabY + tabHeight;
            int plusBg = plusHover ? C_TAB_HOVER_BG : C_TAB_INACTIVE_BG;
            guiGraphics.fill(px, tabY, px + PLUS_BUTTON_WIDTH, tabY + tabHeight, plusBg);
            guiGraphics.drawString(this.font, "+", px + 8, tabY + 5, plusHover ? 0xFFFFFFFF : C_TEXT_SECONDARY, false);
        }
    }

    private void renderStatusBar(GuiGraphics guiGraphics) {
        int sy = this.height - STATUS_BAR_HEIGHT;
        guiGraphics.fill(0, sy, this.width, this.height, C_STATUS_BG);
        guiGraphics.hLine(0, this.width, sy, C_STATUS_BORDER);
    }

    private void runMethodPatch(Tab tab) {
        setConsole("");
        long ms = System.currentTimeMillis();
        String report;
        try {
            report = MethodPatcher.patchAndApply(tab.originalContent, tab.content, tab.target, remoteMode ? (className, patchedBytes) -> {
                SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MPatch(className, patchedBytes));
            } : null);
        } catch (Throwable e) {
            String m = e.getMessage();
            report = "§c" + (m != null && !m.isEmpty() ? m : e.toString());
        }
        setConsole("method-patch " + tab.target.getName() + NLSTR + report + NLSTR + NLSTR + "§7finished in " + ((float) ((System.currentTimeMillis() - ms) / 1000F)) + "s§r");
    }

    public void addServerClasses(String[] classNames) {
        for (String name : classNames) {
            if (name.isEmpty() || name.contains("$"))
                continue;
            String shortName = name.substring(name.lastIndexOf('.') + 1);
            boolean exists = tabs.stream().anyMatch(t -> t.title.equals(shortName));
            boolean alreadyListed = false;
            for (var entry : classList.children()) {
                if (entry.clazz != null && entry.clazz.getName().equals(name)) {
                    alreadyListed = true;
                    break;
                }
            }
            if (!exists && !alreadyListed) {
                classList.addEntry(new ClassEntry(name));
            }
        }
    }

    public void openServerClassTab(String className, String source) {
        String shortName = className.substring(className.lastIndexOf('.') + 1);
        if (tabs.stream().anyMatch(t -> t.title.equals(shortName)))
            return;
        Tab tab = new Tab(shortName, source, true, t -> runMethodPatch(t));
        tab.originalContent = source;
        try {
            tab.target = Class.forName(className, false, Minecraft.getInstance().getClass().getClassLoader());
        } catch (Throwable e) {
            setConsole(consoleText + "§ccannot load class: " + className + "\n");
            return;
        }
        tabs.add(tab);
        activeTabindex = tabs.size() - 1;
        codeEditor.setValue(tab.content);
        codeEditor.setEdit(true);
    }

    public void onServerClassBytes(String className, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            setConsole(consoleText + "§cserver returned empty bytes for " + className + "\n");
            return;
        }
        String source;
        Class<?> target;
        try {
            byte[] deobf = SSUtil.MC_OBF_UTIL.deobfB(bytes);
            source = CfrBridge.decompile(deobf);
            target = Class.forName(className, false, Minecraft.getInstance().getClass().getClassLoader());
        } catch (Throwable e) {
            setConsole(consoleText + "§cdecompile failed for " + className + ": " + e.getMessage() + "\n");
            return;
        }
        if (LLMBridge.consumePendingRead(className, source, target))
            return;
        String shortName = className.substring(className.lastIndexOf('.') + 1);
        Tab existing = null;
        for (Tab t : tabs) {
            if (t.title.equals(shortName)) {
                existing = t;
                break;
            }
        }
        if (existing != null) {
            existing.content = source;
            existing.originalContent = source;
            existing.target = target;
            codeEditor.setValue(source);
            codeEditor.setEdit(true);
        } else {
            openServerClassTab(className, source);
        }
    }

    public void requestServerClassDump() {
        SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MClassDump());
    }

    public String compileSendToExec(String code) {
        setConsole("compile executor" + NLSTR);
        long ms = System.currentTimeMillis();
        byte[] buf = null;
        String err = null;
        try {
            buf = SSUtil.MC_OBF_UTIL.obfB(HotCplr.compileToClassfile(code, SuperSteveMod.class.getClassLoader()));
            if (buf == null)
                err = "compiler produced no classfile";
        } catch (Throwable e) {
            err = e.getMessage();
        }
        if (err != null) {
            setConsole(consoleText + err + NLSTR + "§ccompile FAILED in " + ((float) ((System.currentTimeMillis() - ms) / 1000F)) + "s");
            return "compile FAILED: " + err;
        }
        setConsole(consoleText + "§acompile OK§r in " + ((float) ((System.currentTimeMillis() - ms) / 1000F)) + "s (" + buf.length + " bytes)" + NLSTR + "sending classfile to server..." + NLSTR);
        SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.JCplrMsg(buf, false));
        setConsole(consoleText + "sent" + NLSTR);
        return "compile OK (" + buf.length + " bytes), classfile sent to server executor; check server log/chat for its output";
    }

    private Tab activeTab() {
        return activeTabindex >= 0 && activeTabindex < tabs.size() ? tabs.get(activeTabindex) : null;
    }

    public boolean openClass(String fullClassName) {
        String shortName = fullClassName.substring(fullClassName.lastIndexOf('.') + 1);
        for (Tab t : tabs) {
            if (t.title.equals(shortName)) {
                activeTabindex = tabs.indexOf(t);
                codeEditor.setValue(t.content);
                codeEditor.setEdit(t.editable);
                return true;
            }
        }
        Class<?> clazz = null;
        try {
            clazz = Class.forName(fullClassName, false, Minecraft.getInstance().getClass().getClassLoader());
        } catch (Throwable ignored) {
        }
        if (clazz != null) {
            String content = CfrBridge.decompile(SSUtil.MC_OBF_UTIL.deobfB(Agt.getClassBytes(clazz)));
            Tab tab = new Tab(shortName, content, true, t -> runMethodPatch(t));
            tab.originalContent = content;
            tab.target = clazz;
            tabs.add(tab);
            activeTabindex = tabs.size() - 1;
            codeEditor.setValue(content);
            codeEditor.setEdit(true);
            return true;
        }
        if (remoteMode)
            SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MGetBytes(fullClassName));
        return false;
    }

    public String patchMethod(String methodName, String methodCode) {
        Tab tab = activeTab();
        if (tab == null || tab.target == null)
            return "no class tab active";
        int[] pos = MethodPatcher.locateMethod(tab.originalContent, methodName);
        if (pos == null)
            return "method not found in original source: " + methodName;
        if (pos[0] < 0)
            return "ambiguous: " + pos[1] + " overloads named " + methodName + "; rewrite whole class via write_active instead";
        String edited = tab.originalContent.substring(0, pos[0]) + methodCode + tab.originalContent.substring(pos[0] + pos[1]);
        tab.content = edited;
        codeEditor.setValue(edited);
        setConsole("");
        long ms = System.currentTimeMillis();
        String report;
        try {
            report = MethodPatcher.patchAndApply(tab.originalContent, tab.content, tab.target, remoteMode ? (className, patchedBytes) -> {
                SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MPatch(className, patchedBytes));
            } : null);
        } catch (Throwable e) {
            String m = e.getMessage();
            report = m != null && !m.isEmpty() ? m : e.toString();
        }
        setConsole("method-patch " + tab.target.getName() + "#" + methodName + NLSTR + report + NLSTR + NLSTR + "§7finished in " + ((float) ((System.currentTimeMillis() - ms) / 1000F)) + "s§r");
        return report;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int statusY = this.height - STATUS_BAR_HEIGHT;
        int consoleTop = statusY - CONSOLE_PANEL_HEIGHT;
        if (button == 0) {
            int hit = ActivityBar.hitTest(mouseX, mouseY);
            if (hit == ActivityBar.AI) {
                Minecraft.getInstance().setScreen(new LLMScreen());
                Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                return true;
            }
            if (hit == ActivityBar.JE)
                return true;
        }
        if (button == 0 && mouseX >= ACTIVITY_BAR_WIDTH + SIDEBAR_WIDTH - TOGGLE_BTN_W - 4 && mouseX <= ACTIVITY_BAR_WIDTH + SIDEBAR_WIDTH - 4 && mouseY >= 4 && mouseY <= 4 + TOGGLE_BTN_H) {
            toggleRemoteMode();
            Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
            return true;
        }
        if (button == 0 && mouseX >= this.width - CLEAR_BTN_WIDTH - 8 && mouseX <= this.width - 8 && mouseY >= consoleTop && mouseY <= consoleTop + CONSOLE_HEADER_HEIGHT) {
            setConsole("");
            Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
            return true;
        }
        int tabY = TAB_BAR_TOP;
        int tabHeight = TAB_BAR_HEIGHT;
        if (mouseY >= tabY && mouseY <= tabY + tabHeight) {
            for (int i = 0; i < tabs.size(); i++) {
                int tx = tabStartX(i);
                int tw = tabWidth(i);
                if (!tabFits(tx + tw)) {
                    break;
                }
                if (mouseX >= tx && mouseX <= tx + tw) {
                    Tab tab = tabs.get(i);
                    int buttonsBottom = tx + tw - TAB_BTN_W;
                    if (tab.exec != null) {
                        int runX = buttonsBottom - TAB_BTN_W;
                        if (mouseX >= runX && mouseX <= runX + TAB_BTN_W) {
                            tab.exec.accept(tab);
                            Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.4F));
                            return true;
                        }
                    }
                    if (mouseX >= buttonsBottom) {
                        tabs.remove(i);
                        if (tabs.isEmpty()) {
                            activeTabindex = -1;
                            this.codeEditor.setValue("");
                            this.codeEditor.setEdit(false);
                        } else {
                            if (activeTabindex == i) {
                                if (activeTabindex >= tabs.size()) {
                                    activeTabindex = tabs.size() - 1;
                                }
                                Tab nextTab = tabs.get(activeTabindex);
                                this.codeEditor.setValue(nextTab.content);
                                this.codeEditor.setEdit(nextTab.editable);
                            } else if (activeTabindex > i) {
                                activeTabindex--;
                            }
                        }
                        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                        return true;
                    }
                    activeTabindex = i;
                    this.codeEditor.setValue(tab.content);
                    this.codeEditor.setEdit(tab.editable);
                    Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    return true;
                }
            }
            int px = tabs.isEmpty() ? CONTENT_X : tabStartX(tabs.size());
            if (tabFits(px + PLUS_BUTTON_WIDTH) && mouseX >= px && mouseX <= px + PLUS_BUTTON_WIDTH) {
                String defaultContent = "package plz.lizi.supersteve.dynamic;\n\npublic class DynamicClass {\n   // Main entry\n    public static void main() {\n    \n    }\n}";
                Tab tab = new Tab("Executor.java", defaultContent, true, t -> {
                    compileSendToExec(t.content);
                });
                if (tabs.contains(tab))
                    return true;
                tabs.add(tab);
                activeTabindex = tabs.size() - 1;
                this.codeEditor.setValue(defaultContent);
                this.codeEditor.setEdit(true);
                Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static class Tab {
        String title;
        String content;
        String originalContent;
        Class<?> target;
        boolean editable;
        Consumer<Tab> exec;

        Tab(String title, String content, boolean editable, Consumer<Tab> exec) {
            this.title = title;
            this.content = content;
            this.editable = editable;
            this.exec = exec;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Tab t))
                return false;
            return title.equals(t.title);
        }
    }

    private static String getClassS1plName(Class<?> clazz) {
        if (clazz == null)
            return null;
        return clazz.getName().substring(clazz.getName().lastIndexOf('.') + 1);
    }

    private class ClassEntry extends ObjectSelectionList.Entry<ClassEntry> {
        private final Class<?> clazz;
        private final String fullClassName;

        ClassEntry(Class<?> clazz) {
            this.clazz = clazz;
            this.fullClassName = clazz.getName();
        }

        ClassEntry(String fullClassName) {
            this.fullClassName = fullClassName;
            Class<?> c = null;
            try {
                c = Class.forName(fullClassName, false, Minecraft.getInstance().getClass().getClassLoader());
            } catch (Throwable ignored) {
            }
            this.clazz = c;
        }

        @Override
        public void render(GuiGraphics guiGraphics, int index, int top, int left, int width, int height, int mouseX, int mouseY, boolean isMouseOver, float partialTick) {
            if (isMouseOver) {
                guiGraphics.fill(left, top, left + width, top + height, C_HIGHLIGHT_BG);
            }
            boolean isServer = clazz == null;
            guiGraphics.fill(left + 4, top + (height - 8) / 2, left + 10, top + (height - 8) / 2 + 6, isServer ? 0xFFC7A32D : 0xFF2D8CC7);
            String label = getClassS1plName(clazz) != null ? getClassS1plName(clazz) : fullClassName.substring(fullClassName.lastIndexOf('.') + 1);
            int textC = isServer ? 0xFFC7A32D : (isMouseOver ? 0xFFFFFFFF : 0xFFA6A6A6);
            guiGraphics.drawString(JEditScreen.this.font, label, left + 14, top + 4, textC, false);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0) {
                String shortName = fullClassName.substring(fullClassName.lastIndexOf('.') + 1);
                Tab existing = null;
                for (Tab t : tabs) {
                    if (t.title.equals(shortName)) {
                        existing = t;
                        break;
                    }
                }
                if (clazz != null) {
                    String content = CfrBridge.decompile(SSUtil.MC_OBF_UTIL.deobfB(Agt.getClassBytes(clazz)));
                    if (existing != null) {
                        existing.content = content;
                        existing.originalContent = content;
                        existing.target = clazz;
                        activeTabindex = tabs.indexOf(existing);
                        codeEditor.setValue(content);
                        codeEditor.setEdit(true);
                    } else {
                        Tab tab = new Tab(shortName, content, true, t -> runMethodPatch(t));
                        tab.originalContent = content;
                        tab.target = clazz;
                        tabs.add(tab);
                        activeTabindex = tabs.size() - 1;
                        JEditScreen.this.codeEditor.setValue(tab.content);
                        JEditScreen.this.codeEditor.setEdit(true);
                    }
                } else if (existing == null) {
                    if (remoteMode)
                        SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MGetBytes(fullClassName));
                    else
                        setConsole(consoleText + "§c" + fullClassName + " is not loaded on the client (enable SERVER to request from server)\n");
                }
            }
            return true;
        }

        @Override
        public Component getNarration() {
            return Component.literal(fullClassName);
        }
    }
    public static class MyObjectSelectionList extends ObjectSelectionList<ClassEntry> {
        public MyObjectSelectionList(Minecraft p_94442_, int p_94443_, int p_94444_, int p_94445_, int p_94446_, int p_94447_) {
            super(p_94442_, p_94443_, p_94444_, p_94445_, p_94446_, p_94447_);
            setRenderBackground(false);
            setRenderHeader(false, 0);
            setRenderTopAndBottom(false);
        }

        @Override
        public int addEntry(JEditScreen.ClassEntry p_93487_) {
            return super.addEntry(p_93487_);
        }

        @Override
        public boolean removeEntry(ClassEntry p_93503_) {
            return super.removeEntry(p_93503_);
        }

        @Override
        public void clearEntries() {
            super.clearEntries();
        }

        @Override
        public int getItemCount() {
            return super.getItemCount();
        }

        @Override
        public int getRowWidth() {
            return SIDEBAR_WIDTH;
        }

        @Override
        public int getRowLeft() {
            return ACTIVITY_BAR_WIDTH + 5;
        }

        @Override
        public void updateSize(int w, int h, int top, int bottom) {
            super.updateSize(SIDEBAR_BG_WIDTH, h, top, bottom);
            setLeftPos(ACTIVITY_BAR_WIDTH);
        }

        @Override
        protected int getScrollbarPosition() {
            return ACTIVITY_BAR_WIDTH + SIDEBAR_BG_WIDTH - 6;
        }
    }
}
