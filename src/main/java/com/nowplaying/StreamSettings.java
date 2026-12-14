package com.nowplaying;

/**
 * Stream Mode: a second set of visibility, size, opacity and lyrics-position values used while streaming,
 * plus a quick "hide all overlays" switch. Saved to config/nowplaying_stream.json.
 */
public class StreamSettings {
    static final String FILE = "nowplaying_stream.json";
    public static final String[] PRESETS = {"Balanced", "Lyrics focus", "Minimal", "Alerts only"};

    public boolean enabled = false;
    public boolean hideAll = false;

    public boolean showPlayer = true;
    public float playerAlpha = 0.45f;
    public float playerScale = 1.0f;

    public boolean showAlerts = true;
    public float alertOpacity = 0.88f;
    public float alertScale = 1.0f;

    public boolean showLyrics = true;
    public float lyricsOpacity = 1.0f;
    public float lyricsSize = 4.0f;
    public float lyricsDistance = 6.0f;
    public float lyricsHeight = 1.5f;
    public float lyricsHPos = 0f;
    public float lyricsVPos = 0f;

    public void load() { Cfg.load(this, FILE); }

    public void save() { Cfg.save(this, FILE); }

    public void resetDefaults() {
        boolean on = enabled;
        Cfg.copy(new StreamSettings(), this);
        enabled = on;
    }

    /** Stream-specific visual presets. */
    public void applyPreset(int i) {
        switch (i) {
            case 1 -> {   // lyrics focus
                showPlayer = false; showAlerts = true; showLyrics = true;
                lyricsSize = 5.5f; lyricsOpacity = 1f; lyricsDistance = 7f; lyricsHeight = 2f;
                alertScale = 1.0f; alertOpacity = 0.85f;
            }
            case 2 -> {   // minimal
                showPlayer = true; showAlerts = true; showLyrics = false;
                playerScale = 0.8f; playerAlpha = 0.35f; alertScale = 0.85f; alertOpacity = 0.75f;
            }
            case 3 -> {   // alerts only
                showPlayer = false; showAlerts = true; showLyrics = false;
                alertScale = 1.2f; alertOpacity = 0.92f;
            }
            default -> {  // balanced
                showPlayer = true; showAlerts = true; showLyrics = true;
                playerScale = 1.0f; playerAlpha = 0.45f; alertScale = 1.0f; alertOpacity = 0.88f;
                lyricsSize = 4.0f; lyricsOpacity = 1f; lyricsDistance = 6f; lyricsHeight = 1.5f;
                lyricsHPos = 0f; lyricsVPos = 0f;
            }
        }
    }
}
