package com.baboonbeat.app.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedItem(
    val guid: String,
    val title: String,
    val description: String?,
    val audioUrl: String,
    val imageUrl: String?,
    val durationSec: Long,
    val publishedAt: Long,
)

data class ParsedFeed(
    val title: String,
    val author: String?,
    val imageUrl: String?,
    val items: List<ParsedItem>,
)

/**
 * Hard cap on a single parse. A drip-feed server (bytes trickling just fast
 * enough to beat the socket timeout) could otherwise pin the parse forever;
 * after [timeoutSeconds] the guard interrupts the parsing thread.
 */
class ParserGuard(private val timeoutSeconds: Long = 20) {
    @Volatile var interruptHandlers = false
        private set
    private val watchdog = Thread {
        try {
            Thread.sleep(timeoutSeconds * 1000)
            interruptHandlers = true
            parserThread?.interrupt()
        } catch (_: InterruptedException) {
        }
    }
    private var parserThread: Thread? = null
    private var started = false

    fun startWatch() {
        if (started) return
        started = true
        parserThread = Thread.currentThread()
        watchdog.isDaemon = true
        watchdog.start()
    }

    /** Call when the parse finished in time — cancels the watchdog. */
    fun stop() = watchdog.interrupt()
}

/** Minimal RSS 2.0 + iTunes-namespace parser. No external feed library needed. */
object RssParser {
    private val dateFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)

    // Active guard for the in-flight parse (single-threaded per parse).
    private var activeGuard: ParserGuard? = null

    fun parse(input: InputStream, guard: ParserGuard? = null): ParsedFeed {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = true
        val parser = factory.newPullParser()
        parser.setInput(input, null)
        activeGuard = guard
        guard?.startWatch()

        var feedTitle = ""
        var feedAuthor: String? = null
        var feedImage: String? = null
        val items = mutableListOf<ParsedItem>()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(parser)) {
                    "title" -> if (feedTitle.isBlank()) feedTitle = text(parser)
                    "author", "managingEditor" ->
                        if (feedAuthor == null) strip(text(parser)).ifBlank { null }?.let { feedAuthor = it }
                    "image" -> readImageUrl(parser)?.let { feedImage = it }
                    "item" -> items.add(readItem(parser))
                }
            }
            event = parser.next()
        }
        activeGuard = null
        guard?.stop()
        return ParsedFeed(feedTitle, feedAuthor, feedImage, items)
    }

    private fun readItem(parser: XmlPullParser): ParsedItem {
        var guid = ""
        var title = ""
        var link = ""
        var description: String? = null
        var audioUrl = ""
        var imageUrl: String? = null
        var durationSec = 0L
        var publishedAt = 0L

        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && localName(parser) == "item") &&
            event != XmlPullParser.END_DOCUMENT
        ) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(parser)) {
                    "title" -> title = text(parser)
                    "guid" -> guid = text(parser)
                    "link" -> link = text(parser)
                    "description", "summary", "subtitle" ->
                        if (description == null) strip(text(parser)).ifBlank { null }?.let { description = it }
                    "pubDate" -> publishedAt = parseDate(text(parser))
                    "enclosure" -> {
                        val url = parser.getAttributeValue(null, "url")
                        if (url != null && isAudio(parser.getAttributeValue(null, "type"), url)) {
                            audioUrl = url
                        }
                    }
                    "duration" -> durationSec = parseDuration(text(parser))
                    "image" -> {
                        val href = parser.getAttributeValue(null, "href")
                        imageUrl = href ?: readImageUrl(parser)
                    }
                }
            }
            event = parser.next()
        }
        if (guid.isBlank()) guid = audioUrl.ifBlank { link }
        return ParsedItem(guid, title, description, audioUrl, imageUrl, durationSec, publishedAt)
    }

    private fun readImageUrl(parser: XmlPullParser): String? {
        var url: String? = null
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && localName(parser) == "image") &&
            event != XmlPullParser.END_DOCUMENT
        ) {
            if (event == XmlPullParser.START_TAG && localName(parser) == "url") {
                url = text(parser)
            }
            event = parser.next()
        }
        return url
    }

    /** Advance past TEXT + END_TAG for a simple text element. */
    private fun text(parser: XmlPullParser): String {
        // Watchdog escape hatch: after the hard cap, unwind the parse from any depth.
        if (activeGuard?.interruptHandlers == true) {
            throw java.io.InterruptedIOException("parse watchdog fired")
        }
        var result = ""
        if (parser.next() == XmlPullParser.TEXT) {
            result = parser.text
            parser.next()
        }
        return result
    }

    private fun localName(parser: XmlPullParser): String =
        parser.name.substringAfterLast(':')

    private fun isAudio(type: String?, url: String): Boolean {
        if (type?.startsWith("audio/") == true) return true
        return url.substringAfterLast('.', "").lowercase() in setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")
    }

    fun parseDuration(s: String): Long {
        val parts = s.trim().split(":").mapNotNull { it.trim().toLongOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts.getOrElse(0) { 0L }
            else -> 0L
        }
    }

    private fun parseDate(s: String): Long = try {
        dateFormat.parse(s)?.time ?: 0L
    } catch (_: Exception) {
        0L
    }

    private val htmlTags = Regex("<[^>]+>")
    private val whitespace = Regex("\\s+")
    private val entities = mapOf(
        "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"",
        "&#39;" to "'", "&nbsp;" to " ", "&mdash;" to "—",
        "&ndash;" to "–", "&hellip;" to "...",
    )

    fun strip(html: String): String {
        var out = htmlTags.replace(html, " ")
        entities.forEach { (k, v) -> out = out.replace(k, v) }
        return whitespace.replace(out, " ").trim()
    }
}
