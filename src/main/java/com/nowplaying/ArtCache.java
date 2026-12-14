package com.nowplaying;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Downloads album covers in the background and turns them into Minecraft textures. Call get() from the render thread only. */
public class ArtCache {
    private static class Entry {
        volatile int[] pixels;
        Identifier id;
        int size;
    }

    private static final int MAX_ENTRIES = 80;

    private final Map<String, Entry> entries = new LinkedHashMap<>(64, 0.75f, true);
    private final HttpClient http = HttpClient.newHttpClient();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "NowPlaying-Art");
        t.setDaemon(true);
        return t;
    });
    private int counter = 0;

    /** Returns the texture id when the cover is ready, otherwise null (and starts loading it). */
    public Identifier get(String url, int size) {
        if (url == null || url.isEmpty()) return null;
        String key = size + "|" + url;
        Entry e = entries.get(key);
        if (e == null) {
            final Entry fresh = new Entry();
            fresh.size = size;
            entries.put(key, fresh);
            pool.submit(() -> decode(fresh, url, size));
            trim();
            return null;
        }
        if (e.id == null && e.pixels != null) upload(e);
        return e.id;
    }

    private void decode(Entry e, String url, int size) {
        try {
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(r.body()));
            if (src == null) return;
            Image smooth = src.getScaledInstance(size, size, Image.SCALE_SMOOTH);
            BufferedImage dst = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = dst.createGraphics();
            g.drawImage(smooth, 0, 0, null);
            g.dispose();
            e.pixels = dst.getRGB(0, 0, size, size, null, 0, size);
        } catch (Exception ignored) {
            // cover stays missing; the UI shows a placeholder
        }
    }

    private void upload(Entry e) {
        int n = e.size;
        int[] px = e.pixels;
        e.pixels = null;
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, n, n, false);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                img.setColorArgb(x, y, px[y * n + x]);
            }
        }
        Identifier id = Identifier.of("nowplaying", "art/" + (counter++));
        MinecraftClient.getInstance().getTextureManager()
                .registerTexture(id, new NativeImageBackedTexture(() -> "nowplaying_art", img));
        e.id = id;
    }

    private void trim() {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (entries.size() > MAX_ENTRIES && it.hasNext()) {
            Entry old = it.next().getValue();
            it.remove();
            if (old.id != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(old.id);
        }
    }
}
