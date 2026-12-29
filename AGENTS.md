# BaboonBeat — Agent Guide

BaboonBeat is a personal Android app: podcast, audiobook and music player tuned
for long walks. Kotlin + Jetpack Compose + Media3 + Room. Single user, single
dev (lee), fast-and-snappy over feature-bloat.

## Layout

```
BaboonBeat/
├── AGENTS.md          ← this file
├── Plan.md            ← roadmap and phase status
├── baboonbeat/        ← the Android app (Gradle project)
│   ├── app/src/main/java/com/baboonbeat/app/
│   │   ├── data/      ← Room entities/DAOs, RSS parser, FeedRepository
│   │   ├── player/    ← PlayerHolder (singleton bridge), PlaybackService
│   │   ├── ui/        ← Compose screens, theme, view model
│   │   ├── BaboonApp.kt, MainActivity.kt
│   └── README.md
```

## Hard-won environment facts (do not rediscover these)

- App project dir: `baboonbeat/` (note the lowercase nested dir).
- **Build**: `cd baboonbeat && JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :app:assembleDebug`
  - Default java is 21 in this shell; JAVA_HOME pins it. Incremental build ~15s.
- APK: `baboonbeat/app/build/outputs/apk/debug/app-debug.apk`
- Motorola updates since 0.7.0 use the **BaboonBeat signing key** in the project
  vault. The Gradle debug APK alone uses a different key. Re-sign a copy with
  `apksigner` using the vault's
  base64 PKCS12, alias and password in memory. Verify the certificate SHA-256
  `4fe81b7fcd25c631a9345d9f3d86177d412c9a7a024a846b6f83aca7113cd5f0`
  before installing with `adb install -r`. Keep secrets out of logs and files.
  Never uninstall to work around a key mismatch without explicit permission.
- adb: `~/Android/Sdk/platform-tools/adb` — NOT on PATH.
- Host shell is `sh`, not bash: **no brace expansion** in `mkdir -p a/{b,c}`;
  plain `<<'EOF'` heredocs work fine. Prefer heredocs over `bash -c '...'` nesting
  (nested quoting mangles content containing apostrophes).
- Kotlin 2.1.21 + KSP: use KSP `2.1.21-2.0.2` (old `1.0.x` scheme is dead) and
  **Room 2.7.1+** — Room 2.6.1 breaks KSP2 with `unexpected jvm signature V`.
- AGP 8.7.3, Gradle 8.10.2 wrapper (copied from /projects/AI/Hive-Mind/hive-android),
  compileSdk/targetSdk 35, minSdk 26, jvmTarget 17.

## Dev loop — Waydroid (the device)

We develop against **Waydroid** (LineageOS 20 / Android 13, x86_64) on this
Ubuntu 26.04 host, not the physical phone. Phone (Motorola edge 30) is for
final smoke tests only.

- `waydroid status` → expect Session RUNNING + Container RUNNING (IP 192.168.240.112).
- Start: `pkexec systemctl start waydroid-container` then
  `nohup waydroid session start >/tmp/waydroid-session.log 2>&1 &`
- Install: `waydroid app install <apk>` (works unprivileged). NOTE: no `-r` flag — plain
  reinstall over an existing install works fine.
- Feeding the app local files (audiobooks): `adb push <dir> /sdcard/Download/` then ONE
  pkexec batch: `waydroid shell --` cp into `/sdcard/Android/data/com.baboonbeat.app/files/audiobooks/`
  + chown to the app uid (stat it from /data/user/0/<pkg>). The app's Audiobooks tab auto-scans
  that dir (LaunchedEffect) — no UI action needed.
- **Root shell** (`waydroid shell -- ...`) goes through pkexec, but a polkit rule
  (`/etc/polkit-1/rules.d/50-waydroid-nopass.rules`) lets lee run waydroid +
  `systemctl ... waydroid-container` with NO password prompt. Verified:
  `pkexec waydroid shell -- id` → `uid=0` instantly. If prompts come back
  (rules wiped), restore that file. Regardless: batch root ops into ONE command —
  never fire pkexec per-call (user has been explicit about this).
- In-container adb: `waydroid adb connect` then `adb connect 192.168.240.112:5555`
  (adb = `~/Android/Sdk/platform-tools/adb`). NOTE: `waydroid adb enable` is NOT a
  valid subcommand on current waydroid (choices are connect/disconnect).
- **Real-device testing**: Motorola edge 30 (`ZY22FFZ2HB`, usb:3-1) —
  `adb -s ZY22FFZ2HB install -r app-debug.apk` works unprivileged. First
  launch pops the runtime-permission dialog; grant via
  `pm grant com.baboonbeat.app android.permission.POST_NOTIFICATIONS` and
  force-stop/relaunch. On-device audiobooks: same adb-only loop as Waydroid
  (`adb push <book-dir> /sdcard/Music/audio-books/` + `pm grant ... READ_MEDIA_AUDIO`).
  NOTE: phone `dumpsys media_session` prints `state=PLAYING(3)` (not `state=3`)
  — adjust grep patterns.
- **NEVER use pkexec/root for file staging** (lee has been explicit: no password
  prompts, ever). Dev loop for local media is 100% adb: `adb push <dir>
  /sdcard/Music/audio-books` (or `.../Music/albums` for music), then
  `adb shell pm grant com.baboonbeat.app android.permission.READ_MEDIA_AUDIO`.
  The app's `LocalAudiobooks.scanPublicMusicDir` reads those dirs — no root,
  no SAF picker needed in the dev loop. `pkexec waydroid shell` is LAST RESORT
  only if lee explicitly approves that specific call.
- **Container FREEZE gotcha (bit us 2026-10-03)**: `waydroid status` shows
  `Container: FROZEN` and every `adb shell` hangs (times out, no output) —
  usually triggered by hammering the container with uiautomator dumps/screencaps
  WHILE ExoPlayer is actively playing audio. Recovery: `waydroid session stop`,
  wait ~5s, `nohup waydroid session start >/tmp/waydroid-session.log 2>&1 &`,
  poll `waydroid status` until Container RUNNING, then `adb connect` again.
  Prevention: while audio plays, keep adb traffic light (dumpsys media_session is
  fine; skip uiautomator/screencap until paused) and wrap every adb call in
  `timeout` so one hang can't wedge the whole script.
- Screenshots: `waydroid shell -- screencap -p /sdcard/shot.png`, then pull via
  `waydroid shell -- cat /sdcard/shot.png > /tmp/shot.png` (or adb pull).

## Architecture rules

- `PlayerHolder` (object singleton) is the ONLY bridge between the service-owned
  ExoPlayer and the UI. Compose reads `PlayerHolder.state` (StateFlow); it never
  touches ExoPlayer directly.
- Per-show prefs (speed, skipSilence, skipIntro) travel in `MediaItem`
  `MediaMetadata.extras` — never hit Room mid-playback to apply them.
- `MediaItem.mediaId` == `Episode.id` (guid or audio-url fallback). That identity
  is how progress is saved/marked-finished; don't change it casually.
- Collection rows use `LibraryViewModel.resumeCollection()`. Audiobooks/music go through
  `PlayerHolder.resumeShow()`: a per-show bookmark in `playback_queue` prefs stores the
  active episode id, while Room stores its exact position. Use `resumeIndex()` for any
  collection-level Resume UI so both entry points agree. Podcasts use `resumePodcast()`:
  resume the bookmarked/newest partial episode, put the newest unfinished episode next
  in the queue, or start at the newest unfinished episode when no partial exists. Every
  row offers manual selection via Episodes for podcasts or the list icon for
  books and music. Finished podcast episodes must stay
  hidden/excluded in all three paths: `EpisodeScreen`, `resumePodcast()`, and MediaLibrary
  browse/search. Feed upserts use `OnConflictStrategy.IGNORE`, so refreshes preserve the
  finished flag. Podcasts stream; there is no downloaded podcast file-deletion path.
- Shuffle-all MUST use `playShuffledQueue()`, not plain `playQueue()`: it clears the
  per-music-show bookmarks and ignores the first track's old position so the new shuffled
  run starts at 0:00. Normal collection/queue playback keeps its resume position.
- Podcast discovery = `DirectoryChain` over `PodcastDirectory` impls (data/PodcastDirectory.kt).
  Implementations THROW on any failure (network, bad status, empty results) — that's the
  signal the chain uses to fall through to the next directory. Never return partial/empty
  lists silently from a directory. First non-empty result wins; don't merge across directories.
- Apple chart→lookup gotcha (2026-10-04): the numeric store id is `id.attributes.im:id`;
  `id.label` is a PAGE URL. One bad id in the batch 400s Apple's `lookup` with
  "Invalid value(s) for key(s): [itunesId]". Filter digits-only before the batch call.
- Apple search/chart endpoints occasionally 400 under burst — that's WHAT the gpodder
  fallback is for; don't "fix" it by removing Apple from the chain.
- RSS parsing is our own `RssParser` (XmlPullParser, no feed library). Handles
  RSS 2.0 + iTunes namespace (TWIT feeds use `itunes:duration` "H:MM:SS" and
  `itunes:image href`; Escape Pod is plain RSS with `type="audio/mpeg"` enclosures
  and NO duration tag — durationSec=0 there is expected, don't "fix" the parser).
- Feed upserts use `OnConflictStrategy.IGNORE` for episodes so re-parsing a feed
  never clobbers saved progress.

## Production bugs this architecture has already caught (don't regress)

1. **Cold-start play no-op**: `PlayerHolder.play()` must not read `player` before the
   service exists. The service owns the ExoPlayer; `play()` queues `pendingPlay` and
   starts the service; `attach()` drains the queue. Test: fresh process → tap episode
   → must play (check `dumpsys media_session` shows a session).
2. **FGS timeout crash**: `PlaybackService.onCreate` must call `startForeground()`
   synchronously — before building ExoPlayer/session. Media3's notification provider
   posts too late to satisfy startForegroundService's deadline. Symptom was a
   `ForegroundServiceDidNotStartInTimeException` ~30s after first play.

## Testing checklist (after any change)

1. `./gradlew :app:assembleDebug` — BUILD SUCCESSFUL, zero `e:` lines.
2. `waydroid app install -r <apk>` exit 0.
3. Launch: `monkey -p com.baboonbeat.app -c android.intent.category.LAUNCHER 1`,
   `pidof` non-empty.
4. Screenshot → actually look at it (read_image). Check: podcast list populated,
5. **GOTCHA — Waydroid media volume (bit us 2026-10-03)**: Android's
   STREAM_MUSIC volume inside Waydroid is independent of host PulseAudio volume
   and can be near-zero while the host shows 100%. Symptom looks exactly like
   "playback does nothing". Check in order before touching app code:
   - `adb shell dumpsys media_session` → session present, state=3, position advancing
   - `adb shell dumpsys audio | grep -A3 STREAM_MUSIC` → not muted, real volume
   - in-Android Settings → Sound → media slider (the actual culprit this time)
   - host: `pactl list sink-inputs` → "Waydroid" stream present, not corked, 100%
   - proof audio data flows: `timeout 5 parec --device=<default-sink.monitor>
     --rate=48000 --channels=2 --format=s16le > /tmp/m.raw` then check peak > 0
     (parec has NO --duration flag — use `timeout`).
   episode list populated, mini-player appears on tap-play.
5. logcat for crashes: `waydroid logcat -d | grep -i baboonbeat` or tag filter.

## Conventions

- Dark theme only (olive-on-dark `BaboonColors` in ui/Theme.kt) — OLED battery.
- Walk-first UI: minimum tappable target 44dp; Now Playing play button is 84dp.
- Keep dependencies minimal. No DI framework, no coroutines Flow in DB layer
  beyond Room's own — the singleton pattern is a deliberate choice for a
  single-user app, not a gap to fill.
