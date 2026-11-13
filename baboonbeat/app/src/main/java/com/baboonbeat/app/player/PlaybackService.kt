package com.baboonbeat.app.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.baboonbeat.app.BaboonApp
import com.baboonbeat.app.MainActivity
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.Show
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Hosts the ExoPlayer + MediaSession (lockscreen, BT buttons, media notification)
 * AND exposes the Room library as a browsable/searchable MediaBrowser tree
 * (root → kinds → shows → episodes). That tree is what lets Gemini, Android
 * Auto, Wear etc. resolve "play X on BaboonBeat" by name.
 */
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db get() = (application as BaboonApp).db

    override fun onCreate() {
        super.onCreate()
        // startForegroundService() demands startForeground() within seconds. Media3's
        // notification provider only posts once media is prepared, which can be too
        // late on a cold start — so we promote ourselves immediately and let Media3
        // replace this stub with the real media notification.
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(
            NOTIFICATION_ID,
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(com.baboonbeat.app.R.drawable.ic_launcher)
                .setContentTitle("BaboonBeat")
                .setContentIntent(
                    PendingIntent.getActivity(
                        this, 0, Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
                .build()
        )
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)      // pause when headphones unplug
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .setWakeMode(C.WAKE_MODE_LOCAL)         // keep CPU alive on long walks, screen off
            .build()

        val sessionActivity = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(sessionActivity)
            .build()
        this.player = player
        PlayerHolder.attach(player)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        scope.cancel()
        PlayerHolder.detach()
        session?.release()
        session = null
        super.onDestroy()
    }

    // ---------- library tree ----------

    private fun kindItem(kind: String) = browsableItem(
        id = "kind:$kind",
        title = when (kind) {
            KIND_AUDIOBOOK -> "Audiobooks"
            KIND_MUSIC -> "Music"
            else -> "Podcasts"
        },
    )

    private fun browsableItem(id: String, title: String, artist: String? = null, image: String? = null) =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setArtworkUri(image?.let(Uri::parse))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    private fun playableItem(ep: Episode, show: Show?): MediaItem {
        val image = ep.imageUrl ?: show?.imageUrl
        return MediaItem.Builder()
            .setMediaId(ep.id)
            .setUri(ep.localPath ?: ep.audioUrl)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(ep.title)
                    .setArtist(show?.title)
                    .setArtworkUri(image?.let(Uri::parse))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        scope.launch {
            try {
                f.set(block())
            } catch (e: Exception) {
                f.setException(e)
            }
        }
        return f
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            LibraryResult.ofItem(
                browsableItem(ROOT_ID, "BaboonBeat"),
                params,
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            val items: List<MediaItem> = when {
                parentId == ROOT_ID -> listOf(kindItem(KIND_PODCAST), kindItem(KIND_AUDIOBOOK), kindItem(KIND_MUSIC))
                parentId.startsWith("kind:") -> db.showDao().byKind(parentId.removePrefix("kind:"))
                    .map { browsableItem(it.feedUrl, it.title, it.author, it.imageUrl) }
                else -> {
                    val show = db.showDao().byId(parentId)
                    val eps = if (show?.kind == KIND_PODCAST) {
                        db.episodeDao().byShowDesc(parentId).filterNot { it.isFinished }
                    } else {
                        db.episodeDao().byShowAsc(parentId)
                    }
                    eps.map { playableItem(it, show) }
                }
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            when {
                mediaId == ROOT_ID -> LibraryResult.ofItem(browsableItem(ROOT_ID, "BaboonBeat"), null)
                mediaId.startsWith("kind:") -> LibraryResult.ofItem(kindItem(mediaId.removePrefix("kind:")), null)
                else -> {
                    val ep = db.episodeDao().episodeById(mediaId)
                    if (ep != null) {
                        LibraryResult.ofItem(playableItem(ep, db.showDao().byId(ep.showId)), null)
                    } else {
                        db.showDao().byId(mediaId)?.let { LibraryResult.ofItem(browsableItem(it.feedUrl, it.title, it.author, it.imageUrl), null) }
                            ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
                    }
                }
            }
        }

        // Search is two-phase per MediaBrowser contract: accept here, deliver in onGetSearchResult.
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = future { LibraryResult.ofVoid() }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            val q = query.trim()
            // Episodes first (they're what starts playback), then matching shows as browsable.
            val eps = db.episodeDao().searchByTitle(q).mapNotNull { ep ->
                val show = db.showDao().byId(ep.showId)
                if (show?.kind == KIND_PODCAST && ep.isFinished) null else playableItem(ep, show)
            }
            val shows = db.showDao().searchByTitle(q).map { browsableItem(it.feedUrl, it.title, it.author, it.imageUrl) }
            LibraryResult.ofItemList(ImmutableList.copyOf(eps + shows), params)
        }

        /**
         * Resolve mediaIds to full playable items (localPath ?: audioUrl) and apply
         * the per-show speed/skip-silence preset — the voice path gets the same
         * per-source settings as the UI path.
         */
        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = future {
            mediaItems.map { item ->
                if (item.localConfiguration != null) {
                    item
                } else {
                    db.episodeDao().episodeById(item.mediaId)?.let { ep ->
                        val show = db.showDao().byId(ep.showId)
                        if (item == mediaItems.first()) {
                            // Voice path gets the same per-source settings as the UI path.
                            player?.setPlaybackSpeed(show?.speedPreset ?: 1.0f)
                            player?.setSkipSilenceEnabled(show?.skipSilence ?: false)
                        }
                        playableItem(ep, show)
                    } ?: item
                }
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 0xBAB00
        private const val ROOT_ID = "baboonbeat-root"
    }
}
