# BaboonBeat

A podcast, audiobook and music player for Android, tuned for long walks.

## Stack

- **Kotlin + Jetpack Compose** (no XML layouts) — fast builds, snappy UI
- **Media3 ExoPlayer + MediaSession** — background playback, lockscreen controls,
  Bluetooth/headphone buttons, media notification
- **Room** — shows, episodes, per-item resume positions
- **OkHttp + native XmlPullParser** — RSS without heavyweight feed libraries
- **Coil** — cover art

## Walk-first features

- Variable speed (0.6x–3.0x) with **per-show presets** — TWiT ships at 1.5x,
  Security Now at 1.3x with a 90-second intro skip
- **Silence skipping** per show (ExoPlayer skip-silence)
- Resume memory: every episode remembers its exact position; finished episodes
  marked automatically on natural end
- Big Now Playing controls (84dp play button, ±10s/30s seek, swipe-free)
- Mini player above the tab bar; media notification + lockscreen controls via MediaSession
- Auto-pauses when headphones unplug; wake lock keeps audio alive screen-off

## Sources

- TWiT network (feeds.twit.tv): TWiT, Security Now, MacBreak Weekly,
  Windows Weekly, This Week in Google — pre-seeded
- Escape Pod — pre-seeded
- Any RSS feed via "+" (audiobook feeds, other podcasts)
- Audiobooks & music from local files: folder of MP3s = one book/album
  (SAF picker, or auto-scan of `/sdcard/Music/{audio-books,albums}`)

## Build

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Install to the phone

```bash
ADB=~/Android/Sdk/platform-tools/adb
$ADB devices                              # must say "device", not "unauthorized"
$ADB install -r app/build/outputs/apk/debug/app-debug.apk
$ADB shell monkey -p com.baboonbeat.app -c android.intent.category.LAUNCHER 1
```

## Roadmap

- Offline downloads (auto-download on Wi-Fi for subscribed shows)
- Local music files via MediaStore
- Loudness normalization / voice boost across sources
- Smart "Walking Mix" queue: podcasts -> audiobook chapter -> music
- Chapter support (MP3 ID3 / Podlove)
- OPDS catalog browser for sci-fi audiobooks (LibriVox, Internet Archive)
