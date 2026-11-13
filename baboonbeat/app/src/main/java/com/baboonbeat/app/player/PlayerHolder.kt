package com.baboonbeat.app.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.baboonbeat.app.data.BaboonDb
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException

data class QueueEntry(val episode: Episode, val show: Show)

/**
 * Process-wide handle to the service-owned ExoPlayer, plus the UI state flow.
 * Personal app, single user, single player — the singleton pattern keeps the
 * Compose UI trivially simple and synchronous.
 */
object PlayerHolder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    lateinit var db: BaboonDb
        private set

    private var player: ExoPlayer? = null
    private var queuePrefs: android.content.SharedPreferences? = null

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
        scope.launch {
            while (isActive) {
                delay(1000)
                player?.let { cur ->
                    if (cur.isPlaying) {
                        state.update { it.copy(positionMs = cur.currentPosition.coerceAtLeast(0)) }
                        cur.currentMediaItem?.mediaId?.let { id ->
                            val pos = cur.currentPosition
                            scope.launch(Dispatchers.IO) { db.episodeDao().updatePosition(id, pos) }
                        }
                    }
                }
            }
        }
    }

    fun detach() {
        player?.removeListener(listener)
        player = null
        pendingPlay = null
        state.update { UiState() }
    }

    /** Load one show as a queue starting at [startIndex]; resumes saved position. */
    fun play(context: Context, show: Show, episodes: List<Episode>, startIndex: Int) {
        playQueue(context, episodes.map { QueueEntry(it, show) }, startIndex)
    }

    /** Resume a book/album at its own bookmark, or its first unfinished item. */
    suspend fun resumeShow(context: Context, show: Show): Boolean {
        val episodes = db.episodeDao().byShowAsc(show.feedUrl)
        val startIndex = resumeIndex(show.feedUrl, episodes)
        if (startIndex !in episodes.indices) return false
        play(context, show, episodes, startIndex)
        return true
    }

    /** Resume a partial, then newest unfinished; finished episodes stay out of the queue. */
    suspend fun resumePodcast(context: Context, show: Show): Boolean {
        // Finished podcast episodes are hidden and never join automatic playback queues.
        val episodes = db.episodeDao().byShowDesc(show.feedUrl).filterNot { it.isFinished }
        if (episodes.isEmpty()) return false
        val bookmarkedId = bookmarkedEpisodeId(show.feedUrl, episodes)
        val inProgress = episodes.firstOrNull {
            it.id == bookmarkedId && it.positionMs > 0 && !it.isFinished
        } ?: episodes.firstOrNull { it.positionMs > 0 && !it.isFinished }
        val queue = if (inProgress == null) {
            episodes
        } else {
            val newest = episodes.first()
            buildList {
                add(inProgress)
                if (newest.id != inProgress.id) add(newest)
                episodes.forEach { ep ->
                    if (ep.id != inProgress.id && ep.id != newest.id) add(ep)
                }
            }
        }
        play(context, show, queue, 0)
        return true
    }

    /** Resolve the same collection bookmark for the library and chapter-list Resume row. */
    fun resumeIndex(showId: String, episodes: List<Episode>): Int {
        if (episodes.isEmpty()) return -1
        val bookmarkedId = bookmarkedEpisodeId(showId, episodes)
        val bookmarkedIndex = episodes.indexOfFirst { it.id == bookmarkedId }
        if (bookmarkedIndex >= 0 && !episodes[bookmarkedIndex].isFinished) return bookmarkedIndex
        if (bookmarkedIndex >= 0) {
            val nextUnfinished = (bookmarkedIndex + 1 until episodes.size)
                .firstOrNull { !episodes[it].isFinished }
            if (nextUnfinished != null) return nextUnfinished
        }
        return episodes.indexOfFirst { !it.isFinished }.takeIf { it >= 0 } ?: 0
    }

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
    fun playQueue(
        context: Context,
        entries: List<QueueEntry>,
        startIndex: Int,
        resumeSavedPosition: Boolean = true,
    ) {
        if (entries.isEmpty() || startIndex !in entries.indices) return
        saveQueue(entries, entries[startIndex].episode.id)

        val request: (ExoPlayer) -> Unit = { p ->
            val items = entries.map { entry ->
                val ep = entry.episode
                val show = entry.show
                val art = ep.imageUrl ?: show.imageUrl
                MediaItem.Builder()
                    .setMediaId(ep.id)
                    .setUri(Uri.parse(ep.localPath ?: ep.audioUrl))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(ep.title)
                            .setArtist(show.title)
                            .setArtworkUri(art?.let(Uri::parse))
                            .setExtras(Bundle().apply {
                                putString("showId", show.feedUrl)
                                putFloat("speed", show.speedPreset)
                                putBoolean("skipSilence", show.skipSilence)
                                putInt("skipIntro", show.skipIntroSec)
                            })
                            .build()
                    )
                    .build()
            }

            val first = entries[startIndex]
            val resumeMs = if (resumeSavedPosition) first.episode.positionMs else 0L
            val introMs = if (resumeSavedPosition) first.show.skipIntroSec * 1000L else 0L
            p.setMediaItems(items)
            p.setPlaybackSpeed(first.show.speedPreset)
            p.setSkipSilenceEnabled(first.show.skipSilence)
            p.seekTo(startIndex, if (resumeMs > 0) resumeMs else introMs)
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
        playQueue(context, entries, 0, resumeSavedPosition = false)
    }

    /** Restore the last queue of [expectedKind], including its order and current track. */
    suspend fun resumeLast(context: Context, expectedKind: String = KIND_MUSIC): Boolean {
        val prefs = queuePrefs ?: return false
        if (prefs.getString(KEY_QUEUE_KIND, null) != expectedKind) return false
        val ids = savedQueueIds(prefs)
        if (ids.isEmpty()) return false

        val entries = ids.mapNotNull { id ->
            val ep = db.episodeDao().episodeById(id) ?: return@mapNotNull null
            val show = db.showDao().byId(ep.showId) ?: return@mapNotNull null
            if (show.kind == expectedKind) QueueEntry(ep, show) else null
        }
        if (entries.isEmpty()) return false

        val currentId = prefs.getString(KEY_CURRENT_ID, null)
        val startIndex = entries.indexOfFirst { it.episode.id == currentId }.takeIf { it >= 0 } ?: 0
        playQueue(context, entries, startIndex)
        return true
    }

    private fun saveQueue(entries: List<QueueEntry>, currentId: String) {
        val ids = JSONArray()
        entries.forEach { ids.put(it.episode.id) }
        val kind = entries.map { it.show.kind }.distinct().singleOrNull() ?: "MIXED"
        queuePrefs?.edit()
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
        player?.stop()
    }

    fun togglePlayPause() {
        player?.let { if (it.isPlaying) it.pause() else it.play() }
    }

    fun seekBy(deltaMs: Long) {
        player?.let { it.seekTo((it.currentPosition + deltaMs).coerceIn(0, it.duration.coerceAtLeast(0))) }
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
            )
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val prev = state.value.mediaId
            if (prev != null && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                scope.launch(Dispatchers.IO) { db.episodeDao().markFinished(prev) }
            }
            mediaItem?.let {
                applyShowPrefs(it)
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
                )
            ) {
                refreshState(exo)
                val id = exo.currentMediaItem?.mediaId
                if (id != null) {
                    val pos = exo.currentPosition
                    scope.launch(Dispatchers.IO) { db.episodeDao().updatePosition(id, pos) }
                }
            }
        }
    }

    /** Per-show playback prefs ride along in the MediaItem extras — no DB hit mid-walk. */
    private fun applyShowPrefs(item: MediaItem) {
        val p = player ?: return
        val ex = item.mediaMetadata.extras ?: return
        p.setPlaybackSpeed(ex.getFloat("speed", 1f))
        p.setSkipSilenceEnabled(ex.getBoolean("skipSilence", false))
        val introMs = ex.getInt("skipIntro", 0) * 1000L
        if (introMs > 0 && p.currentPosition < 500) p.seekTo(introMs)
    }
}

private const val PREFS_NAME = "playback_queue"
private const val KEY_QUEUE_IDS = "queue_ids"
private const val KEY_CURRENT_ID = "current_id"
private const val KEY_QUEUE_KIND = "queue_kind"
private const val KEY_SHOW_CURRENT_PREFIX = "show_current:"
private const val TAG = "PlayerHolder"

private fun showBookmarkKey(showId: String) = KEY_SHOW_CURRENT_PREFIX + showId
