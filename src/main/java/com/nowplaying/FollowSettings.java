package com.nowplaying;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** Follow-alert look, position and TikFinity connection. Saved to config/nowplaying_follow.json. */
public class FollowSettings {
    public static final float MIN_SCALE = 0.5f, MAX_SCALE = 3.0f;
    public static final int DESIGNS = 3, SLOTS = 5;
    public static final int MAIN = 0, SECONDARY = 1, BORDER = 2, GLOW = 3, TEXT = 4;

    public static final String[] DESIGN_NAMES = {"Cloudzz Purple", "Dark Minimal", "Nether"};
    public static final String[] SLOT_NAMES = {"Main accent", "Secondary accent", "Border", "Glow", "Text"};

    /** Default colors per design: main, secondary, border, glow, text. */
    public static final int[][] DEFAULTS = {
            {0xA855F7, 0x6D28D9, 0xC084FC, 0x9333EA, 0xFFFFFF},
            {0xA78BFA, 0x4C1D95, 0x3F3F46, 0x7C3AED, 0xF4F4F5},
            {0xFF4D3D, 0x7E22CE, 0x7F1D1D, 0xFF6A00, 0xFFE3B0},
    };

    public static final String[] PRESET_NAMES = {"Cloudzz", "Ocean", "Emerald", "Crimson", "Sunset", "Mono"};
    public static final int[][] PRESETS = {
            {0xA855F7, 0x6D28D9, 0xC084FC, 0x9333EA, 0xFFFFFF},
            {0x38BDF8, 0x1E40AF, 0x7DD3FC, 0x0EA5E9, 0xFFFFFF},
            {0x34D399, 0x065F46, 0x6EE7B7, 0x10B981, 0xFFFFFF},
            {0xFF4D3D, 0x7E22CE, 0x7F1D1D, 0xFF6A00, 0xFFE3B0},
            {0xFB923C, 0xBE185D, 0xFDBA74, 0xF97316, 0xFFF7ED},
            {0xE5E5E5, 0x404040, 0xA3A3A3, 0xFFFFFF, 0xFFFFFF},
    };

    // connection (kept by reset)
    public String host = "127.0.0.1";
    public int port = 21213;

    // look
    public int design = 0;
    public int[][] colors = copy(DEFAULTS);
    public float bgOpacity = 0.88f;
    public float glow = 0.85f;
    public boolean showIcon = true;

    // position
    public boolean customPos = false;   // false = top center
    public int posX = 0, posY = 0;
    public float scale = 1.0f;

    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("nowplaying_follow.json");

    // ----- values after Stream Mode / Hide UI are applied -----
    private static StreamSettings s() { return NowPlayingClient.STREAM; }

    public boolean visibleNow() { return !s().hideAll && (!s().enabled || s().showAlerts); }
    public float opacityNow() { return s().enabled ? s().alertOpacity : bgOpacity; }
    public float scaleNow() { return s().enabled ? s().alertScale : scale; }

    public void setScaleNow(float v) {
        if (s().enabled) s().alertScale = v;
        else scale = v;
    }

    public int color(int slot) {
        return colors[design][slot];
    }

    public void resetDefaults() {
        design = 0;
        colors = copy(DEFAULTS);
        bgOpacity = 0.88f;
        glow = 0.85f;
        showIcon = true;
        customPos = false;
        scale = 1.0f;
    }

    private static int[][] copy(int[][] src) {
        int[][] out = new int[src.length][];
        for (int i = 0; i < src.length; i++) out[i] = src[i].clone();
        return out;
    }

    public void load() {
        try {
            if (!Files.exists(file)) { save(); return; }
            JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (o.has("host")) host = o.get("host").getAsString().trim();
            if (o.has("port")) port = o.get("port").getAsInt();
            if (o.has("customPos")) customPos = o.get("customPos").getAsBoolean();
            if (o.has("posX")) posX = o.get("posX").getAsInt();
            if (o.has("posY")) posY = o.get("posY").getAsInt();
            if (o.has("scale")) scale = clamp(o.get("scale").getAsFloat(), MIN_SCALE, MAX_SCALE);
            if (o.has("design")) design = Math.max(0, Math.min(DESIGNS - 1, o.get("design").getAsInt()));
            if (o.has("bgOpacity")) bgOpacity = clamp(o.get("bgOpacity").getAsFloat(), 0f, 1f);
            if (o.has("glow")) glow = clamp(o.get("glow").getAsFloat(), 0f, 1f);
            if (o.has("showIcon")) showIcon = o.get("showIcon").getAsBoolean();
            if (o.has("colors") && o.get("colors").isJsonArray()) {
                JsonArray all = o.getAsJsonArray("colors");
                for (int d = 0; d < Math.min(DESIGNS, all.size()); d++) {
                    JsonArray row = all.get(d).getAsJsonArray();
                    for (int s = 0; s < Math.min(SLOTS, row.size()); s++) colors[d][s] = row.get(s).getAsInt() & 0xFFFFFF;
                }
            }
        } catch (Exception ignored) {
            // broken file: keep defaults
        }
    }

    public void save() {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("host", host);
            o.addProperty("port", port);
            o.addProperty("customPos", customPos);
            o.addProperty("posX", posX);
            o.addProperty("posY", posY);
            o.addProperty("scale", scale);
            o.addProperty("design", design);
            o.addProperty("bgOpacity", bgOpacity);
            o.addProperty("glow", glow);
            o.addProperty("showIcon", showIcon);
            JsonArray all = new JsonArray();
            for (int[] row : colors) {
                JsonArray r = new JsonArray();
                for (int c : row) r.add(c);
                all.add(r);
            }
            o.add("colors", all);
            Files.writeString(file, o.toString());
        } catch (Exception ignored) {}
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
