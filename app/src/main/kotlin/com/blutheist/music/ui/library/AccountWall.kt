package com.blutheist.music.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer

/** Song covers of the connected Spotify lists, read as needed. Empty while not connected. */
@Composable
internal fun spotifyCovers(container: AppContainer): List<String> {
    val account by container.spotifyHub.state.collectAsStateWithLifecycle()
    val ids = if (account.status.connected) account.playlists.map { it.id } else emptyList()
    return accountCovers(container, "sp", account.status.name.orEmpty(), ids)
}

/** The same for YouTube Music. */
@Composable
internal fun ytMusicCovers(container: AppContainer): List<String> {
    val account by container.ytMusicHub.state.collectAsStateWithLifecycle()
    val ids = if (account.status.connected) account.playlists.map { it.id } else emptyList()
    return accountCovers(container, "yt", account.status.name.orEmpty(), ids)
}

@Composable
private fun accountCovers(container: AppContainer, service: String, owner: String, ids: List<String>): List<String> {
    val set by container.accountCovers.state.collectAsStateWithLifecycle()
    LaunchedEffect(owner, ids) { container.accountCovers.fill(service, owner, ids) }
    return remember(set, ids) { if (set.owners[service] == owner) set.of(service, ids) else emptyList() }
}
