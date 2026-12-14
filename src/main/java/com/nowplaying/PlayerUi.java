package com.nowplaying;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;

import java.util.List;
import java.util.Objects;

/** The main card and the expandable queue/search panel: layout, drawing and hit-testing. */
public class PlayerUi {
    public static final int W = 300, H = 96;      // card size (in card pixels, scaled as a whole)
    public static final int PW = 300, PH = 226;   // dropdown panel size
    public static final int GAP = 6, ROWH = 36;

    public static final int H_NONE = 0, H_CARD = 1, H_PREV = 2, H_PLAY = 3, H_NEXT = 4, H_ARROW = 5, H_GEAR = 6,
            H_RESIZE = 7, H_TAB_Q = 8, H_TAB_S = 9, H_SHUFFLE = 10, H_REPEAT = 11, H_FIELD = 12, H_ROW = 13, H_PANEL = 14;

    private static final int GREY = 0xFFB8B8B8, DIM = 0xFF7C7C80, WHITE = 0xFFFFFFFF, RED = 0xFFFF8F8F, INK = 0xFF0E0E10;

    final SpotifyService sp;
    final Settings st;
    final ArtCache art;

    public boolean expanded = false;
    public int tab = 0;                       // 0 = queue, 1 = search
    public int queueScroll = 0, searchScroll = 0;
    public String searchText = "";
    public boolean searchFocused = false;
    public float anim = 0f;

    // layout in screen pixels
    public float px, py, s;
    private boolean above;
    private float qx, qy;                     // final panel origin, card-local
    // animated panel geometry, card-local
    private float ox, oy, curH;
    private int fullVis, vis;
    private int fullTop;
    public int hitRow = -1;

    private boolean interactive = false;
    private long lastNanos = 0;
    private String lastTrackUri = null;

    public PlayerUi(SpotifyService sp, Settings st, ArtCache art) {
        this.sp = sp;
        this.st = st;
        this.art = art;
    }

    public List<Track> currentList() {
        return tab == 0 ? sp.queue : sp.results;
    }

    public int currentScroll() {
        return tab == 0 ? queueScroll : searchScroll;
    }

    public void scrollBy(int d) {
        int max = Math.max(0, currentList().size() - Math.max(1, fullVis));
        if (tab == 0) queueScroll = Math.max(0, Math.min(max, queueScroll + d));
        else searchScroll = Math.max(0, Math.min(max, searchScroll + d));
    }

    // ---------- layout ----------
    public void layout(MinecraftClient mc) {
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();
        float sc = Gfx.clamp(st.scaleNow(), Settings.MIN_SCALE, Settings.MAX_SCALE);
        // in its default spot the card stays in the left half of the screen so the crosshair is clear
        if (!st.customPos) sc = Math.min(sc, (sw / 2f - 8f - 12f) / W);
        sc = Math.max(0.35f, Math.min(sc, Math.min((sw - 4f) / W, (sh - 4f) / H)));
        s = sc;
        float cw = W * s, ch = H * s;
        if (st.customPos) { px = st.posX; py = st.posY; }
        else { px = 8; py = (sh - ch) / 2f; }
        px = Math.round(Gfx.clamp(px, 0, Math.max(0, sw - cw)));
        py = Math.round(Gfx.clamp(py, 0, Math.max(0, sh - ch)));

        // where the dropdown goes: below, else above, else to the side
        above = false;
        if (py + (H + GAP + PH) * s <= sh - 2) {
            qx = 0; qy = H + GAP;
        } else if (py - (PH + GAP) * s >= 2) {
            qx = 0; qy = -(PH + GAP); above = true;
        } else {
            qx = (px + (W + GAP + PW) * s <= sw - 2) ? W + GAP : -(PW + GAP);
            qy = 0;
            float top = py + qy * s;
            if (top + PH * s > sh - 2) qy = (sh - 2 - PH * s - py) / s;
            if (py + qy * s < 2) qy = (2 - py) / s;
        }
    }

    private void tickAnim() {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        float target = (expanded && interactive) ? 1f : 0f;
        anim += (target - anim) * Math.min(1f, dt * 14f);
        if (Math.abs(target - anim) < 0.004f) anim = target;
    }

    private void panelGeom() {
        float a = anim * anim * (3f - 2f * anim);
        curH = PH * a;
        ox = qx;
        oy = above ? qy + PH - curH : qy;
        fullTop = tab == 0 ? 34 : 58;
        fullVis = Math.max(1, (int) Math.floor((PH - fullTop - 8f) / ROWH));
        vis = Math.max(0, Math.min(fullVis, (int) Math.floor((curH - fullTop - 8f) / ROWH)));
        scrollBy(0);
    }

    // ---------- hit testing (mx,my in screen pixels) ----------
    public int hit(float mx, float my) {
        float lx = (mx - px) / s, ly = (my - py) / s;
        hitRow = -1;
        if (anim > 0.05f && Gfx.in(lx, ly, ox, oy, PW, curH)) {
            if (anim < 0.7f) return H_PANEL;
            float rx = lx - ox, ry = ly - oy;
            if (Gfx.in(rx, ry, 10, 8, 50, 18)) return H_TAB_Q;
            if (Gfx.in(rx, ry, 64, 8, 54, 18)) return H_TAB_S;
            if (Gfx.in(rx, ry, 166, 8, 44, 18)) return H_SHUFFLE;
            if (Gfx.in(rx, ry, 216, 8, 74, 18)) return H_REPEAT;
            if (tab == 1 && Gfx.in(rx, ry, 10, 34, PW - 20, 18)) return H_FIELD;
            List<Track> list = currentList();
            for (int i = 0; i < vis; i++) {
                if (currentScroll() + i >= list.size()) break;
                if (Gfx.in(rx, ry, 10, fullTop + i * ROWH, PW - 28, ROWH - 2)) { hitRow = i; return H_ROW; }
            }
            return H_PANEL;
        }
        if (!Gfx.in(lx, ly, 0, 0, W, H)) return H_NONE;
        if (st.editMode && !st.locked && Gfx.in(lx, ly, W - 14, H - 14, 14, 14)) return H_RESIZE;
        if (Gfx.in(lx, ly, 272, 8, 16, 16)) return H_GEAR;
        if (Gfx.in(lx, ly, 266, 66, 16, 16)) return H_ARROW;
        if (Gfx.in(lx, ly, 144, 64, 24, 24)) return H_PREV;
        if (Gfx.in(lx, ly, 178, 62, 28, 28)) return H_PLAY;
        if (Gfx.in(lx, ly, 216, 64, 24, 24)) return H_NEXT;
        return H_CARD;
    }

    /** Screen position and width of the search text box, for the real text field widget. */
    public float fieldX() { return px + (ox + 18) * s; }
    public float fieldY() { return py + (oy + 34) * s; }
    public float fieldW() { return (PW - 36) * s; }
    public float fieldH() { return 18 * s; }
    public boolean searchVisible() { return expanded && interactive && tab == 1 && anim > 0.95f && st.visibleNow(); }

    // ---------- drawing ----------
    public void render(DrawContext ctx, MinecraftClient mc, float mx, float my, boolean interactive) {
        if (!st.visibleNow() || mc.textRenderer == null) return;
        this.interactive = interactive;
        layout(mc);
        tickAnim();
        panelGeom();
        if (interactive && expanded) maintainLists();
        TextRenderer tr = mc.textRenderer;
        float lx = interactive ? (mx - px) / s : -9999f;
        float ly = interactive ? (my - py) / s : -9999f;

        Matrix3x2fStack m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(px, py);
        m.scale(s, s);
        drawCard(ctx, tr, lx, ly);
        if (anim > 0.003f) drawPanel(ctx, tr, lx, ly);
        drawToast(ctx, tr);
        m.popMatrix();
    }

    private void maintainLists() {
        if (tab == 0) {
            if (!Objects.equals(lastTrackUri, sp.trackUri)) {
                lastTrackUri = sp.trackUri;
                sp.refreshQueue(true);
            } else {
                sp.refreshQueue(false);
            }
        }
    }

    public void onExpand() {
        sp.refreshQueue(true);
    }

    private static String fmt(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    private int bg() {
        return Gfx.col(Math.round(st.alphaNow() * 255f), 0x0E0E10);
    }

    /** Background and edge for the chosen style: Glass, Minimal or Neon. */
    private void frame(DrawContext ctx, int x, int y, int w, int h, int r) {
        if (st.style == 1) r = Math.min(r, 6);
        if (st.style == 2) {
            for (int i = 4; i >= 1; i--) Gfx.roundRect(ctx, x - i, y - i, w + 2 * i, h + 2 * i, r + i, Gfx.col(10 + (4 - i) * 8, st.accent));
        }
        Gfx.roundRect(ctx, x, y, w, h, r, bg());
        if (st.style == 0) Gfx.outline(ctx, x, y, w, h, r, Gfx.col(46, 0xFFFFFF));
        else if (st.style == 1) ctx.fill(x, y + 10, x + 3, y + h - 10, 0xFF000000 | st.accent);
        else Gfx.outline(ctx, x, y, w, h, r, Gfx.col(210, st.accent));
    }

    private void drawCard(DrawContext ctx, TextRenderer tr, float lx, float ly) {
        int acc = 0xFF000000 | st.accent;
        frame(ctx, 0, 0, W, H, 16);

        boolean active = sp.title != null;
        boolean playing = active && sp.playing;

        // album art (optional)
        int tx = st.showArt ? 96 : 16;
        if (st.showArt) {
            Identifier id = art.get(sp.artUrl, 128);
            if (id != null) {
                Gfx.drawArt(ctx, id, 12, 12, 72, 9);
            } else {
                Gfx.roundRect(ctx, 12, 12, 72, 72, 9, Gfx.col(120, 0x2A2A2E));
                Gfx.textCentered(ctx, tr, "♪", 48, 48 - 9 * 2.4f / 2f, 2.4f, active ? acc : DIM);
            }
        }

        // title + artist
        int barW = 288 - tx;
        float avail = barW - (interactive ? 46 : 0);
        String t = active ? sp.title : "Nothing playing";
        String a = active ? sp.artist : sp.status;
        Gfx.text(ctx, tr, Gfx.fit(tr, t, avail, 1.2f, true), tx, 14, 1.2f, WHITE);
        Gfx.text(ctx, tr, Gfx.fit(tr, a == null ? "" : a, avail, 0.95f, false), tx, 30, 0.95f, GREY);

        // progress
        long dur = sp.durationMs, pos = sp.currentProgress();
        float frac = dur > 0 ? Math.min(1f, pos / (float) dur) : 0f;
        Gfx.roundRect(ctx, tx, 48, barW, 4, 2, Gfx.col(70, 0xFFFFFF));
        int pw = Math.round(barW * frac);
        if (pw > 0) Gfx.roundRect(ctx, tx, 48, Math.max(pw, 2), 4, 2, acc);
        if (interactive && dur > 0) Gfx.roundRect(ctx, tx + pw - 3, 47, 6, 6, 3, WHITE);
        Gfx.text(ctx, tr, fmt(pos), tx, 56, 0.8f, GREY);
        String right = fmt(dur);
        Gfx.text(ctx, tr, right, 288 - Gfx.width(tr, right, 0.8f), 56, 0.8f, GREY);

        // transport buttons
        boolean hPrev = Gfx.in(lx, ly, 144, 64, 24, 24), hNext = Gfx.in(lx, ly, 216, 64, 24, 24);
        if (hPrev) Gfx.roundRect(ctx, 144, 64, 24, 24, 12, Gfx.col(45, 0xFFFFFF));
        if (hNext) Gfx.roundRect(ctx, 216, 64, 24, 24, 12, Gfx.col(45, 0xFFFFFF));
        Gfx.iconPrev(ctx, 156, 76, WHITE);
        Gfx.iconNext(ctx, 228, 76, WHITE);
        boolean hPlay = Gfx.in(lx, ly, 178, 62, 28, 28);
        Gfx.roundRect(ctx, 178 - (hPlay ? 1 : 0), 62 - (hPlay ? 1 : 0), 28 + (hPlay ? 2 : 0), 28 + (hPlay ? 2 : 0), 15, acc);
        if (playing) Gfx.iconPause(ctx, 192, 76, INK); else Gfx.iconPlay(ctx, 192, 76, INK);

        if (!interactive) return;

        // dropdown arrow
        boolean hArrow = Gfx.in(lx, ly, 266, 66, 16, 16);
        if (hArrow) Gfx.roundRect(ctx, 266, 66, 16, 16, 8, Gfx.col(45, 0xFFFFFF));
        Gfx.chevron(ctx, 274, 74, expanded, (expanded || hArrow) ? acc : GREY);

        // settings icon (three sliders)
        boolean hGear = Gfx.in(lx, ly, 272, 8, 16, 16);
        int gc = hGear ? acc : GREY;
        ctx.fill(274, 11, 286, 12, gc);
        ctx.fill(274, 15, 286, 16, gc);
        ctx.fill(274, 19, 286, 20, gc);
        ctx.fill(277, 10, 280, 13, gc);
        ctx.fill(282, 14, 285, 17, gc);
        ctx.fill(278, 18, 281, 21, gc);

        // edit-mode handles
        if (st.locked) {
            Gfx.text(ctx, tr, "LOCKED", 242, 10, 0.7f, DIM);
        } else if (st.editMode) {
            ctx.fill(252, 15, 266, 17, GREY);   // move cross
            ctx.fill(258, 9, 260, 23, GREY);
            boolean hRes = Gfx.in(lx, ly, W - 14, H - 14, 14, 14);
            int rc = hRes ? acc : Gfx.col(150, 0xFFFFFF);
            for (int off = 4; off <= 12; off += 4) {
                for (int k = 0; k <= off; k++) ctx.fill(W - 3 - off + k, H - 3 - k, W - 2 - off + k, H - 2 - k, rc);
            }
        }
    }

    private void pill(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h, String label, boolean on, boolean hover, int acc) {
        Gfx.roundRect(ctx, x, y, w, h, h / 2, on ? acc : Gfx.col(hover ? 75 : 40, 0xFFFFFF));
        Gfx.textCentered(ctx, tr, label, x + w / 2f, y + (h - 9 * 0.9f) / 2f + 0.5f, 0.9f, on ? INK : 0xFFD6D6D6);
    }

    private void drawPanel(DrawContext ctx, TextRenderer tr, float lx, float ly) {
        int acc = 0xFF000000 | st.accent;
        int rx = Math.round(ox), ry = Math.round(oy), rh = Math.round(curH);
        if (rh < 4) return;
        frame(ctx, rx, ry, PW, rh, 14);
        if (rh < 40) return;
        float hx = lx - ox, hy = ly - oy;

        pill(ctx, tr, rx + 10, ry + 8, 50, 18, "Queue", tab == 0, Gfx.in(hx, hy, 10, 8, 50, 18), acc);
        pill(ctx, tr, rx + 64, ry + 8, 54, 18, "Search", tab == 1, Gfx.in(hx, hy, 64, 8, 54, 18), acc);
        pill(ctx, tr, rx + 166, ry + 8, 44, 18, "Shuffle", sp.shuffle, Gfx.in(hx, hy, 166, 8, 44, 18), acc);
        String rl = sp.repeat.equals("track") ? "Repeat: one" : (sp.repeat.equals("context") ? "Repeat: all" : "Repeat");
        pill(ctx, tr, rx + 216, ry + 8, 74, 18, rl, !sp.repeat.equals("off"), Gfx.in(hx, hy, 216, 8, 74, 18), acc);

        if (tab == 1) {
            Gfx.roundRect(ctx, rx + 10, ry + 34, PW - 20, 18, 9, Gfx.col(55, 0xFFFFFF));
            if (searchFocused) Gfx.outline(ctx, rx + 10, ry + 34, PW - 20, 18, 9, acc);
            if (searchText.isEmpty() && !searchFocused) {
                Gfx.text(ctx, tr, "Search songs on Spotify...", rx + 20, ry + 39, 0.9f, DIM);
            }
        }

        List<Track> list = currentList();
        String msg = null;
        int msgCol = GREY;
        if (tab == 0) {
            if (sp.queueError != null) { msg = sp.queueError; msgCol = RED; }
            else if (!sp.queueLoaded) msg = "Loading queue...";
            else if (list.isEmpty()) msg = "Your queue is empty.";
        } else {
            if (sp.searching) msg = "Searching...";
            else if (sp.searchError != null) { msg = sp.searchError; msgCol = RED; }
            else if (!sp.searched) msg = "Type a song name and press Enter.";
            else if (list.isEmpty()) msg = "No results found.";
        }

        if (msg != null) {
            List<String> lines = Gfx.wrap(tr, msg, PW - 40, 0.9f);
            for (int i = 0; i < lines.size() && i < 5; i++) {
                float y = ry + fullTop + 12 + i * 11;
                if (y + 9 < ry + rh - 4) Gfx.textCentered(ctx, tr, lines.get(i), rx + PW / 2f, y, 0.9f, msgCol);
            }
            return;
        }

        int scroll = currentScroll();
        for (int i = 0; i < vis; i++) {
            int idx = scroll + i;
            if (idx >= list.size()) break;
            Track t = list.get(idx);
            int rowY = ry + fullTop + i * ROWH;
            if (Gfx.in(hx, hy, 10, fullTop + i * ROWH, PW - 28, ROWH - 2)) {
                Gfx.roundRect(ctx, rx + 10, rowY, PW - 28, ROWH - 2, 8, Gfx.col(60, st.accent));
            }
            Identifier aid = art.get(t.artUrl(), 64);
            if (aid != null) Gfx.drawArt(ctx, aid, rx + 14, rowY + 3, 28, 5);
            else Gfx.roundRect(ctx, rx + 14, rowY + 3, 28, 28, 5, Gfx.col(120, 0x2A2A2E));
            Gfx.text(ctx, tr, Gfx.fit(tr, t.name(), 226, 0.95f, true), rx + 48, rowY + 6, 0.95f, WHITE);
            Gfx.text(ctx, tr, Gfx.fit(tr, t.artist(), 226, 0.85f, false), rx + 48, rowY + 19, 0.85f, GREY);
        }

        if (list.size() > fullVis) {
            int trackH = fullVis * ROWH - 2;
            int thumb = Math.max(10, trackH * fullVis / list.size());
            int maxScroll = list.size() - fullVis;
            int ty = ry + fullTop + (maxScroll > 0 ? (trackH - thumb) * scroll / maxScroll : 0);
            if (ty + thumb <= ry + rh - 4) Gfx.roundRect(ctx, rx + PW - 9, ty, 3, thumb, 1, Gfx.col(120, 0xFFFFFF));
        }
    }

    private void drawToast(DrawContext ctx, TextRenderer tr) {
        String n = sp.notice;
        if (n == null || System.currentTimeMillis() > sp.noticeUntil) return;
        List<String> lines = Gfx.wrap(tr, n, W - 24, 0.9f);
        if (lines.size() > 3) lines = lines.subList(0, 3);
        int h = 10 + lines.size() * 11;
        boolean putAbove = py >= (h + 6) * s;
        int y = putAbove ? -(h + 4) : H + 4;
        Gfx.roundRect(ctx, 0, y, W, h, 9, Gfx.col(228, 0x1A0B0B));
        Gfx.outline(ctx, 0, y, W, h, 9, Gfx.col(140, 0xFF6B6B));
        for (int i = 0; i < lines.size(); i++) {
            Gfx.text(ctx, tr, lines.get(i), 12, y + 6 + i * 11, 0.9f, RED);
        }
    }
}
