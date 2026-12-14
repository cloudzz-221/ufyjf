package com.nowplaying;

/** Everything about the 3D lyrics. Saved to config/nowplaying_lyrics.json. */
public class LyricsSettings {
    static final String FILE = "nowplaying_lyrics.json";

    public static final String[] MODES = {"Normal", "Karaoke"};
    public static final String[] FONTS = {"Minecraft", "Uniform", "Custom (resource pack)"};
    public static final String[] ALIGNS = {"Left", "Center", "Right"};
    public static final String[] ANIMS = {"Pop", "Fade", "Typewriter", "Smooth Reveal", "Wave", "Static"};
    public static final int POP = 0, FADE = 1, TYPEWRITER = 2, REVEAL = 3, WAVE = 4, STATIC = 5;

    // general
    public boolean enabled = true;
    public int mode = 0;
    public boolean showCurrent = true;
    public boolean showNext = true;
    public boolean autoFetch = true;

    // positioning
    public float distance = 6.0f;      // blocks in front of you
    public float height = 1.5f;        // blocks above eye level
    public float hpos = 0f;            // degrees left (-) / right (+) of where you look
    public float vpos = 0f;            // degrees below (-) / above (+) the horizon
    public float spread = 70f;         // max horizontal angle the text may cover, degrees
    public boolean facePlayer = true;
    public boolean keepOnScreen = false;

    // text style
    public int font = 0;
    public String customFont = "";
    public float size = 4.0f;
    public int lineWidth = 40;         // max characters per row before wrapping
    public int textColor = 0xD8B4FE;
    public int accentColor = 0xA855F7;
    public float opacity = 1.0f;
    public boolean bold = true;
    public boolean uppercase = false;
    public boolean outline = true;
    public int outlineColor = 0x2E1065;
    public boolean shadow = false;
    public boolean background = false;
    public int bgColor = 0x000000;
    public float bgOpacity = 0.4f;
    public int align = 1;
    public float letterSpacing = 0f;   // extra pixels between letters

    // animations
    public int anim = TYPEWRITER;
    public float typeSpeed = 2.0f;     // x20 characters per second
    public boolean syncTyping = true;
    public float animDuration = 0.5f;  // seconds
    public float transition = 0.5f;    // seconds the old line takes to fade out
    public float intensity = 1.0f;

    // karaoke
    public int highlightColor = 0xF0ABFC;
    public float highlightOpacity = 1.0f;
    public float upcomingOpacity = 0.45f;
    public boolean wordSync = true;

    // timing
    public int offsetMs = 0;
    public float nextPreview = 0f;     // seconds before the next line to show it; 0 = always
    public boolean countdown = true;

    // advanced
    public boolean searchFallback = true;
    public boolean seeThrough = false;
    public boolean debug = false;

    /** Shows sample lyrics in the world while the menu is open (not saved). */
    public transient boolean previewInWorld = false;

    public void load() {
        Cfg.load(this, FILE);
        mode = clampI(mode, 0, 1);
        font = clampI(font, 0, 2);
        align = clampI(align, 0, 2);
        anim = clampI(anim, 0, ANIMS.length - 1);
        lineWidth = clampI(lineWidth, 10, 80);
        if (customFont == null) customFont = "";
    }

    public void save() { Cfg.save(this, FILE); }

    public void resetDefaults() { Cfg.copy(new LyricsSettings(), this); }

    // ----- values after Stream Mode / Hide UI are applied -----
    private static StreamSettings s() { return NowPlayingClient.STREAM; }

    public boolean visibleNow() { return enabled && !s().hideAll && (!s().enabled || s().showLyrics); }
    public float opacityNow() { return s().enabled ? s().lyricsOpacity : opacity; }
    public float sizeNow() { return s().enabled ? s().lyricsSize : size; }
    public float distanceNow() { return s().enabled ? s().lyricsDistance : distance; }
    public float heightNow() { return s().enabled ? s().lyricsHeight : height; }
    public float hposNow() { return s().enabled ? s().lyricsHPos : hpos; }
    public float vposNow() { return s().enabled ? s().lyricsVPos : vpos; }

    private static int clampI(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
