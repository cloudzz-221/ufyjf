package com.nowplaying;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;

/** Tiny JSON load/save for plain settings classes (every non-static, non-transient field is saved). */
final class Cfg {
    private Cfg() {}

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static Path file(String name) {
        return FabricLoader.getInstance().getConfigDir().resolve(name);
    }

    /** Fills target from the file; fields missing from the file keep their defaults. */
    static <T> void load(T target, String name) {
        try {
            Path f = file(name);
            if (!Files.exists(f)) return;
            @SuppressWarnings("unchecked")
            T loaded = (T) GSON.fromJson(Files.readString(f), target.getClass());
            if (loaded != null) copy(loaded, target);
        } catch (Exception ignored) {
            // broken file: keep defaults
        }
    }

    static void save(Object o, String name) {
        try {
            Files.writeString(file(name), GSON.toJson(o));
        } catch (Exception ignored) {}
    }

    /** Copies every saved field, used for loading and for "reset to defaults". */
    static <T> void copy(T from, T to) {
        for (Field f : to.getClass().getDeclaredFields()) {
            int m = f.getModifiers();
            if (Modifier.isStatic(m) || Modifier.isTransient(m) || Modifier.isFinal(m)) continue;
            try {
                f.setAccessible(true);
                f.set(to, f.get(from));
            } catch (Exception ignored) {}
        }
    }
}
