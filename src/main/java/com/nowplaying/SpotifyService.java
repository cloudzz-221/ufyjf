package com.nowplaying;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.loader.api.FabricLoader;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Spotify login (PKCE, no client secret), playback state polling, playback controls, queue and search.
 * Playback control, queue and search need Spotify Premium and an active Spotify device.
 */
public class SpotifyService {
    private static final String REDIRECT = "http://127.0.0.1:8888/callback";
    private static final String SCOPE = "user-read-currently-playing user-read-playback-state user-modify-playback-state";
    private static final String API = "https://api.spotify.com/v1";

    private final HttpClient http = HttpClient.newHttpClient();
    private final ExecutorService io = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "NowPlaying-IO");
        t.setDaemon(true);
        return t;
    });
    private final Path configFile = FabricLoader.getInstance().getConfigDir().resolve("nowplaying.json");
    private final Path tokenFile = FabricLoader.getInstance().getConfigDir().resolve("nowplaying_token.json");

    // ----- current playback (read by the UI) -----
    public volatile String title = null;
    public volatile String artist = null;
    public volatile String trackUri = null;
    public volatile String artUrl = null;
    public volatile String album = null;
    /** How often to ask Spotify for the playback position; lowered while lyrics are shown. */
    public volatile long pollMs = 3000;
    public volatile String status = "Press K to connect Spotify";
    public volatile boolean playing = false;
    public volatile boolean shuffle = false;
    public volatile String repeat = "off";          // off | context | track
    public volatile long progressMs = 0;
    public volatile long durationMs = 0;
    public volatile long fetchedAt = 0;

    // ----- notices shown briefly on screen -----
    public volatile String notice = null;
    public volatile long noticeUntil = 0;

    // ----- queue -----
    public volatile List<Track> queue = List.of();
    public volatile boolean queueLoading = false;
    public volatile boolean queueLoaded = false;
    public volatile String queueError = null;
    private volatile long lastQueueAt = 0;

    // ----- search -----
    public volatile List<Track> results = List.of();
    public volatile boolean searching = false;
    public volatile boolean searched = false;
    public volatile String searchError = null;
    public volatile String lastQuery = "";
    private volatile int searchSeq = 0;

    private String clientId = "";
    private volatile String accessToken;
    private volatile String refreshToken;
    private volatile long expiresAt = 0;
    private String verifier;
    private HttpServer server;
    private volatile long nextPoll = 0;

    public void start() {
        loadConfig();
        loadToken();
        Thread t = new Thread(this::pollLoop, "NowPlaying-Poller");
        t.setDaemon(true);
        t.start();
    }

    public boolean isConnected() {
        return accessToken != null || refreshToken != null;
    }

    // ---------- config / token files ----------
    private void loadConfig() {
        try {
            if (!Files.exists(configFile)) {
                Files.writeString(configFile, "{\n  \"clientId\": \"PASTE_YOUR_SPOTIFY_CLIENT_ID_HERE\"\n}\n");
            }
            JsonObject o = JsonParser.parseString(Files.readString(configFile)).getAsJsonObject();
            clientId = o.get("clientId").getAsString().trim();
        } catch (Exception e) {
            status = "Config error: " + e.getMessage();
        }
        if (clientId.isEmpty() || clientId.startsWith("PASTE_")) {
            status = "Set clientId in config/nowplaying.json";
        }
    }

    private void loadToken() {
        try {
            if (Files.exists(tokenFile)) {
                JsonObject o = JsonParser.parseString(Files.readString(tokenFile)).getAsJsonObject();
                String scope = o.has("scope") ? o.get("scope").getAsString() : "";
                if (!scope.contains("user-modify-playback-state")) {
                    // saved by an older version: it cannot control playback, so ask for a fresh login
                    refreshToken = null;
                    status = "New permissions needed - press K to reconnect";
                    return;
                }
                refreshToken = o.get("refresh_token").getAsString();
                status = "Connecting...";
            }
        } catch (Exception ignored) {}
    }

    private void saveToken(String scope) {
        try {
            JsonObject o = new JsonObject();
            o.addProperty("refresh_token", refreshToken);
            o.addProperty("scope", scope);
            Files.writeString(tokenFile, o.toString());
        } catch (Exception ignored) {}
    }

    // ---------- login ----------
    public void login() {
        loadConfig();
        if (clientId.isEmpty() || clientId.startsWith("PASTE_")) return;
        try {
            byte[] rnd = new byte[64];
            new SecureRandom().nextBytes(rnd);
            verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(rnd);
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));

            if (server != null) server.stop(0);
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8888), 0);
            server.createContext("/callback", ex -> {
                String q = ex.getRequestURI().getQuery();
                String code = null;
                if (q != null) for (String p : q.split("&")) if (p.startsWith("code=")) code = p.substring(5);
                String msg = code != null ? "Spotify connected! You can close this tab." : "Login failed.";
                byte[] b = msg.getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
                ex.close();
                if (code != null) exchangeCode(code);
                new Thread(() -> { try { Thread.sleep(500); } catch (Exception ignored) {} server.stop(0); }).start();
            });
            server.start();

            String url = "https://accounts.spotify.com/authorize?response_type=code"
                    + "&client_id=" + enc(clientId)
                    + "&scope=" + enc(SCOPE)
                    + "&redirect_uri=" + enc(REDIRECT)
                    + "&code_challenge_method=S256&code_challenge=" + challenge;
            net.minecraft.util.Util.getOperatingSystem().open(URI.create(url));
            status = "Waiting for browser login...";
        } catch (Exception e) {
            status = "Login error: " + e.getMessage();
        }
    }

    private void exchangeCode(String code) {
        tokenRequest(Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "redirect_uri", REDIRECT,
                "client_id", clientId,
                "code_verifier", verifier));
    }

    private void refresh() {
        tokenRequest(Map.of(
                "grant_type", "refresh_token",
                "refresh_token", refreshToken,
                "client_id", clientId));
    }

    private synchronized void tokenRequest(Map<String, String> form) {
        try {
            String body = form.entrySet().stream()
                    .map(e -> enc(e.getKey()) + "=" + enc(e.getValue()))
                    .collect(Collectors.joining("&"));
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://accounts.spotify.com/api/token"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                status = "Auth failed (" + res.statusCode() + "), press K";
                refreshToken = null;
                accessToken = null;
                return;
            }
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            accessToken = o.get("access_token").getAsString();
            expiresAt = System.currentTimeMillis() + (o.get("expires_in").getAsLong() - 60) * 1000;
            if (o.has("refresh_token")) refreshToken = o.get("refresh_token").getAsString();
            saveToken(o.has("scope") ? o.get("scope").getAsString() : SCOPE);
            status = "Connected";
            nextPoll = 0;
        } catch (Exception e) {
            status = "Auth error: " + e.getMessage();
        }
    }

    private synchronized void ensureToken() {
        if (refreshToken != null && (accessToken == null || System.currentTimeMillis() > expiresAt)) refresh();
    }

    // ---------- HTTP helper ----------
    private HttpResponse<String> call(String method, String url, String json) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureToken();
            String tok = accessToken;
            if (tok == null) throw new IllegalStateException("Not connected - press K to connect Spotify.");
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).header("Authorization", "Bearer " + tok);
            if (json != null) b.header("Content-Type", "application/json");
            b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 401 && attempt == 0) { accessToken = null; continue; }
            return r;
        }
        throw new IllegalStateException("Spotify session expired - press K to reconnect.");
    }

    /** Turns a Spotify error response into a message a player can act on. */
    private static String describe(HttpResponse<String> r) {
        String msg = "", reason = "";
        try {
            JsonObject e = JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonObject("error");
            msg = str(e, "message");
            reason = str(e, "reason");
        } catch (Exception ignored) {}
        int c = r.statusCode();
        String low = msg.toLowerCase();
        if (c == 403 && (reason.equals("PREMIUM_REQUIRED") || low.contains("premium")))
            return "Spotify Premium is required to control playback.";
        if (c == 403 && low.contains("scope"))
            return "Missing Spotify permission - press K to reconnect.";
        if (c == 403)
            return "Spotify refused this request" + (msg.isEmpty() ? "." : ": " + msg + ".")
                    + " Personal-tier apps need a Premium owner and at most 5 allowed users.";
        if (c == 404 || reason.equals("NO_ACTIVE_DEVICE"))
            return "No active Spotify device - start playing in the Spotify app first.";
        if (c == 429) return "Spotify rate limit reached - try again in a moment.";
        if (c == 204) return "Nothing is active on Spotify right now.";
        if (c == 401) return "Spotify session expired - press K to reconnect.";
        return "Spotify error " + c + (msg.isEmpty() ? "" : ": " + msg);
    }

    public void toast(String msg) {
        notice = msg;
        noticeUntil = System.currentTimeMillis() + 5000;
    }

    // ---------- polling ----------
    private void pollLoop() {
        while (true) {
            try {
                long now = System.currentTimeMillis();
                if (now >= nextPoll) {
                    nextPoll = now + pollMs;
                    ensureToken();
                    if (accessToken != null) fetchPlayer();
                }
            } catch (Exception e) {
                status = "Error: " + e.getMessage();
            }
            try { Thread.sleep(200); } catch (InterruptedException e) { return; }
        }
    }

    private void forcePoll() {
        nextPoll = System.currentTimeMillis() + 350;
    }

    private void clearTrack() {
        title = null;
        artist = null;
        trackUri = null;
        artUrl = null;
        album = null;
        playing = false;
        progressMs = 0;
        durationMs = 0;
    }

    private void fetchPlayer() throws Exception {
        HttpResponse<String> res = call("GET", API + "/me/player", null);
        int c = res.statusCode();
        if (c == 204) { clearTrack(); status = "Open Spotify on a device to start"; return; }
        if (c == 429 || c >= 500) return;
        if (c != 200) { status = describe(res); return; }

        JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
        if (!o.has("item") || o.get("item").isJsonNull()) { clearTrack(); status = "Nothing playing"; return; }
        JsonObject item = o.getAsJsonObject("item");
        Track t = parseTrack(item, 300);
        album = item.has("album") && item.get("album").isJsonObject() ? str(item.getAsJsonObject("album"), "name") : "";

        boolean isPlaying = o.has("is_playing") && o.get("is_playing").getAsBoolean();
        shuffle = o.has("shuffle_state") && !o.get("shuffle_state").isJsonNull() && o.get("shuffle_state").getAsBoolean();
        String rep = str(o, "repeat_state");
        repeat = rep.isEmpty() ? "off" : rep;

        durationMs = item.has("duration_ms") && !item.get("duration_ms").isJsonNull() ? item.get("duration_ms").getAsLong() : 0;
        progressMs = o.has("progress_ms") && !o.get("progress_ms").isJsonNull() ? o.get("progress_ms").getAsLong() : 0;
        fetchedAt = System.currentTimeMillis();
        trackUri = t.uri();
        artUrl = t.artUrl();
        title = t.name();
        artist = t.artist();
        playing = isPlaying;
        status = isPlaying ? "Playing" : "Paused";
    }

    /** Current playback position, interpolated between polls. */
    public long currentProgress() {
        long p = progressMs;
        if (playing) p += System.currentTimeMillis() - fetchedAt;
        if (durationMs > 0) p = Math.min(p, durationMs);
        return Math.max(0, p);
    }

    // ---------- playback controls ----------
    private void command(String method, String path, String json) {
        io.submit(() -> {
            try {
                HttpResponse<String> r = call(method, API + path, json);
                if (r.statusCode() / 100 == 2) forcePoll();
                else toast(describe(r));
            } catch (Exception e) {
                toast(String.valueOf(e.getMessage()));
            }
        });
    }

    public void previous() { command("POST", "/me/player/previous", null); }

    public void next() { command("POST", "/me/player/next", null); }

    public void togglePlay() {
        boolean was = playing;
        progressMs = currentProgress();
        fetchedAt = System.currentTimeMillis();
        playing = !was;   // optimistic; the next poll corrects it if Spotify refused
        command("PUT", was ? "/me/player/pause" : "/me/player/play", null);
    }

    public void setShuffle(boolean on) {
        shuffle = on;
        command("PUT", "/me/player/shuffle?state=" + on, null);
    }

    public void cycleRepeat() {
        String next = repeat.equals("off") ? "context" : (repeat.equals("context") ? "track" : "off");
        repeat = next;
        command("PUT", "/me/player/repeat?state=" + next, null);
    }

    public void playUri(String uri) {
        JsonObject body = new JsonObject();
        JsonArray arr = new JsonArray();
        arr.add(uri);
        body.add("uris", arr);
        command("PUT", "/me/player/play", body.toString());
        lastQueueAt = 0;
    }

    // ---------- queue ----------
    public void refreshQueue(boolean force) {
        long now = System.currentTimeMillis();
        if (queueLoading || !isConnected()) return;
        if (now - lastQueueAt < (force ? 1500 : 8000)) return;
        lastQueueAt = now;
        queueLoading = true;
        io.submit(() -> {
            try {
                HttpResponse<String> r = call("GET", API + "/me/player/queue", null);
                if (r.statusCode() == 200) {
                    JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                    List<Track> list = new ArrayList<>();
                    if (o.has("queue") && o.get("queue").isJsonArray()) {
                        for (JsonElement el : o.getAsJsonArray("queue")) {
                            if (el.isJsonObject() && list.size() < 30) list.add(parseTrack(el.getAsJsonObject(), 64));
                        }
                    }
                    queue = list;
                    queueError = null;
                    queueLoaded = true;
                } else {
                    queueError = describe(r);
                }
            } catch (Exception e) {
                queueError = String.valueOf(e.getMessage());
            } finally {
                queueLoading = false;
            }
        });
    }

    // ---------- search ----------
    public void search(String q) {
        final String query = q == null ? "" : q.trim();
        if (query.isEmpty()) return;
        final int seq = ++searchSeq;
        lastQuery = query;
        searching = true;
        searched = true;
        searchError = null;
        io.submit(() -> {
            try {
                // Spotify personal-tier apps get at most 10 results per search request.
                HttpResponse<String> r = call("GET", API + "/search?type=track&limit=10&q=" + enc(query), null);
                if (seq != searchSeq) return;
                if (r.statusCode() == 200) {
                    JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                    List<Track> list = new ArrayList<>();
                    JsonObject tracks = o.has("tracks") && o.get("tracks").isJsonObject() ? o.getAsJsonObject("tracks") : null;
                    if (tracks != null && tracks.has("items") && tracks.get("items").isJsonArray()) {
                        for (JsonElement el : tracks.getAsJsonArray("items")) {
                            if (el.isJsonObject()) list.add(parseTrack(el.getAsJsonObject(), 64));
                        }
                    }
                    results = list;
                } else {
                    results = List.of();
                    searchError = describe(r);
                }
            } catch (Exception e) {
                if (seq == searchSeq) { results = List.of(); searchError = String.valueOf(e.getMessage()); }
            } finally {
                if (seq == searchSeq) searching = false;
            }
        });
    }

    // ---------- JSON helpers ----------
    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && !o.get(k).isJsonNull() && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static Track parseTrack(JsonObject it, int minArtWidth) {
        StringBuilder a = new StringBuilder();
        if (it.has("artists") && it.get("artists").isJsonArray()) {
            for (JsonElement el : it.getAsJsonArray("artists")) {
                if (!el.isJsonObject()) continue;
                if (a.length() > 0) a.append(", ");
                a.append(str(el.getAsJsonObject(), "name"));
            }
        }
        if (a.length() == 0 && it.has("show") && it.get("show").isJsonObject()) {
            a.append(str(it.getAsJsonObject("show"), "name"));
        }
        JsonArray imgs = null;
        if (it.has("album") && it.get("album").isJsonObject() && it.getAsJsonObject("album").has("images")
                && it.getAsJsonObject("album").get("images").isJsonArray()) {
            imgs = it.getAsJsonObject("album").getAsJsonArray("images");
        } else if (it.has("images") && it.get("images").isJsonArray()) {
            imgs = it.getAsJsonArray("images");
        }
        String art = imgs != null ? pickImage(imgs, minArtWidth) : null;
        return new Track(str(it, "uri"), str(it, "name"), a.toString(), art);
    }

    /** Smallest image at least minWidth wide, otherwise the largest available. */
    private static String pickImage(JsonArray imgs, int minWidth) {
        String best = null, biggest = null;
        int bestW = Integer.MAX_VALUE, biggestW = -1;
        for (JsonElement el : imgs) {
            if (!el.isJsonObject()) continue;
            JsonObject i = el.getAsJsonObject();
            if (!i.has("url")) continue;
            int w = i.has("width") && !i.get("width").isJsonNull() ? i.get("width").getAsInt() : 0;
            String u = i.get("url").getAsString();
            if (w >= minWidth && w < bestW) { bestW = w; best = u; }
            if (w > biggestW) { biggestW = w; biggest = u; }
        }
        return best != null ? best : biggest;
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
