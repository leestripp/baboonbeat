package com.baboonbeat.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.baboonbeat.app.BaboonApp
import android.net.Uri
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.FeedRepository
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.LocalAudiobooks
import com.baboonbeat.app.data.Show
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
            val appPrivate = LocalAudiobooks.scanAppDir(getApplication(), repo.db, sub, kind, label)
            val publicMusic = LocalAudiobooks.scanPublicMusicDir(getApplication(), repo.db, kind, label)
            onDone(appPrivate + publicMusic)
        }
    }

    fun scanLocalAudiobooks(onDone: (Int) -> Unit = {}) = scanLocalMedia(KIND_AUDIOBOOK, onDone)

    /** On-device import: SAF folder picker result. */
    fun importAudiobookTree(treeUri: Uri, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch { onDone(LocalAudiobooks.importTree(getApplication(), repo.db, treeUri)) }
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

    fun addFeed(url: String, kind: String, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch { onDone(repo.addFeed(url.trim(), kind)) }
    }
}
