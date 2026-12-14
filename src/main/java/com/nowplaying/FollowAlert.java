package com.nowplaying;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;

import java.util.Map;
import java.util.Random;

/**
 * "USERNAME / HAS JOINED / CLOUDZZ COMMUNITY" in three designs.
 * The alert never moves; only its opacity animates, and each one lasts exactly 2 seconds including both fades.
 */
public class FollowAlert {
    public static final int W = 300, H = 76;
    static final long TOTAL = 2000, FADE_IN = 220, FADE_OUT = 320;
    public static final String SAMPLE = "cloudzz_fan";

    private final TikFinityClient tik;
    private final FollowSettings fs;
    private final ArtCache art;

    public float px, py, s;
    private TikFinityClient.Follower current = null;
    private long startedAt = 0;
    private long testStart = -1;

    public FollowAlert(TikFinityClient tik, FollowSettings fs, ArtCache art) {
        this.tik = tik;
        this.fs = fs;
        this.art = art;
    }

    /** Opacity at t ms into an alert; 0 before 0 and from TOTAL on. */
    static float alphaAt(long t) {
        if (t < 0 || t >= TOTAL) return 0f;
        float a;
        if (t < FADE_IN) a = t / (float) FADE_IN;
        else if (t > TOTAL - FADE_OUT) a = (TOTAL - t) / (float) FADE_OUT;
        else a = 1f;
        a = Gfx.clamp(a, 0f, 1f);
        return a * a * (3f - 2f * a);
    }

    public void layout(MinecraftClient mc) {
        int sw = mc.getWindow().getScaledWidth(), sh = mc.getWindow().getScaledHeight();
        float sc = Gfx.clamp(fs.scaleNow(), FollowSettings.MIN_SCALE, FollowSettings.MAX_SCALE);
        // leave room for the decorations that stick out of the card
        sc = Math.max(0.3f, Math.min(sc, Math.min((sw - 30f) / W, (sh - 30f) / H)));
        s = sc;
        if (fs.customPos) { px = fs.posX; py = fs.posY; }
        else { px = (sw - W * s) / 2f; py = 34; }
        px = Math.round(Gfx.clamp(px, 0, Math.max(0, sw - W * s)));
        py = Math.round(Gfx.clamp(py, 0, Math.max(0, sh - H * s)));
    }

    /** Normal gameplay: plays real queued followers one after another. */
    public void renderLive(DrawContext ctx, MinecraftClient mc) {
        long now = System.currentTimeMillis();
        if (testing()) {   // a test from the menu plays on the real HUD
            long t = now - testStart;
            layout(mc);
            draw(ctx, mc.textRenderer, fs.design, SAMPLE, null, alphaAt(t), t, px, py, s, 7);
            return;
        }
        if (!fs.visibleNow()) {   // hidden: drop follows instead of piling them up for later
            tik.followers.clear();
            current = null;
            return;
        }
        if (current != null && now - startedAt >= TOTAL) current = null;
        if (current == null) {
            current = tik.followers.poll();
            if (current == null) return;
            startedAt = now;
        }
        TikFinityClient.Follower next = tik.followers.peek();
        if (next != null && fs.showIcon) art.get(next.avatarUrl(), 64);   // start loading the next avatar early
        long t = now - startedAt;
        float a = alphaAt(t);
        if (a <= 0.01f) return;
        layout(mc);
        Identifier av = fs.showIcon ? art.get(current.avatarUrl(), 64) : null;
        draw(ctx, mc.textRenderer, fs.design, current.name(), av, a, t, px, py, s, current.name().hashCode());
    }

    /** Local test only: never touches TikTok or TikFinity. */
    public void playTest() {
        testStart = System.currentTimeMillis();
    }

    public boolean testing() {
        return testStart >= 0 && System.currentTimeMillis() - testStart < TOTAL;
    }

    /** Menu preview at the alert's real position. Plays the test animation when one is running. */
    public void renderPreview(DrawContext ctx, MinecraftClient mc, float mx, float my) {
        layout(mc);
        long now = System.currentTimeMillis();
        long t = now % 4000;
        float a = 1f;
        if (testing()) { t = now - testStart; a = alphaAt(t); }
        if (a > 0.01f) draw(ctx, mc.textRenderer, fs.design, SAMPLE, null, a, t, px, py, s, 7);

        Matrix3x2fStack m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(px, py);
        m.scale(s, s);
        Gfx.outline(ctx, -5, -5, W + 10, H + 10, 16, 0x66FFFFFF);
        float lx = (mx - px) / s, ly = (my - py) / s;
        int hc = Gfx.in(lx, ly, W - 12, H - 12, 18, 18) ? (0xFF000000 | fs.color(FollowSettings.MAIN)) : 0xCCFFFFFF;
        for (int off = 3; off <= 9; off += 3) {
            for (int k = 0; k <= off; k++) ctx.fill(W + 3 - off + k, H + 3 - k, W + 4 - off + k, H + 4 - k, hc);
        }
        m.popMatrix();
    }

    public boolean onHandle(float mx, float my) {
        float lx = (mx - px) / s, ly = (my - py) / s;
        return Gfx.in(lx, ly, W - 12, H - 12, 18, 18);
    }

    public boolean onCard(float mx, float my) {
        float lx = (mx - px) / s, ly = (my - py) / s;
        return Gfx.in(lx, ly, -5, -5, W + 10, H + 10);
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    /** Draws one design at (x, y) with scale sc. Also used for the small previews in the menu. */
    public void draw(DrawContext ctx, TextRenderer tr, int design, String name, Identifier avatar,
                     float a, long t, float x, float y, float sc, int seed) {
        int[] c = fs.colors[Math.max(0, Math.min(FollowSettings.DESIGNS - 1, design))];
        Matrix3x2fStack m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(x, y);
        m.scale(sc, sc);
        switch (design) {
            case 1 -> minimal(ctx, tr, c, name, avatar, a, t, seed);
            case 2 -> nether(ctx, tr, c, name, avatar, a, t, seed);
            default -> cloudzz(ctx, tr, c, name, avatar, a, t);
        }
        m.popMatrix();
    }

    // ---------- Design 1: Cloudzz Purple ----------
    private static final int[][] SQUARES = {   // x, y, size: floating pixel squares around the corners
            {-12, -4, 4}, {-5, -11, 3}, {9, -8, 3}, {-16, 9, 3}, {22, -6, 2},
            {W - 54, -7, 3}, {W + 3, -7, 4}, {W + 9, 7, 3}, {W - 8, -13, 2}, {W + 5, 20, 2},
            {-13, H - 10, 4}, {-7, H + 2, 3}, {11, H + 4, 2},
            {W + 3, H - 15, 3}, {W + 9, H - 3, 4}, {W - 22, H + 4, 3}, {W - 7, H + 9, 2}};

    private static final String[] CROWN = {
            "O......OO......O",
            "OO....OFFO....OO",
            "OFO..OFFFFO..OFO",
            "OFFOOFFHHFFOOFFO",
            "OFFFFFFHHFFFFFFO",
            "OFFFFFFFFFFFFFFO",
            "OLLLLLLLLLLLLLLO",
            "ODDDDDDDDDDDDDDO",
            "OOOOOOOOOOOOOOOO"};

    static final String[] PERSON = {
            "....OOOOOO....",
            "...OFFFFFFO...",
            "..OFFHFFFFFO..",
            "..OFFFFFFFFO..",
            "..OFFFFFFFFO..",
            "...OFFFFFFO...",
            "....OOOOOO....",
            "..............",
            "...OOOOOOOO...",
            "..OFFFFFFFFO..",
            ".OFHFFFFFFFFO.",
            "OFFFFFFFFFFFFO",
            "OFFFFFFFFFFFFO",
            "OOOOOOOOOOOOOO"};

    private void cloudzz(DrawContext ctx, TextRenderer tr, int[] c, String name, Identifier av, float a, long t) {
        int main = c[0], sec = c[1], border = c[2], glowC = c[3], text = c[4];
        float g = fs.glow;

        for (int i = 0; i < SQUARES.length; i++) {
            int[] q = SQUARES[i];
            float tw = 0.55f + 0.45f * (float) Math.sin(t / 320.0 + i * 1.3);
            ctx.fill(q[0], q[1], q[0] + q[2], q[1] + q[2], fa(i % 2 == 0 ? main : sec, tw * a * (0.4f + 0.6f * g)));
        }
        glow(ctx, 0, 0, W, H, 12, glowC, g * a);
        Gfx.roundRect(ctx, 0, 0, W, H, 12, fa(0x0A0612, fs.opacityNow() * a));

        // clouds (inside the card, behind the text)
        cloud(ctx, 3, H - 24, 62, 22, fa(sec, 0.55f * a));
        cloud(ctx, W - 66, H - 22, 63, 20, fa(sec, 0.45f * a));
        cloud(ctx, W - 122, 18, 52, 14, fa(sec, 0.18f * a));
        cloud(ctx, 74, 32, 46, 12, fa(sec, 0.14f * a));

        Gfx.outline(ctx, 0, 0, W, H, 12, fa(border, (0.55f + 0.45f * g) * a));
        Gfx.outline(ctx, 1, 1, W - 2, H - 2, 11, fa(border, 0.35f * g * a));

        float cx, avail;
        if (fs.showIcon) {
            icon(ctx, av, 14, (H - 32) / 2, 32, main, a, true);
            ctx.fill(57, 15, 58, H - 15, fa(border, 0.45f * a));
            cx = (58 + W) / 2f;
            avail = W - 58 - 24;
        } else {
            cx = W / 2f;
            avail = W - 48;
        }
        int deep = mix(sec, 0x000000, 0.45f);
        label(ctx, tr, name, true, cx, 14, 2.0f, 1.1f, avail, fa(text, a), fa(deep, 0.95f * a), 1f, true);
        float hw = label(ctx, tr, "HAS JOINED", false, cx, 36, 0.85f, 0.85f, avail, fa(mix(text, 0x9CA3AF, 0.3f), a), 0, 0, true);
        int ly = 39, dl = Math.round(cx - hw / 2f), dr = Math.round(cx + hw / 2f);
        ctx.fill(dl - 28, ly, dl - 7, ly + 1, fa(main, 0.9f * a));
        ctx.fill(dr + 7, ly, dr + 28, ly + 1, fa(main, 0.9f * a));
        label(ctx, tr, "CLOUDZZ COMMUNITY", true, cx, 48, 1.65f, 1.0f, avail, fa(main, a), fa(deep, a), 1f, true);

        Gfx.bitmap(ctx, CROWN, W - 46, -11, 2, Map.of(
                'O', fa(mix(main, 0xFFFFFF, 0.55f), a), 'F', fa(main, a), 'H', fa(0xFFFFFF, 0.9f * a),
                'L', fa(mix(main, 0xFFFFFF, 0.3f), a), 'D', fa(mix(main, 0x000000, 0.35f), a)));

        int[][] sparks = {{-8, 34, 4}, {22, 11, 2}, {46, 62, 2}, {W - 14, 46, 3}, {W - 9, 24, 2}};
        for (int i = 0; i < sparks.length; i++) {
            float tw = 0.5f + 0.5f * (float) Math.sin(t / 260.0 + i * 2.1);
            sparkle(ctx, sparks[i][0], sparks[i][1], sparks[i][2], fa(mix(main, 0xFFFFFF, 0.25f), tw * a));
        }
    }

    // ---------- Design 2: Dark Minimal ----------
    private void minimal(DrawContext ctx, TextRenderer tr, int[] c, String name, Identifier av, float a, long t, int seed) {
        int main = c[0], sec = c[1], border = c[2], glowC = c[3], text = c[4];
        float g = fs.glow;

        glow(ctx, 0, 0, W, H, 6, glowC, 0.45f * g * a);
        Gfx.roundRect(ctx, 0, 0, W, H, 6, fa(0x0C0C10, fs.opacityNow() * a));
        ctx.fill(6, 1, W - 6, 2, fa(0xFFFFFF, 0.06f * a));   // top sheen
        Gfx.outline(ctx, 0, 0, W, H, 6, fa(border, (0.5f + 0.5f * g) * a));
        ctx.fill(0, 14, 3, H - 14, fa(main, a));              // accent bar

        Random r = new Random(seed * 17L + 3);
        for (int i = 0; i < 6; i++) {
            float x = W * 0.55f + r.nextFloat() * (W * 0.42f);
            float life = ((t * (0.01f + r.nextFloat() * 0.01f) + r.nextFloat() * H) % (H - 8)) / (H - 8);
            ctx.fill(Math.round(x), Math.round(H - 5 - life * (H - 10)), Math.round(x) + 1, Math.round(H - 4 - life * (H - 10)),
                    fa(i % 2 == 0 ? main : sec, 0.5f * (1 - life) * a));
        }

        float tx = 20;
        if (fs.showIcon) {
            icon(ctx, av, 18, (H - 36) / 2, 36, main, a, true);
            tx = 68;
        }
        float avail = W - tx - 34;
        label(ctx, tr, name, true, tx, 17, 1.6f, 1.0f, avail, fa(text, a), 0, 0, false);
        ctx.fill(Math.round(tx), 39, Math.round(tx) + 22, 40, fa(main, a));
        float w1 = label(ctx, tr, "HAS JOINED", false, tx, 47, 0.85f, 0.85f, avail, fa(0xA1A1AA, a), 0, 0, false);
        label(ctx, tr, "CLOUDZZ COMMUNITY", true, tx + w1 + 4, 47, 0.85f, 0.6f, avail - w1 - 4, fa(main, a), 0, 0, false);

        diamond(ctx, W - 16, 15, 3, fa(main, a));
        ctx.fill(W - 25, 14, W - 23, 16, fa(sec, 0.9f * a));
        ctx.fill(W - 31, 14, W - 29, 16, fa(sec, 0.6f * a));
    }

    // ---------- Design 3: Nether ----------
    private void nether(DrawContext ctx, TextRenderer tr, int[] c, String name, Identifier av, float a, long t, int seed) {
        int main = c[0], sec = c[1], border = c[2], glowC = c[3], text = c[4];
        float g = fs.glow;

        glow(ctx, 0, 0, W, H, 3, glowC, 0.7f * g * a);
        Gfx.roundRect(ctx, 0, 0, W, H, 3, fa(0x1A0507, fs.opacityNow() * a));
        Random tex = new Random(1337);   // netherrack texture
        for (int y = 3; y < H - 3; y += 6) {
            for (int x = 3; x < W - 3; x += 6) {
                float v = tex.nextFloat();
                if (v < 0.35f) ctx.fill(x, y, Math.min(x + 6, W - 3), Math.min(y + 6, H - 3),
                        fa(v < 0.17f ? 0x4A0C10 : 0x000000, (v < 0.17f ? 0.55f : 0.35f) * fs.opacityNow() * a));
            }
        }

        int b = fa(border, a);
        ctx.fill(0, 0, W, 3, b);
        ctx.fill(0, H - 3, W, H, b);
        ctx.fill(0, 0, 3, H, b);
        ctx.fill(W - 3, 0, W, H, b);
        int in = fa(sec, (0.5f + 0.5f * g) * a);
        ctx.fill(3, 3, W - 3, 4, in);
        ctx.fill(3, H - 4, W - 3, H - 3, in);
        ctx.fill(3, 3, 4, H - 3, in);
        ctx.fill(W - 4, 3, W - 3, H - 3, in);
        int[][] corners = {{-3, -3}, {W - 7, -3}, {-3, H - 7}, {W - 7, H - 7}};
        for (int[] k : corners) {   // obsidian corner blocks
            ctx.fill(k[0], k[1], k[0] + 10, k[1] + 10, fa(0x140A1F, a));
            ctx.fill(k[0] + 2, k[1] + 2, k[0] + 8, k[1] + 8, fa(sec, 0.9f * a));
            ctx.fill(k[0] + 4, k[1] + 4, k[0] + 6, k[1] + 6, fa(glowC, a));
        }

        float cx, avail;
        if (fs.showIcon) {
            int fx = 13, fy = (H - 38) / 2;
            ctx.fill(fx, fy, fx + 38, fy + 38, fa(0x140A1F, a));          // obsidian frame
            ctx.fill(fx + 3, fy + 3, fx + 35, fy + 35, fa(sec, 0.85f * a));  // portal
            for (int i = 0; i < 4; i++) {
                int yy = fy + 3 + (int) ((t / 40 + i * 8) % 30);
                ctx.fill(fx + 3, yy, fx + 35, yy + 2, fa(mix(sec, 0xFFFFFF, 0.25f), 0.45f * a));
            }
            icon(ctx, av, fx + 3, fy + 3, 32, main, a, false);
            cx = (54 + W) / 2f;
            avail = W - 54 - 24;
        } else {
            cx = W / 2f;
            avail = W - 48;
        }
        label(ctx, tr, name, true, cx, 13, 1.8f, 1.0f, avail, fa(text, a), fa(0x5A0A0A, a), 1.2f, true);
        float hw = label(ctx, tr, "HAS JOINED", false, cx, 35, 0.85f, 0.85f, avail, fa(mix(text, 0xC08A6A, 0.4f), a), 0, 0, true);
        diamond(ctx, Math.round(cx - hw / 2f) - 9, 38, 2, fa(main, a));
        diamond(ctx, Math.round(cx + hw / 2f) + 8, 38, 2, fa(main, a));
        label(ctx, tr, "CLOUDZZ COMMUNITY", true, cx, 47, 1.5f, 1.0f, avail, fa(main, a), fa(0x2A0505, a), 1.2f, true);

        Random r = new Random(seed * 31L + 5);   // embers
        for (int i = 0; i < 16; i++) {
            float x = r.nextFloat() * (W + 8) - 4;
            float sp = 0.012f + r.nextFloat() * 0.02f;
            float off = r.nextFloat() * (H + 18);
            float life = ((t * sp + off) % (H + 18)) / (H + 18);
            float y = H + 2 - life * (H + 18);
            float drift = (float) Math.sin(t / 400.0 + i) * 3;
            float fl = 0.5f + 0.5f * (float) Math.abs(Math.sin(t / 120.0 + i * 1.7));
            int col = i % 3 == 0 ? 0xFFC24A : (i % 3 == 1 ? main : glowC);
            int sz = r.nextFloat() < 0.35f ? 2 : 1;
            int ex = Math.round(x + drift), ey = Math.round(y);
            ctx.fill(ex, ey, ex + sz, ey + sz, fa(col, fl * (1 - life) * 0.9f * a));
        }
    }

    // ---------- shared pieces ----------
    private void icon(DrawContext ctx, Identifier av, int x, int y, int size, int main, float a, boolean ring) {
        if (av != null) {
            Gfx.drawArt(ctx, av, x, y, size, size / 2, fa(0xFFFFFF, a));
            if (ring) Gfx.outline(ctx, x - 1, y - 1, size + 2, size + 2, (size + 2) / 2, fa(main, a));
            return;
        }
        int px = Math.max(1, size / 14), off = (size - 14 * px) / 2;
        Gfx.bitmap(ctx, PERSON, x + off, y + off, px, Map.of(
                'O', fa(mix(main, 0xFFFFFF, 0.55f), a), 'F', fa(main, a), 'H', fa(0xFFFFFF, 0.85f * a)));
    }

    private static void glow(DrawContext ctx, int x, int y, int w, int h, int r, int rgb, float strength) {
        if (strength <= 0.01f) return;
        for (int i = 7; i >= 1; i--) {
            Gfx.roundRect(ctx, x - i, y - i, w + 2 * i, h + 2 * i, r + i, fa(rgb, strength * 0.11f * (8 - i) / 7f));
        }
    }

    /** Pixel cloud drawn one row at a time so translucent parts never overlap. */
    private static void cloud(DrawContext ctx, int x, int y, int w, int h, int color) {
        float[][] bumps = {{0.28f, 0.62f, 0.36f}, {0.55f, 0.42f, 0.50f}, {0.78f, 0.66f, 0.32f}};
        for (int row = 0; row < h; row += 2) {
            float yy = row + 1f;
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            if (yy >= 0.62f * h) { lo = 0.12f * w; hi = 0.9f * w; }
            for (float[] b : bumps) {
                float cy = b[1] * h, rr = b[2] * h, dy = yy - cy;
                if (Math.abs(dy) < rr) {
                    float half = (float) Math.sqrt(rr * rr - dy * dy);
                    lo = Math.min(lo, b[0] * w - half);
                    hi = Math.max(hi, b[0] * w + half);
                }
            }
            if (hi <= lo) continue;
            int x1 = x + (Math.round(lo) & ~1), x2 = x + (Math.round(hi) & ~1);
            if (x2 > x1) ctx.fill(x1, y + row, x2, y + row + 2, color);
        }
    }

    private static void sparkle(DrawContext ctx, int cx, int cy, int r, int color) {
        ctx.fill(cx, cy - r, cx + 1, cy + r + 1, color);
        ctx.fill(cx - r, cy, cx + r + 1, cy + 1, color);
        if (r >= 3) ctx.fill(cx - 1, cy - 1, cx + 2, cy + 2, color);
    }

    private static void diamond(DrawContext ctx, int cx, int cy, int r, int color) {
        for (int i = -r; i <= r; i++) {
            int half = r - Math.abs(i);
            ctx.fill(cx - half, cy + i, cx + half + 1, cy + i + 1, color);
        }
    }

    /**
     * Draws text that shrinks to fit (down to min) and is cut with an ellipsis if still too long.
     * x is the center when center is true, otherwise the left edge. Returns the drawn width.
     */
    private static float label(DrawContext ctx, TextRenderer tr, String s, boolean bold, float x, float y,
                               float max, float min, float avail, int color, int shadow, float off, boolean center) {
        Text t = bold ? Text.literal(s).formatted(Formatting.BOLD) : Text.literal(s);
        int raw = tr.getWidth(t);
        float sc = raw <= 0 ? max : Math.max(min, Math.min(max, avail / raw));
        if (raw * sc > avail) t = Gfx.fit(tr, s, avail, sc, bold);
        float w = tr.getWidth(t) * sc;
        if ((color >>> 24) < 6) return w;   // near-invisible text renders fully opaque in Minecraft, so skip it
        float lx = center ? x - w / 2f : x;
        float yy = y + 9 * (max - sc) / 2f;
        if ((shadow >>> 24) >= 6) Gfx.text(ctx, tr, t, lx + off * sc, yy + off * sc, sc, shadow, false);
        Gfx.text(ctx, tr, t, lx, yy, sc, color, false);
        return w;
    }

    static int fa(int rgb, float alpha) {
        return Gfx.col(Math.round(255 * Gfx.clamp(alpha, 0f, 1f)), rgb);
    }

    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return (r << 16) | (g << 8) | bl;
    }
}
