package com.baboonbeat.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

class FeedRepository(context: Context, val db: BaboonDb) {

    // Timeouts are the whole point: the previous client had none, and a hung feed
    // made subscribe/list-fetch spin forever (lee, 2026-10-05). callTimeout is the
    // hard cap over everything (DNS+connect+read combined).
    private val client = OkHttpClient.Builder()
        .cache(Cache(File(context.cacheDir, "feed_cache"), 32L * 1024 * 1024))
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Built-in starter catalogue: Leo's network + Escape Pod. All 1.0x — lee hates 1.5x. */
    private val defaultShows = listOf(
        Show("https://feeds.twit.tv/twit.xml", "This Week in Tech", "Leo Laporte / TWiT", null, KIND_PODCAST, 1.0f, 0, true),
        Show("https://feeds.twit.tv/sn.xml", "Security Now", "Steve Gibson / TWiT", null, KIND_PODCAST, 1.0f, 90, true),
        Show("https://feeds.twit.tv/mbw.xml", "MacBreak Weekly", "Leo Laporte / TWiT", null, KIND_PODCAST, 1.0f, 0, true),
        Show("https://feeds.twit.tv/ww.xml", "Windows Weekly", "Paul Thurrott / TWiT", null, KIND_PODCAST, 1.0f, 0, true),
        Show("https://feeds.twit.tv/twig.xml", "This Week in Google", "Leo Laporte / TWiT", null, KIND_PODCAST, 1.0f, 0, true),
        Show("https://escapepod.org/feed/", "Escape Pod", "Escape Artists", null, KIND_PODCAST, 1.0f, 0, false),
    )

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        if (db.showDao().count() == 0) db.showDao().upsertAll(defaultShows)
    }

    suspend fun refreshAll(kind: String = KIND_PODCAST) {
        db.showDao().all().filter { it.kind == kind }.forEach { refresh(it) }
    }

    /** Unsubscribe: drop the show and its episodes. Files on the device are not touched. */
    suspend fun removeFeed(showId: String) = withContext(Dispatchers.IO) {
        db.episodeDao().deleteByShow(showId)
        db.showDao().deleteById(showId)
    }

    suspend fun addFeed(url: String, kind: String): Result<Unit> =
        refresh(Show(feedUrl = url, title = url, author = null, imageUrl = null, kind = kind))

    suspend fun refresh(show: Show): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(show.feedUrl).build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                // ParserGuard: even a drip-feed server can't pin the parse past 20s.
                val guard = ParserGuard(timeoutSeconds = 20)
                val parsed = try {
                    resp.body!!.byteStream().use { RssParser.parse(it, guard) }
                } finally {
                    guard.stop()
                }
                val now = System.currentTimeMillis()
                val episodes = parsed.items
                    .filter { it.audioUrl.isNotBlank() }
                    .mapIndexed { i, item ->
                        Episode(
                            id = item.guid.ifBlank { item.audioUrl },
                            showId = show.feedUrl,
                            title = item.title.ifBlank { "Untitled" },
                            description = item.description,
                            audioUrl = item.audioUrl,
                            imageUrl = item.imageUrl,
                            durationSec = item.durationSec,
                            // feeds without dates: newest first, spread by index
                            publishedAt = if (item.publishedAt > 0) item.publishedAt else now - i * 86_400_000L,
                        )
                    }
                db.episodeDao().upsertAll(episodes)
                db.showDao().upsert(
                    show.copy(
                        title = parsed.title.ifBlank { show.title },
                        author = parsed.author ?: show.author,
                        imageUrl = parsed.imageUrl ?: show.imageUrl,
                    )
                )
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
