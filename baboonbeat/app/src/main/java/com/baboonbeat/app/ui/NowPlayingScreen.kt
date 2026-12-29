package com.baboonbeat.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.player.PlayerHolder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(onBack: () -> Unit, onEpisodes: (String) -> Unit) {
    val state by PlayerHolder.state.collectWithLifecycle()

    var confirmFinish by remember(state.mediaId) { mutableStateOf(false) }
    if (confirmFinish) {
        FinishPodcastDialog(state.title, { confirmFinish = false }) {
            state.mediaId?.let(PlayerHolder::finishPodcast)
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Now Playing", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            actions = {
                if (state.kind == KIND_PODCAST) {
                    state.showId?.let { id ->
                        PlayerNavigationButton("Episodes") { onEpisodes(id) }
                    }
                    IconButton(onClick = { confirmFinish = true }) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = "Mark as finished")
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
        )

        if (state.mediaId == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                OutlinedButton(onClick = onBack) { Text("Back to library") }
            }
            return@Column
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier.fillMaxSize().padding(24.dp),
        ) {
            AsyncImage(
                model = state.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(240.dp).clip(MaterialTheme.shapes.large),
            )

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    state.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(
                    state.artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }

            Column(Modifier.fillMaxWidth()) {
                Slider(
                    value = if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f,
                    onValueChange = { fraction ->
                        PlayerHolder.seekToFraction(fraction)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatMs(state.positionMs), style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (state.speed != 1f) "${formatMs(state.durationMs)} · ${state.speed}x" else formatMs(state.durationMs),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            // Big walk-friendly transport controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(onClick = { PlayerHolder.previous() }) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", Modifier.size(40.dp))
                }
                IconButton(onClick = { PlayerHolder.seekBy(-10_000) }) {
                    Icon(Icons.Filled.Replay10, contentDescription = "Back 10 seconds", Modifier.size(44.dp))
                }
                FilledIconButton(
                    onClick = { PlayerHolder.togglePlayPause() },
                    modifier = Modifier.size(84.dp),
                ) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(52.dp),
                    )
                }
                IconButton(onClick = { PlayerHolder.seekBy(30_000) }) {
                    Icon(Icons.Filled.Forward30, contentDescription = "Forward 30 seconds", Modifier.size(44.dp))
                }
                IconButton(onClick = { PlayerHolder.next() }) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", Modifier.size(40.dp))
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth(),
            ) {
                var speedMenuOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { speedMenuOpen = true }) {
                        Text(formatSpeed(state.speed))
                    }
                    DropdownMenu(
                        expanded = speedMenuOpen,
                        onDismissRequest = { speedMenuOpen = false },
                    ) {
                        SPEED_CHOICES.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(formatSpeed(s)) },
                                onClick = {
                                    PlayerHolder.setSpeed(s)
                                    speedMenuOpen = false
                                },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Skip silence", modifier = Modifier.padding(end = 8.dp))
                    Switch(checked = state.skipSilence, onCheckedChange = { PlayerHolder.toggleSkipSilence() })
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun formatMs(ms: Long): String = formatDuration(ms / 1000)

/** Walk-friendly speed presets; the current value is always in the list. */
private val SPEED_CHOICES = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.7f, 2.0f, 2.5f, 3.0f)

private fun formatSpeed(s: Float): String {
    val rounded = "%.2f".format(s).trimEnd('0').trimEnd('.')
    return "${rounded}x"
}
