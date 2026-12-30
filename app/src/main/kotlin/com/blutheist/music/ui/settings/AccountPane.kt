package com.blutheist.music.ui.settings

import androidx.compose.foundation.layout.wrapContentHeight
import android.text.format.DateFormat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.AccountValidators
import com.blutheist.music.backend.SyncState
import com.blutheist.music.backend.SyncStatus
import com.blutheist.music.data.DialogRequest
import com.blutheist.music.data.Floating
import com.blutheist.music.data.Settings
import com.blutheist.music.data.Spotify
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.shownName
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.ui.components.Artwork
import com.blutheist.music.ui.components.ProfileAvatar
import com.blutheist.music.ui.components.SpotifyIcon
import com.blutheist.music.ui.components.YtMusicIcon
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun run(container: AppContainer, done: String, work: suspend () -> Unit) {
    container.scope.launch {
        try {
            work()
            container.ui.toast(done, ToastKind.SUCCESS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            container.ui.toast(e.message ?: "Sync failed", ToastKind.ERROR)
        }
    }
}

private fun editName(container: AppContainer) {
    val session = container.session.info.value
    container.ui.openDialog(
        DialogRequest(
            title = if (session.displayName.isNullOrEmpty()) "Add a display name" else "Change display name",
            body = if (session.mode == "account") {
                "What people see in rooms and around Blutheist. Up to 30 characters."
            } else {
                "Shown around Blutheist on this device. Up to 30 characters."
            },
            initialValue = session.displayName.orEmpty(),
            placeholder = "Display name",
            confirmLabel = "Save",
            onConfirm = { value ->
                val next = AccountValidators.normalizeDisplayName(value)
                if (next != session.displayName.orEmpty()) {
                    val problem = if (next.isEmpty()) null else AccountValidators.displayNameProblem(next)
                    if (problem != null) {
                        container.ui.toast(problem, ToastKind.ERROR)
                    } else {
                        run(container, "Display name saved") {
                            container.accounts.setDisplayName(value)
                            container.refreshSession()
                        }
                    }
                }
            },
        ),
    )
}

private fun changeUsername(container: AppContainer) {
    val session = container.session.info.value
    container.ui.openDialog(
        DialogRequest(
            title = "Change username",
            body = "Letters, numbers, _ and @. The new name must not already be taken.",
            initialValue = session.username.orEmpty(),
            confirmLabel = "Rename",
            onConfirm = { value ->
                val next = value.trim()
                if (next.isNotEmpty() && next != session.username) {
                    run(container, "Username changed to $next") { container.flows.setUsername(next, session.displayName) }
                }
            },
        ),
    )
}

/** .st-btn: the small buttons on the card and in the rows. */
@Composable
private fun Pill(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalColors.current
    BasicText(
        text,
        Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .background(if (primary) c.inkHi else c.panel, CircleShape)
            .border(1.dp, c.inkHi.copy(alpha = 0.12f), CircleShape)
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = TextStyle(color = if (primary) c.onPrimary else c.inkHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    )
}

/** .st-id: who you are, over a slow tilted wall of your own covers. */
@OptIn(ExperimentalLayoutApi::class) // FlowRow
@Composable
fun IdentityCard(container: AppContainer) {
    val c = LocalColors.current
    val light = !LocalAppearance.current.dark
    val context = LocalContext.current
    val session by container.session.info.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val covers = remember(library.liked, library.history) {
        CollectionPages.wallCovers((library.liked + library.history).map { it.thumb }, 36)
    }
    val signedIn = session.mode == "account"
    var status by remember { mutableStateOf<SyncStatus?>(null) }
    LaunchedEffect(signedIn) {
        while (signedIn) {
            status = container.sync.status()
            delay(5000)
        }
    }
    val last = status?.lastSyncAt
    val (line, dot) = if (signedIn) {
        when {
            status?.state == SyncState.Syncing -> "Syncing\u2026" to Color(0xFFF0B45A)
            status?.state == SyncState.Error -> "Sync error, will retry" to Color(0xFFE5484D)
            status?.state == SyncState.Pending -> "Pending changes" to Color(0xFFF0B45A)
            last != null -> "Synced ${DateFormat.getTimeFormat(context).format(Date(last))}" to Color(0xFF4CC38A)
            else -> "Signed in, backing up automatically" to Color(0xFF4CC38A)
        }
    } else {
        (if (session.mode == "guest") "Your data is stored only on this device" else "Not signed in") to c.inkDim
    }
    val shown = shownName(session)
    val name = shown ?: if (signedIn) "Account" else if (session.mode == "guest") "Guest" else "No account"
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (light) c.panel else c.inkHi.copy(alpha = 0.045f), shape)
            .border(1.dp, c.inkHi.copy(alpha = 0.07f), shape),
    ) {
        if (covers.isNotEmpty()) {
            // the border is drawn again above the wall, which would otherwise hide it
            Box(Modifier.matchParentSize().border(1.dp, c.inkHi.copy(alpha = 0.07f), shape)) { Wall(covers, if (light) 0.5f else 0.55f) }
        }
        Column(Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatar(
                    container, 64.dp,
                    Modifier.clickable(remember { MutableInteractionSource() }, indication = null, enabled = session.mode != null) {
                        container.ui.openFloating(Floating.AVATAR)
                    }.semantics { contentDescription = "Change profile picture" },
                )
                Column(Modifier.padding(start = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicText(
                            name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = TextStyle(color = c.inkHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold),
                        )
                        if (session.mode == "guest" && shown != null) {
                            BasicText(
                                "Guest",
                                Modifier.padding(start = 8.dp).background(c.inkHi.copy(alpha = 0.1f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                                style = TextStyle(color = c.inkHi, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                    if (signedIn) BasicText("@${session.username.orEmpty()}", style = TextStyle(color = c.inkHi.copy(alpha = 0.72f), fontSize = 14.sp))
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(dot, CircleShape))
                        BasicText(line, Modifier.padding(start = 7.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp))
                    }
                }
            }
            if (session.mode != null) {
                FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Change picture") { container.ui.openFloating(Floating.AVATAR) }
                    Pill(if (session.displayName.isNullOrEmpty()) "Add name" else "Edit name") { editName(container) }
                    if (signedIn) Pill("Change username") { changeUsername(container) }
                }
            }
        }
    }
}

@Composable
private fun Wall(covers: List<String>, strength: Float) {
    Column(
        Modifier.fillMaxWidth()
            .wrapContentHeight(Alignment.Top, unbounded = true)
            // alpha belongs to this upright layer: on the rotated one it buffered the wall at its own size and cut its corner off
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = strength
            }
            .drawWithContent {
                drawContent()
                drawRect(
                    Brush.horizontalGradient(0.42f to Color.Transparent, 0.62f to Color.Black.copy(alpha = 0.35f), 0.88f to Color.Black),
                    blendMode = BlendMode.DstIn,
                )
            }
            .graphicsLayer { rotationZ = -8f }
            .offset(y = (-24).dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (r in 0 until 5) {
            val row = List(12) { covers[(r * 12 + it) % covers.size] }
            WallRow(row, seconds = 110 + r * 30, reverse = r % 2 == 1)
        }
    }
}

/** cover-wall-drift: the row twice over, sliding by one copy; still under reduce motion. */
@Composable
private fun WallRow(row: List<String>, seconds: Int, reverse: Boolean) {
    val tile: Dp = 56.dp
    val span = (tile + 10.dp) * row.size
    val t = if (LocalAppearance.current.reduceMotion) {
        null
    } else {
        rememberInfiniteTransition(label = "wall").animateFloat(
            0f, 1f, infiniteRepeatable(tween(seconds * 1000, easing = LinearEasing), RepeatMode.Restart), label = "drift",
        )
    }
    Row(
        Modifier.wrapContentSize(Alignment.CenterStart, unbounded = true)
            .graphicsLayer {
                val f = t?.value ?: 0f
                translationX = -span.toPx() * if (reverse) 1f - f else f
            },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        (row + row).forEach { Artwork(it, Modifier.size(tile)) }
    }
}

fun accountGroups(container: AppContainer, s: Settings, density: Float): List<SetGroup> {
    val set = container.settings
    val groups = mutableListOf<SetGroup>()
    if (container.session.info.value.mode == "account") {
        groups += SetGroup(
            "Backup",
            rows = listOf(
                SetRow("CloudUpload", "Cloud backup", "On. Changes upload within seconds",
                    control = { Pill("Back up now") { run(container, "Backup complete") { container.sync.backupNow() } } }),
                SetRow("CloudDownload", "Restore from the cloud", "Replaces this device's copy with the cloud's. A local backup is kept first",
                    control = { Pill("Restore") { run(container, "Restored from cloud") { container.sync.restoreNow() } } }),
            ),
        )
    }
    val labels = { code: String -> if (code.isEmpty()) "Any" else code.replaceFirstChar { it.uppercase() } }
    groups += SetGroup(
        "Connected services",
        note = "Connecting signs in to Spotify in a window of its own. Blutheist keeps that session on this device for this " +
            "Blutheist account, encrypted, and never uploads it. It reads your playlists the way Spotify's web player does, which " +
            "isn't an official Spotify feature: it may stop working, and it isn't allowed by Spotify's terms. Songs are found to play. " +
            "YouTube Music works the same way: your Google session stays encrypted on this device, it isn't an official feature, " +
            "and it could put your account at risk.",
        rows = listOf(
            SetRow("", "Spotify", words = "Connect Disconnect Reconnect playlists", glyph = { SpotifyIcon(18.dp) },
                control = { SpotifyButtons(container) }, wide = { SpotifyNote(container) }),
            SetRow("", "YouTube Music", words = "Connect Disconnect Reconnect playlists liked Google", glyph = { YtMusicIcon(18.dp) },
                control = { YtMusicButtons(container) }, wide = { YtMusicNote(container) }),
            SetRow(
                "Languages", "Song versions", "When a song has versions in several languages, imports and Spotify playlists pick this one",
                words = (listOf("") + Spotify.MATCH_LANGUAGES).joinToString(" ", transform = labels),
                control = { PickValue(labels(s.matchLanguage)) },
                onClick = { at: IntRect ->
                    toggleMenu(container, "settings-language", at, density, listOf("") + Spotify.MATCH_LANGUAGES, labels, s.matchLanguage, set::setMatchLanguage)
                },
            ).also { it.menuOwner = "settings-language" },
        ),
    )
    groups += SetGroup(
        "Discord Rich Presence",
        note = "Needs the Discord app installed and signed in on this phone. The song, artist, cover and audio quality " +
            "show on your profile, with a button that opens the song.",
        rows = listOfNotNull(
            SetRow(
                "Radio", "Connect Discord",
                if (s.discordEnabled) "On. What you play shows on your Discord profile" else "Off. Blutheist stays off your Discord profile",
                toggle = Flip(s.discordEnabled, set::setDiscordEnabled),
            ),
            if (!s.discordEnabled) null else SetRow(
                "Pause", "Show when paused",
                if (s.discordShowPaused) "On. A Paused card stays up for up to 10 minutes" else "Off. The card clears as soon as you pause",
                toggle = Flip(s.discordShowPaused, set::setDiscordShowPaused),
            ),
        ),
    )
    if (container.session.info.value.mode == "account") {
        groups += SetGroup(
            "Session",
            rows = listOf(
                SetRow("LogOut", "Sign out", "Your library stays backed up, ready for when you sign in again", danger = true,
                    onClick = {
                        container.ui.openDialog(
                            DialogRequest(
                                title = "Sign out of Blutheist?",
                                body = "Your account data is safely backed up to the cloud. You can sign in again any time to restore it.",
                                confirmLabel = "Sign out",
                                onConfirm = { run(container, "Signed out") { container.flows.signOut() } },
                            ),
                        )
                    }),
            ),
        )
    }
    return groups
}

@Composable
private fun YtMusicNote(container: AppContainer) {
    val c = LocalColors.current
    val account by container.ytMusicHub.state.collectAsStateWithLifecycle()
    val status = account.status
    val note = if (account.connecting) {
        "Finish signing in in the YouTube Music window"
    } else if (status.connected) {
        status.problem ?: ((status.name?.let { "Connected as $it" } ?: "Connected") + " • ${account.playlists.size} playlists")
    } else {
        "Your playlists and Liked Music"
    }
    BasicText(note, Modifier.padding(start = 50.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 18.sp))
}

@Composable
private fun YtMusicButtons(container: AppContainer) {
    val account by container.ytMusicHub.state.collectAsStateWithLifecycle()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (account.status.connected) {
            if (account.status.problem != null) Pill("Reconnect") { container.connectYtMusic() }
            Pill("Disconnect") { container.askToDisconnectYtMusic() }
        } else {
            Pill(if (account.connecting) "Connecting\u2026" else "Connect", primary = true, enabled = !account.connecting) {
                container.connectYtMusic()
            }
        }
    }
}

/** The Spotify row's live line. */
@Composable
private fun SpotifyNote(container: AppContainer) {
    val c = LocalColors.current
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    val status = spotify.status
    val note = if (status.connected) {
        status.problem ?: status.name?.let { "Connected as $it" } ?: "Connected"
    } else if (spotify.connecting) {
        "Finish signing in in the Spotify window"
    } else {
        "Your playlists and Liked Songs, in your library"
    }
    BasicText(note, Modifier.padding(start = 50.dp), style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 18.sp))
}

/** The Spotify row's buttons, at its right end. */
@Composable
private fun SpotifyButtons(container: AppContainer) {
    val spotify by container.spotifyHub.state.collectAsStateWithLifecycle()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (spotify.status.connected) {
            if (spotify.status.problem != null) Pill("Reconnect") { container.connectSpotify() }
            Pill("Disconnect") { container.askToDisconnectSpotify() }
        } else {
            Pill(if (spotify.connecting) "Connecting\u2026" else "Connect", primary = true, enabled = !spotify.connecting) {
                container.connectSpotify()
            }
        }
    }
}
