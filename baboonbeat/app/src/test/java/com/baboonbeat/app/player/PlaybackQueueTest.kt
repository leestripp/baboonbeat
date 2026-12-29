package com.baboonbeat.app.player

import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.Show
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackQueueTest {
    private fun item(id: String, ms: Long = 0, done: Boolean = false) =
        Episode(id, "show", id, null, id, null, 0, 0, ms, done)

    private val finished = item("finished", 9876, true)
    private val latest = item("latest")
    private val partial = item("partial", 8000)
    private val older = item("older", 12000)
    private val feed = listOf(finished, latest, partial, older)

    @Test fun podcastPrefersBookmarkedPartialThenNewestUnfinished() {
        assertEquals(listOf(older, latest, partial), podcastQueue(feed, older.id))
        assertEquals(listOf(partial, latest, older), podcastQueue(feed, finished.id))
        assertEquals(listOf(latest), podcastQueue(listOf(finished, latest), null))
    }

    @Test fun stalePodcastTapCannotRequeueFinishedEpisode() {
        assertEquals(emptyList<Episode>(), podcastQueue(listOf(finished), finished.id))
        assertEquals(feed.drop(1), selectionQueue(KIND_PODCAST, feed, finished))
    }

    @Test fun completionDoesNotWrapBackToStart() {
        assertEquals(-1, collectionIndex(emptyList(), null))
        assertEquals(-1, collectionIndex(listOf(finished), finished.id))
        assertEquals(1, collectionIndex(feed, finished.id))
        assertEquals(3, collectionIndex(feed, older.id))
        assertEquals(0, collectionIndex(listOf(partial, finished), finished.id))
    }

    @Test fun explicitReplayIncludesOnlyTheSelectedCompletedChapterOrTrack() {
        val items = listOf(finished, partial, item("done", done = true))
        for (kind in listOf(KIND_AUDIOBOOK, KIND_MUSIC)) {
            assertEquals(listOf(partial), selectionQueue(kind, items, partial))
            assertEquals(listOf(finished, partial), selectionQueue(kind, items, finished))
        }
    }

    @Test fun startsRespectPartialPositionsButReplayAndShuffleStartFresh() {
        val show = Show("show", "Show", null, null, KIND_AUDIOBOOK, skipIntroSec = 90)
        assertEquals(8000L, QueueEntry(partial, show).startMs(true))
        assertEquals(90000L, QueueEntry(latest, show).startMs(true))
        assertEquals(0L, QueueEntry(finished, show).startMs(true))
        assertEquals(0L, QueueEntry(partial, show).startMs(false))
    }
}
