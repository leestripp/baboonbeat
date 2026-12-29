package com.baboonbeat.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.baboonbeat.app.data.Episode
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.LocalAudiobooks
import com.baboonbeat.app.player.PlayerHolder
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

// Use the exact visible rows, including the chosen one. Stable ordering in Room
// keeps identical publication dates from moving across the cutoff.
internal fun podcastRange(episodes: List<Episode>, selected: Episode): List<Episode> {
    val index = episodes.indexOfFirst { it.id == selected.id }
    if (index < 0) return emptyList()
    return episodes.drop(index).filter { it.showId == selected.showId && !it.isFinished }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun EpisodeScreen(
    showId: String,
    vm: LibraryViewModel,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    showPlayerButton: Boolean,
) {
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
    var finish by remember(showId) { mutableStateOf<Episode?>(null) }
    var batch by remember(showId) { mutableStateOf(emptyList<Episode>()) }
    val snackbar = remember(showId) { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmRestart by remember(showId) { mutableStateOf(false) }
    val collection = if (show?.kind == KIND_MUSIC) "album" else "book"
    var refreshing by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmUnsubscribe by remember { mutableStateOf(false) }
    // Multi-file sources use the same per-collection bookmark as the library row.
    val resumeIndex = if (asc) PlayerHolder.resumeIndex(showId, episodes) else -1
    val hasProgress = episodes.any { it.isFinished || it.positionMs > 0 }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    show?.title ?: "…",
                    style = if (showPlayerButton) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    maxLines = if (showPlayerButton) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                if (showPlayerButton) PlayerNavigationButton("Player", onPlay)
                // Unsubscribe — lee (2026-10-05): needs to be reachable for ANY
                // subscribed show, all kinds.
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (asc && hasProgress) {
                            DropdownMenuItem(
                                text = { Text("Restart $collection") },
                                onClick = { menuOpen = false; confirmRestart = true },
                            )
                        }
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

        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (asc && hasProgress && resumeIndex < 0) {
                    item {
                        TextButton(
                            onClick = { confirmRestart = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Finished · Play $collection again") }
                    }
                }
                if (asc && hasProgress && resumeIndex >= 0) {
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
                    var actionsOpen by remember { mutableStateOf(false) }
                    val podcast = show?.kind == KIND_PODCAST
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { show?.let { vm.select(it, ep.id, onPlay) } },
                                onLongClickLabel = if (podcast) "Episode actions" else null,
                                onLongClick = if (podcast) ({ actionsOpen = true }) else null,
                            )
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
                                Text(
                                    "Resume at ${formatDuration(ep.positionMs / 1000)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (ep.positionMs > 0 && !ep.isFinished && ep.durationSec > 0) {
                                LinearProgressIndicator(
                                    progress = {
                                        (ep.positionMs.toFloat() / (ep.durationSec * 1000)).coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                )
                            }
                        }
                        if (podcast) {
                            Box {
                                IconButton(onClick = { finish = ep }) {
                                    Icon(Icons.Outlined.CheckCircle, contentDescription = "Mark as finished",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Mark this episode as listened") },
                                        onClick = { actionsOpen = false; finish = ep },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Mark this and older as listened") },
                                        onClick = {
                                            actionsOpen = false
                                            batch = podcastRange(visibleEpisodes, ep)
                                        },
                                    )
                                }
                            }
                        } else if (ep.isFinished) {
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
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }

    val current = show
    if (batch.isNotEmpty() && current?.kind == KIND_PODCAST) {
        val selected = batch.first()
        val count = batch.size
        val partial = batch.count { it.positionMs > 0 }
        val label = if (count == 1) "1 episode" else "$count episodes"
        val date = DateFormat.getDateInstance().format(Date(selected.publishedAt))
        AlertDialog(
            onDismissRequest = { batch = emptyList() },
            title = { Text("Mark $label as listened?") },
            text = {
                Column {
                    Text(current.title, fontWeight = FontWeight.Bold)
                    Text(selected.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(date, color = MaterialTheme.colorScheme.primary)
                    Text(
                        if (count == 1) "This episode will be hidden and removed from playback."
                        else "This episode and all older episodes in this show will be hidden and removed from playback.",
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (partial > 0) {
                        Text("In progress: $partial", modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val ids = batch.mapTo(mutableSetOf()) { it.id }
                    batch = emptyList()
                    vm.finishPodcasts(showId, ids) { previous ->
                        if (previous.isNotEmpty()) scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            val result = snackbar.showSnackbar(
                                message = "${previous.size} marked as listened",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                PlayerHolder.undoFinishPodcasts(previous)
                            }
                        }
                    }
                }) { Text("Mark as listened") }
            },
            dismissButton = { TextButton(onClick = { batch = emptyList() }) { Text("Cancel") } },
        )
    }
    finish?.let { episode ->
        FinishPodcastDialog(episode.title, { finish = null }) {
            PlayerHolder.finishPodcast(episode.id)
        }
    }
    if (confirmRestart && current != null) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("Restart $collection?") },
            text = { Text("Clear progress and checkmarks for “${current.title}” and play from the beginning?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    vm.restart(current, onPlay)
                }) { Text("Restart") }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("Cancel") } },
        )
    }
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

@Composable
internal fun FinishPodcastDialog(title: String, dismiss: () -> Unit, finish: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Mark as finished?") },
        text = { Text("Hide “$title” and remove it from playback?") },
        confirmButton = {
            TextButton(onClick = { dismiss(); finish() }) { Text("Mark finished") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

internal fun formatDuration(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
