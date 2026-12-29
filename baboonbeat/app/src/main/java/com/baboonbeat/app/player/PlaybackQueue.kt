package com.baboonbeat.app.player

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.Show

data class QueueEntry(val episode: Episode, val show: Show) {
    fun startMs(resume: Boolean): Long = when {
        !resume || episode.isFinished -> 0L
        episode.positionMs > 0 -> episode.positionMs
        else -> show.skipIntroSec * 1000L
    }

    fun mediaItem(resume: Boolean = true): MediaItem = MediaItem.Builder()
        .setMediaId(episode.id)
        .setUri(episode.localPath ?: episode.audioUrl)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(show.title)
                .setArtworkUri((episode.imageUrl ?: show.imageUrl)?.let(android.net.Uri::parse))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setExtras(Bundle().apply {
                    putString("showId", show.feedUrl)
                    putString("kind", show.kind)
                    putFloat("speed", show.speedPreset)
                    putBoolean("skipSilence", show.skipSilence)
                    putInt("skipIntro", show.skipIntroSec)
                    putLong("startMs", startMs(resume))
                })
                .build()
        ).build()
}

// Input order is newest first. Keep every other unfinished episode in feed order.
internal fun podcastQueue(episodes: List<Episode>, bookmark: String?): List<Episode> {
    val queue = episodes.filterNot { it.isFinished }.toMutableList()
    val partial = queue.firstOrNull { it.id == bookmark && it.positionMs > 0 }
        ?: queue.firstOrNull { it.positionMs > 0 }
    if (partial != null) {
        queue.remove(partial)
        queue.add(0, partial)
    }
    return queue
}

internal fun collectionIndex(episodes: List<Episode>, bookmark: String?): Int {
    val index = episodes.indexOfFirst { it.id == bookmark }
    if (index >= 0) {
        (index until episodes.size).firstOrNull { !episodes[it].isFinished }?.let { return it }
    }
    return episodes.indexOfFirst { !it.isFinished }
}

// Keep Previous available, but don't put completed items in the automatic path.
// Only the explicitly selected checked chapter/track is eligible for replay.
internal fun selectionQueue(kind: String, episodes: List<Episode>, selected: Episode): List<Episode> {
    return episodes.filter { !it.isFinished || (kind != KIND_PODCAST && it.id == selected.id) }
}
