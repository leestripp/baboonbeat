# BaboonBeat

![BaboonBeat — we slap the bongos so you don't have to](resources/banner.png)

<p>
  <img src="icon-192.png" align="right" width="96" alt="BaboonBeat icon" />
</p>

A fast, walk-first **podcast, audiobook and music player for Android**.

One app for the whole long-walk audio diet: subscribe to any podcast by RSS
feed, import audiobooks and albums from local files, and play everything with
per-source presets (speed, silence skipping, intro skip) that remember
themselves. No accounts, no sync server, no bloat — a single-user app built
for one-handed, outdoors, eyes-off use.

**Version 0.10.0** — see [Plan.md](Plan.md) for the roadmap.

## Features

- **Podcasts** — subscribe to any RSS 2.0 + iTunes feed (hand-rolled parser,
  no feed library) via the "+" button — or **discover** them: search + popular
  chart across online directories (Apple Podcasts, gpodder.net) with automatic
  fallback — if one directory is down the next answers, and the app tells you
  which one served the results
- **Play or browse** — tap a show title or **Play** to resume. **Episodes**
  opens the list from the library or Now Playing. Tap **Player** to return
  without interrupting playback.
- **Catch up** — finished podcasts stay hidden. Long-press an episode to mark
  it and all older episodes in that show as listened, with a count and Undo.
- **Replay** — restart an audiobook or album from its menu, or tap the first
  item of a completed collection to listen again.
- **Audiobooks & music** — a folder of MP3s is one book/album, chapters as
  episodes in order; import via SAF folder picker or drop files in
  `/sdcard/Music/audio-books|albums` (auto-scanned). Music is local audio only:
  **Shuffle all** builds one continuous queue across every album, and **Resume**
  restores its track order and position
- **Per-show playback presets** — variable speed (0.6x–3.0x), silence skipping
  and intro-skip travel in the media item, applied instantly without touching
  the database mid-playback
- **Resume memory** — every episode/book remembers its exact position,
  auto-marked finished on natural end; survives force-stops and reboots
- **Real background playback** — Media3 ExoPlayer foreground service with
  MediaSession: lockscreen controls, Bluetooth/headphone buttons, media
  notification, auto-pause on unplug
- **OLED dark theme**, 44dp+ tappable targets, 84dp Now Playing play button

## Tech stack

- Kotlin 2.1 + Jetpack Compose (no XML layouts)
- Media3 ExoPlayer + MediaSession · Room + KSP · OkHttp · Coil
- AGP 8.7.3, Gradle 8.10.2, compileSdk/targetSdk 35, minSdk 26
- No DI framework, no feed-parsing library — deliberate, for a single-user app

## Build & install

```bash
cd baboonbeat
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :app:assembleDebug
# APK: baboonbeat/app/build/outputs/apk/debug/app-debug.apk
```

```bash
ADB=~/Android/Sdk/platform-tools/adb
$ADB install -r baboonbeat/app/build/outputs/apk/debug/app-debug.apk
$ADB shell monkey -p com.baboonbeat.app -c android.intent.category.LAUNCHER 1
```

## Repo layout

```
BaboonBeat/
├── README.md     ← this file
├── Plan.md       ← roadmap and phase status
├── AGENTS.md     ← dev-loop commands, architecture rules, gotchas (agent + human guide)
├── icon-192.png  ← project avatar (from the baboon launcher artwork)
├── baboonbeat/   ← the Android app (Gradle project)
│   └── README.md ← app-level detail (stack, sources, features)
└── media/        ← local test content (gitignored)
```

## Roadmap (next up)

Offline downloads with auto-download on Wi-Fi → music via MediaStore →
"Walking Mix" smart queue (podcasts → book chapter → music) → chapter support
(MP3 ID3 / Podlove) → LibriVox / Internet Archive / OPDS browsers →
release build on the Motorola edge 30.

Full phase detail in [Plan.md](Plan.md).

## License

[MIT](LICENSE) — © 2026 Lee Stripp and daedalus.
