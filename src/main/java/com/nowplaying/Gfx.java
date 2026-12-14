package com.nowplaying;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Small drawing helpers: rounded rectangles, icons, scaled text. */
public final class Gfx {
    private Gfx() {}

    private static final Map<String, Text> FIT = new HashMap<>();

    public static int col(int alpha, int rgb) {
        return ((alpha & 0xFF) << 24) | (rgb & 0xFFFFFF);
    }

    public static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static boolean in(float px, float py, float x, float y, float w, float h) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }

    // ---------- shapes ----------
    private static int cut(int r, double dy) {
        return (int) Math.round(r - Math.sqrt(Math.max(0, r * r - dy * dy)));
    }

    private static int inset(int i, int h, int r) {
        if (r <= 0) return 0;
        if (i < r) return cut(r, r - i - 0.5);
        if (i >= h - r) return cut(r, i - (h - r) + 0.5);
        return 0;
    }

    public static void roundRect(DrawContext c, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < h; i++) {
            int in = inset(i, h, r);
            c.fill(x + in, y + i, x + w - in, y + i + 1, color);
        }
    }

    /** 1px outline following the rounded shape (draw it on top of roundRect). */
    public static void outline(DrawContext c, int x, int y, int w, int h, int r, int color) {
        if (w <= 2 || h <= 2) return;
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < h; i++) {
            int in = inset(i, h, r);
            if (i == 0 || i == h - 1) {
                c.fill(x + in, y + i, x + w - in, y + i + 1, color);
                continue;
            }
            int neighbor = i < r ? inset(i - 1, h, r) : (i >= h - r ? inset(i + 1, h, r) : in);
            int end = Math.max(in + 1, neighbor);
            c.fill(x + in, y + i, x + end, y + i + 1, color);
            c.fill(x + w - end, y + i, x + w - in, y + i + 1, color);
        }
    }

    /** Album art with rounded corners. The texture is square and mapped onto a size x size area. */
    public static void drawArt(DrawContext c, Identifier id, int x, int y, int size, int r) {
        drawArt(c, id, x, y, size, r, 0xFFFFFFFF);
    }

    /** Same, tinted with an ARGB color (use the alpha to fade the image). */
    public static void drawArt(DrawContext c, Identifier id, int x, int y, int size, int r, int tint) {
        r = Math.max(0, Math.min(r, size / 2));
        c.drawTexture(RenderPipelines.GUI_TEXTURED, id, x, y + r, 0f, (float) r, size, size - 2 * r, size, size - 2 * r, size, size, tint);
        for (int i = 0; i < r; i++) {
            int in = cut(r, r - i - 0.5);
            int w = size - 2 * in;
            if (w <= 0) continue;
            c.drawTexture(RenderPipelines.GUI_TEXTURED, id, x + in, y + i, (float) in, (float) i, w, 1, w, 1, size, size, tint);
            c.drawTexture(RenderPipelines.GUI_TEXTURED, id, x + in, y + size - 1 - i, (float) in, (float) (size - 1 - i), w, 1, w, 1, size, size, tint);
        }
    }

    /** Pixel art from strings; each char maps to an ARGB color (0 or missing = skip). */
    public static void bitmap(DrawContext c, String[] rows, int x, int y, int px, java.util.Map<Character, Integer> colors) {
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            for (int k = 0; k < row.length(); k++) {
                Integer col = colors.get(row.charAt(k));
                if (col == null || (col >>> 24) == 0) continue;
                c.fill(x + k * px, y + r * px, x + (k + 1) * px, y + (r + 1) * px, col);
            }
        }
    }

    // ---------- icons ----------
    public static void triRight(DrawContext c, int x, int cy, int w, int halfH, int color) {
        for (int i = 0; i < w; i++) {
            int h = Math.max(1, Math.round(halfH * (1f - (i + 0.5f) / w)));
            c.fill(x + i, cy - h, x + i + 1, cy + h, color);
        }
    }

    public static void triLeft(DrawContext c, int x, int cy, int w, int halfH, int color) {
        for (int i = 0; i < w; i++) {
            int h = Math.max(1, Math.round(halfH * ((i + 0.5f) / w)));
            c.fill(x + i, cy - h, x + i + 1, cy + h, color);
        }
    }

    public static void iconPrev(DrawContext c, int cx, int cy, int color) {
        c.fill(cx - 5, cy - 5, cx - 3, cy + 5, color);
        triLeft(c, cx - 3, cy, 9, 5, color);
    }

    public static void iconNext(DrawContext c, int cx, int cy, int color) {
        triRight(c, cx - 6, cy, 9, 5, color);
        c.fill(cx + 3, cy - 5, cx + 5, cy + 5, color);
    }

    public static void iconPlay(DrawContext c, int cx, int cy, int color) {
        triRight(c, cx - 4, cy, 10, 6, color);
    }

    public static void iconPause(DrawContext c, int cx, int cy, int color) {
        c.fill(cx - 5, cy - 6, cx - 2, cy + 6, color);
        c.fill(cx + 2, cy - 6, cx + 5, cy + 6, color);
    }

    public static void chevron(DrawContext c, int cx, int cy, boolean up, int color) {
        for (int k = 0; k <= 5; k++) {
            int dy = up ? (3 - k) : (k - 3);
            c.fill(cx - 5 + k, cy + dy, cx - 3 + k, cy + dy + 1, color);
            c.fill(cx + 4 - k, cy + dy, cx + 6 - k, cy + dy + 1, color);
        }
    }

    // ---------- text ----------
    public static void text(DrawContext ctx, TextRenderer tr, Text t, float x, float y, float scale, int color) {
        text(ctx, tr, t, x, y, scale, color, true);
    }

    public static void text(DrawContext ctx, TextRenderer tr, Text t, float x, float y, float scale, int color, boolean shadow) {
        Matrix3x2fStack m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(x, y);
        m.scale(scale, scale);
        ctx.drawText(tr, t, 0, 0, color, shadow);
        m.popMatrix();
    }

    public static void text(DrawContext ctx, TextRenderer tr, String s, float x, float y, float scale, int color) {
        text(ctx, tr, Text.literal(s), x, y, scale, color);
    }

    public static float width(TextRenderer tr, String s, float scale) {
        return tr.getWidth(s) * scale;
    }

    public static void textCentered(DrawContext ctx, TextRenderer tr, String s, float cx, float y, float scale, int color) {
        text(ctx, tr, s, cx - width(tr, s, scale) / 2f, y, scale, color);
    }

    private static Text make(String s, boolean bold) {
        return bold ? Text.literal(s).formatted(Formatting.BOLD) : Text.literal(s);
    }

    /** Text cut with an ellipsis so it fits in maxPx at the given scale. */
    public static Text fit(TextRenderer tr, String s, float maxPx, float scale, boolean bold) {
        if (s == null) s = "";
        String key = s + "|" + bold + "|" + (int) maxPx + "|" + scale;
        Text cached = FIT.get(key);
        if (cached != null) return cached;
        if (FIT.size() > 64) FIT.clear();
        String out = s;
        Text t = make(out, bold);
        if (tr.getWidth(t) * scale > maxPx) {
            while (out.length() > 1) {
                out = out.substring(0, out.length() - 1);
                t = make(out.stripTrailing() + "…", bold);
                if (tr.getWidth(t) * scale <= maxPx) break;
            }
        }
        FIT.put(key, t);
        return t;
    }

    public static List<String> wrap(TextRenderer tr, String s, float maxPx, float scale) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split(" ")) {
            String test = cur.length() == 0 ? word : cur + " " + word;
            if (cur.length() > 0 && width(tr, test, scale) > maxPx) {
                lines.add(cur.toString());
                cur = new StringBuilder(word);
            } else {
                cur = new StringBuilder(test);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }
}
