package com.nowplaying;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Floating 3D lyrics. Each line is anchored at a fixed spot in the world when it starts (in front of where you
 * were looking) and stays there until the next line. "Face the player" only turns the text toward the camera;
 * it never moves it. Timing comes from Spotify's playback position, so pausing, seeking and skipping follow along.
 */
public class LyricsRenderer {
    private static final int FULL_BRIGHT = 0xF000F0;
    private static final float PX = 0.006f;   // blocks per text pixel at size 1

    /** Sample lyrics for the in-world preview (word-timed so every option can be tried). */
    private static final List<LrcParser.Line> SAMPLE = LrcParser.parse(String.join("\n",
            "[00:00.50]<00:00.50>Your <00:00.90>lyrics <00:01.40>will <00:01.70>float <00:02.10>right <00:02.50>here",
            "[00:04.00]<00:04.00>styled <00:04.50>the <00:04.70>way <00:05.00>you <00:05.30>set <00:05.60>them",
            "[00:07.00]<00:07.00>Now <00:07.50>Playing",
            "[00:09.00]"));
    private static final long SAMPLE_LOOP = 11000;

    /** One line placed in the world. */
    private static final class Shown {
        final int index;
        final LrcParser.Line line;
        final long lineEnd;
        Vec3d anchor;
        final float fixedYaw;
        long changedAt;
        Vec3d glideFrom, glideTo;
        long glideStart;

        Shown(int index, LrcParser.Line line, long lineEnd, Vec3d anchor, float fixedYaw) {
            this.index = index;
            this.line = line;
            this.lineEnd = lineEnd;
            this.anchor = anchor;
            this.fixedYaw = fixedYaw;
        }
    }

    private record Content(String key, List<LrcParser.Line> lines, long pos, long duration, boolean sample) {}

    private final LyricsSettings ls;
    private final LyricsService svc;
    private final SpotifyService sp;

    private Shown cur, prev;
    private String shownKey;
    private ClientWorld lastWorld;
    private long offSince = 0;
    private long previewStart = 0;
    private LyricsService.Status lastStatus;
    private long noticeAt = 0;
    private Vec3d noticeAnchor;
    private float noticeYaw;
    private final Map<String, Integer> widths = new HashMap<>();

    // debug numbers, read by the HUD
    public volatile String debugLine = "";

    public LyricsRenderer(LyricsSettings ls, LyricsService svc, SpotifyService sp) {
        this.ls = ls;
        this.svc = svc;
        this.sp = sp;
    }

    // =====================================================================================
    public void render(WorldRenderContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        MatrixStack m = ctx.matrices();
        OrderedRenderCommandQueue q = ctx.commandQueue();
        if (m == null || q == null) return;
        if (mc.world != lastWorld) { lastWorld = mc.world; cur = prev = null; shownKey = null; }

        boolean preview = ls.previewInWorld && mc.currentScreen instanceof ConfigScreen;
        if (!preview) previewStart = 0;
        if (!preview && !ls.visibleNow()) { cur = prev = null; return; }

        long now = System.currentTimeMillis();
        Vec3d cam = mc.gameRenderer.getCamera().getPos();
        Content c = preview ? sample(now) : live();

        if (c == null) {
            if (cur != null) { prev = cur; prev.changedAt = now; cur = null; shownKey = null; }
            drawNotice(mc, m, q, cam, now);
        } else {
            int idx = LrcParser.indexAt(c.lines(), c.pos());
            if (!Objects.equals(c.key(), shownKey) || cur == null || idx != cur.index) {
                boolean sameSong = Objects.equals(c.key(), shownKey);
                if (cur != null && cur.line != null && sameSong) { prev = cur; prev.changedAt = now; }
                else if (!sameSong) prev = null;   // skipping tracks resets cleanly
                shownKey = c.key();
                LrcParser.Line line = idx >= 0 ? c.lines().get(idx) : null;
                long end = idx >= 0 ? LrcParser.lineEnd(c.lines(), idx, c.duration()) : 0;
                Vec3d a = anchorNow(mc);
                cur = new Shown(idx, line, end, a, yawToward(a, mc.player.getEyePos()));
            }
            keepOnScreen(mc, cam, now);
            drawSong(mc, m, q, cam, c, idx, now);
        }

        // the previous line fades out where it was
        if (prev != null && prev.line != null) {
            float f = ls.transition <= 0 ? 0f : 1f - (now - prev.changedAt) / (ls.transition * 1000f);
            if (f > 0.01f) drawLine(mc, m, q, cam, prev, prev.line, Long.MAX_VALUE, f, 1f, 0f, true);
            else prev = null;
        }
    }

    private Content live() {
        if (sp.title == null || svc.status != LyricsService.Status.SYNCED) return null;
        if (!Objects.equals(svc.trackKey, sp.trackUri) || svc.lines.isEmpty()) return null;
        return new Content(sp.trackUri, svc.lines, sp.currentProgress() + ls.offsetMs, sp.durationMs, false);
    }

    private Content sample(long now) {
        if (previewStart == 0) previewStart = now;
        long pos = (now - previewStart) % SAMPLE_LOOP;
        // a new key each loop so the sample re-anchors in front of you
        return new Content("sample-" + (now - previewStart) / SAMPLE_LOOP, SAMPLE, pos, SAMPLE_LOOP, true);
    }

    // =====================================================================================
    // Placement
    // =====================================================================================
    private Vec3d anchorNow(MinecraftClient mc) {
        Vec3d eye = mc.player.getEyePos();
        Vec3d dir = Vec3d.fromPolar(-ls.vposNow(), mc.player.getYaw() + ls.hposNow());
        return eye.add(dir.multiply(ls.distanceNow())).add(0, ls.heightNow(), 0);
    }

    private static float yawToward(Vec3d from, Vec3d to) {
        return (float) Math.atan2(to.x - from.x, to.z - from.z);
    }

    /** Optional: if the current line has been out of view for a moment, glide it back in front of you. */
    private void keepOnScreen(MinecraftClient mc, Vec3d cam, long now) {
        if (cur == null) return;
        if (cur.glideTo != null) {
            float p = Math.min(1f, (now - cur.glideStart) / 450f);
            float e = p * p * (3f - 2f * p);
            cur.anchor = cur.glideFrom.lerp(cur.glideTo, e);
            if (p >= 1f) cur.glideTo = null;
            return;
        }
        if (!ls.keepOnScreen) { offSince = 0; return; }
        Vec3d look = Vec3d.fromPolar(mc.player.getPitch(), mc.player.getYaw());
        Vec3d to = cur.anchor.subtract(cam).normalize();
        double ang = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, look.dotProduct(to)))));
        double limit = mc.options.getFov().getValue() * 0.5 + 8;
        if (ang <= limit) { offSince = 0; return; }
        if (offSince == 0) { offSince = now; return; }
        if (now - offSince > 700) {
            cur.glideFrom = cur.anchor;
            cur.glideTo = anchorNow(mc);
            cur.glideStart = now;
            offSince = 0;
        }
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================
    private void drawSong(MinecraftClient mc, MatrixStack m, OrderedRenderCommandQueue q, Vec3d cam, Content c, int idx, long now) {
        List<LrcParser.Line> lines = c.lines();
        long pos = c.pos();
        LrcParser.Line next = idx + 1 < lines.size() ? lines.get(idx + 1) : null;
        boolean blankCurrent = cur.line == null || cur.line.text().isBlank();

        float below = 0;
        if (!blankCurrent && ls.showCurrent) {
            below = drawLine(mc, m, q, cam, cur, cur.line, pos, 1f, 1f, 0f, false);
        } else if (ls.countdown && next != null && !next.text().isBlank()) {
            long remaining = next.start() - pos;
            long gapStart = cur.line == null ? 0 : cur.line.start();
            if (remaining > 1200 && next.start() - gapStart >= 3000) {
                below = drawCountdown(mc, m, q, cam, remaining);
            }
        }

        if (ls.showNext && next != null && !next.text().isBlank()) {
            long timeTo = next.start() - pos;
            float a = 1f;
            if (ls.nextPreview > 0) {
                float window = ls.nextPreview * 1000f;
                a = timeTo > window ? 0f : Math.min(1f, (window - timeTo) / 300f);
            }
            if (a > 0.01f) {
                Shown ghost = new Shown(idx + 1, next, Long.MAX_VALUE, cur.anchor, cur.fixedYaw);
                drawLine(mc, m, q, cam, ghost, next, Long.MIN_VALUE, a * ls.upcomingOpacity, 0.72f, below, true);
            }
        }
        debugLine = String.format("line %d/%d  at %s  next in %s", idx + 1, lines.size(), clock(pos),
                next == null ? "-" : clock(Math.max(0, next.start() - pos)));
    }

    private float drawCountdown(MinecraftClient mc, MatrixStack m, OrderedRenderCommandQueue q, Vec3d cam, long remaining) {
        String s = remaining > 3500
                ? "♪ " + (remaining / 1000) + "s"
                : "♪ " + "● ".repeat((int) Math.max(1, Math.min(3, Math.ceil(remaining / 1000.0)))).trim();
        LrcParser.Line l = new LrcParser.Line(0, s, List.of());
        Shown sh = new Shown(-1, l, 0, cur.anchor, cur.fixedYaw);
        return drawPlain(mc, m, q, cam, sh, s, ls.accentColor, 0.9f);
    }

    /** "No lyrics" style notices, shown for a few seconds when the lyrics status changes. */
    private void drawNotice(MinecraftClient mc, MatrixStack m, OrderedRenderCommandQueue q, Vec3d cam, long now) {
        LyricsService.Status st = svc.status;
        if (st != lastStatus) {
            lastStatus = st;
            boolean show = st == LyricsService.Status.NOT_FOUND || st == LyricsService.Status.PLAIN_ONLY
                    || st == LyricsService.Status.INSTRUMENTAL || st == LyricsService.Status.ERROR;
            noticeAt = show && sp.title != null ? now : 0;
            if (noticeAt != 0) {
                noticeAnchor = anchorNow(mc);
                noticeYaw = yawToward(noticeAnchor, mc.player.getEyePos());
            }
        }
        if (noticeAt == 0 || !ls.showCurrent) return;
        long age = now - noticeAt;
        if (age > 5000) { noticeAt = 0; return; }
        float a = age < 300 ? age / 300f : (age > 4400 ? (5000 - age) / 600f : 1f);
        String msg = switch (st) {
            case INSTRUMENTAL -> "♪ Instrumental";
            case PLAIN_ONLY -> "♪ No synced lyrics for this song";
            case ERROR -> "♪ Couldn't load lyrics";
            default -> "♪ No lyrics found";
        };
        Shown sh = new Shown(-1, null, 0, noticeAnchor, noticeYaw);
        drawPlain(mc, m, q, cam, sh, msg, ls.accentColor, 0.8f * a);
    }

    /** Single-color text (countdown and notices). Returns where a block below it may start, in blocks. */
    private float drawPlain(MinecraftClient mc, MatrixStack m, OrderedRenderCommandQueue q, Vec3d cam, Shown at,
                           String s, int rgb, float alpha) {
        int n = s.length();
        int[] colors = new int[n];
        float[] alphas = new float[n];
        for (int i = 0; i < n; i++) { colors[i] = rgb; alphas[i] = alpha; }
        List<int[]> rows = List.of(new int[]{0, n});
        return place(m, cam, at, 1f, 0f, rows, s, () -> drawRows(mc, m, q, rows, s, colors, alphas, null));
    }

    /**
     * Draws one lyric line (wrapped into rows) at its anchor. pos = song time; Long.MAX_VALUE draws it fully
     * finished (old line fading out), Long.MIN_VALUE draws it unstarted (next-line preview).
     * topOffset (blocks) puts the line's top that far below the anchor instead of centering it there.
     * Returns where a block below it may start, in blocks below the anchor.
     */
    private float drawLine(MinecraftClient mc, MatrixStack m, OrderedRenderCommandQueue q, Vec3d cam, Shown at,
                           LrcParser.Line line, long pos, float alphaMul, float scaleMul, float topOffset, boolean still) {
        String text = ls.uppercase ? upper(line.text()) : line.text();
        int n = text.length();
        if (n == 0) return 0;
        long t = still ? Long.MAX_VALUE / 4 : pos - line.start();     // ms into the line (song time)
        long dur = Math.max(1, at.lineEnd - line.start());
        boolean finished = pos == Long.MAX_VALUE, unstarted = pos == Long.MIN_VALUE;

        // ---- whole-line animation ----
        float animA = 1f, animS = 1f;
        float p = still ? 1f : Math.min(1f, Math.max(0f, t / (ls.animDuration * 1000f)));
        if (ls.anim == LyricsSettings.POP) {
            animS = 0.55f + 0.45f * backOut(p, ls.intensity);
            animA = Math.min(1f, p * 3f);
        } else if (ls.anim == LyricsSettings.FADE) {
            animA = p * p * (3f - 2f * p);
        }

        // ---- word timing (only when the provider really has it) ----
        boolean words = line.wordLevel();
        float sung = finished ? n : (unstarted ? 0 : (words ? LrcParser.sungChars(line, at.lineEnd, pos) : -1));

        // ---- typewriter / reveal progress, in characters ----
        float reveal = n;
        if (!still && (ls.anim == LyricsSettings.TYPEWRITER || ls.anim == LyricsSettings.REVEAL)) {
            if (ls.syncTyping && words && ls.wordSync) reveal = sung;
            else if (ls.syncTyping) reveal = n * Math.min(1f, t / (0.85f * dur));   // line-level: spread over the line (estimate)
            else reveal = t / 1000f * 20f * ls.typeSpeed;
        }

        // ---- karaoke ----
        boolean karaoke = ls.mode == 1 && !unstarted;
        float lineHl = still ? 1f : Math.min(1f, t / 250f);           // line-level fallback: highlight the whole line
        boolean wordKaraoke = karaoke && words && ls.wordSync;

        int[] colors = new int[n];
        float[] alphas = new float[n];
        float baseA = ls.opacityNow() * alphaMul * animA;
        for (int i = 0; i < n; i++) {
            float a = baseA;
            if (ls.anim == LyricsSettings.TYPEWRITER && !still && i >= (int) Math.floor(reveal)) a = 0f;
            if (ls.anim == LyricsSettings.REVEAL && !still) a *= clamp01((reveal - i) / 3f);
            int col = ls.textColor;
            if (karaoke) {
                float h = wordKaraoke ? clamp01(sung - i) : lineHl;
                col = FollowAlert.mix(ls.textColor, ls.highlightColor, h * ls.highlightOpacity);
                a *= ls.upcomingOpacity + (1f - ls.upcomingOpacity) * h;
            }
            colors[i] = col;
            alphas[i] = a;
        }
        float[] wave = null;
        if (ls.anim == LyricsSettings.WAVE && !still) {
            wave = new float[n];
            double w = System.currentTimeMillis() / 180.0;
            for (int i = 0; i < n; i++) wave[i] = (float) Math.sin(w + i * 0.55) * 1.6f * ls.intensity;
        }

        List<int[]> rows = LrcParser.wrap(text, ls.lineWidth);
        final float[] waveF = wave;
        return place(m, cam, at, scaleMul * animS, topOffset, rows, text, () -> drawRows(mc, m, q, rows, text, colors, alphas, waveF));
    }

    /**
     * Moves to the anchor, turns the text and scales it so the widest row fits inside the Side Spread angle.
     * Returns where a block below this one may start, in blocks below the anchor.
     */
    private float place(MatrixStack m, Vec3d cam, Shown at, float scaleMul, float topOffset, List<int[]> rows, String text, Runnable body) {
        Vec3d a = at.anchor;
        double dx = cam.x - a.x, dy = cam.y - a.y, dz = cam.z - a.z;
        float px = ls.sizeNow() * PX;
        int widest = 0;
        for (int[] r : rows) widest = Math.max(widest, rowWidth(text, r));
        double maxW = 2 * ls.distanceNow() * Math.tan(Math.toRadians(Math.min(170, ls.spread) / 2.0));
        if (widest > 0 && widest * px > maxW) px = (float) (maxW / widest);
        px *= scaleMul;
        float halfH = (rows.size() * 11f - 2f) / 2f * px;

        m.push();
        m.translate(a.x - cam.x, a.y - cam.y, a.z - cam.z);
        if (ls.facePlayer) {
            m.multiply(RotationAxis.POSITIVE_Y.rotation((float) Math.atan2(dx, dz)));
            m.multiply(RotationAxis.POSITIVE_X.rotation((float) -Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
        } else {
            m.multiply(RotationAxis.POSITIVE_Y.rotation(at.fixedYaw));
        }
        if (topOffset > 0) m.translate(0, -(topOffset + halfH), 0);   // local -Y is "down" on the text
        m.scale(px, -px, px);
        body.run();
        m.pop();
        return (topOffset > 0 ? topOffset + 2 * halfH : halfH) + 5 * px;
    }

    /** Draws the rows centered on the current origin, one glyph at a time (needed for spacing, karaoke and reveal). */
    private void drawRows(MinecraftClient mc, MatrixStack m, OrderedRenderCommandQueue q, List<int[]> rows, String text,
                          int[] colors, float[] alphas, float[] wave) {
        TextRenderer tr = mc.textRenderer;
        Style style = style();
        int block = 0;
        for (int[] r : rows) block = Math.max(block, rowWidth(text, r));
        float top = -(rows.size() * 11f - 2f) / 2f;
        TextRenderer.TextLayerType layer = ls.seeThrough ? TextRenderer.TextLayerType.SEE_THROUGH : TextRenderer.TextLayerType.NORMAL;

        for (int ri = 0; ri < rows.size(); ri++) {
            int[] r = rows.get(ri);
            int w = rowWidth(text, r);
            float x = ls.align == 0 ? -block / 2f : (ls.align == 2 ? block / 2f - w : -w / 2f);
            float y = top + ri * 11f;

            if (ls.background) {
                float rowA = 0f;
                for (int i = r[0]; i < r[1]; i++) rowA = Math.max(rowA, alphas[i]);
                int bgA = Math.round(255 * ls.bgOpacity * rowA);
                if (bgA > 3) {
                    int sw = Math.max(1, charWidth(' ', style, tr));
                    int count = (int) Math.ceil((w + 2f) / sw);
                    m.push();
                    m.translate(0, 0, -0.5f);
                    q.submitText(m, x + (w - count * sw) / 2f, y, Text.literal(" ".repeat(count)).setStyle(style).asOrderedText(),
                            false, layer, FULL_BRIGHT, 0x00FFFFFF, (bgA << 24) | (ls.bgColor & 0xFFFFFF), 0);
                    m.pop();
                }
            }

            for (int i = r[0]; i < r[1]; i++) {
                char ch = text.charAt(i);
                int cw = charWidth(ch, style, tr);
                int a = Math.round(255 * clamp01(alphas[i]));
                if (a >= 6 && ch != ' ') {   // near-zero alpha would render opaque, so skip it
                    int argb = (a << 24) | (colors[i] & 0xFFFFFF);
                    int outline = ls.outline ? (a << 24) | (ls.outlineColor & 0xFFFFFF) : 0;
                    float yy = y + (wave != null ? wave[i] : 0f);
                    q.submitText(m, x, yy, Text.literal(String.valueOf(ch)).setStyle(style).asOrderedText(),
                            ls.shadow && !ls.outline, layer, FULL_BRIGHT, argb, 0, outline);
                }
                x += cw + ls.letterSpacing;
            }
        }
    }

    // =====================================================================================
    // Text helpers
    // =====================================================================================
    private Style style() {
        Style s = Style.EMPTY.withBold(ls.bold);
        Identifier font = switch (ls.font) {
            case 1 -> Identifier.of("minecraft", "uniform");
            case 2 -> Identifier.tryParse(ls.customFont.trim());
            default -> null;
        };
        return font == null ? s : s.withFont(new StyleSpriteSource.Font(font));
    }

    private int charWidth(char c, Style style, TextRenderer tr) {
        String key = ls.font + "|" + ls.customFont + "|" + ls.bold + "|" + c;
        Integer w = widths.get(key);
        if (w == null) {
            if (widths.size() > 4000) widths.clear();
            w = tr.getWidth(Text.literal(String.valueOf(c)).setStyle(style));
            widths.put(key, w);
        }
        return w;
    }

    private int rowWidth(String text, int[] r) {
        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        Style style = style();
        float w = 0;
        for (int i = r[0]; i < r[1]; i++) w += charWidth(text.charAt(i), style, tr) + (i + 1 < r[1] ? ls.letterSpacing : 0);
        return Math.round(w);
    }

    /** Uppercase per character so karaoke/word indices stay aligned. */
    private static String upper(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) c[i] = Character.toUpperCase(c[i]);
        return new String(c);
    }

    private static float backOut(float p, float intensity) {
        float s = 1.70158f * Math.max(0f, intensity);
        float x = p - 1f;
        return 1f + (s + 1f) * x * x * x + s * x * x;
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }
}
