package com.baboonbeat.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.LocalAudiobooks

private fun kindTitle(kind: String) = when (kind) {
    KIND_AUDIOBOOK -> "Audiobooks"
    KIND_MUSIC -> "Music"
    else -> "Podcasts"
}

@Composable
fun LibraryScreen(
    kind: String,
    vm: LibraryViewModel,
    onOpenShow: (String) -> Unit,
    /** Collection-row tap resumes playback instead of opening the item list. */
    onResumeShow: ((String) -> Unit)? = null,
    /** Open directory discovery; the flag preselects Music mode. */
    onDiscover: ((music: Boolean) -> Unit)? = null,
    onShuffleAll: (() -> Unit)? = null,
    onResumeLast: (() -> Unit)? = null,
) {
    val shows by remember(kind) { vm.shows(kind) }.collectAsState(initial = emptyList())
    var showAdd by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }

    // Dev loop: pick up media pushed to files/audiobooks and files/music without any UI action.
    LaunchedEffect(kind) {
        if (kind == KIND_AUDIOBOOK || kind == KIND_MUSIC) {
            scanning = true; vm.scanLocalMedia(kind) { scanning = false }
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) vm.importTree(uri, kind) { count ->
            if (count == 0) android.widget.Toast.makeText(
                context, "No readable MP3 files found.", android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                kindTitle(kind),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (kind == KIND_AUDIOBOOK || kind == KIND_MUSIC) {
                IconButton(onClick = { folderPicker.launch(null) }) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = "Import media folder")
                }
            }
            if (kind == KIND_MUSIC && onShuffleAll != null) {
                IconButton(onClick = onShuffleAll) {
                    Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle all music")
                }
            }
            if (kind == KIND_MUSIC && onResumeLast != null) {
                IconButton(onClick = onResumeLast) {
                    Icon(Icons.Filled.PlayCircle, contentDescription = "Resume last music")
                }
            }
            if (kind == KIND_PODCAST && onDiscover != null) {
                IconButton(onClick = { onDiscover(false) }) {
                    Icon(Icons.Filled.Search, contentDescription = "Discover")
                }
            }
            if (kind != KIND_MUSIC) {
                IconButton(onClick = { showAdd = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add feed")
                }
            }
        }

        if (kind == KIND_AUDIOBOOK && scanning) {
            Text(
                "Scanning local audiobooks…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (shows.isEmpty()) {
            Text(
                if (kind == KIND_PODCAST) "No feeds yet — tap the search icon to discover podcasts, or + to add a feed URL."
                else if (kind == KIND_AUDIOBOOK) "No audiobooks yet — tap the folder icon to import a folder of mp3s (each subfolder becomes one book), or + to add a LibriVox/Archive RSS feed."
                else "No music yet — put albums in files/music/<album> (one folder per album) or tap the folder icon to import.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }

        LazyColumn {
            items(shows, key = { it.feedUrl }) { show ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (onResumeShow == null) onOpenShow(show.feedUrl)
                            else onResumeShow(show.feedUrl)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    val alignment = if (kind == KIND_PODCAST) Alignment.Top else Alignment.CenterVertically
                    ShowCover(show, Modifier.size(56.dp).align(alignment).clip(MaterialTheme.shapes.medium))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(show.title, style = MaterialTheme.typography.titleMedium, maxLines = if (kind == KIND_PODCAST) 2 else 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            show.author ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (onResumeShow != null && kind == KIND_PODCAST) {
                            PodcastActions(
                                onPlay = { onResumeShow(show.feedUrl) },
                                onEpisodes = { onOpenShow(show.feedUrl) },
                            )
                        }
                    }
                    if (onResumeShow != null && kind != KIND_PODCAST) {
                        IconButton(onClick = { onOpenShow(show.feedUrl) }) {
                            Icon(
                                Icons.AutoMirrored.Filled.List,
                                contentDescription = if (kind == KIND_AUDIOBOOK) "View chapters" else "View tracks",
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAdd) AddFeedDialog(
        kind = kind,
        onDismiss = { showAdd = false },
        onAdd = { url -> vm.addFeed(url, kind) { showAdd = false } },
    )
}

@Composable
private fun PodcastActions(onPlay: () -> Unit, onEpisodes: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) {
        Button(
            onClick = onPlay,
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
        ) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            Text("Play")
        }
        OutlinedButton(
            onClick = onEpisodes,
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Episodes")
        }
    }
}

@Composable
private fun AddFeedDialog(kind: String, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add ${kindTitle(kind).lowercase()} feed") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("RSS feed URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onAdd(url) }, enabled = url.isNotBlank()) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Cover art, or a kind-appropriate icon placeholder when the show has no image
 * (local audiobooks/music imports have no URL art — the icon carries the row). */
@Composable
private fun ShowCover(show: com.baboonbeat.app.data.Show, modifier: Modifier = Modifier) {
    if (show.imageUrl != null) {
        AsyncImage(
            model = show.imageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                placeholderIcon(show.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

private fun placeholderIcon(kind: String): ImageVector = when (kind) {
    KIND_AUDIOBOOK -> Icons.Filled.Book
    KIND_MUSIC -> Icons.Filled.MusicNote
    else -> Icons.Filled.Headphones
}
