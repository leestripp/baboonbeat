# BaboonBeat — Plan

Mission: a fast, walk-first podcast/audiobook/music player for lee's long walks.
TWiT network for tech news (Leo Laporte), sci-fi audiobooks from free legal
sources (Escape Pod, LibriVox, Internet Archive), music collection TBD.

## Guiding principles

1. **Walk-first UX** — every feature judged by "can I use this one-handed,
   outdoors, without reading the screen?"
2. **Snappy** — cold start < 1s, no spinners where a cache can serve, dark OLED theme.
3. **Single user** — no accounts, no sync server, no DI ceremony. Singletons are fine.
4. **Free & legal sources only** for audiobooks (LibriVox, Internet Archive, Escape Artists).

## Phase 0 — Foundation ✅ (2026-10-03)

- [x] Gradle project: Kotlin 2.1.21, AGP 8.7.3, Compose BOM 2024.12.01
- [x] Room DB: `shows` (per-show speed/skipIntro/skipSilence) + `episodes` (progress, finished, localPath)
- [x] Hand-rolled RSS parser (RSS 2.0 + iTunes ns) — verified live against TWiT & Escape Pod
- [x] Media3 ExoPlayer in foreground `PlaybackService`, MediaSession (lockscreen/BT controls)
- [x] `PlayerHolder` singleton + StateFlow UI state; per-show prefs via MediaItem extras
- [x] Compose UI: 3 tabs (Podcasts/Audiobooks/Music), show → episode list, Now Playing, mini-player
- [x] Pre-seeded: TWiT, Security Now (90s intro skip @1.3x), MacBreak Weekly, Windows Weekly,
      This Week in Google (all ~1.4-1.5x + skip-silence), Escape Pod
- [x] Progress auto-save every 1s while playing; auto-mark-finished on natural end
- [x] APK builds clean (21MB); **installed + launched in Waydroid**

## Phase 1 — Waydroid dev loop (in progress)

- [x] Waydroid 1.6.2 installed (official repo; not in Ubuntu 26.04 repos), LineageOS 20 x86_64 image
- [x] Container + session running; `waydroid app install` works
- [x] Full smoke test in Waydroid: launch → feeds load → tap episode → audio plays →
      progress bar moves → reopen resumes position (verified via dumpsys media_session:
      state=3 playing, 1.5x preset applied, resume at ~117s after force-stop)
- [x] Document the exact adb/waydroid command set in AGENTS.md + verify it end-to-end
- [x] Verify streaming audio actually plays in Waydroid (ExoPlayer software decoders OK)
- [x] **Bug found by smoke test #1**: first-ever play silently no-op'd — `play()` read
      `player ?: return` before the service existed, and only the service creates the
      player. Fixed: `pendingPlay` queue, drained by `attach()`.
- [x] **Bug found by smoke test #2**: `ForegroundServiceDidNotStartInTimeException` —
      Media3 only posts its notification after media prepares, too late for
      startForegroundService's deadline. Fixed: immediate `startForeground()` stub in
      `PlaybackService.onCreate`; Media3 replaces it with the real media notification.

## Phase 1.5 — Podcast discovery ✅ (2026-10-04)

- [x] Directory abstraction: `PodcastDirectory` interface (search + popular), implementations
      throw on ANY failure so the chain can fall through
- [x] `DirectoryChain` fallback: tries Apple Podcasts → gpodder.net until one returns
      non-empty results; first success wins (no cross-directory merge → no dupes)
- [x] Apple Podcasts: `/search` (term/media/limit) + popular via chart RSS → batch
      `lookup?id=a,b,c` (numeric store id is in `id.attributes.im:id`, NOT `id.label`
      — one malformed id 400s the whole batch with "Invalid value(s) for key(s): [itunesId]")
- [x] gpodder.net: `/search.json?q=` + `/toplist/N.json` (keyless, open directory)
- [x] Discover screen (search icon on Podcasts tab): popular chart on entry, IME-search,
      subscribe (+ → ✓, already-subscribed detected via normalized feed-url compare)
- [x] Fallback is VISIBLE: status line shows "via X · Y: <error> — fell back"; total outage
      shows every directory's failure reason
- [x] Verified live: popular + search via Apple on the Motorola; gpodder fallback observed
      on both devices when Apple 400'd (pre-fix)
- [x] Music mode: Discover screen gets Podcasts/Music chips — Music filters Apple to the
      Music store genre (genreId=1310; chart path /genre=1310/) and subscriptions land on
      the Music tab (kind=MUSIC). gpodder has no genre filter; its query search still applies.
- [ ] Podcast Index directory (needs a registered API key+secret — not embeddable in a
      public repo; add behind a user-entered key later if wanted)
- [ ] Internet Archive / Jamendo / FMA music browsing (real CC song catalogs — IA and
      FMA keyless, Jamendo needs a free key; bigger job than directory search)

## Phase 1.6 — Voice control (Gemini era) — in progress

Google Assistant was removed from Android 2026-09-04; Gemini is the voice
interface. Media control goes through the same MediaSession machinery, so the
plan is platform work, not Assistant-specific work.

- [x] MediaLibraryService upgrade (PlaybackService): expose the Room library as a
      browsable/searchable MediaBrowser tree — root → Podcasts/Audiobooks/Music →
      shows → episodes — so "play X on BaboonBeat" resolves by name via Gemini,
      Android Auto, Wear, etc. onAddMediaItems resolves mediaId → playable item
      (localPath ?: audioUrl) and applies the per-show speed/skip-silence preset.
- [x] Verify: service boots, playback regression-clean, library tree visible to
      controllers (dumpsys media_session: session live, state=PLAYING after tap).
- [ ] Hands-on Gemini voice test for lee ("play Escape Pod on BaboonBeat",
      "pause") — needs his voice; everything on our side is in place.
- [ ] AppFunctions (Android 16+, API 36) — "set speed", "download episode" style
      app-specific voice actions. DEFERRED: edge 30 runs Android 14 (SDK 34);
      revisit if it gets an Android 16 upgrade. No App Actions (sunset with
      Assistant).

## Phase 2 — Downloads (next feature)

- [ ] Per-episode download button → DownloadManager or WorkManager+OkHttp into app files dir
- [ ] `Episode.localPath` already in schema — player already prefers it (`ep.localPath ?: ep.audioUrl`)
- [ ] Auto-download new episodes on Wi-Fi for shows with flag `autoDownload` (needs
      schema v2 + Room migration, or `@ColumnInfo defaultValue` + fallbackToDestructive)
- [ ] Downloaded badge on episode rows; delete-when-finished option

## Phase 3 — Audiobooks
- [x] Local-folder import: folder of mp3s = ONE show, chapters as episodes (ascending order) — works for audiobooks AND music albums
- [x] Dev loop: adb push to /sdcard/Music/{audio-books,albums} + pm grant READ_MEDIA_AUDIO (no root)
- [x] One-tap collection resume: audiobook/album rows remember the active chapter/track
      independently and resume its saved position; list icon retains manual item selection
- [x] Podcast show resume: partially played episode first, newest unfinished episode next;
      if no partial exists, start at the newest unfinished. Finished podcast episodes are
      hidden from episode lists, playback queues, and media search
- [x] SAF folder picker (folder icon on Audiobooks/Music tabs) for on-device import
- [ ] Internet Archive advanced-search browser (e.g. sci-fi audiobook collections) (local import done 2026-10-03)
- [x] Local folder import: one folder = one book (Show, kind=AUDIOBOOK), one mp3 = one chapter
      (Episode, localPath). Two paths: SAF folder picker (folder icon on Audiobooks tab) +
      auto-scan of app-private `files/audiobooks/` (dev loop: adb push, no permissions).
      Chapters ordered ASC via `observeByShowAsc`; publishedAt carries the chapter INDEX
      (UI hides dates < year-2000). Deterministic `local://<book>/<file>` ids keep progress
      across rescans; show INSERT IGNORE never clobbers per-book prefs.

- [ ] LibriVox API browser (JSON API, public domain sci-fi)
- [ ] Internet Archive advanced-search browser (e.g. sci-fi audiobook collections)
- [ ] OPDS catalog support (generic; feeds added via "+" already work)
- [ ] Chapter navigation: MP3 ID3v2 chapters + Podlove simple chapters; chapter jump UI in Now Playing
- [ ] Bookmark support (custom named positions inside long books)

## Phase 4 — Music
- [x] Shuffle starts a fresh run at 0:00 and clears old music-collection bookmarks
- [ ] Reuse the LocalAudiobooks importer shape: one folder = one album (one item), tracks in
      order. Same Show/Episode model, kind=MUSIC — user confirmed albums should group like books.

- [ ] Local files via MediaStore (Music tab): albums/artists/genres browse, enqueue into walking mix
- [ ] Optional: user drops files into a folder, app mirrors as a "show" of kind MUSIC

## Phase 5 — Walking Mix & walk polish

- [ ] Smart queue: newest unplayed podcasts → current audiobook chapter → music, auto-advance
- [ ] Voice boost / loudness normalization toggle (LoudnessEnhancer or per-item gain)
- [ ] Shake-to-skip + volume-key skip (configurable) for pocket/glove use
- [ ] "Stop at end of chapter/episode" timer
- [ ] Playback stats (km-walked-equivalent? hours this week)

## Phase 6 — Release polish

- [x] Adaptive launcher icon with the baboon in lime headphones and a monochrome themed icon
- [ ] R8 minify + release build, signed with lee's keystore
- [ ] Physical-phone smoke test (Motorola edge 30 via adb)

## Open questions for lee

- Music source: local files only, or also a self-hosted server (Navidrome/Subsonic API)?
- Downloads storage cap? (podcasts ~60MB/episode at TWiT's 3h length)
- Chapter format priority: MP3 ID3 chapters vs Podlove?
