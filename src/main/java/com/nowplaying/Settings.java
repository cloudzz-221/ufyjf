package com.nowplaying;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** User-adjustable look and position of the player. Saved to config/nowplaying_ui.json. */
public class Settings {
    public static final float MIN_SCALE = 0.6f, MAX_SCALE = 2.2f;
    public static final float MIN_ALPHA = 0.15f, MAX_ALPHA = 1.0f;

    public boolean hudVisible = true;
    public boolean editMode = true;
    public boolean locked = false;
    public boolean customPos = false;   // false = default spot (left edge, vertically centered)
    public int posX = 0, posY = 0;      // top-left of the card in scaled GUI pixels
    public float scale = 1.0f;
    public float alpha = 0.55f;         // background opacity
    public int accent = 0x1DB954;       // RGB
    public int style = 0;               // 0 Glass, 1 Minimal, 2 Neon
    public boolean showArt = true;

    // ----- values after Stream Mode / Hide UI are applied -----
    private static StreamSettings s() { return NowPlayingClient.STREAM; }

    public boolean visibleNow() { return !s().hideAll && (s().enabled ? s().showPlayer : hudVisible); }
    public float alphaNow() { return s().enabled ? s().playerAlpha : alpha; }
    public float scaleNow() { return s().enabled ? s().playerScale : scale; }

    public void setScaleNow(float v) {
        if (s().enabled) s().playerScale = v;
        else scale = v;
    }

    public void resetDefaults() {
        hudVisible = true; editMode = true; locked = false; customPos = false;
        scale = 1.0f; alpha = 0.55f; accent = 0x1DB954; style = 0; showArt = true;
    }

    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("nowplaying_ui.json");

    public void load() {
        try {
            if (!Files.exists(file)) return;
            JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            hudVisible = bool(o, "hudVisible", hudVisible);
            editMode = bool(o, "editMode", editMode);
            locked = bool(o, "locked", locked);
            customPos = bool(o, "customPos", customPos);
            posX = (int) num(o, "posX", posX);
            posY = (int) num(o, "posY", posY);
            scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, (float) num(o, "scale", scale)));
            alpha = Math.max(MIN_ALPHA, Math.min(MAX_ALPHA, (float) num(o, "alpha", alpha)));
            accent = ((int) num(o, "accent", accent)) & 0xFFFFFF;
            style = Math.max(0, Math.min(2, (int) num(o, "style", style)));
            showArt = bool(o, "showArt", showArt);
        } catch (Exception ignored) {
            // a broken file just means defaults
        }
    }

    public void save() {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("hudVisible", hudVisible);
            o.addProperty("editMode", editMode);
            o.addProperty("locked", locked);
            o.addProperty("customPos", customPos);
            o.addProperty("posX", posX);
            o.addProperty("posY", posY);
            o.addProperty("scale", scale);
            o.addProperty("alpha", alpha);
            o.addProperty("accent", accent);
            o.addProperty("style", style);
            o.addProperty("showArt", showArt);
            Files.writeString(file, o.toString());
        } catch (Exception ignored) {}
    }

    private static boolean bool(JsonObject o, String k, boolean d) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsBoolean() : d;
    }

    private static double num(JsonObject o, String k, double d) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsDouble() : d;
    }
}
