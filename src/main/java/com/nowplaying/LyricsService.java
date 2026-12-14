package com.nowplaying;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Gets synced lyrics for the song Spotify is playing, from LRCLIB (lrclib.net, free and open).
 * Network work runs on one background thread; results are cached in memory and on disk
 * (config/nowplaying_lyrics_cache) so a song is downloaded once.
 */
public class LyricsService {
    public enum Status { IDLE, WAITING, LOADING, SYNCED, PLAIN_ONLY, INSTRUMENTAL, NOT_FOUND, ERROR }

    public static final String PROVIDER = "LRCLIB (lrclib.net)";
    private static final String API = "https://lrclib.net/api";
    private static final String UA = "NowPlaying Minecraft mod (Fabric 1.21.11)";

    /** Cached result; all-null means "LRCLIB has nothing for this song". */
    private record Result(String synced, String plain, boolean instrumental) {}

    public volatile Status status = Status.IDLE;
    public volatile String message = "Nothing playing";
    public volatile List<LrcParser.Line> lines = List.of();
    public volatile boolean wordLevel = false;
    public volatile String trackKey = null;
    public volatile String trackTitle = "";

    private final LyricsSettings ls;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NowPlaying-Lyrics");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Result> mem = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Result> e) {
            return size() > 40;
        }
    };
    private final Path cacheDir = Cfg.file("nowplaying_lyrics_cache");
    private volatile int seq = 0;
    private String artist = "", album = "";
    private long durationMs = 0;

    public LyricsService(LyricsSettings ls) {
        this.ls = ls;
    }

    /** Called every client tick with Spotify's current track; does nothing unless the track changed. */
    public void tick(SpotifyService sp) {
        String key = sp.trackUri;
        if (key == null || key.isEmpty()) {
            if (trackKey != null) {
                trackKey = null;
                seq++;
                set(Status.IDLE, "Nothing playing", List.of());
            }
            return;
        }
        if (key.equals(trackKey)) return;
        trackKey = key;
        trackTitle = sp.title == null ? "" : sp.title;
        artist = sp.artist == null ? "" : sp.artist;
        album = sp.album == null ? "" : sp.album;
        durationMs = sp.durationMs;
        seq++;
        set(Status.WAITING, "Automatic retrieval is off - use Retrieve lyrics", List.of());
        if (ls.autoFetch) fetch(false);
    }

    /** Manual retrieve (also retries after an error or a miss). */
    public void fetchNow() {
        if (trackKey != null) fetch(true);
    }

    private void fetch(boolean force) {
        final int my = ++seq;
        final String key = trackKey, title = trackTitle, art = artist, alb = album;
        final long dur = durationMs;
        Result hit;
        synchronized (mem) { hit = force ? null : mem.get(key); }
        if (hit != null) { apply(hit); return; }
        set(Status.LOADING, "Loading lyrics...", List.of());
        io.submit(() -> {
            Result r;
            try {
                r = force ? null : readDisk(key);
                if (r == null) {
                    r = download(title, art, alb, dur);
                    if (r.synced() != null || r.plain() != null || r.instrumental()) writeDisk(key, r);
                }
            } catch (Exception e) {
                if (my == seq) set(Status.ERROR, "Couldn't reach LRCLIB: " + e.getMessage(), List.of());
                return;
            }
            synchronized (mem) { mem.put(key, r); }
            if (my == seq) apply(r);   // ignore results for a song that is no longer playing
        });
    }

    private void apply(Result r) {
        if (r.instrumental()) { set(Status.INSTRUMENTAL, "Instrumental track", List.of()); return; }
        if (r.synced() != null && !r.synced().isBlank()) {
            List<LrcParser.Line> parsed = LrcParser.parse(r.synced());
            if (!parsed.isEmpty()) {
                boolean words = parsed.stream().anyMatch(LrcParser.Line::wordLevel);
                wordLevel = words;
                set(Status.SYNCED, words ? "Synced lyrics (word-level timing)" : "Synced lyrics (line-level timing)", parsed);
                return;
            }
        }
        if (r.plain() != null && !r.plain().isBlank()) {
            set(Status.PLAIN_ONLY, "Only unsynced lyrics exist for this song, so they can't be timed", List.of());
            return;
        }
        set(Status.NOT_FOUND, "No lyrics found on LRCLIB for this song", List.of());
    }

    private void set(Status s, String msg, List<LrcParser.Line> l) {
        if (l.isEmpty()) wordLevel = false;
        lines = l;
        message = msg;
        status = s;
    }

    // ---------- LRCLIB ----------
    private Result download(String title, String art, String alb, long dur) throws IOException, InterruptedException {
        String mainArtist = art.contains(", ") ? art.substring(0, art.indexOf(", ")) : art;
        StringBuilder q = new StringBuilder("track_name=").append(enc(title)).append("&artist_name=").append(enc(mainArtist));
        if (!alb.isEmpty()) q.append("&album_name=").append(enc(alb));
        if (dur > 0) q.append("&duration=").append(Math.round(dur / 1000.0));

        HttpResponse<String> r = get(API + "/get?" + q);
        if (r.statusCode() == 200) return parse(JsonParser.parseString(r.body()).getAsJsonObject());
        if (r.statusCode() != 404) throw new IOException("LRCLIB answered " + r.statusCode());
        if (!ls.searchFallback) return new Result(null, null, false);

        HttpResponse<String> s = get(API + "/search?track_name=" + enc(title) + "&artist_name=" + enc(mainArtist));
        if (s.statusCode() != 200) throw new IOException("LRCLIB search answered " + s.statusCode());
        JsonElement root = JsonParser.parseString(s.body());
        if (!root.isJsonArray()) return new Result(null, null, false);
        JsonArray arr = root.getAsJsonArray();
        JsonObject best = null, anySynced = null;
        for (JsonElement e : arr) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            boolean synced = !str(o, "syncedLyrics").isBlank();
            double d = o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsDouble() : -1;
            boolean durOk = dur <= 0 || d < 0 || Math.abs(d - dur / 1000.0) <= 3;
            if (synced && durOk) { best = o; break; }
            if (synced && anySynced == null) anySynced = o;
        }
        if (best == null) best = anySynced;
        if (best == null && !arr.isEmpty() && arr.get(0).isJsonObject()) best = arr.get(0).getAsJsonObject();
        return best == null ? new Result(null, null, false) : parse(best);
    }

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("User-Agent", UA).GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static Result parse(JsonObject o) {
        boolean instr = o.has("instrumental") && !o.get("instrumental").isJsonNull() && o.get("instrumental").getAsBoolean();
        String synced = str(o, "syncedLyrics"), plain = str(o, "plainLyrics");
        return new Result(synced.isBlank() ? null : synced, plain.isBlank() ? null : plain, instr);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // ---------- disk cache ----------
    private Path cacheFile(String key) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-1").digest(key.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : h) sb.append(String.format("%02x", b));
        return cacheDir.resolve(sb + ".json");
    }

    private Result readDisk(String key) {
        try {
            Path f = cacheFile(key);
            if (!Files.exists(f)) return null;
            return Cfg.GSON.fromJson(Files.readString(f), Result.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeDisk(String key, Result r) {
        try {
            Files.createDirectories(cacheDir);
            Files.writeString(cacheFile(key), Cfg.GSON.toJson(r));
        } catch (Exception ignored) {}
    }

    /** "12 songs, 84 KB" - read from disk, so call it rarely. */
    public String cacheInfo() {
        if (!Files.isDirectory(cacheDir)) return "Empty";
        try (Stream<Path> files = Files.list(cacheDir)) {
            long[] acc = new long[2];
            files.forEach(p -> { acc[0]++; try { acc[1] += Files.size(p); } catch (IOException ignored) {} });
            return acc[0] + " songs, " + Math.max(1, acc[1] / 1024) + " KB";
        } catch (IOException e) {
            return "Unavailable";
        }
    }

    public void clearCache() {
        synchronized (mem) { mem.clear(); }
        if (!Files.isDirectory(cacheDir)) return;
        try (Stream<Path> files = Files.list(cacheDir)) {
            files.forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }
}
