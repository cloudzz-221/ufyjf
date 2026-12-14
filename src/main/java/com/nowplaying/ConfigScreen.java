package com.nowplaying;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The one Now Playing menu (J): a home page with Follow Alerts, Spotify Player and Song Lyrics,
 * quick settings, and a Stream Mode page. Each system keeps its own settings class; this screen only edits them.
 * Immediate-mode UI: controls draw and handle their own clicks every frame; mouse and keys are polled from GLFW.
 */
public class ConfigScreen extends Screen {
    public enum Page { HOME, ALERTS, SPOTIFY, LYRICS, STREAM }

    private static final int PW = 420, PH = 268;
    private static final int CX = 122, CY = 40, CW = PW - CX - 10, CH = PH - CY - 10;   // content box
    private static final int RX = CX + 10, RW = CW - 22;                               // row area
    private static final int ACC = 0xFFA855F7, ACC_HI = 0xFFC084FC, INK = 0xFF120C1C;
    private static final int TXT = 0xFFFFFFFF, SUB = 0xFFB9B3C6, DIM = 0xFF7E7690, OK = 0xFF86EFAC, WARN = 0xFFFCD34D;

    private static final String[][] SECTIONS = {
            {},
            {"Design", "Colors", "Look", "Position"},
            {"General", "Appearance", "Layout", "Account"},
            {"General", "Positioning", "Text Style", "Animations", "Karaoke", "Timing", "Advanced"},
            {"General", "Spotify", "Alerts", "Lyrics"},
    };
    private static final int[] SWATCH = {0x1DB954, 0x3B82F6, 0x8B5CF6, 0xEF4444, 0xEC4899};

    // systems
    private final Settings st = NowPlayingClient.SETTINGS;
    private final FollowSettings fs = NowPlayingClient.FOLLOW_SETTINGS;
    private final LyricsSettings ls = NowPlayingClient.LYRICS_SETTINGS;
    private final StreamSettings ss = NowPlayingClient.STREAM;
    private final SpotifyService sp = NowPlayingClient.SPOTIFY;
    private final LyricsService lyrics = NowPlayingClient.LYRICS;
    private final FollowAlert alert = NowPlayingClient.FOLLOW_ALERT;
    private final TikFinityClient tik = NowPlayingClient.TIKFINITY;

    private Page page;
    private int section = 0;
    private final Map<Integer, Float> scrolls = new HashMap<>();

    // animation
    private float anim = 0f, pageAnim = 1f;
    private boolean closing = false;
    private long lastNanos = 0;

    // input
    private boolean prevDown = true, prevKey = true, init = false;
    private boolean down, pressedPanel;
    private float lmx, lmy, panelX, panelY, ps = 1f;
    private int activeSlider = 0;

    // row layout
    private int cursor;
    private boolean clipOn = false;
    private float contentH = 0;

    // dropdown
    private int ddId = 0, ddResultId = 0, ddResult = -1, ddSel = 0;
    private String[] ddOptions;
    private float ddX, ddY, ddW;

    // inline color picker
    private int colorEdit = 0;
    private final float[] hsb = new float[3];

    // follow alert placement mode
    private boolean placing = false;
    private int drag = 0;
    private float dx, dy;

    private TextFieldWidget fontField;
    private boolean fontFieldWanted = false;
    private String msg = null;
    private long msgAt = 0, resetArmedAt = 0;
    private String cacheInfo = "";
    private long cacheInfoAt = 0;

    public ConfigScreen(Page page) {
        super(Text.literal("Now Playing"));
        this.page = page;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // keep the game visible behind the menu so changes can be seen live
    }

    @Override
    protected void init() {
        fontField = new TextFieldWidget(this.textRenderer, 0, 0, 100, 12, Text.literal("Font id"));
        fontField.setMaxLength(80);
        fontField.setText(ls.customFont);
        fontField.setChangedListener(s -> ls.customFont = s);
        fontField.visible = false;
        this.addDrawableChild(fontField);
    }

    public void removed() {
        st.save();
        fs.save();
        ls.save();
        ss.save();
        ls.previewInWorld = false;
    }

    private void go(Page p) {
        page = p;
        section = 0;
        pageAnim = 0f;
        ddId = 0;
        colorEdit = 0;
    }

    private void flash(String m) {
        msg = m;
        msgAt = System.currentTimeMillis();
    }

    // =====================================================================================
    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        long win = mc.getWindow().getHandle();
        int code = NowPlayingClient.keyCode(NowPlayingClient.settingsKey);
        down = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean typing = fontField != null && fontField.isFocused() && fontField.visible;
        boolean key = !typing && code >= 0 && GLFW.glfwGetKey(win, code) == GLFW.GLFW_PRESS;
        if (!init) { init = true; prevDown = down; prevKey = key; }
        boolean pressed = down && !prevDown, released = !down && prevDown, keyEdge = key && !prevKey;
        prevDown = down;
        prevKey = key;
        if (released) { activeSlider = 0; drag = 0; }
        if (keyEdge) {
            if (placing) placing = false;
            else closing = true;
        }

        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        float target = closing ? 0f : 1f;
        anim += (target - anim) * Math.min(1f, dt * 16f);
        if (Math.abs(target - anim) < 0.01f) anim = target;
        pageAnim = Math.min(1f, pageAnim + dt * 7f);
        if (closing && anim == 0f) { close(); return; }

        if (placing) {
            renderPlacing(ctx, mc, mouseX, mouseY, pressed);
            fontField.visible = false;
            return;
        }

        ps = Math.min(1f, Math.min((this.height - 8f) / PH, (this.width - 8f) / PW));
        panelX = (this.width - PW * ps) / 2f;
        panelY = (this.height - PH * ps) / 2f;
        lmx = (mouseX - panelX) / ps;
        lmy = (mouseY - panelY) / ps;
        boolean inPanel = Gfx.in(lmx, lmy, 0, 0, PW, PH);

        // an open dropdown takes the click first
        boolean consumed = false;
        if (pressed && ddId != 0) {
            float ih = 14;
            for (int i = 0; i < ddOptions.length; i++) {
                if (Gfx.in(lmx, lmy, ddX, ddY + i * ih, ddW, ih)) { ddResultId = ddId; ddResult = i; }
            }
            ddId = 0;
            consumed = true;
        }
        pressedPanel = pressed && inPanel && !closing && !consumed;
        fontFieldWanted = false;

        float e = anim * anim * (3f - 2f * anim);
        ctx.enableScissor(Math.round(panelX) - 2, Math.round(panelY) - 2,
                Math.round(panelX + PW * ps) + 2, Math.round(panelY + PH * ps * e) + 2);
        Matrix3x2fStack m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(panelX, panelY - (1f - e) * 10f);
        m.scale(ps, ps);

        TextRenderer tr = mc.textRenderer;
        Gfx.roundRect(ctx, 0, 0, PW, PH, 14, 0xF2110B1C);
        Gfx.outline(ctx, 0, 0, PW, PH, 14, 0x88A855F7);
        ctx.fill(16, 1, PW - 16, 2, 0x22FFFFFF);

        if (page == Page.HOME) home(ctx, tr);
        else category(ctx, tr);

        if (ddId != 0) drawDropdown(ctx, tr);
        m.popMatrix();
        ctx.disableScissor();

        if (!fontFieldWanted && fontField.visible) {
            fontField.visible = false;
            if (fontField.isFocused()) { fontField.setFocused(false); this.setFocused(null); }
        }
        if (fontField.visible) fontField.render(ctx, mouseX, mouseY, delta);
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (page == Page.HOME || placing) return false;
        float x = (float) ((mouseX - panelX) / ps), y = (float) ((mouseY - panelY) / ps);
        if (!Gfx.in(x, y, CX, CY, CW, CH)) return false;
        int k = scrollKey();
        float max = Math.max(0, contentH - (CH - 12));
        scrolls.put(k, Gfx.clamp(scrolls.getOrDefault(k, 0f) - (float) verticalAmount * 22f, 0, max));
        ddId = 0;
        return true;
    }

    private int scrollKey() {
        return page.ordinal() * 16 + section;
    }

    // =====================================================================================
    // Home
    // =====================================================================================
    private void home(DrawContext ctx, TextRenderer tr) {
        closeButton(ctx, tr);
        Text head = Text.literal("Now Playing").formatted(Formatting.BOLD);
        float hw = tr.getWidth(head) * 1.8f, hx = PW / 2f - (hw + 28) / 2f;
        Gfx.bitmap(ctx, NOTE, Math.round(hx), 10, 2, Map.of('O', ACC));
        Gfx.text(ctx, tr, head, hx + 28, 13, 1.8f, TXT);
        Gfx.textCentered(ctx, tr, "Configure every feature in one place", PW / 2f, 38, 0.85f, SUB);

        String[][] cards = {
                {"Follow Alerts", "TikTok LIVE follower", "notifications"},
                {"Spotify Player", "Music controls and", "the on-screen player"},
                {"Song Lyrics", "Synced 3D lyrics in", "your world"},
        };
        Page[] targets = {Page.ALERTS, Page.SPOTIFY, Page.LYRICS};
        for (int i = 0; i < 3; i++) {
            int x = 14 + i * 134, y = 56, w = 124, h = 136;
            boolean hv = hover(x, y, w, h);
            Gfx.roundRect(ctx, x, y, w, h, 12, hv ? 0x30A855F7 : 0x1AFFFFFF);
            Gfx.outline(ctx, x, y, w, h, 12, hv ? ACC_HI : 0x55A855F7);
            int cxm = x + w / 2;
            switch (i) {
                case 0 -> Gfx.bitmap(ctx, FollowAlert.PERSON, cxm - 14, y + 12, 2, Map.of('O', ACC_HI, 'F', ACC, 'H', TXT));
                case 1 -> spotifyIcon(ctx, cxm - 14, y + 12);
                default -> Gfx.bitmap(ctx, NOTE, cxm - 10, y + 12, 2, Map.of('O', ACC_HI));
            }
            centered(ctx, tr, Text.literal(cards[i][0]).formatted(Formatting.BOLD), cxm, y + 52, 1.05f, TXT);
            Gfx.textCentered(ctx, tr, cards[i][1], cxm, y + 70, 0.8f, SUB);
            Gfx.textCentered(ctx, tr, cards[i][2], cxm, y + 80, 0.8f, SUB);
            if (button(ctx, tr, "Configure →", x + 10, y + h - 30, w - 20, 18, true) || click(x, y, w, h - 34)) go(targets[i]);
        }

        // quick settings
        int qy = 204;
        ctx.fill(24, qy, PW / 2 - 52, qy + 1, 0x44A855F7);
        ctx.fill(PW / 2 + 52, qy, PW - 24, qy + 1, 0x44A855F7);
        Gfx.textCentered(ctx, tr, "Quick Settings", PW / 2f, qy - 4, 0.95f, ACC_HI);
        int ry = 216;
        Gfx.text(ctx, tr, "Stream Mode", 18, ry + 5, 0.85f, TXT);
        if (pill(ctx, 84, ry + 2, ss.enabled)) { ss.enabled = !ss.enabled; ss.save(); flash(ss.enabled ? "Stream Mode on" : "Stream Mode off"); }
        Gfx.text(ctx, tr, "Hide UI", 126, ry + 5, 0.85f, TXT);
        if (pill(ctx, 166, ry + 2, ss.hideAll)) { ss.hideAll = !ss.hideAll; ss.save(); }
        if (button(ctx, tr, "Stream setup →", 208, ry, 98, 18, false)) go(Page.STREAM);
        boolean armed = System.currentTimeMillis() - resetArmedAt < 3000;
        if (button(ctx, tr, armed ? "Click to confirm" : "↻ Reset All", 312, ry, 92, 18, armed)) {
            if (armed) { resetAll(); resetArmedAt = 0; flash("Everything reset to defaults"); }
            else resetArmedAt = System.currentTimeMillis();
        }

        // live status of the three systems
        String spot = sp.title != null ? "Spotify: " + sp.title : (sp.isConnected() ? "Spotify: connected" : "Spotify: not connected (K)");
        String tf = tik.connected ? "TikFinity: connected" : "TikFinity: waiting";
        String ly = "Lyrics: " + statusShort();
        String line = Gfx.fit(tr, spot, 150, 0.75f, false).getString() + "   •   " + tf + "   •   " + ly;
        Gfx.textCentered(ctx, tr, line, PW / 2f, PH - 22, 0.75f, DIM);
        drawFlash(ctx, tr, PH - 12);
    }

    private void resetAll() {
        st.resetDefaults();
        fs.resetDefaults();
        ls.resetDefaults();
        Cfg.copy(new StreamSettings(), ss);
        st.save();
        fs.save();
        ls.save();
        ss.save();
        fontField.setText(ls.customFont);
    }

    private String statusShort() {
        return switch (lyrics.status) {
            case SYNCED -> lyrics.wordLevel ? "synced (word-level)" : "synced (line-level)";
            case LOADING -> "loading...";
            case NOT_FOUND -> "not found";
            case PLAIN_ONLY -> "unsynced only";
            case INSTRUMENTAL -> "instrumental";
            case ERROR -> "error";
            case WAITING -> "waiting";
            default -> "idle";
        };
    }

    // =====================================================================================
    // Category pages
    // =====================================================================================
    private void category(DrawContext ctx, TextRenderer tr) {
        if (button(ctx, tr, "← Back", 10, 10, 54, 18, false)) { go(Page.HOME); return; }
        closeButton(ctx, tr);
        String title = switch (page) {
            case ALERTS -> "Follow Alerts";
            case SPOTIFY -> "Spotify Player";
            case LYRICS -> "Song Lyrics";
            default -> "Stream Mode";
        };
        centered(ctx, tr, Text.literal(title).formatted(Formatting.BOLD), PW / 2f, 14, 1.2f, TXT);

        // sidebar
        String[] secs = SECTIONS[page.ordinal()];
        Gfx.roundRect(ctx, 10, CY, 104, CH, 10, 0x14FFFFFF);
        for (int i = 0; i < secs.length; i++) {
            int y = CY + 6 + i * 22;
            boolean sel = section == i;
            Gfx.roundRect(ctx, 16, y, 92, 18, 9, sel ? 0x66A855F7 : (hover(16, y, 92, 18) ? 0x22FFFFFF : 0));
            if (sel) ctx.fill(16, y + 4, 18, y + 14, ACC_HI);
            Gfx.text(ctx, tr, secs[i], 24, y + 5, 0.85f, sel ? TXT : SUB);
            if (click(16, y, 92, 18) && section != i) { section = i; pageAnim = 0f; ddId = 0; colorEdit = 0; }
        }
        if (ss.enabled && page != Page.STREAM) {
            Gfx.roundRect(ctx, 16, CY + CH - 26, 92, 20, 6, 0x33FBBF24);
            Gfx.textCentered(ctx, tr, "Stream Mode ON", 62, CY + CH - 20, 0.75f, WARN);
        }

        // content
        Gfx.roundRect(ctx, CX, CY, CW, CH, 10, 0x10FFFFFF);
        int sx1 = Math.round(panelX + CX * ps), sy1 = Math.round(panelY + CY * ps);
        ctx.enableScissor(sx1, sy1, Math.round(panelX + (CX + CW) * ps), Math.round(panelY + (CY + CH) * ps));
        Matrix3x2fStack m = ctx.getMatrices();
        m.pushMatrix();
        float pe = pageAnim * pageAnim * (3f - 2f * pageAnim);
        m.translate((1f - pe) * 14f, 0);
        float scroll = scrolls.getOrDefault(scrollKey(), 0f);
        cursor = CY + 8 - Math.round(scroll);
        clipOn = true;
        switch (page) {
            case ALERTS -> alertsPage(ctx, tr);
            case SPOTIFY -> spotifyPage(ctx, tr);
            case LYRICS -> lyricsPage(ctx, tr);
            default -> streamPage(ctx, tr);
        }
        clipOn = false;
        contentH = cursor + Math.round(scroll) - (CY + 8);
        m.popMatrix();
        ctx.disableScissor();

        float max = Math.max(0, contentH - (CH - 12));
        if (scroll > max) scrolls.put(scrollKey(), max);
        if (max > 0) {
            float track = CH - 12;
            float thumb = Math.max(16, track * (CH - 12) / contentH);
            float ty = CY + 6 + (track - thumb) * (scroll / max);
            Gfx.roundRect(ctx, CX + CW - 7, Math.round(ty), 3, Math.round(thumb), 1, 0x88FFFFFF);
        }
        drawFlash(ctx, tr, PH - 7);
    }

    // ---------- Follow Alerts ----------
    private void alertsPage(DrawContext ctx, TextRenderer tr) {
        switch (section) {
            case 0 -> {
                title(ctx, tr, "Design");
                long t = System.currentTimeMillis() % 4000;
                for (int i = 0; i < FollowSettings.DESIGNS; i++) {
                    int y = cursor;
                    boolean sel = fs.design == i;
                    Gfx.roundRect(ctx, RX, y, RW, 56, 10, sel ? 0x33A855F7 : (hover(RX, y, RW, 56) ? 0x1EFFFFFF : 0x10FFFFFF));
                    if (sel) Gfx.outline(ctx, RX, y, RW, 56, 10, ACC);
                    Gfx.text(ctx, tr, FollowSettings.DESIGN_NAMES[i], RX + 8, y + 5, 0.8f, sel ? TXT : SUB);
                    if (sel) Gfx.text(ctx, tr, "SELECTED", RX + RW - 8 - Gfx.width(tr, "SELECTED", 0.65f), y + 6, 0.65f, ACC_HI);
                    float sc = 0.42f;
                    alert.draw(ctx, tr, i, "username", null, 1f, t, RX + (RW - FollowAlert.W * sc) / 2f, y + 18, sc, 7);
                    if (click(RX, y, RW, 56)) fs.design = i;
                    cursor += 62;
                }
            }
            case 1 -> {
                title(ctx, tr, "Colors • " + FollowSettings.DESIGN_NAMES[fs.design]);
                label(ctx, tr, "Presets");
                int cw = (RW - 8) / 3;
                for (int i = 0; i < FollowSettings.PRESETS.length; i++) {
                    int x = RX + (i % 3) * (cw + 4), y = cursor + (i / 3) * 22;
                    int[] p = FollowSettings.PRESETS[i];
                    Gfx.roundRect(ctx, x, y, cw, 18, 9, hover(x, y, cw, 18) ? 0x30FFFFFF : 0x18FFFFFF);
                    for (int k = 0; k < 3; k++) {
                        int col = p[k == 0 ? FollowSettings.MAIN : (k == 1 ? FollowSettings.SECONDARY : FollowSettings.GLOW)];
                        Gfx.roundRect(ctx, x + 5 + k * 6, y + 6, 6, 6, 3, 0xFF000000 | col);
                    }
                    Gfx.text(ctx, tr, FollowSettings.PRESET_NAMES[i], x + 25, y + 6, 0.75f, TXT);
                    if (click(x, y, cw, 18)) { fs.colors[fs.design] = p.clone(); colorEdit = 0; }
                }
                cursor += 48;
                for (int i = 0; i < FollowSettings.SLOTS; i++) {
                    fs.colors[fs.design][i] = colorRow(ctx, tr, FollowSettings.SLOT_NAMES[i], fs.colors[fs.design][i]);
                }
            }
            case 2 -> {
                title(ctx, tr, "Look");
                fs.bgOpacity = slider(ctx, tr, "Background opacity", fs.bgOpacity, 0f, 1f, pct(fs.bgOpacity));
                fs.glow = slider(ctx, tr, "Border & glow intensity", fs.glow, 0f, 1f, pct(fs.glow));
                fs.scale = slider(ctx, tr, "Size", fs.scale, FollowSettings.MIN_SCALE, FollowSettings.MAX_SCALE, pct(fs.scale));
                fs.showIcon = toggle(ctx, tr, "Display follower profile icon", fs.showIcon);
                if (ss.enabled) info(ctx, tr, "Stream Mode is on, so the alert uses the opacity and size from Stream Mode > Alerts.", WARN);
                label(ctx, tr, "Preview");
                float sc = Math.min(1f, (RW - 30) / (float) FollowAlert.W);
                alert.draw(ctx, tr, fs.design, "username", null, 1f, System.currentTimeMillis() % 4000,
                        RX + (RW - FollowAlert.W * sc) / 2f, cursor + 8, sc, 7);
                cursor += Math.round(FollowAlert.H * sc) + 20;
            }
            default -> {
                title(ctx, tr, "Position & testing");
                info(ctx, tr, tik.connected ? "TikFinity is connected (port " + fs.port + ")."
                        : "Waiting for the TikFinity desktop app on port " + fs.port + ". Open it and connect to your LIVE.", tik.connected ? OK : WARN);
                if (wideButton(ctx, tr, "Move & resize on screen", true)) placing = true;
                if (wideButton(ctx, tr, "Play test alert (not a real follow)", false)) { alert.playTest(); flash("Playing a test alert"); }
                if (wideButton(ctx, tr, "Reset position", false)) { fs.customPos = false; fs.save(); flash("Position reset"); }
                info(ctx, tr, "Alerts show USERNAME / HAS JOINED / CLOUDZZ COMMUNITY for 2 seconds, one after another.", DIM);
            }
        }
    }

    private void renderPlacing(DrawContext ctx, MinecraftClient mc, int mouseX, int mouseY, boolean pressed) {
        alert.layout(mc);
        if (pressed) {
            if (alert.onHandle(mouseX, mouseY)) {
                pinAlert();
                drag = 2;
                dx = (mouseX - alert.px) - FollowAlert.W * alert.s;
            } else if (alert.onCard(mouseX, mouseY)) {
                pinAlert();
                drag = 1;
                dx = mouseX - alert.px;
                dy = mouseY - alert.py;
            }
        } else if (down && drag == 1) {
            fs.posX = Math.round(Gfx.clamp(mouseX - dx, 0, Math.max(0, this.width - FollowAlert.W * alert.s)));
            fs.posY = Math.round(Gfx.clamp(mouseY - dy, 0, Math.max(0, this.height - FollowAlert.H * alert.s)));
        } else if (down && drag == 2) {
            float ns = (mouseX - dx - alert.px) / FollowAlert.W;
            ns = Math.min(ns, (this.width - alert.px) / FollowAlert.W);
            ns = Math.min(ns, (this.height - alert.py) / FollowAlert.H);
            fs.setScaleNow(Gfx.clamp(ns, FollowSettings.MIN_SCALE, FollowSettings.MAX_SCALE));
        }
        alert.renderPreview(ctx, mc, mouseX, mouseY);

        TextRenderer tr = mc.textRenderer;
        String hint = "Drag the alert to move it, drag its corner to resize it";
        float hw = Gfx.width(tr, hint, 0.9f);
        int bw = Math.round(hw) + 90, bx = Math.round(this.width / 2f - bw / 2f), by = this.height - 40;
        Gfx.roundRect(ctx, bx, by, bw, 26, 13, 0xE6110B1C);
        Gfx.outline(ctx, bx, by, bw, 26, 13, 0x88A855F7);
        Gfx.text(ctx, tr, hint, bx + 12, by + 9, 0.9f, TXT);
        int dbx = bx + bw - 66;
        boolean hv = Gfx.in(mouseX, mouseY, dbx, by + 4, 58, 18);
        Gfx.roundRect(ctx, dbx, by + 4, 58, 18, 9, hv ? ACC_HI : ACC);
        Gfx.textCentered(ctx, tr, "Done", dbx + 29, by + 9, 0.9f, INK);
        if (pressed && hv) { placing = false; drag = 0; fs.save(); ss.save(); }
    }

    private void pinAlert() {
        if (!fs.customPos) {
            fs.customPos = true;
            fs.posX = Math.round(alert.px);
            fs.posY = Math.round(alert.py);
        }
    }

    // ---------- Spotify Player ----------
    private void spotifyPage(DrawContext ctx, TextRenderer tr) {
        switch (section) {
            case 0 -> {
                title(ctx, tr, "General");
                st.hudVisible = toggle(ctx, tr, "Show the player", st.hudVisible);
                st.style = dropdown(ctx, tr, "Player style", new String[]{"Glass", "Minimal", "Neon"}, st.style);
                st.showArt = toggle(ctx, tr, "Show album art", st.showArt);
                info(ctx, tr, sp.title != null ? "Now playing: " + sp.title + " — " + sp.artist : "Nothing is playing on Spotify right now.", SUB);
                if (ss.enabled) info(ctx, tr, "Stream Mode is on: visibility, opacity and size come from Stream Mode > Spotify.", WARN);
            }
            case 1 -> {
                title(ctx, tr, "Appearance");
                label(ctx, tr, "Accent color");
                for (int i = 0; i < SWATCH.length; i++) {
                    int x = RX + i * 26;
                    Gfx.roundRect(ctx, x, cursor, 18, 18, 9, 0xFF000000 | SWATCH[i]);
                    if (SWATCH[i] == st.accent) Gfx.outline(ctx, x - 2, cursor - 2, 22, 22, 11, TXT);
                    if (click(x, cursor, 18, 18)) { st.accent = SWATCH[i]; colorEdit = 0; }
                }
                cursor += 26;
                st.accent = colorRow(ctx, tr, "Custom accent", st.accent);
                float tp = slider(ctx, tr, "Transparency", 1f - st.alpha, 1f - Settings.MAX_ALPHA, 1f - Settings.MIN_ALPHA, pct(1f - st.alpha));
                st.alpha = 1f - tp;
                st.scale = slider(ctx, tr, "Size", st.scale, Settings.MIN_SCALE, Settings.MAX_SCALE, pct(st.scale));
                info(ctx, tr, "The accent only colors buttons, the progress bar and highlights; the background stays dark and see-through.", DIM);
            }
            case 2 -> {
                title(ctx, tr, "Layout");
                st.editMode = toggle(ctx, tr, "Edit mode (move + resize)", st.editMode);
                st.locked = toggle(ctx, tr, "Lock position", st.locked);
                if (wideButton(ctx, tr, "Move, resize & use controls (mouse mode)", true)) {
                    MinecraftClient.getInstance().setScreen(new NowPlayingScreen(NowPlayingClient.UI, st, sp));
                    return;
                }
                if (wideButton(ctx, tr, "Reset position", false)) { st.customPos = false; flash("Position reset"); }
                if (wideButton(ctx, tr, "Reset size", false)) { st.setScaleNow(1.0f); flash("Size reset"); }
                info(ctx, tr, "In game, press H for mouse mode: click the buttons, open the queue and search, drag and resize.", DIM);
            }
            default -> {
                title(ctx, tr, "Account");
                info(ctx, tr, "Status: " + sp.status, sp.isConnected() ? OK : WARN);
                if (wideButton(ctx, tr, sp.isConnected() ? "Reconnect Spotify (opens your browser)" : "Connect Spotify (opens your browser)", true)) {
                    sp.login();
                    flash("Check your browser to finish connecting");
                }
                info(ctx, tr, "Your Client ID lives in config/nowplaying.json. Playback controls, the queue and search need Spotify Premium and an active device.", DIM);
            }
        }
    }

    // ---------- Song Lyrics ----------
    private void lyricsPage(DrawContext ctx, TextRenderer tr) {
        switch (section) {
            case 0 -> {
                title(ctx, tr, "General");
                ls.enabled = toggle(ctx, tr, "Enable lyrics", ls.enabled);
                ls.mode = dropdown(ctx, tr, "Lyrics display mode", LyricsSettings.MODES, ls.mode);
                ls.showCurrent = toggle(ctx, tr, "Show current line", ls.showCurrent);
                ls.showNext = toggle(ctx, tr, "Show next line", ls.showNext);
                ls.autoFetch = toggle(ctx, tr, "Automatic lyrics retrieval", ls.autoFetch);
                info(ctx, tr, "Lyrics: " + lyrics.message, lyrics.status == LyricsService.Status.SYNCED ? OK : SUB);
                if (wideButton(ctx, tr, "Retrieve lyrics now", false)) { lyrics.fetchNow(); flash("Retrieving lyrics..."); }
                ls.previewInWorld = toggle(ctx, tr, "Preview in world while this menu is open", ls.previewInWorld);
                preview(ctx, tr);
            }
            case 1 -> {
                title(ctx, tr, "Positioning");
                if (ss.enabled) info(ctx, tr, "Stream Mode is on: distance, height and position come from Stream Mode > Lyrics.", WARN);
                ls.distance = slider(ctx, tr, "Distance", ls.distance, 2f, 20f, String.format("%.1f", ls.distance));
                ls.height = slider(ctx, tr, "Height", ls.height, -4f, 8f, String.format("%.1f", ls.height));
                ls.hpos = slider(ctx, tr, "Horizontal position", ls.hpos, -60f, 60f, Math.round(ls.hpos) + "°");
                ls.vpos = slider(ctx, tr, "Vertical position", ls.vpos, -30f, 45f, Math.round(ls.vpos) + "°");
                ls.spread = slider(ctx, tr, "Side spread", ls.spread, 10f, 170f, Math.round(ls.spread) + "°");
                ls.facePlayer = toggle(ctx, tr, "Face the player", ls.facePlayer);
                ls.keepOnScreen = toggle(ctx, tr, "Keep on screen", ls.keepOnScreen);
                ls.previewInWorld = toggle(ctx, tr, "Preview in world while this menu is open", ls.previewInWorld);
                info(ctx, tr, "Each line is placed where you are looking when it starts and stays put. Face the player only turns it toward you. Keep on screen brings a line back in front of you after it has been out of view for a moment.", DIM);
            }
            case 2 -> {
                title(ctx, tr, "Text Style");
                ls.font = dropdown(ctx, tr, "Font", LyricsSettings.FONTS, ls.font);
                if (ls.font == 2) fontRow(ctx, tr);
                ls.size = slider(ctx, tr, "Text size", ls.size, 1f, 10f, String.format("%.1f", ls.size));
                ls.lineWidth = Math.round(slider(ctx, tr, "Line width (characters)", ls.lineWidth, 10, 80, String.valueOf(ls.lineWidth)));
                ls.textColor = colorRow(ctx, tr, "Text colour", ls.textColor);
                ls.accentColor = colorRow(ctx, tr, "Accent colour", ls.accentColor);
                ls.opacity = slider(ctx, tr, "Opacity", ls.opacity, 0.1f, 1f, pct(ls.opacity));
                ls.bold = toggle(ctx, tr, "Bold", ls.bold);
                ls.uppercase = toggle(ctx, tr, "Uppercase", ls.uppercase);
                ls.outline = toggle(ctx, tr, "Outline", ls.outline);
                if (ls.outline) ls.outlineColor = colorRow(ctx, tr, "Outline colour", ls.outlineColor);
                ls.shadow = toggle(ctx, tr, "Drop shadow" + (ls.outline ? " (off while outlined)" : ""), ls.shadow);
                ls.background = toggle(ctx, tr, "Background", ls.background);
                if (ls.background) {
                    ls.bgColor = colorRow(ctx, tr, "Background colour", ls.bgColor);
                    ls.bgOpacity = slider(ctx, tr, "Background opacity", ls.bgOpacity, 0f, 1f, pct(ls.bgOpacity));
                }
                ls.align = dropdown(ctx, tr, "Text alignment", LyricsSettings.ALIGNS, ls.align);
                ls.letterSpacing = slider(ctx, tr, "Letter spacing", ls.letterSpacing, 0f, 4f, String.format("%.1f", ls.letterSpacing));
                preview(ctx, tr);
            }
            case 3 -> {
                title(ctx, tr, "Animations");
                ls.anim = dropdown(ctx, tr, "Animation style", LyricsSettings.ANIMS, ls.anim);
                ls.typeSpeed = slider(ctx, tr, "Typewriter speed", ls.typeSpeed, 0.5f, 6f, String.format("%.1f", ls.typeSpeed));
                ls.syncTyping = toggle(ctx, tr, "Sync typing to song", ls.syncTyping);
                ls.animDuration = slider(ctx, tr, "Animation duration", ls.animDuration, 0.1f, 2f, String.format("%.1fs", ls.animDuration));
                ls.transition = slider(ctx, tr, "Transition duration", ls.transition, 0f, 2f, String.format("%.1fs", ls.transition));
                ls.intensity = slider(ctx, tr, "Animation intensity", ls.intensity, 0f, 2f, String.format("%.1f", ls.intensity));
                info(ctx, tr, syncNote(), DIM);
            }
            case 4 -> {
                title(ctx, tr, "Karaoke");
                ls.mode = toggle(ctx, tr, "Enable karaoke", ls.mode == 1) ? 1 : 0;
                ls.highlightColor = colorRow(ctx, tr, "Highlight colour", ls.highlightColor);
                ls.highlightOpacity = slider(ctx, tr, "Highlight opacity", ls.highlightOpacity, 0f, 1f, pct(ls.highlightOpacity));
                ls.upcomingOpacity = slider(ctx, tr, "Upcoming lyric opacity", ls.upcomingOpacity, 0.05f, 1f, pct(ls.upcomingOpacity));
                ls.wordSync = toggle(ctx, tr, "Word-level sync when available", ls.wordSync);
                info(ctx, tr, syncNote(), DIM);
                preview(ctx, tr);
            }
            case 5 -> {
                title(ctx, tr, "Timing");
                ls.offsetMs = Math.round(slider(ctx, tr, "Sync offset", ls.offsetMs, -3000, 3000, (ls.offsetMs > 0 ? "+" : "") + ls.offsetMs + "ms") / 50f) * 50;
                ls.nextPreview = slider(ctx, tr, "Next line preview timing", ls.nextPreview, 0f, 10f,
                        ls.nextPreview < 0.05f ? "always" : String.format("%.1fs", ls.nextPreview));
                ls.countdown = toggle(ctx, tr, "Instrumental countdown", ls.countdown);
                info(ctx, tr, "Positive offset shows lyrics later, negative earlier. Next line preview timing shows the next line only that many seconds before it starts (0 = always, when Show next line is on). The countdown appears in gaps of 3 seconds or more.", DIM);
            }
            default -> {
                title(ctx, tr, "Advanced");
                info(ctx, tr, "Lyrics provider: " + LyricsService.PROVIDER, TXT);
                ls.searchFallback = toggle(ctx, tr, "Search LRCLIB when there's no exact match", ls.searchFallback);
                long now = System.currentTimeMillis();
                if (now - cacheInfoAt > 2000) { cacheInfo = lyrics.cacheInfo(); cacheInfoAt = now; }
                info(ctx, tr, "Lyrics cache: " + cacheInfo, SUB);
                if (wideButton(ctx, tr, "Clear lyrics cache", false)) { lyrics.clearCache(); cacheInfoAt = 0; flash("Lyrics cache cleared"); }
                if (wideButton(ctx, tr, "Download this song's lyrics again", false)) { lyrics.fetchNow(); flash("Retrieving lyrics..."); }
                ls.seeThrough = toggle(ctx, tr, "Render lyrics through walls", ls.seeThrough);
                ls.debug = toggle(ctx, tr, "Debug information on screen", ls.debug);
                info(ctx, tr, "Status: " + lyrics.message, SUB);
            }
        }
    }

    private String syncNote() {
        if (lyrics.status != LyricsService.Status.SYNCED) return "Timing info appears here when a song with synced lyrics is playing.";
        return lyrics.wordLevel
                ? "This song has word-level timing, so typing and karaoke follow each word."
                : "This song only has line-level timing. Synced typing is spread evenly across each line (an estimate) and karaoke highlights whole lines.";
    }

    private void fontRow(DrawContext ctx, TextRenderer tr) {
        int y = cursor;
        Gfx.text(ctx, tr, "Font id", RX, y + 6, 0.85f, TXT);
        int fx = RX + RW - 150;
        Gfx.roundRect(ctx, fx, y + 2, 150, 16, 6, 0x30FFFFFF);
        boolean visible = y >= CY && y + 18 <= CY + CH;
        if (visible && pageAnim >= 1f) {
            fontFieldWanted = true;
            fontField.visible = true;
            fontField.setX(Math.round(panelX + (fx + 4) * ps));
            fontField.setY(Math.round(panelY + (y + 5) * ps));
            fontField.setWidth(Math.round(144 * ps));
            if (click(fx, y + 2, 150, 16)) { fontField.setFocused(true); this.setFocused(fontField); }
        }
        cursor += 22;
        Identifier id = Identifier.tryParse(ls.customFont.trim());
        info(ctx, tr, id == null ? "Type a resource-pack font id, like mypack:fancy" : "Using font " + id + " (falls back to Minecraft's font if the pack doesn't have it)", DIM);
    }

    /** 2D preview of the lyric style (outline and 3D placement show in the world preview). */
    private void preview(DrawContext ctx, TextRenderer tr) {
        label(ctx, tr, "Preview");
        int y = cursor, h = 34;
        Gfx.roundRect(ctx, RX, y, RW, h, 8, 0x44000000);
        String s = ls.uppercase ? "YOUR LYRICS LOOK LIKE THIS" : "Your lyrics look like this";
        Style style = Style.EMPTY.withBold(ls.bold);
        Identifier font = ls.font == 1 ? Identifier.of("minecraft", "uniform") : (ls.font == 2 ? Identifier.tryParse(ls.customFont.trim()) : null);
        if (font != null) style = style.withFont(new StyleSpriteSource.Font(font));
        float sc = 1.1f;
        int split = ls.mode == 1 ? 11 : s.length();
        Text sung = Text.literal(s.substring(0, split)).setStyle(style);
        Text rest = Text.literal(s.substring(split)).setStyle(style);
        float w = (tr.getWidth(sung) + tr.getWidth(rest)) * sc;
        float x = ls.align == 0 ? RX + 10 : (ls.align == 2 ? RX + RW - 10 - w : RX + (RW - w) / 2f);
        int a = Math.max(6, Math.round(255 * ls.opacity));
        int sungCol = ls.mode == 1 ? FollowAlert.mix(ls.textColor, ls.highlightColor, ls.highlightOpacity) : ls.textColor;
        if (ls.background) Gfx.roundRect(ctx, Math.round(x) - 3, y + 8, Math.round(w) + 6, 16, 3, ((Math.round(255 * ls.bgOpacity)) << 24) | ls.bgColor);
        Gfx.text(ctx, tr, sung, x, y + 12, sc, (a << 24) | sungCol, ls.shadow);
        int ra = ls.mode == 1 ? Math.max(6, Math.round(a * ls.upcomingOpacity)) : a;
        Gfx.text(ctx, tr, rest, x + tr.getWidth(sung) * sc, y + 12, sc, (ra << 24) | ls.textColor, ls.shadow);
        cursor += h + 6;
    }

    // ---------- Stream Mode ----------
    private void streamPage(DrawContext ctx, TextRenderer tr) {
        switch (section) {
            case 0 -> {
                title(ctx, tr, "Stream Mode");
                ss.enabled = toggle(ctx, tr, "Stream Mode", ss.enabled);
                ss.hideAll = toggle(ctx, tr, "Hide all overlays (quick hide)", ss.hideAll);
                label(ctx, tr, "Stream presets");
                int bw = (RW - 4) / 2;
                for (int i = 0; i < StreamSettings.PRESETS.length; i++) {
                    int x = RX + (i % 2) * (bw + 4), y = cursor + (i / 2) * 22;
                    if (button(ctx, tr, StreamSettings.PRESETS[i], x, y, bw, 18, false)) {
                        ss.applyPreset(i);
                        flash("Applied " + StreamSettings.PRESETS[i] + " preset");
                    }
                }
                cursor += 48;
                info(ctx, tr, "While Stream Mode is on, the player, follow alerts and lyrics use the visibility, opacity, size and lyrics position set on these pages, so you can switch between your normal setup and your stream setup in one click. The TikFinity connection is not affected.", DIM);
            }
            case 1 -> {
                title(ctx, tr, "Spotify player (stream)");
                ss.showPlayer = toggle(ctx, tr, "Show the player", ss.showPlayer);
                ss.playerAlpha = slider(ctx, tr, "Background opacity", ss.playerAlpha, Settings.MIN_ALPHA, Settings.MAX_ALPHA, pct(ss.playerAlpha));
                ss.playerScale = slider(ctx, tr, "Size", ss.playerScale, Settings.MIN_SCALE, Settings.MAX_SCALE, pct(ss.playerScale));
            }
            case 2 -> {
                title(ctx, tr, "Follow alerts (stream)");
                ss.showAlerts = toggle(ctx, tr, "Show follow alerts", ss.showAlerts);
                ss.alertOpacity = slider(ctx, tr, "Background opacity", ss.alertOpacity, 0f, 1f, pct(ss.alertOpacity));
                ss.alertScale = slider(ctx, tr, "Size", ss.alertScale, FollowSettings.MIN_SCALE, FollowSettings.MAX_SCALE, pct(ss.alertScale));
            }
            default -> {
                title(ctx, tr, "Lyrics (stream)");
                ss.showLyrics = toggle(ctx, tr, "Show lyrics", ss.showLyrics);
                ss.lyricsOpacity = slider(ctx, tr, "Opacity", ss.lyricsOpacity, 0.1f, 1f, pct(ss.lyricsOpacity));
                ss.lyricsSize = slider(ctx, tr, "Text size", ss.lyricsSize, 1f, 10f, String.format("%.1f", ss.lyricsSize));
                ss.lyricsDistance = slider(ctx, tr, "Distance", ss.lyricsDistance, 2f, 20f, String.format("%.1f", ss.lyricsDistance));
                ss.lyricsHeight = slider(ctx, tr, "Height", ss.lyricsHeight, -4f, 8f, String.format("%.1f", ss.lyricsHeight));
                ss.lyricsHPos = slider(ctx, tr, "Horizontal position", ss.lyricsHPos, -60f, 60f, Math.round(ss.lyricsHPos) + "°");
                ss.lyricsVPos = slider(ctx, tr, "Vertical position", ss.lyricsVPos, -30f, 45f, Math.round(ss.lyricsVPos) + "°");
                ls.previewInWorld = toggle(ctx, tr, "Preview in world while this menu is open", ls.previewInWorld);
            }
        }
    }

    // =====================================================================================
    // Rows (panel coordinates; cursor moves down)
    // =====================================================================================
    private void title(DrawContext ctx, TextRenderer tr, String s) {
        Gfx.text(ctx, tr, Text.literal(s).formatted(Formatting.BOLD), RX, cursor + 2, 1.05f, TXT);
        ctx.fill(RX, cursor + 15, RX + RW, cursor + 16, 0x33A855F7);
        cursor += 22;
    }

    private void label(DrawContext ctx, TextRenderer tr, String s) {
        Gfx.text(ctx, tr, s, RX, cursor + 2, 0.8f, SUB);
        cursor += 13;
    }

    private void info(DrawContext ctx, TextRenderer tr, String s, int color) {
        List<String> lines = Gfx.wrap(tr, s, RW, 0.75f);
        for (String l : lines) {
            Gfx.text(ctx, tr, l, RX, cursor + 2, 0.75f, color);
            cursor += 9;
        }
        cursor += 6;
    }

    private boolean toggle(DrawContext ctx, TextRenderer tr, String label, boolean on) {
        int y = cursor;
        Gfx.text(ctx, tr, label, RX, y + 6, 0.85f, TXT);
        boolean flip = pill(ctx, RX + RW - 32, y + 3, on) || click(RX, y, RW - 36, 20);
        cursor += 20;
        return flip != on;
    }

    /** ON/OFF switch; returns true when clicked. */
    private boolean pill(DrawContext ctx, int x, int y, boolean on) {
        Gfx.roundRect(ctx, x, y, 32, 14, 7, on ? 0xFF22C55E : 0x40FFFFFF);
        Gfx.roundRect(ctx, on ? x + 20 : x + 2, y + 2, 10, 10, 5, TXT);
        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        Gfx.text(ctx, tr, on ? "ON" : "OFF", on ? x + 4 : x + 14, y + 4, 0.6f, on ? 0xFF0B3B1E : 0xFFDDDDDD);
        return click(x, y, 32, 14);
    }

    private float slider(DrawContext ctx, TextRenderer tr, String label, float v, float min, float max, String value) {
        int id = (page.ordinal() * 7919) ^ label.hashCode();
        int y = cursor;
        Gfx.text(ctx, tr, label, RX, y + 6, 0.85f, TXT);
        int bw = 112, bx = RX + RW - bw - 40, by = y + 8;
        Gfx.text(ctx, tr, value, RX + RW - Gfx.width(tr, value, 0.8f), y + 6, 0.8f, SUB);
        if (click(bx - 4, y + 2, bw + 8, 16)) activeSlider = id;
        if (activeSlider == id && down) v = min + Gfx.clamp((lmx - bx) / bw, 0f, 1f) * (max - min);
        float t = Gfx.clamp((v - min) / (max - min), 0f, 1f);
        Gfx.roundRect(ctx, bx, by, bw, 5, 2, 0x30FFFFFF);
        int fw = Math.round(bw * t);
        if (fw > 0) Gfx.roundRect(ctx, bx, by, Math.max(fw, 3), 5, 2, ACC);
        Gfx.roundRect(ctx, bx + fw - 4, by - 3, 8, 11, 4, activeSlider == id ? ACC_HI : TXT);
        cursor += 20;
        return v;
    }

    private int dropdown(DrawContext ctx, TextRenderer tr, String label, String[] options, int sel) {
        int id = (page.ordinal() * 104729) ^ label.hashCode();
        if (ddResultId == id) { sel = ddResult; ddResultId = 0; }
        int y = cursor, bw = 130, bx = RX + RW - bw;
        Gfx.text(ctx, tr, label, RX, y + 6, 0.85f, TXT);
        boolean open = ddId == id;
        Gfx.roundRect(ctx, bx, y + 2, bw, 16, 6, open || hover(bx, y + 2, bw, 16) ? 0x40FFFFFF : 0x26FFFFFF);
        Gfx.outline(ctx, bx, y + 2, bw, 16, 6, 0x44A855F7);
        Gfx.text(ctx, tr, Gfx.fit(tr, options[Math.max(0, Math.min(options.length - 1, sel))], bw - 22, 0.8f, false), bx + 7, y + 7, 0.8f, TXT);
        Gfx.chevron(ctx, bx + bw - 10, y + 10, open, SUB);
        if (click(bx, y + 2, bw, 16)) {
            ddId = id;
            ddOptions = options;
            ddSel = sel;
            ddX = bx;
            ddW = bw;
            float listH = options.length * 14f;
            ddY = (y + 19 + listH > PH - 6) ? y + 1 - listH : y + 19;
        }
        cursor += 20;
        return sel;
    }

    private void drawDropdown(DrawContext ctx, TextRenderer tr) {
        int h = ddOptions.length * 14;
        Gfx.roundRect(ctx, Math.round(ddX), Math.round(ddY), Math.round(ddW), h + 2, 6, 0xF8180F26);
        Gfx.outline(ctx, Math.round(ddX), Math.round(ddY), Math.round(ddW), h + 2, 6, ACC);
        for (int i = 0; i < ddOptions.length; i++) {
            float y = ddY + 1 + i * 14;
            boolean hv = Gfx.in(lmx, lmy, ddX, y, ddW, 14);
            if (hv || i == ddSel) Gfx.roundRect(ctx, Math.round(ddX) + 2, Math.round(y), Math.round(ddW) - 4, 14, 5, i == ddSel ? 0x66A855F7 : 0x26FFFFFF);
            Gfx.text(ctx, tr, ddOptions[i], ddX + 8, y + 4, 0.8f, TXT);
        }
    }

    /** Swatch + edit button; the edit button opens hue / saturation / brightness bars under the row. */
    private int colorRow(DrawContext ctx, TextRenderer tr, String label, int rgb) {
        int id = (page.ordinal() * 15485863) ^ label.hashCode();
        int y = cursor;
        Gfx.text(ctx, tr, label, RX, y + 6, 0.85f, TXT);
        String hex = String.format("#%06X", rgb & 0xFFFFFF);
        Gfx.text(ctx, tr, hex, RX + RW - 66 - Gfx.width(tr, hex, 0.75f), y + 7, 0.75f, DIM);
        Gfx.roundRect(ctx, RX + RW - 58, y + 3, 24, 14, 4, 0xFF000000 | rgb);
        Gfx.outline(ctx, RX + RW - 58, y + 3, 24, 14, 4, 0x66FFFFFF);
        boolean open = colorEdit == id;
        Gfx.roundRect(ctx, RX + RW - 30, y + 3, 30, 14, 4, open ? ACC : (hover(RX + RW - 30, y + 3, 30, 14) ? 0x40FFFFFF : 0x26FFFFFF));
        Gfx.textCentered(ctx, tr, open ? "Done" : "Edit", RX + RW - 15, y + 7, 0.7f, open ? INK : TXT);
        if (click(RX + RW - 58, y + 3, 58, 14)) {
            if (open) colorEdit = 0;
            else {
                colorEdit = id;
                Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, hsb);
            }
        }
        cursor += 20;
        if (colorEdit != id) return rgb;

        float[] before = hsb.clone();
        for (int k = 0; k < 3; k++) {
            int by = cursor + 2, bx = RX + 60, bw = RW - 60;
            Gfx.text(ctx, tr, k == 0 ? "Hue" : (k == 1 ? "Saturation" : "Brightness"), RX + 4, by, 0.7f, SUB);
            int sid = id * 31 + k + 1;
            if (click(bx, by - 2, bw, 11)) activeSlider = sid;
            if (activeSlider == sid && down) hsb[k] = Gfx.clamp((lmx - bx) / bw, 0f, 1f);
            for (int i = 0; i < bw; i += 2) {
                float f = i / (float) (bw - 1);
                int c = switch (k) {
                    case 0 -> Color.HSBtoRGB(f, 1f, 1f);
                    case 1 -> Color.HSBtoRGB(hsb[0], f, Math.max(0.35f, hsb[2]));
                    default -> Color.HSBtoRGB(hsb[0], Math.max(0.15f, hsb[1]), f);
                };
                ctx.fill(bx + i, by, bx + i + 2, by + 7, 0xFF000000 | (c & 0xFFFFFF));
            }
            int kx = bx + Math.round(hsb[k] * (bw - 1));
            Gfx.roundRect(ctx, kx - 2, by - 2, 5, 11, 2, TXT);
            cursor += 13;
        }
        cursor += 4;
        boolean changed = before[0] != hsb[0] || before[1] != hsb[1] || before[2] != hsb[2];
        return changed ? Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF : rgb;
    }

    private boolean wideButton(DrawContext ctx, TextRenderer tr, String label, boolean primary) {
        boolean c = button(ctx, tr, label, RX, cursor + 1, RW, 18, primary);
        cursor += 24;
        return c;
    }

    private boolean button(DrawContext ctx, TextRenderer tr, String label, int x, int y, int w, int h, boolean primary) {
        boolean hv = hover(x, y, w, h);
        Gfx.roundRect(ctx, x, y, w, h, h / 2, primary ? (hv ? ACC_HI : ACC) : (hv ? 0x44FFFFFF : 0x24FFFFFF));
        if (!primary) Gfx.outline(ctx, x, y, w, h, h / 2, 0x33A855F7);
        Gfx.textCentered(ctx, tr, Gfx.fit(tr, label, w - 10, 0.85f, false).getString(), x + w / 2f, y + (h - 7) / 2f, 0.85f, primary ? INK : TXT);
        return click(x, y, w, h);
    }

    private void closeButton(DrawContext ctx, TextRenderer tr) {
        boolean hx = hover(PW - 28, 9, 18, 18);
        Gfx.roundRect(ctx, PW - 28, 9, 18, 18, 6, hx ? 0x44FFFFFF : 0x22FFFFFF);
        Gfx.textCentered(ctx, tr, "x", PW - 19, 13, 1.1f, hx ? ACC_HI : SUB);
        if (click(PW - 28, 9, 18, 18)) closing = true;
    }

    private void drawFlash(DrawContext ctx, TextRenderer tr, int y) {
        long since = System.currentTimeMillis() - msgAt;
        if (msg == null || since > 2200) return;
        float a = since > 1700 ? 1f - (since - 1700) / 500f : 1f;
        Gfx.textCentered(ctx, tr, msg, page == Page.HOME ? PW / 2f : CX + CW / 2f, y, 0.75f, FollowAlert.fa(0xC084FC, a));
    }

    private static void centered(DrawContext ctx, TextRenderer tr, Text t, float cx, float y, float sc, int color) {
        Gfx.text(ctx, tr, t, cx - tr.getWidth(t) * sc / 2f, y, sc, color);
    }

    private static String pct(float v) {
        return Math.round(v * 100) + "%";
    }

    // ---------- input helpers (panel coordinates) ----------
    private boolean inClip() {
        return !clipOn || Gfx.in(lmx, lmy, CX, CY, CW, CH);
    }

    private boolean hover(float x, float y, float w, float h) {
        return !closing && ddId == 0 && inClip() && Gfx.in(lmx, lmy, x, y, w, h);
    }

    private boolean click(float x, float y, float w, float h) {
        return pressedPanel && ddId == 0 && inClip() && Gfx.in(lmx, lmy, x, y, w, h);
    }

    // ---------- icons ----------
    static final String[] NOTE = {
            "......OOOOO",
            "....OOOOOOO",
            "..OOOOOOO.O",
            "..OOOOO...O",
            "..OO......O",
            "..O.......O",
            "..O.......O",
            "..O.....OOO",
            "..O....OOOO",
            "OOO....OOOO",
            "OOOO....OO.",
            "OOOO.......",
            ".OO........"};

    private static void spotifyIcon(DrawContext ctx, int x, int y) {
        Gfx.roundRect(ctx, x, y, 28, 28, 14, 0xFF1DB954);
        int[][] bars = {{5, 9, 18}, {7, 14, 14}, {9, 19, 10}};   // x offset, y offset, width
        for (int[] b : bars) {
            for (int k = 0; k < b[2]; k++) {
                float u = (k - b[2] / 2f) / (b[2] / 2f);
                int dy = Math.round(u * u * 2f);
                ctx.fill(x + b[0] + k, y + b[1] + dy, x + b[0] + k + 1, y + b[1] + dy + 2, 0xFF0B3B1E);
            }
        }
    }
}
