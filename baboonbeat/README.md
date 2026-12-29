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

- Variable speed (0.6x–3.0x) with **per-show presets** — each show remembers
  its own speed, silence-skip and intro-skip settings (e.g. 1.5x with a
  90-second intro skip)
- **Silence skipping** per show (ExoPlayer skip-silence)
- Progress is saved every second. Natural completion checks off each item, including
  the last one. Pausing or skipping ahead keeps the item available to resume.
- Tap a podcast title or **Play** to resume. **Episodes** opens the same list
  from the library or Now Playing. On the current show's list, **Player** brings
  you back to Now Playing without changing playback or losing your place.
- Tap the checkmark in the podcast list or Now Playing to mark a podcast finished
  manually, for example when you skip the credits. Confirm to hide it and remove
  it from the queue.
- Long-press an episode title and choose **Mark this and older as listened** to
  include that row and every episode below it in the same show. Check the date
  and count before confirming. **Undo** briefly restores the batch to the list
  with its saved positions. It does not rewind playback.
- Audiobooks and albums keep completed items visible. Tap a completed chapter or
  track to replay it. To clear the whole collection's progress and play from zero,
  choose **Restart book** or **Restart album** in its ⋮ menu. Tapping the first
  item of a fully completed collection also starts a fresh run.
- One-tap collection resume: tapping an audiobook or music album plays its bookmarked
  chapter/track from the saved position, even after an app restart or listening to
  another collection. The list icon opens individual chapters/tracks; its Resume row
  uses the same bookmark. Podcast shows resume their partially played episode, then
  advance to the newest; with no partial episode they start at the newest unfinished
  episode. Finished podcast episodes are hidden from episode lists, automatic playback
  queues, and media search. Music also
  saves the active queue so
  **Resume last music** restores the same shuffled run after an app restart
- Local-music-only library: **Shuffle all music** clears music-collection bookmarks
  and starts a fresh shuffled queue at 0:00, combining every album into one continuous
  queue; automatic advance and Bluetooth next/previous cross album boundaries without
  another trip to the phone
- Voice: playback service is a MediaLibraryService — its library tree
  (podcasts / audiobooks / music → shows → episodes) is browseable and
  searchable by Gemini, Android Auto, Wear and Bluetooth, so "play X on
  BaboonBeat" resolves by name; per-source speed/skip-silence presets apply
  to voice-started playback too
- Unsubscribe from any show (podcast, audiobook, music) via the ⋮ menu on its
  episode list — confirm dialog, files on the device are never deleted
- Big Now Playing controls (84dp play button, ±10s/30s seek, swipe-free)
- Tap an episode in any list → jumps straight to the full-screen player (back is
  one swipe); mini player above the tab bar for everything else; media
  notification + lockscreen controls via MediaSession
- Auto-pauses when headphones unplug; wake lock keeps audio alive screen-off

## Discovery

- Search + popular chart across online podcast directories — Apple Podcasts first,
  gpodder.net as fallback; if a directory is down/empty the chain tries the next and
  the status line shows which one answered ("via gpodder.net · Apple Podcasts: HTTP
  400 — fell back")
- Subscribe from results with one tap (+ → ✓); already-subscribed shows a tick

## Sources

- Any RSS feed via "+" — podcasts and audiobook feeds alike
- Audiobooks & music from local files: a folder of MP3s is one book/album,
  chapters/tracks as episodes in order — import via the SAF folder picker or
  drop files in `/sdcard/Music/{audio-books,albums}` (auto-scanned)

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
