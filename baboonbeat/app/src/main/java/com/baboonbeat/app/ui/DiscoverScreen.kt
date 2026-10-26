package com.baboonbeat.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.baboonbeat.app.data.DirectoryEntry
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.data.normalizeFeedUrl

/**
 * Podcast discovery: search across a chain of online directories with
 * automatic fallback (Apple Podcasts → gpodder.net). The source line under
 * the results makes fallback VISIBLE instead of silently hiding outages.
 */
@Composable
fun DiscoverScreen(
    vm: LibraryViewModel,
    onBack: () -> Unit,
    onOpenShow: (String) -> Unit,
    initialMusic: Boolean = false,
) {
    val state by vm.discover.collectAsState()
    var music by remember { mutableStateOf(initialMusic) }
    val kind = if (music) KIND_MUSIC else KIND_PODCAST
    val subscribed by remember(kind) { vm.shows(kind) }.collectAsState(initial = emptyList())
    val subscribedUrls = remember(subscribed) { subscribed.map { normalizeFeedUrl(it.feedUrl) }.toSet() }
    var query by remember { mutableStateOf("") }
    // Row-level subscribe errors (normalized feedUrl -> message): one bad feed must
    // never nuke the whole list — lee (2026-10-05) saw everything vanish on failure.
    var subscribeErrors by remember { mutableStateOf(mapOf<String, String>()) }
    // Subscribed THIS session (the DB flow lags a beat behind; the tick should not).
    var addedNow by remember { mutableStateOf(setOf<String>()) }

    fun subscribeEntry(entry: DirectoryEntry, norm: String) {
        if (norm in addedNow || norm in subscribedUrls) return
        vm.subscribe(entry, kind) { result ->
            if (result.isSuccess) {
                addedNow = addedNow + norm
                subscribeErrors = subscribeErrors - norm
            } else {
                subscribeErrors = subscribeErrors + (norm to (result.exceptionOrNull()?.message ?: "subscribe failed"))
            }
        }
    }

    // Popular chart on first entry; search replaces it. Mode toggle re-runs the query.
    fun reload() {
        if (query.isBlank()) vm.discoverPopular(music) else vm.discoverSearch(query, music)
    }
    LaunchedEffect(Unit) { vm.discoverPopular(music) }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                if (music) "Discover music" else "Discover podcasts",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }

        Row(modifier = Modifier.padding(horizontal = 16.dp)) {
            FilterChip(
                selected = !music,
                onClick = { if (music) { music = false; addedNow = emptySet(); reload() } },
                label = { Text("Podcasts") },
            )
            FilterChip(
                selected = music,
                onClick = { if (!music) { music = true; addedNow = emptySet(); reload() } },
                label = { Text("Music") },
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search directories") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.discoverSearch(query, music) }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

        when {
            state.loading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(16.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    " Searching…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            state.exhausted -> Column(Modifier.padding(16.dp)) {
                Text(
                    "All podcast directories are unreachable right now.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                state.failures.forEach {
                    Text(
                        "• $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            else -> {
                val status = buildList {
                    if (state.source != null) add("via ${state.source}")
                    state.failures.forEach { add("$it — fell back") }
                }.joinToString("  ·  ")
                if (status.isNotBlank()) {
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (state.entries.isEmpty()) {
                    Text(
                        "No results. Try different words, or pull up to browse the popular chart.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }

        LazyColumn {
            items(state.entries, key = { it.feedUrl }) { entry ->
                val norm = normalizeFeedUrl(entry.feedUrl)
                DiscoverRow(
                    entry = entry,
                    alreadyAdded = norm in subscribedUrls || norm in addedNow,
                    // Row tap = subscribe (then open); the + button stays for precision.
                    onOpen = { subscribeEntry(entry, norm); onOpenShow(entry.feedUrl) },
                    subscribeError = subscribeErrors[norm],
                    onSubscribe = { subscribeEntry(entry, norm) },
                )
            }
        }
    }
}

@Composable
private fun DiscoverRow(
    entry: DirectoryEntry,
    alreadyAdded: Boolean,
    subscribeError: String?,
    onOpen: () -> Unit,
    onSubscribe: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        AsyncImage(
            model = entry.imageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.medium),
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!entry.author.isNullOrBlank()) {
                Text(
                    entry.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!entry.description.isNullOrBlank()) {
                Text(
                    entry.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onSubscribe, enabled = !alreadyAdded) {
            Icon(
                if (alreadyAdded) Icons.Filled.Check else Icons.Filled.Add,
                contentDescription = if (alreadyAdded) "Subscribed" else "Subscribe",
                tint = if (alreadyAdded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
