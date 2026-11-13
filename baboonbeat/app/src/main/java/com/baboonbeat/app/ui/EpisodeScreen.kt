package com.baboonbeat.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.LocalAudiobooks
import com.baboonbeat.app.player.PlayerHolder
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeScreen(showId: String, vm: LibraryViewModel, onBack: () -> Unit, onPlay: () -> Unit = {}) {
    val context = LocalContext.current
    val show by remember(showId) { vm.show(showId) }.collectAsState(initial = null)
    // Audiobooks + music: ascending position (index in publishedAt). Podcasts: newest first.
    val asc = show?.kind == KIND_AUDIOBOOK || show?.kind == KIND_MUSIC
    val episodes by remember(showId, asc) {
        if (asc) vm.episodesAsc(showId) else vm.episodes(showId)
    }.collectAsState(initial = emptyList())
    val visibleEpisodes = if (show?.kind == KIND_PODCAST) {
        episodes.filterNot { it.isFinished }
    } else {
        episodes
    }
    var refreshing by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmUnsubscribe by remember { mutableStateOf(false) }
    // Multi-file sources use the same per-collection bookmark as the library row.
    val resumeIndex = if (asc) PlayerHolder.resumeIndex(showId, episodes) else -1
    val hasProgress = episodes.any { it.isFinished || it.positionMs > 0 }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(show?.title ?: "…", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                // Unsubscribe — lee (2026-10-05): needs to be reachable for ANY
                // subscribed show, all kinds.
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Unsubscribe") },
                            onClick = { menuOpen = false; confirmUnsubscribe = true },
                        )
                    }
                }
                IconButton(onClick = {
                    refreshing = true
                    if (show?.let { LocalAudiobooks.isLocal(it.feedUrl) } == true) {
                        vm.scanLocalMedia(show?.kind ?: KIND_AUDIOBOOK) { refreshing = false }
                    } else {
                        val s = show ?: return@IconButton
                        vm.refreshShow(s) { refreshing = false }
                    }
                }) {
                    if (refreshing) CircularProgressIndicator(Modifier.padding(12.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                }
            },
        )

        LazyColumn {
            if (asc && hasProgress && resumeIndex > 0) {
                item(key = "resume") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                vm.resumeCollection(showId) { started -> if (started) onPlay() }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            Icons.Filled.PlayCircle,
                            contentDescription = "Resume",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(
                                "Resume",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                episodes[resumeIndex].title,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
            if (show?.kind == KIND_PODCAST && episodes.isNotEmpty() && visibleEpisodes.isEmpty()) {
                item(key = "all-caught-up") {
                    Text(
                        "All caught up. Finished episodes are hidden.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(visibleEpisodes, key = { it.id }) { ep ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        // lee (2026-10-04): tap-to-play jumps straight to the full-screen
                        // player — going back is one swipe anyway.
                        .clickable { playFrom(context, show, visibleEpisodes, ep.id); onPlay() }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(ep.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            buildString {
                                if (ep.publishedAt > 946684800000L) append(DateFormat.getDateInstance().format(Date(ep.publishedAt))) // real dates only, not chapter indices
                                if (ep.durationSec > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append(formatDuration(ep.durationSec))
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (ep.positionMs > 0 && !ep.isFinished) {
                            LinearProgressIndicator(
                                progress = {
                                    if (ep.durationSec > 0) ep.positionMs.toFloat() / (ep.durationSec * 1000)
                                    else 0f
                                },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                        }
                    }
                    if (ep.isFinished) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "Finished",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    } else {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = "Play",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    val current = show
    if (confirmUnsubscribe && current != null) {
        AlertDialog(
            onDismissRequest = { confirmUnsubscribe = false },
            title = { Text("Unsubscribe from \"${current.title}\"?") },
            text = { Text("Removes this show and its episodes from your library. Files on the device are not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnsubscribe = false
                    vm.unsubscribe(current.feedUrl, onBack)
                }) {
                    Text("Unsubscribe", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnsubscribe = false }) { Text("Cancel") }
            },
        )
    }
}

private fun playFrom(context: Context, show: com.baboonbeat.app.data.Show?, episodes: List<com.baboonbeat.app.data.Episode>, episodeId: String) {
    val s = show ?: return
    val index = episodes.indexOfFirst { it.id == episodeId }.takeIf { it >= 0 } ?: return
    PlayerHolder.play(context, s, episodes, index)
}

internal fun formatDuration(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
