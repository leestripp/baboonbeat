package com.baboonbeat.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.baboonbeat.app.data.KIND_AUDIOBOOK
import com.baboonbeat.app.data.KIND_MUSIC
import com.baboonbeat.app.data.KIND_PODCAST
import com.baboonbeat.app.player.PlayerHolder

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("podcasts", "Podcasts", Icons.Filled.Headphones),
    Tab("audiobooks", "Audiobooks", Icons.Filled.Book),
    Tab("music", "Music", Icons.Filled.MusicNote),
)

@Composable
internal fun PlayerNavigationButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.heightIn(min = 44.dp),
    ) { Text(label) }
}

@Composable
fun AppRoot(vm: LibraryViewModel) {
    val nav = rememberNavController()
    val playerState by PlayerHolder.state.collectWithLifecycle()
    val backStackEntry by nav.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    // Reuse the screen immediately behind this one. Switching between Episodes
    // and Player should never grow the back stack or issue a playback command.
    val openPlayer: () -> Unit = {
        if (nav.previousBackStackEntry?.destination?.route == "player") {
            nav.popBackStack()
        } else {
            nav.navigate("player") { launchSingleTop = true }
        }
    }
    val openEpisodes: (String) -> Unit = { id ->
        if (nav.previousBackStackEntry?.arguments?.getString("showId") == id) {
            nav.popBackStack()
        } else {
            nav.navigate("show/${android.net.Uri.encode(id)}") { launchSingleTop = true }
        }
    }
    val resumeCollection: (String) -> Unit = { showId ->
        vm.resumeCollection(showId) { started ->
            if (started) openPlayer()
            else nav.navigate("show/${android.net.Uri.encode(showId)}")
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                if (playerState.mediaId != null && currentRoute != "player") {
                    MiniPlayer(playerState, onOpen = openPlayer)
                }
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        }
    ) { padding ->
        NavHost(nav, startDestination = "podcasts", modifier = Modifier.padding(padding)) {
            composable("podcasts") {
                LibraryScreen(
                    KIND_PODCAST, vm,
                    onOpenShow = { nav.navigate("show/${android.net.Uri.encode(it)}") },
                    onResumeShow = resumeCollection,
                    onDiscover = { nav.navigate("discover?music=false") },
                )
            }
            composable("discover?music={music}") { entry ->
                DiscoverScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onOpenShow = { nav.navigate("show/${android.net.Uri.encode(it)}") },
                    initialMusic = entry.arguments?.getString("music") == "true",
                )
            }
            composable("audiobooks") {
                LibraryScreen(
                    KIND_AUDIOBOOK, vm,
                    onOpenShow = { nav.navigate("show/${android.net.Uri.encode(it)}") },
                    onResumeShow = resumeCollection,
                )
            }
            composable("music") {
                LibraryScreen(
                    KIND_MUSIC, vm,
                    onOpenShow = { nav.navigate("show/${android.net.Uri.encode(it)}") },
                    onResumeShow = resumeCollection,
                    onShuffleAll = {
                        vm.shuffleAllMusic { started -> if (started) nav.navigate("player") }
                    },
                    onResumeLast = {
                        vm.resumeLastMusic { started -> if (started) nav.navigate("player") }
                    },
                )
            }
            composable("show/{showId}") { entry ->
                val showId = entry.arguments?.getString("showId") ?: return@composable
                EpisodeScreen(
                    showId, vm,
                    onBack = { nav.popBackStack() },
                    onPlay = openPlayer,
                    showPlayerButton = playerState.kind == KIND_PODCAST && playerState.showId == showId,
                )
            }
            composable("player") {
                NowPlayingScreen(onBack = { nav.popBackStack() }, onEpisodes = openEpisodes)
            }
        }
    }
}

