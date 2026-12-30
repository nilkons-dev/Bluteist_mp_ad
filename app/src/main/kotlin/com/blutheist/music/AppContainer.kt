package com.blutheist.music

import android.app.Application
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.blutheist.music.audio.AudioEngine
import com.blutheist.music.audio.MediaAnalyser
import com.blutheist.music.audio.PlaybackController
import com.blutheist.music.audio.SleepTimer
import com.blutheist.music.audio.TrackAnalyser
import com.blutheist.music.audio.YtStreamDataSource
import com.blutheist.music.backend.Accounts
import com.blutheist.music.backend.AndroidDownloadStorage
import com.blutheist.music.backend.AndroidFolderFs
import com.blutheist.music.backend.AndroidLocalArt
import com.blutheist.music.backend.AndroidTagReader
import com.blutheist.music.backend.ArtworkLoader
import com.blutheist.music.backend.Canvas
import com.blutheist.music.backend.ChannelStatus
import com.blutheist.music.backend.DownloadManager
import com.blutheist.music.backend.DownloadedFiles
import com.blutheist.music.backend.InnerTube
import com.blutheist.music.backend.LibraryPersistence
import com.blutheist.music.backend.LocalLibrary
import com.blutheist.music.backend.LyricsNet
import com.blutheist.music.backend.M4aTagger
import com.blutheist.music.backend.Market
import com.blutheist.music.backend.MusicService
import com.blutheist.music.backend.OkHttpPlayerApi
import com.blutheist.music.backend.Online
import com.blutheist.music.backend.PipedFallback
import com.blutheist.music.backend.PoToken
import com.blutheist.music.backend.RemoteArt
import com.blutheist.music.backend.RoomBackend
import com.blutheist.music.backend.RoomRpcException
import com.blutheist.music.backend.Rooms
import com.blutheist.music.backend.StreamResolver
import com.blutheist.music.backend.Supabase
import com.blutheist.music.backend.Sync
import com.blutheist.music.backend.Updater
import com.blutheist.music.backend.UrlProbe
import com.blutheist.music.backend.WebViewBotGuard
import com.blutheist.music.color.Ambient
import com.blutheist.music.color.CoverColors
import com.blutheist.music.covers.ExploreCovers
import com.blutheist.music.data.ArtistMetaStore
import com.blutheist.music.data.Backup
import com.blutheist.music.data.CoalescedWriter
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.DataTransition
import com.blutheist.music.data.HomeEngagementStore
import com.blutheist.music.data.JournalStore
import com.blutheist.music.data.KeystoreSecrets
import com.blutheist.music.data.LibraryStore
import com.blutheist.music.data.ListeningStore
import com.blutheist.music.data.LyricsNudgeStore
import com.blutheist.music.data.PlayerStore
import com.blutheist.music.data.QueueContext
import com.blutheist.music.data.RecentItemsStore
import com.blutheist.music.data.RecentsStore
import com.blutheist.music.data.RoomStore
import com.blutheist.music.data.SessionStore
import com.blutheist.music.data.SettingsStore
import com.blutheist.music.data.Spotify
import com.blutheist.music.data.Stats
import com.blutheist.music.data.StoreWrites
import com.blutheist.music.data.StreamQuality
import com.blutheist.music.data.SyncRestore
import com.blutheist.music.data.ToastKind
import com.blutheist.music.data.UiStore
import com.blutheist.music.nativebridge.NativeBridge
import com.blutheist.music.playback.Autoplay
import com.blutheist.music.playback.CollectionPages
import com.blutheist.music.playback.Collections
import com.blutheist.music.playback.DevicePlaylists
import com.blutheist.music.playback.DownloadFlow
import com.blutheist.music.playback.MusicRadioSource
import com.blutheist.music.playback.OpenedFiles
import com.blutheist.music.playback.Sharing
import com.blutheist.music.playback.SongMatches
import com.blutheist.music.playback.TrackActions
import com.blutheist.music.presence.DiscordPresenceManager
import com.blutheist.music.recs.ArtistAboutCache
import com.blutheist.music.recs.ArtistImages
import com.blutheist.music.recs.RecsHub
import com.blutheist.music.replay.ReplayCard
import com.blutheist.music.util.LogFailures
import com.blutheist.music.util.runQuietly
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient

/** The library JSON of the local music index, kept as one data file (`local-library`, `opened-files`). */
class FileLibraryPersistence(private val files: DataFiles, private val name: String) : LibraryPersistence {
    override suspend fun read(): String? = files.read(name)?.toString()
    override suspend fun write(json: String) = files.write(name, Json.parseToJsonElement(json))
}

/**
 * The object graph of the app, built once per process (the original wired the same pieces in electron/main.ts).
 * Everything heavy is lazy, so a cold start only builds what the first screen touches.
 * Stage 4 (in steps): 4-1 core + playback + downloads + local library (this part); 4-2 stats / transition / backup / sync /
 * accounts / rooms / Spotify / canvas / updater; 4-3 recommendations and the remaining hooks.
 */
class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + LogFailures)

    // ---- storage ----
    val dataDir = File(app.filesDir, "data")
    val files = DataFiles(dataDir)
    val writer = CoalescedWriter(files)
    val http: OkHttpClient by lazy { InnerTube.defaultClient() }

    // ---- stores ----
    val room = RoomStore()
    val settings = SettingsStore(files, scope, onIntroSound = { on ->
        // read by the launch animation before the stores are up (the original's localStorage `blutheist.introSound`)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_INTRO_SOUND, on).apply()
    })
    val recents = RecentsStore(files, scope)
    val listening = ListeningStore(files, scope)
    val journal = JournalStore(files, scope)
    val artistMeta = ArtistMetaStore(files, scope)
    val lyricsNudges = LyricsNudgeStore(files, scope)
    val homeEngagement = HomeEngagementStore(files, scope)
    val recentItems = RecentItemsStore(files, scope)
    val ui = UiStore()
    val shellNav = com.blutheist.music.ui.shell.ShellNav(ui)
    val online: Online by lazy { Online(app) }
    val library = LibraryStore(files, writer, searches = { recents.state.value.searches })
    val player = PlayerStore(files, writer, context = { QueueContext(settings.state.value.autoplay, room.inRoom()) })

    // ---- playback ----
    /** Everything that touches the native player runs on the main thread (as the page it replaces did). */
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + LogFailures)
    lateinit var engine: AudioEngine
        private set

    /** The process's native engine (created in [BlutheistApp] before the container starts). */
    fun attachEngine(e: AudioEngine) { engine = e }

    val sleepTimer: SleepTimer by lazy { SleepTimer(mainScope, player, room) }
    val analyser: TrackAnalyser by lazy {
        MediaAnalyser(app, http, resolver, localLibrary, streamKbps = { if (settings.state.value.streamingQuality == StreamQuality.LOW) 64 else null },
            downloadedPath = ::downloadedSource)
    }
    /** Endless AutoPlay: keeps the radio queued after the listener's songs (lib/autoplay.ts). */
    val autoplay: Autoplay by lazy {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        Autoplay(mainScope, player, settings, library, ui, room, MusicRadioSource(music),
            offered = { prefs.getBoolean(KEY_AUTOPLAY_OFFERED, false) },
            markOffered = { prefs.edit().putBoolean(KEY_AUTOPLAY_OFFERED, true).apply() })
    }
    val playback: PlaybackController by lazy {
        PlaybackController(mainScope, engine, player, settings, library, room, sleepTimer, ui, online, resolver, localLibrary, analyser, stats, listening, journal, { dataResetActive }, localArtUri = { localArt.artUri(it) }, downloadedPath = ::downloadedSource).also { it.isBackground = { !appVisible } }
    }

    /** The recommendation engine (Home feed, May like, discovery region). */
    val recs: RecsHub by lazy { RecsHub(this) }

    /** The "Listening to Blutheist" card on the listener's Discord profile. */
    val discordPresence: DiscordPresenceManager by lazy {
        DiscordPresenceManager(app, settings.state, player.state, { engine.mainAudioInfo() }, mainScope)
    }

    // ---- YouTube ----
    val poToken: PoToken by lazy { PoToken(http, WebViewBotGuard(app)) }
    val innerTube: InnerTube by lazy { InnerTube(http) }
    /** The worldwide-English session the discovery pages read through (Home, charts, moods). */
    val discoveryTube: InnerTube by lazy { InnerTube(http, country = "US", language = "en") }
    val playerApi: OkHttpPlayerApi by lazy { OkHttpPlayerApi(http, innerTube, poTokens = poToken) }
    private val probe: UrlProbe by lazy { UrlProbe(http) }
    private val piped: PipedFallback by lazy { PipedFallback(LyricsNet(http)) { probe.probe(it) } }
    val resolver: StreamResolver by lazy { StreamResolver(playerApi, { probe.probe(it) }, { piped.urlFor(it) }, scope) }

    val ytSource: DataSource.Factory by lazy { YtStreamDataSource.Factory(resolver, http) }

    // ---- local library ----
    val localArt: AndroidLocalArt by lazy { AndroidLocalArt(app, File(app.filesDir, "localart")) }
    val localLibrary: LocalLibrary by lazy {
        LocalLibrary(
            store = FileLibraryPersistence(files, "local-library"),
            fs = AndroidFolderFs(),
            openedStore = FileLibraryPersistence(files, "opened-files"),
            freshArt = { hash, mtime -> localArt.freshArt(hash, mtime) },
            tags = AndroidTagReader(),
            extractCover = { path, hash -> localArt.extract(listOf(path to hash)).first.firstOrNull()?.let { "localart://$it" } },
            scope = scope,
        )
    }

    val music: MusicService by lazy { MusicService(innerTube, discoveryTube, playerApi, local = localLibrary) }

    // ---- downloads / art ----
    val downloads: DownloadManager by lazy {
        DownloadManager(
            http = http,
            // downloads want an AAC .m4a, fresh from the player endpoint (resolveStream(id, true, kbps, true))
            resolve = { id, kbps -> resolver.resolve(id, true, kbps, true) },
            storage = AndroidDownloadStorage(app),
            tagger = M4aTagger { file, title, artist, album, cover, png -> NativeBridge.m4aTag(file, title, artist, album, cover, png) },
            upgradeThumb = { url -> NativeBridge.upgradeThumb(url, 1000) },
            scope = scope,
        )
    }
    val remoteArt: RemoteArt by lazy { RemoteArt(http) }
    val artworkLoader: ArtworkLoader by lazy { ArtworkLoader(http, remoteArt, localArt) }
    val replayCard: ReplayCard by lazy { ReplayCard(app, artworkLoader) }
    /** Cover colours (lib/palette.ts). */
    val coverColors: CoverColors by lazy { CoverColors(artworkLoader) }
    val exploreCovers: ExploreCovers by lazy { ExploreCovers(files, scope) }
    /** App-wide ambient colours (lib/ambient.ts). */
    val ambient: Ambient by lazy { Ambient(artworkLoader) }
    /** startDownload / downloadAll / registry rows following the manager's events (lib/downloads.ts). */
    val collections: Collections by lazy { Collections(music, player, ui) }
    val devicePlaylists: DevicePlaylists by lazy { DevicePlaylists(library, ui) { accounts.sessionInfo().mode == "account" } }
    val downloadFlow: DownloadFlow by lazy { DownloadFlow(scope, downloads, library, settings, ui) }
    /** Menu builders; the UI layer sets [revealPath] (open a finished download's location). */
    @Volatile var revealPath: (String) -> Unit = {}
    val lyricsRequests: com.blutheist.music.lyrics.LyricsRequests by lazy {
        com.blutheist.music.lyrics.LyricsRequests(scope) { t -> music.getLyrics(t.id, t.title, t.artist, t.album, t.duration.takeIf { it > 0 }?.toDouble()) }
    }

    val trackActions: TrackActions by lazy { TrackActions(scope, library, player, ui, music, collections, devicePlaylists, downloadFlow) { revealPath(it) } }

    /** Playlist links, export/import files and the import page's pending lists (lib/playlistShare.ts, importSongs.ts). */
    val sharing: Sharing by lazy {
        Sharing(app, scope, library, ui, { link -> spotify.publicPlaylist(link) }, music::openListLink, music::getPlaylist)
    }
    /** Folder menus and drops on the collection pages (lib/collection.ts). */
    val collectionPages: CollectionPages by lazy { CollectionPages(scope, library, ui, music) }

    /** The Now Playing panel's artist photo / album fill and "About the artist" card (lib/artistImage.ts, artistAbout.ts). */
    val artistImages: ArtistImages by lazy { ArtistImages(scope, { music.searchAll(it) }, { music.getArtistPage(it) }) }
    val artistAbout: ArtistAboutCache by lazy { ArtistAboutCache(files, scope, { music.searchAll(it) }, { music.getArtistPage(it) }) }

    // ---- data ownership, statistics, backup, cloud ----
    val secrets = KeystoreSecrets()
    val transition: DataTransition by lazy { DataTransition(files) }
    val stats: Stats by lazy { Stats(files, scope) }
    val downloadedFiles: DownloadedFiles by lazy {
        DownloadedFiles(files) { p ->
            if (!p.startsWith("content://")) File(p).isFile
            else runCatching { app.contentResolver.openAssetFileDescriptor(android.net.Uri.parse(p), "r")?.use { true } == true }.getOrDefault(false)
        }
    }

    /** The finished download's file for a YouTube id, when it may be played instead of the stream. */
    fun downloadedSource(id: String): String? {
        val roots = listOfNotNull(app.getExternalFilesDir(null)?.path, app.filesDir.path)
        return downloadedFiles.path(id)?.takeIf { com.blutheist.music.backend.DownloadedSource.accept(it, roots) }
    }

    /** Blutheist's own Supabase project; only a build that was given it (CI secrets) and has accounts on gets a client. */
    val supabase: Supabase? by lazy {
        if (BuildConfig.ACCOUNTS_ENABLED && BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank())
            Supabase(http, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY, scope)
        else null
    }
    val accounts: Accounts by lazy { Accounts(files, secrets, supabase, scope) }

    val sync: Sync by lazy {
        Sync(
            files = files, transition = transition, stats = stats, scope = scope,
            backupsDir = File(dataDir, "backups"),
            cloud = { supabase },
            authenticatedUserId = { accounts.authenticatedUserId() },
            sessionMode = { accounts.sessionInfo().mode },
            sessionUserId = { accounts.sessionInfo().userId },
            beforeRead = { writer.flushAll() },
        )
    }

    val backup: Backup by lazy {
        Backup(files, stats, transition, noteLocalWrite = { sync.noteLocalWrite(it) }, onRestored = { rehydrate() })
    }

    /** Rooms need an account; a build without the cloud answers every call the way a signed-out listener gets it. */
    private object NoRooms : RoomBackend {
        override val userId: String? = null
        override val isAccount: Boolean = false
        override suspend fun rpc(fn: String, args: JsonObject?): JsonElement = throw RoomRpcException("Rooms need a Blutheist account")
        override suspend fun listen(roomId: String, onState: (JsonElement) -> Unit, onStatus: (ChannelStatus) -> Unit): AutoCloseable =
            throw RoomRpcException("Rooms need a Blutheist account")
    }
    val rooms: Rooms by lazy {
        Rooms(
            supabase?.roomBackend({ accounts.sessionInfo().userId }, { accounts.sessionInfo().mode == "account" }) ?: NoRooms,
            files, room,
        )
    }

    val flows: AccountFlows by lazy { AccountFlows(this) }

    // ---- Spotify, canvas, updates ----
    val spotify: Spotify by lazy {
        Spotify(
            files = files, scope = scope, client = http, secrets = secrets,
            currentOwner = { transition.currentOwner() },
            searchPage = { q, f -> music.searchPage(q, f) },
            clearSignInStorage = {
                // the sign-in screen's own WebView cookies and storage go with a forgotten session
                withContext(Main) {
                    suspendCoroutine<Unit> { c -> android.webkit.CookieManager.getInstance().removeAllCookies { c.resume(Unit) } }
                    android.webkit.WebStorage.getInstance().deleteAllData()
                }
            },
        )
    }
    val canvas: Canvas by lazy {
        Canvas(http, scope, country = { Market.fromDevice() }, spotifyCanvas = { q, accept -> spotify.canvas(q, accept) })
    }
    val updater: Updater by lazy { Updater(http, files, scope, BuildConfig.VERSION_NAME) }

    /** Every store re-reads its file (after a backup restore or an account switch; the original reloads its window). */
/** Who is signed in, for the UI (lib/session.ts). Screens call [refreshSession] after their own account actions. */
    val session: SessionStore by lazy { SessionStore(app) }
    /** Profile pictures, kept on this device (stores/avatar.ts). */
    val avatars: com.blutheist.music.data.AvatarStore by lazy { com.blutheist.music.data.AvatarStore(app) }
    fun refreshSession() = session.update(runCatching { accounts.sessionInfo() }.getOrNull())

    /** A cloud restore replaced some files: just those stores re-read them. */
    val syncRestore: SyncRestore by lazy {
        SyncRestore(mapOf("library" to library::hydrate, "settings" to settings::hydrate, "recent-searches" to recents::hydrate, "listening-signals" to listening::hydrate))
    }
    val songMatches: SongMatches by lazy { SongMatches(scope, { song, prefer -> spotify.matchSong(song, prefer) }) }

    val spotifyHub: com.blutheist.music.playback.SpotifyHub by lazy {
        com.blutheist.music.playback.SpotifyHub(files, spotify, mainScope) { recs.spotifyPlaylists = it }
    }
    private val spotifyWatch: com.blutheist.music.playback.SpotifyWatch by lazy {
        com.blutheist.music.playback.SpotifyWatch(
            mainScope, { android.os.SystemClock.elapsedRealtime() }, { spotifyHub.state.value.status.connected },
            warm = { withContext(Dispatchers.IO) { spotify.warm() } },
            refresh = { spotifyHub.refresh() },
        )
    }

    // ---- YouTube Music account ----
    val ytMusic: com.blutheist.music.data.YtMusic by lazy { com.blutheist.music.data.YtMusic(files, secrets, http, music) }
    val ytMusicHub: com.blutheist.music.playback.YtMusicHub by lazy { com.blutheist.music.playback.YtMusicHub(files, ytMusic) }

    /** The menu's and Settings' "Connect YouTube Music": the sign-in screen, then the account's playlists. */
    fun connectYtMusic() {
        if (ytMusicHub.state.value.connecting) return
        mainScope.launch {
            try {
                if (!ytMusicHub.connect { YtMusicSignIn.request(app) }) return@launch
                val s = ytMusicHub.state.value
                val problem = s.status.problem
                if (problem != null) ui.toast(problem, ToastKind.ERROR)
                else ui.toast("Connected YouTube Music" + (s.status.name?.let { " as $it" } ?: "") + " • ${s.playlists.size} playlists", ToastKind.SUCCESS)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = (e as? com.blutheist.music.data.YtMusicSessionError)?.message
                ui.toast(message ?: "Couldn't connect YouTube Music.", ToastKind.ERROR)
            }
        }
    }

    /** song covers of the connected accounts' lists, for the floating poster headers */
    val accountCovers: com.blutheist.music.playback.AccountCovers by lazy {
        com.blutheist.music.playback.AccountCovers(files, scope) { service, id ->
            if (service == "yt") ytMusic.coverSample(id) else spotify.coverSample(id)
        }
    }

    /** account lists the listener removed from Your Library */
    val hiddenLists: com.blutheist.music.playback.HiddenLists by lazy { com.blutheist.music.playback.HiddenLists(files, scope) }

    fun askToDisconnectYtMusic() {
        ui.openDialog(
            com.blutheist.music.data.DialogRequest(
                title = "Disconnect YouTube Music?",
                body = "Blutheist forgets your YouTube Music session and its playlists here. Playlists you saved to your library stay.",
                confirmLabel = "Disconnect", danger = true,
                onConfirm = { mainScope.launch { runQuietly { ytMusicHub.disconnect(); hiddenLists.clear("yt"); ui.toast("YouTube Music disconnected") } } },
            ),
        )
    }

    fun reloadYtMusic() { mainScope.launch { hiddenLists.reload(); runQuietly { ytMusicHub.reload() } } }

    /** The menu's "Connect Spotify": the sign-in screen, then the account's playlists. */
    fun connectSpotify() {
        if (spotifyHub.state.value.connecting) return
        mainScope.launch {
            try {
                spotifyHub.connect { SpotifySignIn.request(app) }
                val status = spotifyHub.state.value.status
                val problem = status.problem
                if (problem != null) ui.toast(problem, ToastKind.ERROR)
                else if (status.connected) ui.toast("Connected Spotify" + (status.name?.let { " as $it" } ?: ""), ToastKind.SUCCESS)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ui.toast(e.message ?: "Couldn't connect Spotify.", ToastKind.ERROR)
            }
        }
    }

    /** Disconnect, asking first. */
    fun askToDisconnectSpotify() {
        ui.openDialog(
            com.blutheist.music.data.DialogRequest(
                title = "Disconnect Spotify?",
                body = "Blutheist forgets your Spotify session and its playlists here. Playlists you saved to your library stay.",
                confirmLabel = "Disconnect", danger = true,
                onConfirm = { mainScope.launch { runQuietly { spotifyHub.disconnect(); hiddenLists.clear("sp"); ui.toast("Spotify disconnected") } } },
            ),
        )
    }

    /** After sign-in, sign-out or a reset: the Spotify menu follows the account now in front (read in the background). */
    fun reloadSpotify() { mainScope.launch { runQuietly { spotifyHub.reload() } } }

    /** The in-app folder browser's data (main.ts `android:listDir` / `android:storageRoots`). */
    val folderBrowse: com.blutheist.music.backend.FolderBrowse by lazy {
        @Suppress("DEPRECATION")
        val shared = android.os.Environment.getExternalStorageDirectory()?.path
        com.blutheist.music.backend.FolderBrowse(shared, app.filesDir.path, app.getExternalFilesDir(null)?.path)
    }

    /** main.ts `android:diagnostics`, with this process's figures in place of Node's. */
    fun diagnostics(): Map<String, Any> {
        val memory = android.app.ActivityManager.MemoryInfo()
        (app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
        return mapOf(
            "arch" to (android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: ""),
            "platform" to "android",
            "pid" to android.os.Process.myPid(),
            "uptimeSec" to (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() + 500) / 1000,
            "rssMb" to (android.os.Debug.getPss() + 512) / 1024,
            "totalMemMb" to (memory.totalMem + 524_288) / 1_048_576,
            "freeMemMb" to (memory.availMem + 524_288) / 1_048_576,
            "cpus" to Runtime.getRuntime().availableProcessors(),
            "dataDir" to app.filesDir.path,
            "musicDir" to (app.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)?.path ?: ""),
        )
    }

    suspend fun rehydrate() = withContext(Dispatchers.IO) {
        settings.hydrate(); recents.hydrate(); listening.hydrate(); journal.hydrate(); artistMeta.hydrate(); homeEngagement.hydrate(); recentItems.hydrate(); lyricsNudges.hydrate(); library.hydrate(); player.hydrate(); stats.reloadStore(); exploreCovers.hydrate()
    }

    /** Completed once the stores have read their files; the first screen waits for it (the launch animation covers the wait). */
    val ready = CompletableDeferred<Unit>()

    /** Reads every store from disk (off the main thread) and starts what must run at launch. */
    /** One boot step: a failure is logged and the rest still run (an uncaught one would end the launch half-way). */
    private inline fun safely(step: () -> Unit) {
        try { step() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.e("AppContainer", "start", e)
        }
    }

    fun start() {
        scope.launch(Dispatchers.IO) {
            try {
                safely { transition.initializeOwner() }
                safely { stats.init() }
                safely { settings.hydrate() }
                safely { recents.hydrate() }
                safely { listening.hydrate() }
                safely { journal.hydrate() }
                safely { artistMeta.hydrate() }
                safely { homeEngagement.hydrate() }
                safely { recentItems.hydrate() }
                safely { lyricsNudges.hydrate() }
                safely { library.hydrate() }
                safely { player.hydrate() }
                safely { exploreCovers.hydrate() }
                // lib/updates.ts `watchUpdateNotice`: an older build's update-notice playlist is dropped whenever it shows up.
                mainScope.launch {
                    library.state.collect { s -> if (s.playlists.any { it.id == UPDATE_NOTICE_ID }) library.deletePlaylist(UPDATE_NOTICE_ID) }
                }
                withContext(Dispatchers.Main) {
                    safely { playback.engineBoot() }; safely { autoplay.start() }; safely { downloadFlow.start() }
                    safely { discordPresence.start() }
                }
                // lib/reconnect.ts; the player's own retry is in PlaybackController.
                mainScope.launch {
                    online.reconnected.collect {
                        ui.toast("Back online", ToastKind.SUCCESS)
                        launch { music.warmSession() }
                        recs.feed.refreshAfterReconnect()
                    }
                }
                mainScope.launch { music.warmSession() }
                // Someone already connected to Spotify: its web player is read before the first playlist needs it (lib/spotify.ts).
                mainScope.launch { recs.introDone.await(); spotifyWatch.start() }
                mainScope.launch { online.reconnected.collect { spotifyWatch.onOnline() } }
                // a connected account's lists are read again once the app is up
                mainScope.launch { recs.introDone.await(); runQuietly { ytMusicHub.refresh() } }
                safely { updater.start() } // does nothing while updates are switched off
                safely { music.setDiscoveryGlobal(true) }
                safely { recs.start() }
            } finally {
                ready.complete(Unit)
            }
            // a finished download's file is found by its id; the library store keeps the rest (main.ts downloaded.noteDownloaded/noteLibrary)
            launch { downloads.events.collect { e -> if (e.type == "done" && !e.path.isNullOrEmpty()) downloadedFiles.noteDownloaded(e.id, e.path) } }
            launch {
                library.state.collect { st ->
                    downloadedFiles.noteLibraryDownloads(
                        st.downloads.entries.filter { it.value.status == com.blutheist.music.data.DownloadStatus.DONE && !it.value.path.isNullOrEmpty() }
                            .associate { it.key to it.value.path!! },
                    )
                }
            }
            // cloud hooks: app edits of synced stores (and Replay's history) tell the sync engine
            StoreWrites.listener = { sync.noteLocalWrite(it) }
            stats.onStoreWrite { sync.noteLocalWrite(Stats.HISTORY_STORE) }
            sync.bindRestoredNotifier(syncRestore::apply)
            // restore the signed-in session; an account backs up now and pulls anything newer
            runQuietly { accounts.initAuth() }
            refreshSession()
            if (runCatching { accounts.sessionInfo().mode }.getOrNull() == "account") {
                launch { runQuietly { sync.syncNow() } }
                launch { runQuietly { if (accounts.syncDisplayName()) refreshSession() } }
                // a room the app quit or crashed in is left
                launch { runQuietly { rooms.recover() } }
            }
        }
    }

    /** "Open with Blutheist" (the activity hands every start intent over). */
    val openedFiles: OpenedFiles by lazy { OpenedFiles(app, mainScope, localLibrary, player, ui, ready) }

    /** An `blutheist://oauth/callback?...` link opened the app: Google sign-in finishes (Accounts parks one that comes early). */
    private val _roomInvite = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** A room code from an invite link, until the room screen takes it (main.ts `room:takeInvite`). */
    val roomInvite: kotlinx.coroutines.flow.StateFlow<String?> get() = _roomInvite
    fun takeRoomInvite(): String? = _roomInvite.value.also { _roomInvite.value = null }

    fun onDeepLink(uri: String) {
        if (!uri.startsWith("blutheist://")) return
        // Invite and sign-in links are told apart as the phone shell did (mobile/androidBridge.ts `appUrlOpen`).
        if (uri.startsWith("blutheist://room/", ignoreCase = true)) {
            com.blutheist.music.recs.Recs.roomCodeIn(uri)?.let { _roomInvite.value = it }
            ui.openRoom()
            return
        }
        if (!uri.startsWith("blutheist://oauth/", ignoreCase = true)) return
        scope.launch {
            runQuietly { accounts.handleOAuthCallback(uri) }
            refreshSession()
        }
    }

    /** Back in the foreground: a room measures the clock again and catches up (the original's power-resume). */
    fun onForeground() { appVisible = true; spotifyWatch.whenConnected(); playback.visibilityChanged(); if (supabase != null) rooms.resync() }

    /** The UI is on screen (between the activity's start and stop): with it hidden the native runway carries song hand-overs. */
    @Volatile var appVisible = false
        private set

    /** A full data reset is running: playback telemetry is dropped meanwhile (main.ts `dataResetActive`). */
    @Volatile var dataResetActive = false

    /** App going to the background / quitting: pending edits reach disk and the cloud's metadata is saved (main.ts before-quit). */
    fun flushOnStop() {
        appVisible = false
        playback.visibilityChanged()
        writer.flushAll()
        stats.flushSync()
        if (supabase != null) { sync.flushMetaSync(); scope.launch { runQuietly { sync.flushPending() } } }
    }

    companion object {
        const val PREFS = "blutheist"
        const val KEY_INTRO_SOUND = "introSound"
        /** the theme mode, for the launch animation's first frame (stores are not up yet) */
        const val KEY_INTRO_THEME = "introTheme"
        const val UPDATE_NOTICE_ID = "bytune-update-notice"
        const val KEY_AUTOPLAY_OFFERED = "autoplayOffered"
    }
}
