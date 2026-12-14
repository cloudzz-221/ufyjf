# Now Playing (Fabric, Minecraft 1.21.11)

Three systems in one mod, configured from ONE menu:
- **Spotify Player**: translucent on-screen player with album art, progress, previous / play-pause / next,
  plus a dropdown with your real queue and Spotify search.
- **Follow Alerts**: TikTok LIVE follower alerts from TikFinity ("USERNAME / HAS JOINED / CLOUDZZ COMMUNITY").
- **Song Lyrics**: synced lyrics floating in the world as 3D text, timed to Spotify.

## Keys (rebindable under Options > Controls > "Now Playing")
- **J**: open the Now Playing menu (press J again or Esc to close)
- **K**: connect Spotify (opens your browser once)
- **H**: mouse mode, to click the player, open queue/search, drag and resize it
- The old N menu is gone; everything is in J.

## The J menu
Home page: Follow Alerts, Spotify Player and Song Lyrics cards, plus Quick Settings
(Stream Mode, Hide UI, Stream setup, Reset All). All settings apply instantly and are saved on close.

- **Follow Alerts**: Design (3 designs), Colors (presets + color picker), Look (opacity, glow, size,
  profile icon), Position (move & resize on screen, test alert, reset).
- **Spotify Player**: General (show, style, album art), Appearance (accent, transparency, size),
  Layout (edit mode, lock, reset, open mouse mode), Account (connect / reconnect).
- **Song Lyrics**: General, Positioning, Text Style, Animations, Karaoke, Timing, Advanced (see below).
- **Stream Mode**: a second set of visibility / opacity / size (and lyrics position) values for streaming,
  four presets, and a quick hide-all. Switch with one toggle; TikFinity keeps running.

## Song lyrics
Lyrics come from **LRCLIB** (lrclib.net, free). When a song starts, its lyrics are downloaded once on a
background thread and cached in `config/nowplaying_lyrics_cache` (clear it under Advanced).

- **Fixed position**: each line is placed in front of where you're looking when it starts and stays
  there until the next line. Distance, Height, Horizontal / Vertical position set where.
- **Face the player** only turns the text toward you; it never moves it.
- **Side spread** is the widest angle a line may cover; longer lines shrink to fit.
- **Keep on screen** (optional): a line that's been out of view for a moment glides back in front of you.
- **Text style**: Minecraft / Uniform / resource-pack font (type its id, e.g. `mypack:fancy`), size, line width
  (wrap), colours, opacity, bold, uppercase, outline + colour, drop shadow, background + colour/opacity,
  alignment, letter spacing.
- **Animations**: Pop, Fade, Typewriter, Smooth Reveal, Wave, Static; typewriter speed, animation duration,
  transition (old line fade-out), intensity.
- **Sync typing to song**: typing follows Spotify's position, so pausing pauses it, and seeking or skipping
  updates it. If LRCLIB has word timings, letters appear word by word. If it only has line timings, the
  line is typed evenly across its duration (an estimate, and the menu says so).
- **Karaoke mode**: sung words in your highlight colour, upcoming words dimmer. Word-by-word when word
  timings exist, otherwise the whole current line is highlighted.
- **Timing**: sync offset (+/- 3 s), next-line preview timing, instrumental countdown in long gaps.
- **Advanced**: search fallback, cache size / clear, re-download, render through walls, debug overlay.
- Turn on **"Preview in world while this menu is open"** to tune everything with sample lyrics.

Honest limits:
- Most LRCLIB lyrics are line-timed; word timing only exists for some songs.
- Spotify's position is checked every 2 s while lyrics are showing (3 s otherwise), so a seek shows up within ~2 s.
- Songs LRCLIB doesn't have, or only has unsynced, show a short notice instead of lyrics.

## Setup
1. **Spotify**: developer.spotify.com/dashboard, open your app and set the Redirect URI to exactly
   `http://127.0.0.1:8888/callback`. Put the Client ID in `.minecraft/config/nowplaying.json`.
   Playback controls, queue and search need Premium and an active Spotify device.
2. **TikFinity**: open the TikFinity desktop app and connect it to your LIVE. The mod connects to
   ws://127.0.0.1:21213 on its own (port is in `config/nowplaying_follow.json`).
3. Your existing settings files are kept. New ones: `nowplaying_lyrics.json`, `nowplaying_stream.json`.

## Build the JAR
Option A, GitHub (nothing to install):
1. Upload everything in this folder (including the hidden `.github` folder) to a GitHub repo.
2. Open Actions > "Build mod" and download the `nowplaying-jar` artifact. Use `nowplaying-1.0.0.jar`, not `-sources`.
Option B, on your PC (Java 21 + Gradle 9.2+):
   `gradle wrapper --gradle-version 9.2.1`, then `gradlew.bat build`. The jar is in `build/libs/`.

## Install
Delete the old Now Playing jar, then put the new one in `.minecraft/mods` with Fabric API 0.141.3+1.21.11
(Fabric Loader 0.18.4+).
