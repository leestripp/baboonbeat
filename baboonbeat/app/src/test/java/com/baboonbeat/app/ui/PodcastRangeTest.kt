package com.baboonbeat.app.ui

import com.baboonbeat.app.data.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastRangeTest {
    private fun episode(i: Int) =
        Episode("ep$i", "show", "Episode $i", null, "audio$i", null, 0, i.toLong())

    private val newest = episode(3)
    private val cutoff = episode(2)
    private val oldest = episode(1).copy(positionMs = 15000)
    private val feed = listOf(newest, cutoff, oldest)

    @Test fun includesTheSelectedRowAndOlderPartials() {
        assertEquals(listOf(cutoff, oldest), podcastRange(feed, cutoff))
        assertEquals(feed, podcastRange(feed, newest))
        assertEquals(listOf(oldest), podcastRange(feed, oldest))
    }

    @Test fun equalTimesDoNotIncludeRowsAboveTheSelection() {
        val tied = newest.copy(publishedAt = cutoff.publishedAt)
        assertEquals(listOf(cutoff, oldest), podcastRange(listOf(tied, cutoff, oldest), cutoff))
    }

    @Test fun excludesFinishedRowsAndOtherShows() {
        val mixed = feed + episode(0).copy(isFinished = true) + episode(-1).copy(showId = "other")
        assertEquals(listOf(cutoff, oldest), podcastRange(mixed, cutoff))
        assertTrue(podcastRange(feed, episode(4)).isEmpty())
    }
}
