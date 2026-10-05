package com.baboonbeat.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** One podcast from a directory search/browse result. */
data class DirectoryEntry(
    val title: String,
    val author: String?,
    val description: String?,
    val feedUrl: String,
    val imageUrl: String?,
)

/**
 * A podcast directory backend (Apple Podcasts, gpodder.net, ...).
 * Contract: any failure — network error, bad status, unparsable body, even an
 * empty result list — is signalled by THROWING. The DirectoryChain depends on
 * this to fall through to the next directory.
 */
interface PodcastDirectory {
    val name: String
    /** [genreId] filters to a directory genre (Apple store genre; 1310 = Music).
     *  Directories without genre support ignore it — the query still applies. */
    suspend fun search(query: String, genreId: Int? = null): List<DirectoryEntry>
    suspend fun popular(count: Int, genreId: Int? = null): List<DirectoryEntry>
}

/** Apple store genre id for Music — used by the Discover screen's Music mode. */
const val ITUNES_GENRE_MUSIC = 1310

/** Every directory in the chain failed; [failures] records why, per directory. */
class AllDirectoriesDown(val failures: List<String>) :
    Exception("all podcast directories unreachable: ${failures.joinToString("; ")}")

/**
 * Tries directories in order until one returns a non-empty result.
 * The first success wins — partial merges across directories would duplicate
 * shows and hide which source actually answered.
 */
class DirectoryChain(private val directories: List<PodcastDirectory>) {

    class Outcome(
        val entries: List<DirectoryEntry>,
        val source: PodcastDirectory,
        val failures: List<String>,
    )

    suspend fun search(query: String, genreId: Int? = null): Outcome =
        run(query) { it.search(query, genreId) }

    suspend fun popular(count: Int, genreId: Int? = null): Outcome =
        run("popular") { it.popular(count, genreId) }

    private suspend fun run(
        label: String,
        call: suspend (PodcastDirectory) -> List<DirectoryEntry>,
    ): Outcome = withContext(Dispatchers.IO) {
        val failures = mutableListOf<String>()
        for (dir in directories) {
            try {
                val entries = call(dir)
                if (entries.isNotEmpty()) return@withContext Outcome(entries, dir, failures.toList())
                failures += "${dir.name}: no results"
            } catch (e: Exception) {
                failures += "${dir.name}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        throw AllDirectoriesDown(failures)
    }
}

/** Apple Podcasts directory. Undocumented-but-stable public JSON endpoints, no key. */
class ITunesDirectory(private val client: OkHttpClient) : PodcastDirectory {

    override val name = "Apple Podcasts"

    override suspend fun search(query: String, genreId: Int?): List<DirectoryEntry> {
        val genre = genreId?.let { "&genreId=$it" } ?: ""
        val body = get("https://itunes.apple.com/search?term=${enc(query)}&media=podcast&limit=25$genre")
        val results = JSONObject(body).getJSONArray("results")
        return (0 until results.length()).mapNotNull { i ->
            val o = results.getJSONObject(i)
            if (o.optString("kind") != "podcast") return@mapNotNull null
            val feed = o.optString("feedUrl").ifBlank { return@mapNotNull null }
            DirectoryEntry(
                title = o.optString("collectionName").ifBlank { o.optString("trackName") },
                author = o.optString("artistName").ifBlank { null },
                description = o.optString("primaryGenreName").ifBlank { null },
                feedUrl = feed,
                imageUrl = o.optString("artworkUrl600").ifBlank { o.optString("artworkUrl100").ifBlank { null } },
            )
        }
    }

    /**
     * Apple's chart RSS has no feed URLs, only Apple-page links — so: chart
     * (collect ids) then a single batch lookup?id=a,b,c (feed URLs). 2 calls.
     */
    override suspend fun popular(count: Int, genreId: Int?): List<DirectoryEntry> {
        // Chart accepts an optional genre path segment: .../limit=N/genre=ID/json
        val genrePath = genreId?.let { "/genre=$it" } ?: ""
        val chart = JSONObject(get("https://itunes.apple.com/us/rss/toppodcasts/limit=$count$genrePath/json"))
        val entries = chart.getJSONObject("feed").getJSONArray("entry")
        // The numeric store id lives in id.attributes.im:id — id.label is the
        // Apple page URL. One malformed id 400s the whole batch lookup
        // (2026-10-04 incident: "Invalid value(s) for key(s): [itunesId]").
        val ids = (0 until entries.length())
            .map { entries.getJSONObject(it).getJSONObject("id").getJSONObject("attributes").getString("im:id") }
            .filter { id -> id.isNotEmpty() && id.all { c -> c.isDigit() } }
            .distinct()
        if (ids.isEmpty()) return emptyList()
        val body = get("https://itunes.apple.com/lookup?id=${ids.joinToString(",")}")
        val results = JSONObject(body).getJSONArray("results")
        return (0 until results.length()).mapNotNull { i ->
            val o = results.getJSONObject(i)
            val feed = o.optString("feedUrl").ifBlank { return@mapNotNull null }
            DirectoryEntry(
                title = o.optString("collectionName"),
                author = o.optString("artistName").ifBlank { null },
                description = o.optString("primaryGenreName").ifBlank { null },
                feedUrl = feed,
                imageUrl = o.optString("artworkUrl600").ifBlank { o.optString("artworkUrl100").ifBlank { null } },
            )
        }
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { resp ->
            // Error body snippet: Apple's edge returns 400s with a diagnostic
            // message (e.g. throttling) that the failure line should surface.
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${resp.body!!.string().take(150)}")
            return resp.body!!.string()
        }
    }
}

/** gpodder.net — the open, community-run podcast directory. No key. */
class GPodderDirectory(private val client: OkHttpClient) : PodcastDirectory {

    override val name = "gpodder.net"

    // gpodder has no genre filtering — genreId is accepted but unused; the
    // fallback still honours the search query, which for music terms returns
    // plenty of music shows.
    override suspend fun search(query: String, genreId: Int?): List<DirectoryEntry> =
        parse(get("https://gpodder.net/search.json?q=${enc(query)}"))

    override suspend fun popular(count: Int, genreId: Int?): List<DirectoryEntry> =
        parse(get("https://gpodder.net/toplist/${count.coerceIn(1, 100)}.json"))

    /** Shared shape for search.json and toplist/N.json. */
    private fun parse(body: String): List<DirectoryEntry> {
        val arr = JSONArray(body)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            DirectoryEntry(
                title = o.optString("title"),
                author = o.optString("author").ifBlank { null },
                description = o.optString("description").ifBlank { null },
                feedUrl = o.optString("url").ifBlank { throw IllegalStateException("gpodder entry without feed url") },
                imageUrl = o.optString("logo_url").ifBlank { null },
            )
        }
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body!!.string()
        }
    }
}

/** The app's directory stack, in fallback order. Add a key-secured directory
 * (e.g. Podcast Index — needs a registered key+secret, so not embedded in a
 * public repo) by implementing PodcastDirectory and appending it here. */
fun defaultDirectoryChain(): DirectoryChain {
    val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()
    return DirectoryChain(listOf(ITunesDirectory(client), GPodderDirectory(client)))
}

private const val USER_AGENT = "BaboonBeat/0.1 (+https://gitlab.com/leestripp/baboonbeat)"

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

/** Feed-url identity for dedupe/subscription checks: scheme- and case-insensitive. */
fun normalizeFeedUrl(url: String): String =
    url.trim().lowercase().removePrefix("http://").removePrefix("https://").removeSuffix("/")

/** A single directory can return the same feed twice — keep the first hit. */
fun List<DirectoryEntry>.dedupeByFeed(): List<DirectoryEntry> {
    val seen = mutableSetOf<String>()
    return filter { seen.add(normalizeFeedUrl(it.feedUrl)) }
}
