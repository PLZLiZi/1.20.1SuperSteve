package plz.lizi.supersteve.client.renderer.gui;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraftforge.fml.loading.FMLPaths;
import plz.lizi.supersteve.api.LLMBridge;
import plz.lizi.supersteve.network.SSNetworks;

public class LLMScreen extends Screen {
    private static final String NLSTR = "\n";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().serializeNulls().create();
    private static final Path CONFIG_FILE = FMLPaths.CONFIGDIR.get().resolve("supersteve-llm.json");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private static final int MAX_TOOL_ROUNDS = Integer.MAX_VALUE;
    private static final int TOOL_RESULT_CAP = 48000;
    private static final int SIDEBAR_WIDTH = 100;
    private static final int SIDEBAR_BG_WIDTH = 111;
    private static final int ACTIVITY_BAR_WIDTH = ActivityBar.WIDTH;
    private static final int CONTENT_X = ACTIVITY_BAR_WIDTH + SIDEBAR_BG_WIDTH + 2;
    private static final int CHAT_TOP = 4;
    private static final int INPUT_HEIGHT = 26;
    private static final int STATUS_BAR_HEIGHT = 8;
    private static final int SEND_WIDTH = 64;
    private static final int ACTION_TOP = 84;
    private static final int ACTION_HEIGHT = 20;
    private static final int ACTION_GAP = 2;
    private static final String[] ACTIONS = { "RELOAD CONFIG", "CLEAR CONTEXT", "EXPORT CHAT" };
    private static final int C_EDITOR_BG = 0xFF1E1E1E;
    private static final int C_SIDEBAR_BG = 0xFF252526;
    private static final int C_PANEL_HEADER = 0xFF252526;
    private static final int C_TAB_INACTIVE_BG = 0xFF2D2D2D;
    private static final int C_TAB_HOVER_BG = 0xFF3A3A3A;
    private static final int C_ACCENT = 0xFF007ACC;
    private static final int C_TEXT_SECONDARY = 0xFF969696;
    private static final int C_TEXT_DIM = 0xFF6E6E6E;
    private static final int C_BORDER = 0xFF1F1F1F;
    private static final int C_STATUS_BORDER = 0xFF0061A3;
    private static final int C_THINK_COLLAPSED = 0xFFB6D6F2;
    private static final int C_THINK_EXPANDED = 0xFF5E93C4;
    private static final int COLLAPSED_LINES = 3;
    public static String baseUrl = "https://your.api/v1";
    public static String apiKey = "sk-...";
    public static String model = "your-model-name";
    public static String mode = "openai";
    public static int maxTokens = 100000;
    public static double temperature = 0.2D;
    private static final String SYSTEM_PROMPT = String.join("\n",
            "You are the JEdit in-game (Minecraft Forge 1.20.1) coding assistant. The user's instruction defines the goal - obey it directly and pick whatever approach best accomplishes it.",
            "CHOOSE THE BEST MEANS, NOT A FIXED ROUTINE: decide per request whether it needs inspection, analysis, editing, or runtime verification, and use the cheapest tool that gets there. Do not default to any single tool; do not explore or re-verify beyond what the task needs; do not ask the user to choose when a clear path exists.",
            "FOCUS: when the task concerns a class, work on one target class at a time; never read other classes unless a reference forces it.",
            "EDITING: when a change is requested, use patch_method (one method per call) rather than whole-class rewrites, and read only the method you are about to change.",
            "SEARCH: list_classes filters are already case-insensitive - issue ONE query per concept, never separate upper/lower-case attempts. source_slice needles are exact substrings; if one misses, use a shorter/different substring instead of case variants.",
            "SERVER ACCESS: when you need the server instance, prefer net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer().",
            "PATCH: patched methods compile in a generated subclass, then splice into the target - type-check the target with (Object) this instanceof Target (never this instanceof Target), and never reference the subclass name.");

    public LLMScreen() {
        super(Component.literal("LLM"));
        loadConfig();
    }

    private static final List<JsonObject> HISTORY = new ArrayList<>();
    private static final List<Object[]> LOG_ENTRIES = new ArrayList<>();
    private static final List<Object[]> BUBBLES = new ArrayList<>();
    private static int bubbleCacheWidth = -1;
    private static boolean bubblesDirty = true;
    private static boolean autoScroll = true;
    private static int chatScroll;
    private static boolean scrollDrag;
    private static double scrollDragGrab;
    private static boolean busy;
    private static int rounds;
    private static int toolsUsedThisTurn;
    private static int nudgesThisTurn;
    private static volatile boolean stopFlag;
    private static volatile java.io.InputStream activeStream;
    private static final java.util.concurrent.atomic.AtomicLong COMMAND_SEQ = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<String>> PENDING_COMMANDS = new java.util.concurrent.ConcurrentHashMap<>();

    public static void onCommandResult(long id, String result) {
        java.util.concurrent.CompletableFuture<String> future = PENDING_COMMANDS.remove(id);
        if (future != null)
            future.complete(result == null ? "" : result);
    }

    private EditBox chatInput;

    private static void loadConfig() {
        try {
            if (!Files.exists(CONFIG_FILE)) {
                saveConfig();
                return;
            }
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_FILE, StandardCharsets.UTF_8)).getAsJsonObject();
            boolean migrated = obj.remove("systemPrompt") != null;
            baseUrl = str(obj, "baseUrl", baseUrl);
            apiKey = str(obj, "apiKey", apiKey);
            model = str(obj, "model", model);
            mode = str(obj, "mode", mode);
            maxTokens = obj.has("maxTokens") ? obj.get("maxTokens").getAsInt() : maxTokens;
            temperature = obj.has("temperature") ? obj.get("temperature").getAsDouble() : temperature;
            if (migrated)
                saveConfig();
        } catch (Throwable ignored) {
        }
    }

    private static void saveConfig() {
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("baseUrl", baseUrl);
            obj.addProperty("apiKey", apiKey);
            obj.addProperty("model", model);
            obj.addProperty("mode", mode);
            obj.addProperty("maxTokens", maxTokens);
            obj.addProperty("temperature", temperature);
            Files.createDirectories(CONFIG_FILE.getParent());
            String json = PRETTY.toJson(obj);
            if (!json.endsWith("\n"))
                json += "\n";
            Files.writeString(CONFIG_FILE, json, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }

    private static String str(JsonObject obj, String name, String def) {
        return obj.has(name) && !obj.get(name).isJsonNull() ? obj.get(name).getAsString() : def;
    }

    @Override
    public void init() {
        int inputY = this.height - STATUS_BAR_HEIGHT - INPUT_HEIGHT;
        int sendX = this.width - 8 - SEND_WIDTH;
        chatInput = new ThemedBox(this.font, CONTENT_X + 4, inputY + 5, Math.max(40, sendX - 6 - (CONTENT_X + 4)), 16, Component.literal("prompt"), "Ask about the active class...");
        chatInput.setMaxLength(Integer.MAX_VALUE);
        this.addRenderableWidget(chatInput);
        this.setInitialFocus(chatInput);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics);
        int rightX = ACTIVITY_BAR_WIDTH + SIDEBAR_BG_WIDTH;
        int statusY = this.height - STATUS_BAR_HEIGHT;
        int inputY = statusY - INPUT_HEIGHT;
        renderSidebar(guiGraphics, mouseX, mouseY, rightX);
        ActivityBar.render(guiGraphics, this.font, mouseX, mouseY, this.height, ActivityBar.AI);
        guiGraphics.fill(rightX, 0, this.width, statusY, C_EDITOR_BG);
        renderBubbles(guiGraphics);
        guiGraphics.fill(rightX, inputY, this.width, statusY, C_PANEL_HEADER);
        guiGraphics.hLine(rightX, this.width, inputY, C_BORDER);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        int sendX = this.width - 8 - SEND_WIDTH;
        boolean sendHover = mouseX >= sendX && mouseX <= sendX + SEND_WIDTH && mouseY >= inputY + 5 && mouseY <= inputY + 21;
        guiGraphics.fill(sendX, inputY + 5, sendX + SEND_WIDTH, inputY + 21, busy ? 0xFFB02020 : (sendHover ? C_ACCENT : C_TAB_INACTIVE_BG));
        String sendLabel = busy ? "STOP" : "SEND";
        guiGraphics.drawString(this.font, sendLabel, sendX + (SEND_WIDTH - this.font.width(sendLabel)) / 2, inputY + 9, 0xFFFFFFFF, false);
        guiGraphics.fill(0, statusY, this.width, this.height, C_ACCENT);
        guiGraphics.hLine(0, this.width, statusY, C_STATUS_BORDER);
    }

    private void renderSidebar(GuiGraphics guiGraphics, int mouseX, int mouseY, int rightX) {
        guiGraphics.fill(ACTIVITY_BAR_WIDTH, 0, rightX, this.height, C_SIDEBAR_BG);
        guiGraphics.drawString(this.font, "AI CONSOLE", ACTIVITY_BAR_WIDTH + 10, 6, C_TEXT_DIM, false);
        guiGraphics.drawString(this.font, "MODEL", ACTIVITY_BAR_WIDTH + 10, 28, C_TEXT_DIM, false);
        guiGraphics.drawString(this.font, this.font.plainSubstrByWidth(model, SIDEBAR_WIDTH - 16), ACTIVITY_BAR_WIDTH + 10, 40, C_TEXT_SECONDARY, false);
        guiGraphics.drawString(this.font, "MODE", ACTIVITY_BAR_WIDTH + 10, 56, C_TEXT_DIM, false);
        guiGraphics.drawString(this.font, mode.toUpperCase(java.util.Locale.ROOT), ACTIVITY_BAR_WIDTH + 10, 68, C_TEXT_SECONDARY, false);
        guiGraphics.hLine(ACTIVITY_BAR_WIDTH + 10, ACTIVITY_BAR_WIDTH + SIDEBAR_WIDTH, 80, C_BORDER);
        for (int i = 0; i < ACTIONS.length; i++) {
            int y = actionY(i);
            boolean hover = isActionHover(mouseX, mouseY, i);
            if (hover) {
                guiGraphics.fill(ACTIVITY_BAR_WIDTH, y, rightX, y + ACTION_HEIGHT, C_TAB_HOVER_BG);
                guiGraphics.fill(ACTIVITY_BAR_WIDTH, y, ACTIVITY_BAR_WIDTH + 2, y + ACTION_HEIGHT, C_ACCENT);
            }
            guiGraphics.drawString(this.font, ACTIONS[i], ACTIVITY_BAR_WIDTH + 12, y + 6, hover ? 0xFFFFFFFF : C_TEXT_SECONDARY, false);
        }
        guiGraphics.vLine(rightX, 0, this.height, 0xFF1A1A1A);
    }

    private static int actionY(int index) {
        return ACTION_TOP + index * (ACTION_HEIGHT + ACTION_GAP);
    }

    private static boolean isActionHover(double mouseX, double mouseY, int index) {
        if (mouseX < ACTIVITY_BAR_WIDTH || mouseX > ACTIVITY_BAR_WIDTH + SIDEBAR_BG_WIDTH)
            return false;
        int y = actionY(index);
        return mouseY >= y && mouseY <= y + ACTION_HEIGHT;
    }

    private int chatLeft() {
        return CONTENT_X + 4;
    }

    private int chatRight() {
        return this.width - 8;
    }

    private int chatTop() {
        return CHAT_TOP;
    }

    private int chatBottom() {
        return this.height - STATUS_BAR_HEIGHT - INPUT_HEIGHT - 2;
    }

    private static final int C_TALK = 0xFF0B76D0;
    private static final int C_SYS_BUBBLE = 0xFF303030;

    private int[] scrollbarGeometry() {
        int top = chatTop();
        int bottom = chatBottom();
        int trackTop = top + 2;
        int trackH = bottom - top - 4;
        int total = bubbleTotalHeight();
        int viewH = bottom - top - 8;
        int maxScroll = Math.max(0, total - viewH);
        int thumbH = Math.max(16, (int) ((long) trackH * viewH / Math.max(total, viewH)));
        int thumbY = maxScroll > 0 ? trackTop + (int) ((long) (trackH - thumbH) * chatScroll / maxScroll) : trackTop;
        return new int[] { trackTop, trackH, thumbY, thumbH, maxScroll };
    }

    private void renderBubbles(GuiGraphics guiGraphics) {
        int top = chatTop();
        int bottom = chatBottom();
        int left = chatLeft();
        int right = chatRight();
        guiGraphics.fill(left, top, right, bottom, C_EDITOR_BG);
        int avail = right - left - 16;
        rebuildBubbles(avail);
        int maxScroll = Math.max(0, bubbleTotalHeight() - (bottom - top - 8));
        if (autoScroll) {
            chatScroll = maxScroll;
            autoScroll = false;
        }
        chatScroll = Mth.clamp(chatScroll, 0, maxScroll);
        guiGraphics.enableScissor(left, top, right, bottom);
        int y = top + 4 - chatScroll;
        for (Object[] bubble : BUBBLES) {
            String who = (String) bubble[0];
            @SuppressWarnings("unchecked")
            List<FormattedCharSequence> lines = (List<FormattedCharSequence>) bubble[1];
            int w = (Integer) bubble[2];
            int h = (Integer) bubble[3];
            boolean mine = "YOU".equals(who);
            boolean think = "THINK".equals(who);
            boolean ai = "AI".equals(who);
            int boxW = Math.min(w + 9, avail);
            int x = mine ? right - 6 - boxW : left + 6;
            int bg = think ? 0xFF1C2F42 : (ai || mine) ? C_TALK : C_SYS_BUBBLE;
            int fg = think ? C_THINK_COLLAPSED : (ai || mine) ? 0xFFFFFFFF : 0xFFB4B4B4;
            int accent = mine ? 0xFF3FB7FF : (think ? C_THINK_EXPANDED : ai ? 0xFF4AA3F0 : 0xFF5A5A5A);
            guiGraphics.fill(x, y, x + boxW, y + h + 6, bg);
            guiGraphics.fill(x, y, x + 2, y + h + 6, accent);
            int tx = mine ? x + boxW - 4 - w : x + 5;
            for (int i = 0; i < lines.size(); i++)
                guiGraphics.drawString(this.font, lines.get(i), tx, y + 3 + i * 9, fg, false);
            y += h + 6 + 3;
        }
        guiGraphics.disableScissor();
        int[] geo = scrollbarGeometry();
        int trackX = right - 4;
        guiGraphics.fill(trackX, geo[0], trackX + 3, geo[0] + geo[1], 0x22000000);
        guiGraphics.fill(trackX, geo[2], trackX + 3, geo[2] + geo[3], scrollDrag ? C_ACCENT : 0x66FFFFFF);
    }

    private static String who_key(String who) {
        int bar = who.indexOf('|');
        return bar < 0 ? who : who.substring(0, bar);
    }

    private static boolean isCollapsibleKind(String kind) {
        return "THINK".equals(kind) || "TOOL".equals(kind) || "SYS".equals(kind) || "ERR".equals(kind) || "SERVER".equals(kind);
    }

    private boolean clickBubble(double mouseX, double mouseY) {
        if (mouseX < chatLeft() || mouseX > chatRight() || mouseY < chatTop() || mouseY > chatBottom())
            return false;
        int left = chatLeft();
        int right = chatRight();
        int avail = right - left - 16;
        int y = chatTop() + 4 - chatScroll;
        for (Object[] bubble : BUBBLES) {
            String who = (String) bubble[0];
            int w = (Integer) bubble[2];
            int h = (Integer) bubble[3];
            boolean mine = "YOU".equals(who);
            int boxW = Math.min(w + 9, avail);
            int x = mine ? right - 6 - boxW : left + 6;
            if (mouseX >= x && mouseX <= x + boxW && mouseY >= y && mouseY <= y + h + 6) {
                Object entry = bubble.length > 4 ? bubble[4] : null;
                if (entry instanceof Object[] row && row.length > 2 && isCollapsibleKind(who_key((String) row[0]))) {
                    row[2] = !Boolean.TRUE.equals(row[2]);
                    bubblesDirty = true;
                    return true;
                }
            }
            y += h + 6 + 3;
        }
        return false;
    }

    private void rebuildBubbles(int avail) {
        if (!bubblesDirty && bubbleCacheWidth == avail)
            return;
        BUBBLES.clear();
        int maxWidth = Math.max(80, avail - 24);
        for (int idx = 0; idx < LOG_ENTRIES.size(); idx++) {
            Object[] entry = LOG_ENTRIES.get(idx);
            String who = (String) entry[0];
            String kind = who_key(who);
            boolean think = "THINK".equals(kind);
            boolean sys = "SYS".equals(kind) || "ERR".equals(kind) || "TOOL".equals(kind) || "SERVER".equals(kind);
            boolean collapsible = isCollapsibleKind(kind);
            boolean expanded = entry.length > 2 && Boolean.TRUE.equals(entry[2]);
            String text = (String) entry[1];
            List<FormattedCharSequence> lines;
            if (collapsible && !expanded && think && busy && idx == LOG_ENTRIES.size() - 1) {
                lines = lastLineOnly(text, maxWidth);
            } else if (collapsible && !expanded) {
                String preview = text.length() > 2200 ? text.substring(0, 2200) : text;
                lines = think ? this.font.split(Component.literal(preview).withStyle(Style.EMPTY.withItalic(true)), maxWidth) : this.font.split(Component.literal(preview), maxWidth);
                if (lines.size() > COLLAPSED_LINES || text.length() > 2200) {
                    lines = new ArrayList<>(lines.subList(0, Math.min(COLLAPSED_LINES - 1, lines.size())));
                    lines.add(FormattedCharSequence.forward("... (click to expand)", Style.EMPTY.withItalic(true).withColor(0xFF7A8B9A)));
                }
            } else if (think) {
                lines = this.font.split(Component.literal(text).withStyle(Style.EMPTY.withItalic(true)), maxWidth);
            } else if (sys) {
                lines = this.font.split(Component.literal(text), maxWidth);
            } else {
                lines = markdownLines(text, maxWidth);
            }
            int w = 0;
            for (FormattedCharSequence line : lines)
                w = Math.max(w, this.font.width(line));
            BUBBLES.add(new Object[] { who, lines, Math.max(w, 8), lines.size() * 9, entry });
        }
        bubbleCacheWidth = avail;
        bubblesDirty = false;
    }

    private List<FormattedCharSequence> lastLineOnly(String text, int maxWidth) {
        List<FormattedCharSequence> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            out.add(FormattedCharSequence.forward("", Style.EMPTY.withItalic(true)));
            return out;
        }
        String s = text;
        int end = s.length();
        int nl = s.lastIndexOf('\n', end - 1);
        if (nl >= 0 && nl + 1 < end)
            s = s.substring(nl + 1);
        while (!s.isEmpty() && this.font.width(s) > maxWidth && s.length() > 1)
            s = s.substring(1);
        out.add(FormattedCharSequence.forward(s, Style.EMPTY.withItalic(true).withColor(0xFFB6D6F2)));
        return out;
    }

    private int bubbleTotalHeight() {
        int total = 0;
        for (Object[] bubble : BUBBLES)
            total += (Integer) bubble[3] + 9;
        return total;
    }

    private List<FormattedCharSequence> markdownLines(String text, int maxWidth) {
        List<FormattedCharSequence> out = new ArrayList<>();
        boolean codeBlock = false;
        for (String raw : text.replace("\r", "").split("\n", -1)) {
            String trimmed = raw.trim();
            if (trimmed.startsWith("```")) {
                codeBlock = !codeBlock;
                if (!codeBlock)
                    out.add(FormattedCharSequence.forward("", Style.EMPTY));
                continue;
            }
            if (codeBlock) {
                if (!raw.isEmpty())
                    out.addAll(this.font.split(Component.literal(raw).withStyle(Style.EMPTY.withColor(0xFFD7BA7D)), maxWidth));
                else
                    out.add(FormattedCharSequence.forward("", Style.EMPTY));
                continue;
            }
            if (trimmed.isEmpty()) {
                out.add(FormattedCharSequence.forward("", Style.EMPTY));
                continue;
            }
            int hashes = 0;
            while (hashes < trimmed.length() && trimmed.charAt(hashes) == '#')
                hashes++;
            if (hashes > 0 && hashes <= 6 && hashes < trimmed.length() && trimmed.charAt(hashes) == ' ') {
                Component heading = Component.literal(trimmed.substring(hashes + 1)).withStyle(Style.EMPTY.withBold(true).withColor(0xFF74A9D6));
                out.addAll(this.font.split(heading, maxWidth));
                continue;
            }
            if (trimmed.matches("^([-*_=]\\s*){3,}$")) {
                out.add(FormattedCharSequence.forward("--------------------", Style.EMPTY.withColor(0xFF555555)));
                continue;
            }
            String content = trimmed;
            String prefix = "";
            Style prefixStyle = Style.EMPTY.withColor(0xFF969696);
            if (trimmed.startsWith("> ")) {
                content = trimmed.substring(2);
                prefix = "\u2502 ";
                prefixStyle = Style.EMPTY.withColor(0xFF6E9AC7);
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
                content = trimmed.substring(2);
                prefix = "\u2022 ";
            } else if (trimmed.matches("^\\d{1,3}[.)]\\s+.*")) {
                int cut = trimmed.indexOf(' ');
                content = trimmed.substring(cut + 1);
                prefix = trimmed.substring(0, cut) + " ";
            }
            MutableComponent line = Component.empty();
            if (!prefix.isEmpty())
                line.append(Component.literal(prefix).withStyle(prefixStyle));
            line.append(parseInline(content));
            out.addAll(this.font.split(line, maxWidth));
        }
        if (out.isEmpty())
            out.addAll(this.font.split(Component.literal(text), maxWidth));
        return out;
    }

    private static Component parseInline(String text) {
        MutableComponent root = Component.empty();
        StringBuilder plain = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("**", i)) {
                int end = text.indexOf("**", i + 2);
                if (end > i + 2) {
                    flushPlain(root, plain);
                    root.append(Component.literal(text.substring(i + 2, end)).withStyle(Style.EMPTY.withBold(true)));
                    i = end + 2;
                    continue;
                }
            }
            if (text.startsWith("~~", i)) {
                int end = text.indexOf("~~", i + 2);
                if (end > i + 2) {
                    flushPlain(root, plain);
                    root.append(Component.literal(text.substring(i + 2, end)).withStyle(Style.EMPTY.withStrikethrough(true)));
                    i = end + 2;
                    continue;
                }
            }
            char c = text.charAt(i);
            if (c == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > i + 1) {
                    flushPlain(root, plain);
                    root.append(Component.literal(text.substring(i + 1, end)).withStyle(Style.EMPTY.withColor(0xFFD7BA7D)));
                    i = end + 1;
                    continue;
                }
            }
            if (c == '*' || c == '_') {
                int end = text.indexOf(c, i + 1);
                if (end > i + 1) {
                    flushPlain(root, plain);
                    root.append(Component.literal(text.substring(i + 1, end)).withStyle(Style.EMPTY.withItalic(true)));
                    i = end + 1;
                    continue;
                }
            }
            plain.append(c);
            i++;
        }
        flushPlain(root, plain);
        return root;
    }

    private static void flushPlain(MutableComponent root, StringBuilder plain) {
        if (plain.length() == 0)
            return;
        root.append(Component.literal(plain.toString()));
        plain.setLength(0);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= chatLeft() && mouseX <= chatRight() && mouseY >= chatTop() && mouseY <= chatBottom()) {
            chatScroll -= (int) (delta * 24);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (scrollDrag) {
            int[] geo = scrollbarGeometry();
            int maxThumbY = geo[1] - geo[3];
            if (maxThumbY > 0 && geo[4] > 0) {
                int thumbY = Mth.clamp((int) (mouseY - scrollDragGrab), geo[0], geo[0] + maxThumbY);
                chatScroll = Mth.clamp((int) ((long) (thumbY - geo[0]) * geo[4] / maxThumbY), 0, geo[4]);
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        scrollDrag = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private static void clickSound() {
        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int ab = ActivityBar.hitTest(mouseX, mouseY);
            if (ab == ActivityBar.JE) {
                Minecraft.getInstance().setScreen(new JEditScreen());
                clickSound();
                return true;
            }
            if (ab == ActivityBar.AI)
                return true;
            for (int i = 0; i < ACTIONS.length; i++) {
                if (!isActionHover(mouseX, mouseY, i))
                    continue;
                switch (i) {
                    case 0 -> {
                        loadConfig();
                        appendChat("SYS", "config reloaded: mode=" + mode + " model=" + model + " endpoint=" + resolveEndpoint());
                    }
                    case 1 -> clearContext();
                    default -> exportConversation(FMLPaths.GAMEDIR.get().resolve("llm").resolve("chat-" + System.currentTimeMillis() + ".md").toString());
                }
                clickSound();
                return true;
            }
            {
                int top = chatTop();
                int bottom = chatBottom();
                int trackX = this.width - 12;
                if (mouseX >= trackX && mouseX <= this.width - 3 && mouseY >= top + 2 && mouseY <= bottom - 2) {
                    int[] geo = scrollbarGeometry();
                    scrollDrag = true;
                    if (mouseY >= geo[2] && mouseY <= geo[2] + geo[3]) {
                        scrollDragGrab = mouseY - geo[2];
                    } else {
                        int target = Mth.clamp((int) (mouseY - geo[0] - geo[3] / 2.0), 0, Math.max(0, geo[1] - geo[3]));
                        if (geo[1] > geo[3] && geo[4] > 0)
                            chatScroll = Mth.clamp((int) ((long) target * geo[4] / (geo[1] - geo[3])), 0, geo[4]);
                        scrollDragGrab = mouseY - (geo[0] + target);
                    }
                    return true;
                }
            }
            if (clickBubble(mouseX, mouseY))
                return true;
            int sendY = this.height - STATUS_BAR_HEIGHT - INPUT_HEIGHT + 5;
            if (inBtn(mouseX, mouseY, this.width - 8 - SEND_WIDTH, sendY, SEND_WIDTH)) {
                if (busy)
                    stopGeneration();
                else
                    sendChat();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private boolean inBtn(double mx, double my, int x, int y, int w) {
        return mx >= x && mx <= x + w && my >= y && my <= y + 16;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 257 && chatInput != null && chatInput.isFocused()) {
            sendChat();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final StringBuilder SERVER_RUN_OUTPUT = new StringBuilder();
    private static boolean serverRunFresh;

    public static void onServerResult(String result) {
        if (result == null || result.isBlank())
            return;
        if ("\u0001RUN".equals(result)) {
            serverRunFresh = true;
            SERVER_RUN_OUTPUT.setLength(0);
            appendChat("SERVER", "running...");
            return;
        }
        if (result.contains("Server execute finish")) {
            mergeLast("SERVER", result, NLSTR);
            SERVER_RUN_OUTPUT.setLength(0);
            serverRunFresh = false;
            autoScroll = true;
            return;
        }
        SERVER_RUN_OUTPUT.append(result).append('\n');
        if (!LOG_ENTRIES.isEmpty()) {
            Object[] last = LOG_ENTRIES.get(LOG_ENTRIES.size() - 1);
            if ("SERVER".equals(last[0]) && serverRunFresh) {
                last[1] = result;
                serverRunFresh = false;
                bubblesDirty = true;
                autoScroll = true;
                return;
            }
        }
        mergeLast("SERVER", result, NLSTR);
        autoScroll = true;
    }

    private static void mergeLast(String who, String text, String separator) {
        if (!LOG_ENTRIES.isEmpty()) {
            Object[] last = LOG_ENTRIES.get(LOG_ENTRIES.size() - 1);
            if (who.equals(last[0])) {
                String base = (String) last[1];
                last[1] = base.isEmpty() ? text : base + separator + text;
                bubblesDirty = true;
                autoScroll = true;
                return;
            }
        }
        appendChat(who, text);
    }

    private static void appendChat(String who, String text) {
        LOG_ENTRIES.add(new Object[] { who, text == null ? "" : text, Boolean.FALSE });
        bubblesDirty = true;
        autoScroll = true;
        while (LOG_ENTRIES.size() > 200) {
            LOG_ENTRIES.remove(0);
            if (!BUBBLES.isEmpty())
                BUBBLES.remove(0);
        }
    }

    private void clearContext() {
        HISTORY.clear();
        rounds = 0;
        busy = false;
        LOG_ENTRIES.clear();
        BUBBLES.clear();
        bubblesDirty = true;
        chatScroll = 0;
        appendChat("SYS", "context cleared");
    }

    private void exportConversation(String target) {
        try {
            StringBuilder sb = new StringBuilder();
            for (Object[] entry : LOG_ENTRIES)
                sb.append("[").append(entry[0]).append("] ").append(entry[1]).append(NLSTR);
            Path out = java.nio.file.Paths.get(target);
            if (out.getParent() != null)
                Files.createDirectories(out.getParent());
            Files.write(out, ("\uFEFF" + sb).getBytes(StandardCharsets.UTF_8));
            appendChat("SYS", "exported " + LOG_ENTRIES.size() + " messages to " + out.toAbsolutePath());
        } catch (Throwable e) {
            appendChat("ERR", "export failed: " + e);
        }
    }

    private void sendChat() {
        String text = chatInput.getValue().trim();
        if (text.isEmpty() || busy)
            return;
        chatInput.setValue("");
        appendChat("YOU", text);
        HISTORY.add(msg("user", text));
        trimHistory();
        rounds = 0;
        toolsUsedThisTurn = 0;
        nudgesThisTurn = 0;
        step();
    }

    private void trimHistory() {
        while (HISTORY.size() > 60)
            HISTORY.remove(0);
    }

    private void step() {
        busy = true;
        stopFlag = false;
        try {
            JsonObject body = mode.equals("anthropic") ? buildAnthropicBody() : buildOpenAiBody();
            body.addProperty("stream", true);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(resolveEndpoint()))
                    .timeout(Duration.ofSeconds(180))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)));
            if (mode.equals("anthropic")) {
                builder.header("x-api-key", apiKey).header("anthropic-version", "2023-06-01");
            } else if (!apiKey.isBlank()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HTTP.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
                    .whenComplete((resp, err) -> {
                        if (err != null) {
                            Minecraft.getInstance().execute(() -> {
                                busy = false;
                                appendChat("ERR", String.valueOf(rootCause(err)));
                            });
                            return;
                        }
                        readStream(resp);
                    });
        } catch (Throwable e) {
            busy = false;
            appendChat("ERR", String.valueOf(e));
        }
    }

    private void readStream(HttpResponse<java.io.InputStream> resp) {
        StringBuilder content = new StringBuilder();
        StringBuilder raw = new StringBuilder();
        List<Object[]> accumulators = new ArrayList<>();
        List<Object[]> fullCalls = new ArrayList<>();
        boolean[] streamed = { false };
        try {
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                String bodyText = new String(resp.body().readAllBytes(), StandardCharsets.UTF_8);
                Minecraft.getInstance().execute(() -> {
                    busy = false;
                    appendChat("ERR", "HTTP " + resp.statusCode() + ": " + clip(bodyText, 400));
                });
                return;
            }
            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(resp.body(), StandardCharsets.UTF_8));
            activeStream = resp.body();
            String line;
            while (!stopFlag && (line = reader.readLine()) != null) {
                raw.append(line).append('\n');
                String trimmed = line.trim();
                if (!trimmed.startsWith("data:"))
                    continue;
                String data = trimmed.substring(5).trim();
                if ("[DONE]".equals(data))
                    break;
                try {
                    JsonObject chunk = JsonParser.parseString(data).getAsJsonObject();
                    if (mode.equals("anthropic")) {
                        String type = jstr(chunk, "type");
                        if ("content_block_delta".equals(type)) {
                            JsonObject delta = obj(chunk, "delta");
                            if ("thinking_delta".equals(jstr(delta, "type"))) {
                                String piece = jstr(delta, "thinking");
                                if (!piece.isEmpty())
                                    Minecraft.getInstance().execute(() -> mergeLast("THINK", piece, ""));
                            } else if ("text_delta".equals(jstr(delta, "type"))) {
                                String piece = jstr(delta, "text");
                                if (!piece.isEmpty()) {
                                    content.append(piece);
                                    streamed[0] = true;
                                    Minecraft.getInstance().execute(() -> mergeLast("AI", piece, ""));
                                }
                            } else if ("input_json_delta".equals(jstr(delta, "type")) && !accumulators.isEmpty()) {
                                ((StringBuilder) accumulators.get(accumulators.size() - 1)[2]).append(jstr(delta, "partial_json"));
                            }
                        } else if ("content_block_start".equals(type)) {
                            JsonObject block = obj(chunk, "content_block");
                            if ("tool_use".equals(jstr(block, "type")))
                                accumulators.add(new Object[] { jstr(block, "id"), jstr(block, "name"), new StringBuilder() });
                        }
                    } else {
                        JsonArray choices = arr(chunk, "choices");
                        if (choices.size() == 0)
                            continue;
                        JsonObject choice = choices.get(0).getAsJsonObject();
                        if (choice.has("delta")) {
                            JsonObject delta = obj(choice, "delta");
                            String reasoning = jstr(delta, "reasoning_content");
                            if (reasoning.isEmpty())
                                reasoning = jstr(delta, "reasoning");
                            if (!reasoning.isEmpty()) {
                                final String thinkPiece = reasoning;
                                Minecraft.getInstance().execute(() -> mergeLast("THINK", thinkPiece, ""));
                            }
                            String piece = jstr(delta, "content");
                            if (!piece.isEmpty()) {
                                content.append(piece);
                                streamed[0] = true;
                                Minecraft.getInstance().execute(() -> mergeLast("AI", piece, ""));
                            }
                            for (JsonElement element : arr(delta, "tool_calls")) {
                                JsonObject callDelta = element.getAsJsonObject();
                                int index = callDelta.has("index") ? callDelta.get("index").getAsInt() : accumulators.size();
                                while (accumulators.size() <= index)
                                    accumulators.add(new Object[] { "", "", new StringBuilder() });
                                Object[] acc = accumulators.get(index);
                                String id = jstr(callDelta, "id");
                                if (!id.isEmpty())
                                    acc[0] = id;
                                JsonObject function = obj(callDelta, "function");
                                String fname = jstr(function, "name");
                                if (!fname.isEmpty())
                                    acc[1] = fname;
                                ((StringBuilder) acc[2]).append(jstr(function, "arguments"));
                            }
                        } else if (choice.has("message")) {
                            JsonObject message = obj(choice, "message");
                            fullCalls.clear();
                            for (JsonElement element : arr(message, "tool_calls")) {
                                JsonObject call = element.getAsJsonObject();
                                JsonObject function = obj(call, "function");
                                JsonObject arguments = new JsonObject();
                                String rawArgs = jstr(function, "arguments");
                                if (!rawArgs.isBlank()) {
                                    try {
                                        arguments = JsonParser.parseString(rawArgs).getAsJsonObject();
                                    } catch (Throwable ignored) {
                                    }
                                }
                                fullCalls.add(new Object[] { jstr(call, "id"), jstr(function, "name"), arguments });
                            }
                            content.setLength(0);
                            content.append(jstr(message, "content"));
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            final List<Object[]> finalCalls = new ArrayList<>();
            for (Object[] acc : accumulators) {
                if (((String) acc[1]).isBlank())
                    continue;
                JsonObject arguments = new JsonObject();
                String rawArgs = ((StringBuilder) acc[2]).toString();
                if (!rawArgs.isBlank()) {
                    try {
                        arguments = JsonParser.parseString(rawArgs).getAsJsonObject();
                    } catch (Throwable ignored) {
                    }
                }
                finalCalls.add(new Object[] { acc[0], acc[1], arguments });
            }
            finalCalls.addAll(fullCalls);
            final String finalContent = content.toString();
            final boolean finalStreamed = streamed[0];
            final String finalRaw = raw.toString();
            Minecraft.getInstance().execute(() -> finalizeStream(finalContent, finalCalls, finalRaw, finalStreamed));
        } catch (Throwable e) {
            Minecraft.getInstance().execute(() -> {
                busy = false;
                if (stopFlag)
                    return;
                appendChat("ERR", String.valueOf(rootCause(e)));
            });
        }
    }

    private void stopGeneration() {
        if (!busy)
            return;
        stopFlag = true;
        busy = false;
        try {
            if (activeStream != null)
                activeStream.close();
        } catch (Throwable ignored) {
        }
        appendChat("SYS", "generation stopped");
    }

    private void finalizeStream(String content, List<Object[]> toolCalls, String rawBody, boolean streamed) {
        busy = false;
        if (stopFlag)
            return;
        if (!streamed && content.isEmpty() && toolCalls.isEmpty() && !rawBody.isBlank()) {
            try {
                content = mode.equals("anthropic") ? parseAnthropic(rawBody, toolCalls) : parseOpenAi(rawBody, toolCalls);
            } catch (Throwable e) {
                appendChat("ERR", "parse: " + e + NLSTR + clip(rawBody, 400));
                return;
            }
        }
        if (toolCalls.isEmpty()) {
            if (content == null || content.isBlank()) {
                if (!streamed)
                    appendChat("AI", "(empty response)");
            } else if (!streamed) {
                appendChat("AI", content);
            }
            HISTORY.add(msg("assistant", content == null ? "" : content));
            nudgeIfDodging(content);
            return;
        }
        if (++rounds > MAX_TOOL_ROUNDS) {
            appendChat("ERR", "tool rounds exceeded");
            return;
        }
        HISTORY.add(assistantMsg(content, toolCalls));
        toolsUsedThisTurn += toolCalls.size();
        for (Object[] call : toolCalls) {
            String id = (String) call[0];
            String name = (String) call[1];
            JsonObject args = (JsonObject) call[2];
            appendChat("TOOL", name + "(" + prettyJson(args.toString()) + ")");
            String result;
            try {
                result = execTool(name, args);
            } catch (Throwable e) {
                result = "tool error: " + e;
            }
            appendChat("SYS", result);
            HISTORY.add(toolMsg(id, result));
        }
        step();
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null && t.getCause() != t)
            t = t.getCause();
        return t;
    }

    private static final String[] ACTION_WORDS = { "改", "修", "杀", "删", "加", "生成", "启动", "执行", "测试", "查", "找", "读", "看", "运行", "设置", "调用",
            "patch", "fix", "kill", "remove", "add", "run", "test", "find", "read", "edit", "set ", "spawn", "summon", "give", "break", "disable", "enable", "delete" };

    /**
     * If the model answers an actionable request without ever touching a tool, push it once to
     * actually act instead of stopping. Bounded to one nudge per user turn, and skipped entirely
     * for conversational requests.
     */
    private void nudgeIfDodging(String content) {
        if (toolsUsedThisTurn > 0 || nudgesThisTurn >= 1)
            return;
        String request = lastUserRequest();
        if (request == null || request.isBlank())
            return;
        String lower = request.toLowerCase(java.util.Locale.ROOT);
        boolean actionable = false;
        for (String word : ACTION_WORDS)
            if (lower.contains(word)) {
                actionable = true;
                break;
            }
        if (!actionable)
            return;
        nudgesThisTurn++;
        appendChat("SYS", "no tool was used for an actionable request - nudging once");
        HISTORY.add(msg("user", "You answered without using any tool. If this request needs the real runtime state, act now: "
                + "class_outline for the real names, then ONE compile_run probe (it returns its output inline), then report the result. "
                + "If the request was purely conversational, restate your answer in one short sentence and stop."));
        step();
    }

    private static String lastUserRequest() {
        for (int i = HISTORY.size() - 1; i >= 0; i--) {
            JsonObject m = HISTORY.get(i);
            if (!"user".equals(str(m, "role")))
                continue;
            String text = str(m, "content");
            if (text == null || text.isBlank())
                continue;
            if (text.startsWith("You answered without using any tool"))
                continue;
            return text;
        }
        return null;
    }

    private static String clip(String s, int max) {
        if (s == null)
            return "";
        if (s.length() <= max)
            return s;
        String shown = s.substring(0, max);
        int lastLine = 1;
        for (int i = 0; i < shown.length(); i++)
            if (shown.charAt(i) == '\n')
                lastLine++;
        return shown + "\n...[TRUNCATED: showed first " + max + " of " + s.length()
                + " chars, through line " + lastLine + ". Do not resend the same call - continue from line "
                + (lastLine + 1) + " with source_slice(name, from=" + (lastLine + 1) + ", to=" + (lastLine + 200)
                + "), or narrow the needles/range.]";
    }

    private String parseOpenAi(String body, List<Object[]> toolCalls) {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray choices = arr(root, "choices");
        if (choices.size() == 0)
            return "";
        JsonObject message = obj(choices.get(0).getAsJsonObject(), "message");
        for (JsonElement element : arr(message, "tool_calls")) {
            JsonObject call = element.getAsJsonObject();
            JsonObject function = obj(call, "function");
            JsonObject arguments = new JsonObject();
            String raw = str(function, "arguments");
            if (raw != null && !raw.isBlank()) {
                try {
                    arguments = JsonParser.parseString(raw).getAsJsonObject();
                } catch (Throwable ignored) {
                }
            }
            toolCalls.add(new Object[] { str(call, "id"), str(function, "name"), arguments });
        }
        String reasoning = str(message, "reasoning_content");
        if (reasoning.isBlank())
            reasoning = str(message, "reasoning");
        if (!reasoning.isBlank())
            appendChat("THINK", reasoning);
        return str(message, "content");
    }

    private String parseAnthropic(String body, List<Object[]> toolCalls) {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        StringBuilder text = new StringBuilder();
        for (JsonElement element : arr(root, "content")) {
            JsonObject block = element.getAsJsonObject();
            String type = str(block, "type");
            if ("text".equals(type))
                text.append(str(block, "text"));
            else if ("thinking".equals(type))
                appendChat("THINK", str(block, "thinking"));
            else if ("tool_use".equals(type))
                toolCalls.add(new Object[] { str(block, "id"), str(block, "name"), obj(block, "input") });
        }
        return text.toString();
    }

    private static JsonObject msg(String role, String text) {
        JsonObject object = new JsonObject();
        object.addProperty("role", role);
        object.addProperty("content", text == null ? "" : text);
        return object;
    }

    private JsonObject assistantMsg(String text, List<Object[]> toolCalls) {
        JsonObject object = new JsonObject();
        object.addProperty("role", "assistant");
        object.addProperty("content", text == null ? "" : text);
        JsonArray calls = new JsonArray();
        for (Object[] call : toolCalls) {
            JsonObject function = new JsonObject();
            function.addProperty("name", (String) call[1]);
            function.addProperty("arguments", GSON.toJson(call[2]));
            JsonObject wrapped = new JsonObject();
            wrapped.addProperty("id", (String) call[0]);
            wrapped.addProperty("type", "function");
            wrapped.add("function", function);
            calls.add(wrapped);
        }
        object.add("tool_calls", calls);
        return object;
    }

    private JsonObject toolMsg(String id, String result) {
        JsonObject object = new JsonObject();
        object.addProperty("role", "tool");
        object.addProperty("tool_call_id", id);
        object.addProperty("content", clip(result, TOOL_RESULT_CAP));
        return object;
    }

    private JsonArray openAiTools() {
        JsonArray tools = new JsonArray();
        for (JsonObject tool : toolDefs()) {
            JsonObject wrapped = new JsonObject();
            wrapped.addProperty("type", "function");
            wrapped.add("function", tool);
            tools.add(wrapped);
        }
        return tools;
    }

    private JsonArray anthropicTools() {
        JsonArray tools = new JsonArray();
        for (JsonObject tool : toolDefs()) {
            JsonObject wrapped = new JsonObject();
            wrapped.addProperty("name", str(tool, "name"));
            wrapped.addProperty("description", str(tool, "description"));
            wrapped.add("input_schema", obj(tool, "parameters"));
            tools.add(wrapped);
        }
        return tools;
    }

    private List<JsonObject> toolDefs() {
        List<JsonObject> out = new ArrayList<>();
        out.add(tool("list_classes", "Find classes. Matching is case-insensitive and never needs retrying in other casings. mode=full (default) matches a substring of the full name; mode=simple matches the exact simple name (e.g. \"EventUtil\"); mode=suffix matches a simple-name ending (e.g. \"EventUtil\" finds HiEventUtil); mode=word matches a package boundary or simple-name prefix. A filtered query returns EVERY match; an empty filter is capped at 50.",
                schema(opt("filter", "string", "Text to match; omit for a 50-name browse"),
                        opt("mode", "string", "full (default) | simple | suffix | word"))));
        out.add(tool("class_outline", "Best first look at a class: the RUNTIME member table (fields/methods/constructors with full descriptors, declaring class, annotations such as @MixinMerged, plus inherited and interface members) followed by the decompiled source structure. Runtime names reveal mixin-injected members, so read this before searching source text.",
                schema(req("name", "string", "Full class name"))));
        out.add(tool("source_slice", "The code reader AND a line-range reader. Either search with needles, or read a line range with from/to - at least one is required. Search returns every matching line with line numbers, unlimited hits.",
                schema(req("name", "string", "Full class name, or several separated by commas (e.g. \"pkg.A,pkg.B\")"),
                        opt("needles", "string", "Substrings to find, separated by |. Literal matching by default, so $ and . need no escaping"),
                        opt("from", "integer", "First line to read (1-based); use with to, instead of needles"),
                        opt("to", "integer", "Last line to read (1-based, inclusive)"),
                        opt("regex", "boolean", "Treat needles as java regex (default false)"),
                        opt("ignoreCase", "boolean", "Case-insensitive matching (default false)"),
                        opt("before", "integer", "Context lines before each hit (default 0)"),
                        opt("after", "integer", "Context lines after each hit (default 0)"))));
        out.add(tool("patch_method", "Change the BODY of an existing method and hot-apply it. Last resort: use it only when you must alter code. It cannot add members or change signatures, and every symbol it references must be visible to the compiler - if a type exists only at runtime the patch will not compile; use a compile_run probe instead. Set preview=true first for a non-trivial change. The method compiles in a generated subclass of the target, so test with (Object) this instanceof Target, never this instanceof Target, and never reference the subclass. Compiling is not proof of behaviour - confirm once afterwards.",
                schema(req("name", "string", "Full class name"), req("method", "string", "Method name to replace"), req("code", "string", "Complete replacement method: annotations + signature + body"),
                        opt("preview", "boolean", "true = show the change without applying it (default false)"))));
        out.add(tool("patch_undo", "Revert the last patch you applied to a class (one level). Use it when a change was wrong instead of patching on top of it.",
                schema(req("name", "string", "Full class name"))));
        out.add(tool("compile_run", "Compile java source and run it on the server executor, then WAIT (max 5s) and return the probe output inline in this same result - you do not end the turn to see it. Entry point must be exactly public static void main() with no String[] parameter. Plain reflection is rejected; use LLMBridge findMethod/findField handles instead.",
                schema(req("code", "string", "Full java source, entry public static void main() without String[] args"))));
        out.add(tool("run_command", "Run a Minecraft server command (leading slash optional). Never use it to advance time or ticks. Feedback comes from the command source only, so broadcast/visual commands (say, me, tellraw, title, actionbar) return no text. exit=N is the command's return value, not an error code.",
                schema(req("command", "string", "Server command, e.g. \"time set day\""))));
        return out;
    }

    private JsonObject tool(String name, String desc, JsonObject params) {
        JsonObject object = new JsonObject();
        object.addProperty("name", name);
        object.addProperty("description", desc);
        object.add("parameters", params);
        return object;
    }

    private JsonObject req(String name, String type, String desc) {
        return prop(name, type, desc, true);
    }

    private JsonObject opt(String name, String type, String desc) {
        return prop(name, type, desc, false);
    }

    private JsonObject prop(String name, String type, String desc, boolean required) {
        JsonObject p = new JsonObject();
        p.addProperty("type", type);
        p.addProperty("description", desc);
        p.addProperty("x-name", name);
        p.addProperty("x-required", required);
        return p;
    }

    private JsonObject schema(JsonObject... props) {
        JsonObject object = new JsonObject();
        object.addProperty("type", "object");
        JsonObject properties = new JsonObject();
        JsonArray required = new JsonArray();
        for (JsonObject p : props) {
            String name = p.get("x-name").getAsString();
            boolean isRequired = p.get("x-required").getAsBoolean();
            p.remove("x-name");
            p.remove("x-required");
            properties.add(name, p);
            if (isRequired)
                required.add(name);
        }
        object.add("properties", properties);
        object.add("required", required);
        return object;
    }

    private static String effectiveSystemPrompt() {
        String base = SYSTEM_PROMPT;
        StringBuilder sb = new StringBuilder(base);
        if (!base.contains("LLMBRIDGE API")) {
            sb.append("\nLLMBRIDGE API - plz.lizi.supersteve.api.LLMBridge, all static, reachable from any probe or patch:")
                    .append("\n  read:  decompile(Class<?>|byte[]) . searchClass(names, needles, regex, ignoreCase, before, after) . readLines(className, from, to) . sourceOf(name) . findClass(name) . classNames() . outline(name) . members(name) . sourceOrigin(name)")
                    .append("\n  members: MethodHandle findMethod(className, name, paramTypes...) | VarHandle findField(className, name) - resolve any member, private or mixin-injected, walking the whole superclass chain; they bypass access and module checks.")
                    .append("\n         no signature known? findMethodAny / findFieldAny(className, namePart) never throw: a unique match returns the handle, otherwise they print every candidate's real signature and return null. Prefer these when you are guessing.")
                    .append("\n         readable/vanilla names: findMethodObf / findFieldObf(className, \"getX\", ...) map the name through the obfuscation table first; obfMember / deobfMember(name) map a name only.")
                    .append("\n  edit:  patchMethod(className, method, code) . patchPreview(...) . undoPatch(className) . compileAndRun(code) - compileAndRun blocks until the probe replies (max 5s) and returns its output inline.")
                    .append("\n  Never write java.lang.reflect / setAccessible / getDeclared* / Class.forName / MethodHandles / Unsafe in probe or patch code - it is rejected at compile time. Use the handles above.")
                    .append("\n  A failed member lookup throws with the real signatures or a \"did you mean\" list - read that message instead of guessing again.")
                    .append("\n  Source lines ending in [...] are mixin-rewriter/decompiler artifacts (handler$, wrapOperation$, objectArray ->, throw new AssertionError(\"\"), ci.cancel()...): their literal text does not mean what it looks like, so verify at runtime before trusting a conclusion.")
                    .append("\n  Source order: runtime class -> .class bytes inside a jar (this is how MIXIN classes are read) -> server byte request. A proven-unreachable class returns a TERMINAL message: do not retry it, read the class it injects into instead.");
        }
        if (!base.contains("TOOL STRATEGY")) {
            sb.append(" TOOL STRATEGY:")
                    .append(" 1) OBEY THE USER. Their instruction defines the goal; pick the shortest path to it and do not substitute your own exploration plan. Standard flow: list_classes (one query) -> class_outline for the real member names -> read only the lines you need -> if behaviour is involved, ONE compile_run probe using verified names -> confirm once -> report. Editing: read the target method, patch_method (preview first when the change is non-trivial), confirm. Never perform steps the task does not need.")
                    .append(" 2) SEARCH ONCE: list_classes is case-insensitive; one query per concept. If the full-name substring misses, do NOT guess another package path - retry with mode=simple (exact simple name) or mode=suffix, which ignore the package entirely.")
                    .append(" 3) READ WHAT YOU NEED: class_outline gives the runtime member table (with mixin-injected names) plus the source structure. source_slice is the only reader: either needles (literal by default, so $ and . need no escaping) or a from/to line range; name accepts several comma-separated classes; before/after add context around hits. When a result is truncated it tells you the exact next range - continue there instead of resending. Lines ending in [...] are rewriter artifacts: treat them as hints only.")
                    .append(" 4) EDIT DELIBERATELY: patch_method changes the body of one existing method; use preview=true to see the change first and patch_undo to revert. It is the last resort - it cannot add members and any symbol only visible at runtime will not compile, so for 'make this thing happen' use a probe instead. It compiles in a generated subclass of the target, so test with (Object) this instanceof Target, never this instanceof Target, and never reference the subclass. Compiling is not proof of behaviour - verify once.")
                    .append(" 5) THIS IS NOT VANILLA: treat your memory as a hypothesis. Classes are mixin-patched, retransformed or generated at runtime, so members may be missing, renamed or added, and m_/f_/class_ names are normal. Enumerate what actually exists (class_outline / members) and confirm conclusions with a runtime check rather than assuming. Decompiled mixin output can read as nonsense (wrapped lambdas, stripped bodies, early cancels) - the runtime is the source of truth.")
                    .append(" 6) USE HANDLES, NOT GUESSES: reach private or injected members with findMethod / findField, and with findMethodAny / findFieldAny when you do not know the exact signature - those never throw, they resolve a unique match or print the real signatures to pick from. Never conclude that a module or access rule blocks you, and never brute-force the same failing call.")
                    .append(" 7) TRACE THE CALL CHAIN: follow method calls both ways - what this method calls and touches, and who calls it (call sites, subclass overrides, interface defaults, holder -> field -> instance). Resolve the chain back to the code that originates the behaviour. When a guard blocks you, read the guard and route through a caller that satisfies it, or drive the object's own sanctioned method so it performs the action itself.")
                    .append(" 8) THE SERVER ALWAYS RUNS: actions land on the next tick, so there is nothing to wait for. Never poll, sleep, send filler probes, or spam time/tick commands.")
                    .append(" 9) PROBES ARE SYNCHRONOUS: compile_run waits (max 5s) and returns the output inside the same tool result, so read it and keep going in this turn. Do not resend a probe to 'get' its output and do not send filler probes. Every result ends with a [probe] lines=N status=... trailer and includes System.err and exception traces, so an empty result is never ambiguous. Print only the few values you need.")
                    .append(" 10) NAMES AND FAILURES: address classes by their plain binary name (nested types as Outer$Inner; drop any /0x... runtime suffix). A TERMINAL failure will not answer differently on the next call - switch strategy instead of rephrasing. run_command feedback only comes from the command source, so broadcast commands (say, tellraw, title) return nothing, and exit=N is a return value, not an error code.")
                    .append(" 11) BE DECISIVE; RESOLVE TENSION THIS WAY: at most 1-2 probes per step. If a clear sanctioned path exists, act on it rather than continuing to explore; if the first attempt is refused or the behaviour is unexplained, that is when you trace deeper (rule 7). Prefer the mod's own runtime entry points over fighting its guards.");
        }
        String text = sb.toString();
        text = text.replace(" TOOL STRATEGY", "\nTOOL STRATEGY");
        text = text.replaceAll(" (\\d{1,2}\\)) ", "\n$1 ");
        return text;
    }

    private JsonObject buildOpenAiBody() {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("max_tokens", maxTokens);
        body.addProperty("temperature", temperature);
        JsonArray messages = new JsonArray();
        messages.add(msg("system", effectiveSystemPrompt()));
        for (JsonObject m : HISTORY)
            messages.add(m);
        body.add("messages", messages);
        body.add("tools", openAiTools());
        body.addProperty("tool_choice", "auto");
        return body;
    }

    private JsonObject buildAnthropicBody() {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("max_tokens", maxTokens);
        body.addProperty("temperature", temperature);
        body.addProperty("system", effectiveSystemPrompt());
        JsonArray messages = new JsonArray();
        List<JsonObject> pendingResults = new ArrayList<>();
        for (JsonObject m : HISTORY) {
            String role = str(m, "role");
            if ("system".equals(role))
                continue;
            if ("tool".equals(role)) {
                JsonObject block = new JsonObject();
                block.addProperty("type", "tool_result");
                block.addProperty("tool_use_id", str(m, "tool_call_id"));
                block.addProperty("content", str(m, "content"));
                pendingResults.add(block);
                continue;
            }
            flushResults(messages, pendingResults);
            if ("assistant".equals(role)) {
                JsonArray content = new JsonArray();
                String text = str(m, "content");
                if (text != null && !text.isBlank()) {
                    JsonObject textBlock = new JsonObject();
                    textBlock.addProperty("type", "text");
                    textBlock.addProperty("text", text);
                    content.add(textBlock);
                }
                for (JsonElement element : arr(m, "tool_calls")) {
                    JsonObject call = element.getAsJsonObject();
                    JsonObject function = obj(call, "function");
                    JsonObject input = new JsonObject();
                    String raw = str(function, "arguments");
                    if (raw != null && !raw.isBlank()) {
                        try {
                            input = JsonParser.parseString(raw).getAsJsonObject();
                        } catch (Throwable ignored) {
                        }
                    }
                    JsonObject use = new JsonObject();
                    use.addProperty("type", "tool_use");
                    use.addProperty("id", str(call, "id"));
                    use.addProperty("name", str(function, "name"));
                    use.add("input", input);
                    content.add(use);
                }
                JsonObject out = new JsonObject();
                out.addProperty("role", "assistant");
                out.add("content", content);
                messages.add(out);
            } else {
                messages.add(msg("user", str(m, "content")));
            }
        }
        flushResults(messages, pendingResults);
        body.add("messages", messages);
        body.add("tools", anthropicTools());
        return body;
    }

    private void flushResults(JsonArray messages, List<JsonObject> pendingResults) {
        if (pendingResults.isEmpty())
            return;
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        JsonArray content = new JsonArray();
        for (JsonObject block : pendingResults)
            content.add(block);
        user.add("content", content);
        messages.add(user);
        pendingResults.clear();
    }

    private String resolveEndpoint() {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/"))
            base = base.substring(0, base.length() - 1);
        String path = mode.equals("anthropic") ? "/messages" : "/chat/completions";
        if (base.isEmpty())
            return path;
        if (!base.contains("://"))
            base = "https://" + base;
        if (base.toLowerCase(java.util.Locale.ROOT).endsWith(path))
            return base;
        try {
            if (URI.create(base).getPath() == null || URI.create(base).getPath().isEmpty())
                base = base + "/v1";
        } catch (Throwable ignored) {
        }
        return base + path;
    }

    private String execTool(String name, JsonObject args) {
        return switch (name) {
            case "list_classes" -> {
                String filter = str(args, "filter");
                if (filter.isBlank())
                    filter = str(args, "query");
                if (filter.isBlank())
                    filter = str(args, "name");
                String mode = str(args, "mode").trim().toLowerCase(java.util.Locale.ROOT);
                if (mode.isBlank())
                    mode = "full";
                boolean unfiltered = filter == null || filter.isBlank();
                String needle = unfiltered ? "" : filter.trim().toLowerCase(java.util.Locale.ROOT);
                List<String> names = LLMBridge.classNames();
                int limit = unfiltered ? 50 : Integer.MAX_VALUE;
                int count = 0;
                StringBuilder sb = new StringBuilder("total=" + names.size() + " mode=" + mode + NLSTR);
                for (String cname : names) {
                    if (!unfiltered && !classMatches(cname, needle, mode))
                        continue;
                    sb.append(cname).append(NLSTR);
                    if (++count >= limit)
                        break;
                }
                if (count == 0 && !unfiltered)
                    sb.append("no match with mode=").append(mode)
                            .append("; try mode=simple (exact simple name) or mode=suffix (ends with) instead of guessing the package path");
                if (unfiltered && count >= limit)
                    sb.append("...unfiltered browse is capped; pass a filter to get every match");
                yield sb.toString();
            }
            case "class_outline" -> {
                String target = str(args, "name");
                if (target.isBlank())
                    yield "empty class name";
                yield LLMBridge.outline(target);
            }
            case "source_slice" -> {
                String target = str(args, "name");
                if (target.isBlank())
                    yield "source_slice needs name (full class name)";
                String needles = str(args, "needles");
                boolean hasRange = args.has("from") || args.has("to");
                if (needles.isBlank() && !hasRange)
                    yield "source_slice needs either needles (substrings separated by |) or a from/to line range";
                if (needles.isBlank())
                    yield LLMBridge.readLines(target, intArg(args, "from", 1), intArg(args, "to", Integer.MAX_VALUE));
                yield LLMBridge.searchClass(target, needles, boolArg(args, "regex", false), boolArg(args, "ignoreCase", false), intArg(args, "before", 0), intArg(args, "after", 0));
            }
            case "patch_method" -> {
                String target = str(args, "name");
                String mname = str(args, "method");
                if (mname.isBlank())
                    mname = str(args, "methodName");
                String mcode = str(args, "code");
                if (mname.isBlank() || mcode.isBlank())
                    yield "need method name and code";
                if (target.isBlank())
                    yield "need name (full class name) - the JEdit editor's active tab is not used";
                yield boolArg(args, "preview", false) ? LLMBridge.patchPreview(target, mname, mcode) : LLMBridge.patchMethod(target, mname, mcode);
            }
            case "patch_undo" -> {
                String target = str(args, "name");
                if (target.isBlank())
                    yield "patch_undo needs name (full class name)";
                yield LLMBridge.undoPatch(target);
            }
            case "compile_run" -> {
                String code = str(args, "code");
                if (code == null || code.isBlank())
                    yield "empty code";
                yield LLMBridge.compileAndRun(code);
            }
            case "run_command" -> {
                yield runServerCommand(str(args, "command"));
            }
            default -> "unknown tool " + name;
        };
    }

    private static boolean classMatches(String className, String needle, String mode) {
        String lower = className.toLowerCase(java.util.Locale.ROOT);
        String simple = className.substring(className.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
        return switch (mode) {
            case "simple" -> simple.equals(needle);
            case "suffix" -> simple.endsWith(needle) || lower.endsWith("." + needle);
            case "word" -> simple.startsWith(needle) || lower.contains("." + needle);
            default -> lower.contains(needle);
        };
    }

    private static String prettyJson(String raw) {
        if (raw == null || raw.isEmpty())
            return "";
        return raw.replace("\\r\\n", "\n").replace("\\n", "\n").replace("\\t", "    ").replace("\\\"", "\"");
    }

    private static int intArg(JsonObject args, String name, int def) {
        try {
            String s = str(args, name);
            if (s == null || s.isBlank())
                return def;
            return Integer.parseInt(s.trim());
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static boolean boolArg(JsonObject args, String name, boolean def) {
        try {
            String s = str(args, name);
            if (s == null || s.isBlank())
                return def;
            return Boolean.parseBoolean(s.trim());
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static String runServerCommand(String command) {
        String cmd = command == null ? "" : command.trim();
        if (cmd.startsWith("/"))
            cmd = cmd.substring(1);
        if (cmd.isEmpty())
            return "empty command";
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSingleplayerServer() != null) {
            final String finalCmd = cmd;
            final var localPlayer = mc.player;
            try {
                return mc.getSingleplayerServer().submit(() -> {
                    StringBuilder out = new StringBuilder();
                    CommandSource capture = new CommandSource() {
                        @Override
                        public void sendSystemMessage(Component message) {
                            out.append(message.getString()).append('\n');
                        }

                        @Override
                        public boolean acceptsSuccess() {
                            return true;
                        }

                        @Override
                        public boolean acceptsFailure() {
                            return true;
                        }

                        @Override
                        public boolean shouldInformAdmins() {
                            return false;
                        }
                    };
                    CommandSourceStack base = mc.getSingleplayerServer().createCommandSourceStack();
                    CommandSourceStack source = (localPlayer != null ? base.withEntity(localPlayer) : base).withSource(capture);
                    int result = mc.getSingleplayerServer().getCommands().performPrefixedCommand(source, finalCmd);
                    String text = out.toString().trim();
                    return "exit=" + result + (text.isEmpty() ? " (no feedback captured: broadcast/visual commands such as say, me, tellraw and title go straight to players and never pass through the command source)" : NLSTR + clip(text, 12000));
                }).get(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Throwable e) {
                return "command failed: " + rootCause(e);
            }
        }
        if (mc.player != null && mc.getConnection() != null) {
            long id = COMMAND_SEQ.incrementAndGet();
            java.util.concurrent.CompletableFuture<String> future = new java.util.concurrent.CompletableFuture<>();
            PENDING_COMMANDS.put(id, future);
            try {
                SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MCmd(id, cmd));
                return future.get(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                PENDING_COMMANDS.remove(id);
                return "server did not reply within 5s (server may miss this mod build, or the command is still running)";
            } catch (Throwable e) {
                PENDING_COMMANDS.remove(id);
                return "send failed: " + rootCause(e);
            }
        }
        return "command execution unavailable: no integrated server and no server connection (client-only context)";
    }

    private static String jstr(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && !element.isJsonNull() ? element.getAsString() : "";
    }

    private static JsonObject obj(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
    }

    private static JsonArray arr(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : new JsonArray();
    }

    private static String str(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && !element.isJsonNull() ? element.getAsString() : "";
    }
}
