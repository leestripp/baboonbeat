package com.baboonbeat.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * Imports a local media folder as ONE show holding all its audio files:
 *  - audiobooks: files/audiobooks/<book>/ ·.mp3  -> KIND_AUDIOBOOK, "Chapter N"
 *  - music:      files/music/<album>/ ·.mp3      -> KIND_MUSIC,     "Track N"
 * Each subfolder becomes one show (one item in the library list); its mp3s
 * become episodes numbered by their SORTED position, so they always display
 * and play 1..N in order regardless of filename quirks (LibriVox "00"
 * intros, odd numbering, etc.).
 *
 * Two scan sources:
 *  - [scanAppDir]: app-private external dir (adb-pushable, zero permissions) — dev loop.
 *  - [importTree]: SAF folder picker — the on-device path, persists read permission.
 * Episode ids are deterministic ("local://<folder>/<file>") so re-scans merge and
 * saved progress survives. publishedAt carries the position index (NOT a real
 * date); the episode list UI hides dates for these and orders ASC.
 */
object LocalAudiobooks {
    const val SCHEME = "local://"

    fun isLocal(id: String) = id.startsWith(SCHEME)

    suspend fun scanAppDir(context: Context, db: BaboonDb, subDir: String, kind: String, label: String): Int {
        val root = context.getExternalFilesDir(subDir) ?: return 0
        var imported = 0
        root.listFiles()?.filter { it.isDirectory }?.forEach { folder ->
            val files = folder.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() == "mp3" }
                ?.sortedBy { trackNumber(it.name) }
                .orEmpty()
            if (files.isNotEmpty()) {
                importFolder(db, folder.name, files.map { Uri.fromFile(it).toString() }, kind, label)
                imported++
            }
        }
        return imported
    }

    /**
     * Shared-storage dev path (NO root/password): adb push books to
     * /sdcard/Music/audio-books/<book> (audiobooks) or /sdcard/Music/albums/<album>
     * (music), then `adb shell pm grant com.baboonbeat.app android.permission.READ_MEDIA_AUDIO`.
     */
    suspend fun scanPublicMusicDir(context: Context, db: BaboonDb, kind: String, label: String): Int {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val root = File(base, if (kind == KIND_MUSIC) "albums" else "audio-books")
        if (!root.isDirectory) return 0
        var imported = 0
        root.listFiles()?.filter { it.isDirectory }?.forEach { folder ->
            val files = folder.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() == "mp3" }
                ?.sortedBy { trackNumber(it.name) }
                .orEmpty()
            if (files.isNotEmpty()) {
                importFolder(db, folder.name, files.map { Uri.fromFile(it).toString() }, kind, label)
                imported++
            }
        }
        return imported
    }

    suspend fun importTree(context: Context, db: BaboonDb, treeUri: Uri, kind: String): Int {
        context.contentResolver.takePersistableUriPermission(
            treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return 0
        // Picking the media root: each subfolder = one book/album. Picking a
        // single folder imports just that one.
        val folders = if (root.listFiles().any { it.isDirectory }) {
            root.listFiles().filter { it.isDirectory }
        } else listOf(root)
        var imported = 0
        for (folder in folders) {
            val files = folder.listFiles()
                .filter { it.isFile && it.name?.endsWith(".mp3", true) == true }
                .sortedBy { trackNumber(it.name ?: "") }
            if (files.isNotEmpty()) {
                importFolder(db, folder.name ?: "Local", files.map { it.uri.toString() },
                    kind, if (kind == KIND_MUSIC) "Track" else "Chapter")
                imported++
            }
        }
        return imported
    }

    private suspend fun importFolder(
        db: BaboonDb, folderName: String, fileUris: List<String>, kind: String, label: String,
    ) {
        val showId = SCHEME + folderName
        db.showDao().insertIgnore(
            Show(feedUrl = showId, title = folderName.replace('-', ' '),
                 author = "Local", imageUrl = null, kind = kind))
        val episodes = fileUris.mapIndexed { i, uri ->
            val fileName = uri.substringAfterLast('/').substringBeforeLast('?')
            Episode(
                id = "$showId/$fileName",
                showId = showId,
                title = "$label ${i + 1}",           // position in sorted order, always 1..N
                description = null,
                audioUrl = uri,
                imageUrl = null,
                durationSec = 0,
                publishedAt = (i + 1).toLong(),       // sort key, NOT a real date
                localPath = uri,
            )
        }
        db.episodeDao().upsertAll(episodes)   // IGNORE: keep progress on re-scan
    }

    /** First digit-run in the filename, else sort at the end by name. */
    private fun trackNumber(fileName: String): Int =
        Regex("""(\d+)""").find(fileName)?.value?.toIntOrNull() ?: Int.MAX_VALUE
}
