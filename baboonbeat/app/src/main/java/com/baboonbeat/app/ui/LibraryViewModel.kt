package com.baboonbeat.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.baboonbeat.app.BaboonApp
import android.net.Uri
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.PodcastProgress
import com.baboonbeat.app.data.FeedRepository
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.AllDirectoriesDown
import com.baboonbeat.app.data.DirectoryChain
import com.baboonbeat.app.data.DirectoryEntry
import com.baboonbeat.app.data.LocalAudiobooks
import com.baboonbeat.app.data.Show
import com.baboonbeat.app.data.ITUNES_GENRE_MUSIC
import com.baboonbeat.app.data.defaultDirectoryChain
import com.baboonbeat.app.data.dedupeByFeed
import com.baboonbeat.app.player.PlayerHolder
import com.baboonbeat.app.player.QueueEntry
import com.baboonbeat.app.data.normalizeFeedUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo: FeedRepository = (app as BaboonApp).repo

    /** True once the starter catalogue is seeded and first refresh kicked off. */
    val ready = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun shows(kind: String): Flow<List<Show>> = repo.db.showDao().observeByKind(kind)

    fun show(id: String): Flow<Show?> = repo.db.showDao().observeById(id)

    fun episodes(showId: String): Flow<List<Episode>> = repo.db.episodeDao().observeByShow(showId)

    /** Audiobook chapters: chapter 1 first (publishedAt carries the index). */
    fun episodesAsc(showId: String): Flow<List<Episode>> = repo.db.episodeDao().observeByShowAsc(showId)

    /**
     * Dev-loop import, adb-only (no root/password): scans the app-private dir
     * AND /sdcard/Music/{audio-books,albums}. The latter needs READ_MEDIA_AUDIO,
     * granted once per install via `adb shell pm grant`.
     */
    fun scanLocalMedia(kind: String, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val (sub, label) = if (kind == KIND_MUSIC) "music" to "Track" else "audiobooks" to "Chapter"
            val count = withContext(Dispatchers.IO) {
                LocalAudiobooks.scanAppDir(getApplication(), repo.db, sub, kind, label) +
                    LocalAudiobooks.scanPublicMusicDir(getApplication(), repo.db, kind, label)
            }
            onDone(count)
        }
    }

    fun scanLocalAudiobooks(onDone: (Int) -> Unit = {}) = scanLocalMedia(KIND_AUDIOBOOK, onDone)

    /** On-device import: SAF folder picker result. */
    fun importTree(treeUri: Uri, kind: String, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) {
                try {
                    LocalAudiobooks.importTree(getApplication(), repo.db, treeUri, kind)
                } catch (_: SecurityException) {
                    0
                }
            }
            onDone(count)
        }
    }

    fun select(show: Show, episodeId: String, onPlay: () -> Unit) {
        viewModelScope.launch {
            if (PlayerHolder.select(getApplication(), show, episodeId)) onPlay()
        }
    }

    fun finishPodcasts(showId: String, ids: Set<String>, onDone: (List<PodcastProgress>) -> Unit) {
        viewModelScope.launch {
            onDone(PlayerHolder.finishPodcasts(showId, ids))
        }
    }

    fun restart(show: Show, onPlay: () -> Unit) {
        viewModelScope.launch {
            if (PlayerHolder.restart(getApplication(), show)) onPlay()
        }
    }

    fun seedAndRefresh() {
        viewModelScope.launch {
            repo.ensureSeeded()
            ready.value = true
            repo.refreshAll()
        }
    }

    fun refreshShow(show: Show, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch { onDone(repo.refresh(show)) }
    }

    private suspend fun localMusicQueue(): List<QueueEntry> =
        repo.db.showDao().byKind(KIND_MUSIC)
            .filter { LocalAudiobooks.isLocal(it.feedUrl) }
            .sortedBy { it.title }
            .flatMap { show ->
                repo.db.episodeDao().byShowAsc(show.feedUrl)
                    .map { episode -> QueueEntry(episode, show) }
            }

    /** One continuous, freshly shuffled queue across every local music album. */
    fun shuffleAllMusic(onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val queue = localMusicQueue().shuffled()
            if (queue.isNotEmpty()) PlayerHolder.playShuffledQueue(getApplication(), queue)
            onDone(queue.isNotEmpty())
        }
    }

    /** Resume the saved music queue, its track order, and its saved track position. */
    fun resumeLastMusic(onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            onDone(PlayerHolder.resumeLast(getApplication(), KIND_MUSIC))
        }
    }

    /** Collection-row taps use the resume rule for their media kind. */
    fun resumeCollection(showId: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val show = repo.db.showDao().byId(showId)
            val started = if (show == null) false else when (show.kind) {
                KIND_AUDIOBOOK, KIND_MUSIC -> PlayerHolder.resumeShow(getApplication(), show)
                KIND_PODCAST -> PlayerHolder.resumePodcast(getApplication(), show)
                else -> false
            }
            onDone(started)
        }
    }

    fun addFeed(url: String, kind: String, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch { onDone(repo.addFeed(url.trim(), kind)) }
    }

    // ---------- Podcast discovery (directory chain with fallback) ----------

    private val directoryChain = defaultDirectoryChain()

    data class DiscoverState(
        val loading: Boolean = false,
        val entries: List<DirectoryEntry> = emptyList(),
        /** Which directory actually answered — surfaced in the UI so fallback is visible. */
        val source: String? = null,
        /** Directories tried and failed before the one that answered. */
        val failures: List<String> = emptyList(),
        /** True when EVERY directory failed — distinct from "no results". */
        val exhausted: Boolean = false,
        /** Music mode: Apple Music-genre filter, subscriptions land on the Music tab. */
        val music: Boolean = false,
    )

    val discover = kotlinx.coroutines.flow.MutableStateFlow(DiscoverState())

    fun discoverPopular(music: Boolean = discover.value.music) =
        discoverWith(music) { it.popular(25, if (music) ITUNES_GENRE_MUSIC else null) }

    fun discoverSearch(query: String, music: Boolean = discover.value.music) {
        val q = query.trim()
        if (q.isBlank()) { discoverPopular(music); return }
        discoverWith(music) { it.search(q, if (music) ITUNES_GENRE_MUSIC else null) }
    }

    private fun discoverWith(music: Boolean, call: suspend (DirectoryChain) -> DirectoryChain.Outcome) {
        viewModelScope.launch {
            discover.value = DiscoverState(loading = true, music = music)
            try {
                val outcome = call(directoryChain)
                discover.value = DiscoverState(
                    entries = outcome.entries.dedupeByFeed(),
                    source = outcome.source.name,
                    failures = outcome.failures,
                    music = music,
                )
            } catch (e: AllDirectoriesDown) {
                discover.value = DiscoverState(exhausted = true, failures = e.failures, music = music)
            }
        }
    }

    /** Unsubscribe from anything in the library (podcast feed, audiobook, music).
     *  Stops playback first if this show is what's playing. Files are not deleted. */
    fun unsubscribe(showId: String, onDone: () -> Unit = {}) {
        if (PlayerHolder.state.value.showId == showId) PlayerHolder.stop()
        viewModelScope.launch {
            repo.removeFeed(showId)
            onDone()
        }
    }

    fun subscribe(entry: DirectoryEntry, kind: String = KIND_PODCAST, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch { onDone(repo.addFeed(entry.feedUrl, kind)) }
    }
}
