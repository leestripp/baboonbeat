package com.baboonbeat.app.player

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.baboonbeat.app.data.BaboonDb
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.PodcastProgress
import com.baboonbeat.app.data.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException

/**
 * Process-wide handle to the service-owned ExoPlayer, plus the UI state flow.
 * Personal app, single user, single player — the singleton pattern keeps the
 * Compose UI trivially simple and synchronous.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PlayerHolder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    lateinit var db: BaboonDb
        private set

    private var player: ExoPlayer? = null
    private var queuePrefs: android.content.SharedPreferences? = null
    private var ticker: Job? = null
    private val progress = Mutex()

    // Room suspends off the main thread. Enqueue writes in player callback order,
    // including the final tick, completion, and any immediate replay.
    private fun writeProgress(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.withLock { block() } }
    }

    private fun savePosition(p: ExoPlayer) {
        val item = p.currentMediaItem ?: return
        if (p.playbackState == Player.STATE_ENDED || p.playbackState == Player.STATE_IDLE) return
        val position = p.currentPosition.coerceAtLeast(0)
        val replaying = p.isPlaying && item.mediaMetadata.extras?.getString("kind") != KIND_PODCAST
        writeProgress { db.episodeDao().updatePosition(item.mediaId, position, replaying) }
    }

    /** Set when play() runs before the service-owned ExoPlayer exists; replayed by attach(). */
    private var pendingPlay: (() -> Unit)? = null

    data class UiState(
        val mediaId: String? = null,
        val title: String = "",
        val artist: String = "",
        val artworkUrl: String? = null,
        val isPlaying: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val speed: Float = 1f,
        val skipSilence: Boolean = false,
        val showId: String? = null,
        val kind: String? = null,
    )

    val state = MutableStateFlow(UiState())

    fun init(context: Context, db: BaboonDb) {
        this.db = db
        queuePrefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun attach(p: ExoPlayer) {
        player = p
        p.addListener(listener)
        refreshState(p)
        pendingPlay?.let { it() }
        pendingPlay = null
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                if (p.isPlaying) {
                    state.update { it.copy(positionMs = p.currentPosition.coerceAtLeast(0)) }
                    savePosition(p)
                }
            }
        }
    }

    fun detach() {
        ticker?.cancel()
        ticker = null
        player?.let(::savePosition)
        player?.removeListener(listener)
        player = null
        pendingPlay = null
        state.update { UiState() }
    }

    /** Re-read after pending completion writes, even for a tap on an old list row. */
    suspend fun select(context: Context, show: Show, episodeId: String): Boolean {
        val episodes = progress.withLock {
            if (show.kind == KIND_PODCAST) db.episodeDao().byShowDesc(show.feedUrl)
            else db.episodeDao().byShowAsc(show.feedUrl)
        }
        val selected = episodes.firstOrNull { it.id == episodeId } ?: return false
        if (show.kind != KIND_PODCAST && selected == episodes.first() && episodes.all { it.isFinished }) {
            return restart(context, show)
        }
        val queue = selectionQueue(show.kind, episodes, selected)
        val index = queue.indexOf(selected)
        if (index < 0) return false
        playQueue(context, queue.map { QueueEntry(it, show) }, index)
        return true
    }

    suspend fun restart(context: Context, show: Show): Boolean {
        if (show.kind == KIND_PODCAST) return false
        if (state.value.showId == show.feedUrl) stop()
        val episodes = progress.withLock {
            db.episodeDao().resetProgress(show.feedUrl)
            db.episodeDao().byShowAsc(show.feedUrl)
        }
        if (episodes.isEmpty()) return false
        playQueue(context, episodes.map { QueueEntry(it, show) }, 0, resumeSavedPosition = false)
        return true
    }

    /** Resume a book/album at its own bookmark, or its first unfinished item. */
    suspend fun resumeShow(context: Context, show: Show): Boolean {
        val episodes = progress.withLock { db.episodeDao().byShowAsc(show.feedUrl) }
        val startIndex = resumeIndex(show.feedUrl, episodes)
        if (startIndex !in episodes.indices) return false
        val queue = episodes.filterNot { it.isFinished }
        playQueue(context, queue.map { QueueEntry(it, show) }, queue.indexOf(episodes[startIndex]))
        return true
    }

    suspend fun resumePodcast(context: Context, show: Show): Boolean {
        val episodes = progress.withLock { db.episodeDao().byShowDesc(show.feedUrl) }
        val queue = podcastQueue(episodes, bookmarkedEpisodeId(show.feedUrl, episodes))
        if (queue.isEmpty()) return false
        playQueue(context, queue.map { QueueEntry(it, show) }, 0)
        return true
    }

    fun resumeIndex(showId: String, episodes: List<Episode>): Int =
        collectionIndex(episodes, bookmarkedEpisodeId(showId, episodes))

    private fun bookmarkedEpisodeId(showId: String, episodes: List<Episode>): String? {
        val prefs = queuePrefs
        return prefs?.getString(showBookmarkKey(showId), null)
            ?: prefs?.getString(KEY_CURRENT_ID, null)?.takeIf { currentId ->
                episodes.any { it.id == currentId }
            }
    }

    /**
     * Play a queue that may span albums. One ExoPlayer queue means automatic
     * advance and Bluetooth next/previous keep working across album boundaries.
     */
    private fun playQueue(
        context: Context,
        entries: List<QueueEntry>,
        startIndex: Int,
        resumeSavedPosition: Boolean = true,
        freshTracks: Boolean = false,
    ) {
        if (entries.isEmpty() || startIndex !in entries.indices) return
        saveQueue(entries, entries[startIndex].episode.id, freshTracks)

        val request: (ExoPlayer) -> Unit = { p ->
            val items = entries.mapIndexed { index, entry ->
                entry.mediaItem(resumeSavedPosition && (!freshTracks || index == startIndex))
            }
            // A single replacement avoids briefly bookmarking or saving position 0
            // on the first item when resuming a later chapter.
            p.setMediaItems(items, startIndex, entries[startIndex].startMs(resumeSavedPosition))
            p.prepare()
            p.playWhenReady = true
            refreshState(p)
        }

        val cur = player
        if (cur == null) {
            // First play after process start: PlaybackService owns the ExoPlayer and is
            // not up yet. Queue the request; attach() replays it once the player exists.
            pendingPlay = { player?.let(request) }
            context.startForegroundService(Intent(context, PlaybackService::class.java))
        } else {
            request(cur)
        }
    }

    /** Start a fresh shuffled run: old music-collection bookmarks do not steer it. */
    fun playShuffledQueue(context: Context, entries: List<QueueEntry>) {
        if (entries.isEmpty()) return
        queuePrefs?.edit()?.let { editor ->
            entries.map { it.show.feedUrl }.distinct().forEach { showId ->
                editor.remove(showBookmarkKey(showId))
            }
            editor.apply()
        }
        playQueue(context, entries, 0, resumeSavedPosition = false, freshTracks = true)
    }

    /** Restore the last queue of [expectedKind], including its order and current track. */
    suspend fun resumeLast(context: Context, expectedKind: String = KIND_MUSIC): Boolean {
        val prefs = queuePrefs ?: return false
        if (prefs.getString(KEY_QUEUE_KIND, null) != expectedKind) return false
        val ids = savedQueueIds(prefs)
        if (ids.isEmpty()) return false

        val freshTracks = prefs.getBoolean(KEY_FRESH_TRACKS, false)
        val entries = progress.withLock {
            val shows = db.showDao().byKind(expectedKind).associateBy { it.feedUrl }
            val episodes = shows.keys.flatMap { db.episodeDao().byShowAsc(it) }.associateBy { it.id }
            ids.mapNotNull { id ->
                val ep = episodes[id] ?: return@mapNotNull null
                QueueEntry(ep, shows.getValue(ep.showId))
            }
        }
        if (entries.isEmpty()) return false

        val currentId = prefs.getString(KEY_CURRENT_ID, null)
        val current = entries.indexOfFirst { it.episode.id == currentId }.coerceAtLeast(0)
        val startIndex = (current until entries.size).firstOrNull { !entries[it].episode.isFinished }
            ?: return false
        val queue = if (freshTracks) entries else entries.filterNot { it.episode.isFinished }
        playQueue(context, queue, queue.indexOf(entries[startIndex]), freshTracks = freshTracks)
        return true
    }

    private fun saveQueue(entries: List<QueueEntry>, currentId: String, freshTracks: Boolean) {
        val ids = JSONArray()
        entries.forEach { ids.put(it.episode.id) }
        val kind = entries.map { it.show.kind }.distinct().singleOrNull() ?: "MIXED"
        queuePrefs?.edit()
            ?.putBoolean(KEY_FRESH_TRACKS, freshTracks)
            ?.putString(KEY_QUEUE_IDS, ids.toString())
            ?.putString(KEY_CURRENT_ID, currentId)
            ?.putString(KEY_QUEUE_KIND, kind)
            ?.putString(showBookmarkKey(entries.first { it.episode.id == currentId }.show.feedUrl), currentId)
            ?.apply()
    }

    private fun savedQueueIds(prefs: android.content.SharedPreferences): List<String> {
        val raw = prefs.getString(KEY_QUEUE_IDS, null) ?: return emptyList()
        return try {
            val json = JSONArray(raw)
            List(json.length()) { json.getString(it) }
        } catch (e: JSONException) {
            Log.w(TAG, "Ignoring malformed saved playback queue", e)
            emptyList()
        }
    }

    /** Stop entirely (e.g. after unsubscribing the show that's playing). */
    fun stop() {
        pendingPlay = null
        player?.stop()
        player?.clearMediaItems()
    }

    fun togglePlayPause() {
        player?.let { p ->
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            if (p.isPlaying) p.pause() else p.play()
        }
    }

    fun seekBy(deltaMs: Long) {
        player?.let { p ->
            val target = (p.currentPosition + deltaMs).coerceAtLeast(0)
            p.seekTo(if (p.duration > 0) target.coerceAtMost(p.duration) else target)
        }
    }

    fun seekToFraction(fraction: Float) {
        player?.let { p ->
            val duration = p.duration.coerceAtLeast(0)
            if (duration > 0) p.seekTo((fraction.coerceIn(0f, 1f) * duration).toLong())
        }
    }

    fun next() = player?.seekToNextMediaItem()
    fun previous() = player?.seekToPreviousMediaItem()

    fun changeSpeed(delta: Float) {
        player?.let { p ->
            val s = (p.playbackParameters.speed + delta).coerceIn(0.6f, 3.0f)
            p.setPlaybackSpeed(s)
            state.update { it.copy(speed = s) }
            persistShowPrefs(speed = s)
        }
    }

    /** Absolute speed select (selector UI). Persists to the show like changeSpeed. */
    fun setSpeed(speed: Float) {
        player?.let { p ->
            val s = speed.coerceIn(0.6f, 3.0f)
            p.setPlaybackSpeed(s)
            state.update { it.copy(speed = s) }
            persistShowPrefs(speed = s)
        }
    }

    fun toggleSkipSilence() {
        player?.let { p ->
            val skip = !p.skipSilenceEnabled
            p.setSkipSilenceEnabled(skip)
            state.update { it.copy(skipSilence = skip) }
            persistShowPrefs(skipSilence = skip)
        }
    }

    private fun persistShowPrefs(speed: Float? = null, skipSilence: Boolean? = null) {
        val showId = state.value.showId ?: return
        scope.launch(Dispatchers.IO) {
            speed?.let { db.showDao().updateSpeed(showId, it) }
            skipSilence?.let { db.showDao().updateSkipSilence(showId, it) }
        }
    }

    private fun refreshState(p: ExoPlayer) {
        val item = p.currentMediaItem
        val meta = item?.mediaMetadata
        state.update {
            it.copy(
                mediaId = item?.mediaId,
                title = meta?.title?.toString() ?: "",
                artist = meta?.artist?.toString() ?: "",
                artworkUrl = meta?.artworkUri?.toString(),
                isPlaying = p.isPlaying,
                positionMs = p.currentPosition.coerceAtLeast(0),
                durationMs = p.duration.coerceAtLeast(0),
                speed = p.playbackParameters.speed,
                skipSilence = p.skipSilenceEnabled,
                showId = meta?.extras?.getString("showId"),
                kind = meta?.extras?.getString("kind"),
            )
        }
    }

    fun finishPodcast(id: String) {
        writeProgress { db.episodeDao().markFinished(id) }
        removePodcasts(setOf(id))
    }

    suspend fun finishPodcasts(showId: String, ids: Set<String>): List<PodcastProgress> =
        progress.withLock {
            val previous = db.episodeDao().finishPodcasts(showId, ids)
            removePodcasts(previous.mapTo(mutableSetOf()) { it.id })
            previous
        }

    fun undoFinishPodcasts(previous: List<PodcastProgress>) {
        writeProgress { db.episodeDao().updatePodcastProgress(previous) }
    }

    private fun removePodcasts(ids: Set<String>) {
        val p = player ?: return
        // A resumed partial can be at the front, separate from the older tail.
        // Remove whole runs from the end so we never play through deleted rows.
        var end = p.mediaItemCount
        while (end > 0) {
            var start = end
            while (start > 0 && p.getMediaItemAt(start - 1).mediaId in ids) start--
            if (start == end) {
                end--
                continue
            }
            // Removing the last active item can otherwise report ENDED for
            // the previous item, even when it was skipped.
            if (end == p.mediaItemCount && p.currentMediaItemIndex >= start) {
                stop()
                return
            }
            p.removeMediaItems(start, end)
            end = start
        }
    }

    private fun completed(item: MediaItem) {
        writeProgress { db.episodeDao().markFinished(item.mediaId) }
        if (item.mediaMetadata.extras?.getString("kind") == KIND_PODCAST) {
            // Let Media3 finish dispatching the transition before editing its queue.
            scope.launch { removePodcasts(setOf(item.mediaId)) }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
                oldPosition.mediaItemIndex != newPosition.mediaItemIndex
            ) {
                oldPosition.mediaItem?.let(::completed)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // A one-item queue and the final item never transition to another item.
            if (playbackState == Player.STATE_ENDED) player?.currentMediaItem?.let(::completed)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.let {
                applyShowPrefs(it, reason)
                queuePrefs?.edit()?.let { editor ->
                    editor.putString(KEY_CURRENT_ID, it.mediaId)
                    it.mediaMetadata.extras?.getString("showId")?.let { showId ->
                        editor.putString(showBookmarkKey(showId), it.mediaId)
                    }
                    editor.apply()
                }
            }
            player?.let { refreshState(it) }
        }

        override fun onEvents(p: Player, events: Player.Events) {
            val exo = p as? ExoPlayer ?: return
            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                )
            ) {
                refreshState(exo)
                savePosition(exo)
            }
        }
    }

    /** Per-show playback prefs ride along in the MediaItem extras — no DB hit mid-walk. */
    private fun applyShowPrefs(item: MediaItem, reason: Int) {
        val p = player ?: return
        val ex = item.mediaMetadata.extras ?: return
        // Stay with the current controls across chapters, including changes
        // made since this queue was created.
        if (state.value.showId != ex.getString("showId") ||
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
        ) {
            p.setPlaybackSpeed(ex.getFloat("speed", 1f))
            p.setSkipSilenceEnabled(ex.getBoolean("skipSilence", false))
        }
        val startMs = ex.getLong("startMs")
        // A gapless auto-transition may already be a few milliseconds into the item.
        if (startMs > 0 && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || p.currentPosition == 0L)) {
            p.seekTo(startMs)
        }
    }
}

private const val PREFS_NAME = "playback_queue"
private const val KEY_FRESH_TRACKS = "fresh_tracks"
private const val KEY_QUEUE_IDS = "queue_ids"
private const val KEY_CURRENT_ID = "current_id"
private const val KEY_QUEUE_KIND = "queue_kind"
private const val KEY_SHOW_CURRENT_PREFIX = "show_current:"
private const val TAG = "PlayerHolder"

private fun showBookmarkKey(showId: String) = KEY_SHOW_CURRENT_PREFIX + showId
