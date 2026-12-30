package com.blutheist.music.backend

import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import com.blutheist.music.nativebridge.NativeBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The catalogue orchestration of electron/music-service.ts: search, pages (artist, album, playlist, podcast), Home,
 * charts, moods, radio, queue credits, durations and the pasted-link resolver. Parsing is Rust (`YtmParser`, golden-tested);
 * this is the sequencing, retries, paging and caches. Results are JSON in the same shapes the original IPC returned;
 * the UI layer decodes them into its models.
 *
 * [main] is the device-market session; [discovery] the worldwide English one the discovery pages (Home, charts, moods)
 * read through while [discoveryGlobal] is on for a market whose own charts are not offered by default.
 */
class MusicService(
    private val main: InnerTube,
    private val discovery: InnerTube,
    private val players: PlayerApi,
    private val country: String = Market.fromDevice(),
    private val local: LocalLibrary? = null,
    private val retryDelayMs: Long = 600,
    private val lyricSweep: suspend (LyricQuery, FetchLyricsHelpers) -> FetchedLyrics? = { q, h -> sharedLyricsEngine.fetchLyrics(q, false, h) },
    private val embeddedTags: (String) -> List<String> = { path ->
        try { Json.decodeFromString<List<String>>(NativeBridge.lyricsTagsFromFile(path)) } catch (_: Throwable) { emptyList() }
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        private val NEUTRAL_UNTIL_CHOSEN = setOf("BD")
        const val MAX_SHELF_PAGES = 50
        const val PODCAST_EPISODES_MAX = 100
        const val HOME_PAGES = 4
        const val QUEUE_CREDITS_CACHE_MAX = 600
        const val DURATION_CACHE_MAX = 2000
        const val LINK_CACHE_MAX = 200
        private val LINK_FATAL = Regex("private|removed|terminated|live|started|copyright|country", RegexOption.IGNORE_CASE)
        private const val MIX_MAX = 100
        private val PLAYLIST_ID = Regex("^VL|^PL|^OLAK5uy")
        private val YEAR = Regex("^\\d{4}\\z")
    }

    @Volatile var discoveryGlobal: Boolean = true
        private set

    /** The renderer's verdict: true = worldwide pages (nothing in the listener's taste asks for the region's own). */
    fun setDiscoveryGlobal(on: Boolean) { discoveryGlobal = on }

    private fun discoveryTube(): InnerTube = if (!discoveryGlobal || country !in NEUTRAL_UNTIL_CHOSEN) main else discovery

    suspend fun resetSession() { main.resetSession(); discovery.resetSession() }

    /** Everything the first song and search need, made ahead of time: at start and after a reconnect. */
    suspend fun warmSession() { runQuietly { main.warm() } }

    private suspend fun <T> withRetry(attempts: Int = 2, delayMs: Long = retryDelayMs, fn: suspend () -> T): T {
        var last: Throwable? = null
        for (attempt in 0 until attempts) {
            try {
                return fn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                last = e
                if (attempt < attempts - 1) delay(delayMs * (attempt + 1))
            }
        }
        throw last!!
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.arr(k: String): JsonArray = this[k] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.with(k: String, v: JsonElement): JsonObject = JsonObject(toMap() + (k to v))
    private fun JsonObject.orEmpty(k: String): String = str(k) ?: ""

    // ---- search ----

    /** One page of YouTube Music's own search: rows in YouTube's order and count — no re-ranking, nothing added or removed. */
    suspend fun searchPage(query: String, filter: String, discovery: Boolean = false): JsonObject {
        val q = JsText.trim(query)
        if (q.isEmpty()) return buildJsonObject { put("rows", JsonArray(emptyList())); put("continuation", JsonNull) }
        val tube = if (discovery) discoveryTube() else main
        val raw = withRetry { tube.search(q, SearchFilters.PARAMS[filter]) }
        return YtmParser.searchPage(raw, filter == "videos")
    }

    suspend fun searchMore(token: String, filter: String): JsonObject {
        val raw = withRetry { main.searchContinuation(token) }
        return YtmParser.searchPage(raw, filter == "videos")
    }

    /** Legacy combined search (a flat `SearchResults`), built on the same faithful parse. Any failure gives an empty result. */
    suspend fun searchAll(query: String, discovery: Boolean = false): JsonObject {
        val q = JsText.trim(query)
        val empty = buildJsonObject {
            for (k in listOf("songs", "videos", "albums", "artists", "playlists", "related")) put(k, JsonArray(emptyList()))
            put("top", JsonNull)
        }
        if (q.isEmpty()) return empty
        val page = try { searchPage(q, "all", discovery) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return empty }
        val rows = page.arr("rows").mapNotNull { it as? JsonObject }
        val top = rows.firstOrNull { it.str("kind") == "top" }
        val songs = buildList {
            top?.obj("song")?.let { add(it) }
            rows.filter { it.str("kind") == "track" }.forEach { r -> r.obj("song")?.let { add(it) } }
        }
        fun browse(type: String) = rows.filter { it.str("kind") == "browse" && it.obj("item")?.str("type") == type }.mapNotNull { it.obj("item") }
        return buildJsonObject {
            put("songs", JsonArray(songs))
            put("videos", JsonArray(emptyList()))
            put("albums", JsonArray(browse("album").map { i -> buildJsonObject { put("id", i.orEmpty("browseId")); put("title", i.orEmpty("title")); put("artist", i.orEmpty("subtitle")); put("thumb", i.orEmpty("thumb")) } }))
            put("artists", JsonArray(browse("artist").map { i -> buildJsonObject { put("id", i.orEmpty("browseId")); put("name", i.orEmpty("title")); put("thumb", i.orEmpty("thumb")); put("subtitle", i.orEmpty("subtitle")) } }))
            put("playlists", JsonArray(browse("playlist").map { i -> buildJsonObject { put("id", i.orEmpty("browseId")); put("title", i.orEmpty("title")); put("thumb", i.orEmpty("thumb")) } }))
            put("top", if (top != null) buildJsonObject { put("kind", "track"); put("track", top["song"] ?: JsonNull) } else JsonNull)
            put("related", JsonArray(emptyList()))
        }
    }

    /** Type-ahead: text completions then rich rows; a failure gives no suggestions. */
    suspend fun getSuggestions(query: String): JsonObject {
        val q = JsText.trim(query)
        if (q.isEmpty()) return buildJsonObject { put("items", JsonArray(emptyList())) }
        return try {
            val raw = withRetry { main.searchSuggestions(q) }
            buildJsonObject { put("items", YtmParser.searchSuggestions(raw, q)) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            buildJsonObject { put("items", JsonArray(emptyList())) }
        }
    }

    // ---- pages ----

    /** Artist page: profile, "About", "Top songs" and the section carousels in YouTube's own order. */
    suspend fun getArtistPage(artistId: String): JsonObject {
        val parsed = YtmParser.artistPage(withRetry { main.browse(artistId) })
        val name = parsed.str("name")?.ifEmpty { null } ?: "Unknown artist"
        val songs = parsed.arr("songs").mapNotNull { it as? JsonObject }.map { t ->
            // Rows on the artist's own shelf can ship without a credit — the page's own header is the missing one.
            val artist = t.str("artist")?.takeIf { it.isNotEmpty() && it != "Unknown artist" } ?: name
            val aid = t.str("artistId")?.ifEmpty { null } ?: artistId
            t.with("artist", JsonPrimitive(artist)).with("artistId", JsonPrimitive(aid))
        }
        return buildJsonObject {
            put("artist", buildJsonObject { put("id", artistId); put("name", name); put("thumb", parsed.orEmpty("thumb")) })
            put("description", parsed["description"] ?: JsonNull)
            put("subscriberCount", parsed["subscriberCount"] ?: JsonNull)
            put("monthlyListeners", parsed["monthlyListeners"] ?: JsonNull)
            put("songs", JsonArray(songs))
            put("shelves", parsed.arr("shelves"))
        }
    }

    /** A podcast show with its episodes — the first page plus a few more, the newest 100 at most. */
    suspend fun getPodcast(browseId: String): JsonObject {
        val parsed = YtmParser.podcastPage(withRetry { main.browse(browseId) }, browseId)
        val episodes = parsed.arr("episodes").mapNotNull { it as? JsonObject }.toMutableList()
        val seen = episodes.mapNotNull { it.str("id") }.toHashSet()
        var token = parsed.str("continuation")
        val show = buildJsonObject { put("title", parsed.orEmpty("title")); put("author", parsed.orEmpty("author")); put("thumb", parsed.orEmpty("thumb")) }.toString()
        var n = 0
        while (!token.isNullOrEmpty() && n < 4 && episodes.size < PODCAST_EPISODES_MAX) {
            val t = token
            val more = try { withRetry { main.browseContinuation(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: break
            val next = YtmParser.podcastEpisodes(more, show)
            val fresh = next.arr("episodes").mapNotNull { it as? JsonObject }.filter { e -> e.str("id")?.let { seen.add(it) } == true }
            if (fresh.isEmpty()) break
            episodes.addAll(fresh)
            token = next.str("continuation")
            n++
        }
        // Long-running shows have hundreds of episodes; the newest 100 keep the page light.
        return JsonObject(parsed.toMap().filterKeys { it != "continuation" } + ("episodes" to JsonArray(episodes.take(PODCAST_EPISODES_MAX))))
    }

    /** YouTube Music's podcasts page for the device market. Any failure throws and Explore hides the section. */
    suspend fun getPodcasts(): JsonArray = YtmParser.podcastShelves(withRetry { main.browse("FEmusic_non_music_audio") })

    /** The rest of a paged shelf, following continuation tokens; a page that still fails after its retry ends the list. */
    private suspend fun restOfShelf(tube: InnerTube, first: String?, creditJson: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var token = first
        var page = 0
        while (!token.isNullOrEmpty() && page < MAX_SHELF_PAGES) {
            val t = token
            val raw = try { withRetry { tube.browseContinuation(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: break
            val next = YtmParser.playlistContinuation(raw, creditJson)
            val songs = next.arr("songs").mapNotNull { it as? JsonObject }
            if (songs.isEmpty()) break
            out.addAll(songs)
            token = next.str("continuation")
            page++
        }
        return out
    }

    /** Album page: header (title, credit line, cover, artist link), the full track list and the "About" blurb. */
    suspend fun getAlbum(albumId: String): JsonObject {
        val raw = withRetry { main.browse(albumId) }
        val parsed = YtmParser.releasePage(raw, albumId)
        val tracks = parsed.arr("tracks").mapNotNull { it as? JsonObject }.toMutableList()
        val header = parsed.obj("header")
        parsed.str("continuation")?.takeIf { it.isNotEmpty() }?.let { cont ->
            val more = restOfShelf(main, cont, YtmParser.pageCredit(raw).toString())
            val seen = tracks.mapNotNull { it.str("id") }.toHashSet()
            val thumb = header?.str("thumb") ?: ""
            for (t in more) {
                val id = t.str("id") ?: continue
                if (seen.add(id)) tracks.add(t.with("thumb", JsonPrimitive(t.str("thumb")?.ifEmpty { null } ?: thumb)))
            }
        }
        // The header line reads "Album • Artist • 2014" (older shape) or the strapline carries the artist while the
        // subtitle keeps "Album • 2014".
        val lines = (header?.str("subtitle") ?: "").split("•").map { JsText.trim(it) }.filter { it.isNotEmpty() }
        val releaseType = lines.firstOrNull { it.lowercase() in setOf("album", "single", "ep") }
        val year = lines.lastOrNull { YEAR.matches(it) }
        val first = tracks.firstOrNull()
        val artist = lines.firstOrNull { it != releaseType && it != year } ?: first?.str("artist")?.ifEmpty { null } ?: "Unknown artist"
        val album = buildJsonObject {
            put("id", albumId)
            put("title", header?.str("title")?.ifEmpty { null } ?: first?.str("album")?.ifEmpty { null } ?: "Unknown album")
            put("artist", artist)
            if (year != null) put("year", year)
            put("thumb", header?.str("thumb")?.ifEmpty { null } ?: first?.str("thumb")?.ifEmpty { null } ?: "")
            if (releaseType != null) put("releaseType", releaseType.substring(0, 1).uppercase() + releaseType.substring(1).lowercase())
            parsed["description"]?.takeIf { it !is JsonNull }?.let { put("description", it) }
            header?.str("artistId")?.let { put("artistId", it) }
        }
        return buildJsonObject { put("album", album); put("tracks", JsonArray(tracks)) }
    }

    // ---- pasted list links ----

    private val links = HashMap<String, YouTubeListLink>()
    private val mixes = HashMap<String, JsonObject>()

    /** Remembers a pasted list and returns the id its page opens with. A fresh paste reads a Mix anew. */
    fun openListLink(link: YouTubeListLink): String {
        synchronized(links) {
            if (links[link.listId] != link) mixes.remove(link.listId)
            links[link.listId] = link
        }
        return "VL${link.listId}"
    }

    /** The pasted link behind a playlist page, or null when the page wasn't opened from one. */
    fun linkedList(playlistId: String): YouTubeListLink? = synchronized(links) { links[playlistId.removePrefix("VL")] }

    /** A Mix never ends: the first [MIX_MAX] songs. Kept for the session, so what is shown is what plays and saves. */
    private suspend fun mixPage(link: YouTubeListLink): JsonObject = withContext(Dispatchers.Default) { readMix(link) }

    private suspend fun readMix(link: YouTubeListLink): JsonObject {
        synchronized(links) { mixes[link.listId] }?.let { return it }
        val seed = link.seedVideoId
        val tracks = LinkedHashMap<String, JsonObject>()
        var title = ""
        var token: String? = null
        do {
            val page = try {
                YtmParser.mixPage(withRetry { main.queue(link.listId, seed, token) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (tracks.isEmpty()) throw e
                break // a later page that fails leaves the songs already read
            }
            if (title.isEmpty()) title = page.str("title").orEmpty()
            val before = tracks.size
            page.arr("tracks").forEach { t -> (t as? JsonObject)?.let { o -> o.str("id")?.let { tracks.putIfAbsent(it, o) } } }
            token = page.str("next")
        } while (tracks.size > before && tracks.size < MIX_MAX && !token.isNullOrEmpty())
        if (tracks.isEmpty()) throw IllegalStateException("No songs in this Mix")
        val list = tracks.values.take(MIX_MAX)
        val result = buildJsonObject {
            put("title", title.ifEmpty { "YouTube Mix" })
            put("credit", "YouTube Mix")
            put("meta", "MIX • ${list.size} TRACKS")
            put("thumb", list.first().str("thumb").orEmpty())
            put("tracks", JsonArray(list))
        }
        synchronized(links) { mixes[link.listId] = result }
        return result
    }

    /** A remote (YouTube) playlist page — title, credit line, "PLAYLIST • N TRACKS" metadata and its own tracks. */
    suspend fun getPlaylistPage(playlistId: String): JsonObject {
        linkedList(playlistId)?.takeIf { it.isMix }?.let { return mixPage(it) }
        return playlistPageVia(main, playlistId)
    }

    /** The playlist page as [tube]'s session sees it; [check] may refuse the first answer (a session that ran out). */
    suspend fun playlistPageVia(tube: InnerTube, playlistId: String, check: (String) -> Unit = {}): JsonObject = withContext(Dispatchers.Default) {
        val id = if (PLAYLIST_ID.containsMatchIn(playlistId)) playlistId else "VL$playlistId"
        val raw = withRetry { tube.browse(id) }
        check(raw)
        val more = restOfShelf(tube, YtmParser.playlistShelfContinuation(raw), YtmParser.pageCredit(raw).toString())
        YtmParser.remotePlaylistPage(raw, JsonArray(more).toString())
    }

    /** Title + de-duplicated tracks of a playlist (imports, Home playlist cards), read from the same page parse. */
    suspend fun getPlaylist(playlistId: String): JsonObject {
        val page = getPlaylistPage(playlistId)
        val seen = HashSet<String>()
        val tracks = page.arr("tracks").mapNotNull { it as? JsonObject }.filter { t -> val id = t.str("id"); !id.isNullOrEmpty() && seen.add(id) }
        return buildJsonObject { put("title", page.str("title")?.ifEmpty { null } ?: "Playlist"); put("tracks", JsonArray(tracks)) }
    }

    // ---- discovery ----

    /** The feed's first page is Quick picks and community playlists; YouTube's own playlist shelves follow on the next ones. */
    suspend fun getHome(): JsonArray {
        val tube = discoveryTube()
        val shelves = ArrayList<JsonElement>()
        var page = YtmParser.homePage(withRetry { tube.browse("FEmusic_home") })
        var n = 0
        while (true) {
            shelves.addAll(page.arr("shelves"))
            val token = page.str("continuation")
            if (token.isNullOrEmpty() || n + 1 >= HOME_PAGES) break
            // A later page that fails just ends the feed: the shelves already read still show.
            val raw = try { withRetry { tube.browseContinuation(token) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { break }
            page = YtmParser.homePage(raw)
            n++
        }
        return JsonArray(shelves.take(8))
    }

    /** YouTube Music's Charts page for the session's region, plus the market's "New releases" from Explore. */
    suspend fun getCharts(): JsonArray {
        val tube = discoveryTube()
        return coroutineScope {
            val chartsRaw = async { withRetry { tube.browse("FEmusic_charts") } }
            val exploreRaw = async { try { withRetry { tube.browse("FEmusic_explore") } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
            val shelves = YtmParser.chartsShelves(chartsRaw.await()).toList()
            val explore = exploreRaw.await()
            val fresh = explore?.let { raw ->
                YtmParser.chartsShelves(raw).mapNotNull { it as? JsonObject }.firstOrNull { s ->
                    val items = s.arr("items")
                    items.size >= 3 && items.all { (it as? JsonObject)?.str("kind") == "album" }
                }
            }
            JsonArray(if (fresh != null) shelves + fresh.with("title", JsonPrimitive("New releases")) else shelves)
        }
    }

    /** The provider's per-region moods & genres catalogue (Explore). Any failure throws; callers fall back. */
    suspend fun getMoods(): JsonArray {
        val tube = discoveryTube()
        // The moods page heads its grids; Explore's carousel (the same buttons without headings) is the fallback.
        try {
            val grouped = YtmParser.moods(withRetry { tube.browse("FEmusic_moods_and_genres") })
            if (grouped.size >= 6) return grouped
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
        return YtmParser.moods(withRetry { tube.browse("FEmusic_explore") })
    }

    suspend fun getMoodPage(browseId: String, params: String): JsonObject = YtmParser.moodPage(withRetry { discoveryTube().browse(browseId, params) })

    suspend fun getMoodCovers(browseId: String, params: String): List<String> = YtmParser.moodCovers(withRetry { discoveryTube().browse(browseId, params) })

    // ---- radio and credits ----

    private val creditsLock = Any()
    private val queueCreditsCache = LinkedHashMap<String, JsonObject?>()

    /** The track's real artist/album/duration off its own watch-queue row — one `next` call, cached for the session. */
    suspend fun resolveQueueCredits(videoId: String): JsonObject? {
        if (videoId.isEmpty()) return null
        synchronized(creditsLock) { if (queueCreditsCache.containsKey(videoId)) return queueCreditsCache[videoId] }
        return try {
            val credits = YtmParser.queueCredits(main.nextForCredits(videoId), videoId)
            synchronized(creditsLock) { queueCreditsCache[videoId] = credits; evictOldest(queueCreditsCache, QUEUE_CREDITS_CACHE_MAX) }
            credits
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** One page of YouTube Music's radio for a song — the endless AutoPlay source. */
    suspend fun getRadio(videoId: String, token: String? = null): JsonObject =
        YtmParser.radioPage(withRetry { main.radio(videoId, token) }, videoId)

    // ---- durations / links / local gain ----

    private val durationCache = LinkedHashMap<String, Int>()

    /** Search rows carry no durations, so they are looked up via /player in small concurrent batches and cached. */
    suspend fun enrichDurations(ids: List<String>): Map<String, Int> {
        val pending = synchronized(durationCache) { ids.filter { it.isNotEmpty() && !durationCache.containsKey(it) }.distinct().take(60) }
        val cursor = java.util.concurrent.atomic.AtomicInteger(0)
        coroutineScope {
            List(minOf(4, pending.size)) {
                async {
                    while (true) {
                        val i = cursor.getAndIncrement()
                        if (i >= pending.size) break
                        val id = pending[i]
                        try {
                            val secs = JsText.round(players.player(id, StreamClient.VISIONOS)?.video?.durationSec ?: 0.0).toInt()
                            if (secs > 0) synchronized(durationCache) { durationCache[id] = secs; evictOldest(durationCache, DURATION_CACHE_MAX) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // leave this one unknown
                        }
                    }
                }
            }.awaitAll()
        }
        val result = LinkedHashMap<String, Int>()
        synchronized(durationCache) { for (id in ids) durationCache[id]?.let { if (it > 0) result[id] = it } }
        return result
    }

    private val linkCache = LinkedHashMap<String, Track>()

    /** The song behind a pasted YouTube link; throws a readable [VideoUnavailableException] when it can't be played. */
    suspend fun resolveVideo(videoId: String): Track {
        if (!YtVideo.VIDEO_ID.matches(videoId)) throw VideoUnavailableException("That doesn't look like a valid song link.")
        synchronized(linkCache) { linkCache[videoId]?.let { return it } }
        var lastError: Throwable? = null
        for (client in listOf(StreamClient.VISIONOS, StreamClient.IOS, StreamClient.WEB, StreamClient.ANDROID)) {
            try {
                val info = withRetry(attempts = 1, delayMs = 400) { players.player(videoId, client) }
                val track = YtVideo.trackFromVideoInfo(info?.video, videoId)
                synchronized(linkCache) { linkCache[videoId] = track; evictOldest(linkCache, LINK_CACHE_MAX) }
                return track
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                // A video that is private, removed or live says so on every client: no point asking the rest.
                if (e is VideoUnavailableException && LINK_FATAL.containsMatchIn(e.message ?: "")) break
            }
        }
        if (lastError is VideoUnavailableException) throw lastError
        throw VideoUnavailableException("Couldn't load that video. Check your connection and the link, then try again.")
    }

    private val lyricCache = LinkedHashMap<String, LyricsResult?>()
    private val lyricCacheAt = LinkedHashMap<String, Long>()

    /** Plain lyrics from YT Music's own Lyrics tab; any failure is a miss. */
    suspend fun ytMusicPlain(videoId: String): String? = try {
        val next = lyricJson.parseToJsonElement(withRetry { main.nextForLyrics(videoId) })
        val tab = collectByName(next, "tabRenderer").firstOrNull { runsText(it["title"]).equals("Lyrics", ignoreCase = true) }
        val id = (((tab?.get("endpoint") as? JsonObject)?.get("browseEndpoint") as? JsonObject)?.get("browseId") as? JsonPrimitive)?.contentOrNull
        if (id.isNullOrEmpty()) null else {
            val page = lyricJson.parseToJsonElement(withRetry { main.browse(id) })
            val shelf = collectByName(page, "musicDescriptionShelfRenderer").firstOrNull()
            shelf?.let { JsText.trim(runsText(it["description"])) }?.ifEmpty { null }
        }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** Timed captions for the exact playing video. A video without captions is a miss for that video only. */
    suspend fun youTubeTranscript(videoId: String): List<LyricLine>? {
        if (!Regex("^[A-Za-z0-9_-]{11}\\z").matches(videoId)) return null
        return try {
            val body = lyricJson.parseToJsonElement(main.transcript(videoId))
            val lines = ArrayList<LyricLine>()
            val segments = collectByName(body, "transcriptSegmentRenderer")
            if (segments.isNotEmpty()) {
                for (seg in segments) {
                    val time = msToSeconds(seg["startMs"]) ?: continue
                    val text = JsText.trim(runsText(seg["snippet"]).replace("♪", "").replace("♫", ""))
                    if (text.isEmpty() || CAPTION_NOISE.matches(text)) continue
                    val end = msToSeconds(seg["endMs"])
                    lines.add(LyricLine(time = time, text = text, end = if (end != null && end > time) end else null))
                }
            } else {
                for (cue in collectByName(body, "transcriptCueRenderer")) {
                    val time = msToSeconds(cue["startOffsetMs"]) ?: continue
                    val text = JsText.trim(runsText(cue["cue"]).replace("♪", "").replace("♫", ""))
                    if (text.isEmpty() || CAPTION_NOISE.matches(text)) continue
                    lines.add(LyricLine(time = time, text = text))
                }
            }
            lines.filter { it.time.isFinite() }.sortedBy { it.time }.ifEmpty { null }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }

    private fun remember(id: String, r: LyricsResult?): LyricsResult? {
        synchronized(lyricCache) {
            lyricCache[id] = r; lyricCacheAt[id] = clock()
            evictOldest(lyricCache, LYRIC_CACHE_MAX); evictOldest(lyricCacheAt, LYRIC_CACHE_MAX)
        }
        return r
    }

    /** Lyrics for a track: cache (word-synced answers stay, others/misses retry after 10 min), the local file's own tag, then the provider sweep. */
    suspend fun getLyrics(id: String, title: String, artist: String?, album: String?, duration: Double?): LyricsResult? {
        if (id.isEmpty()) return null
        synchronized(lyricCache) {
            if (lyricCache.containsKey(id)) {
                val cached = lyricCache[id]
                if (cached != null && cached.synced != null && cached.wordSynced) return cached
                if (clock() - (lyricCacheAt[id] ?: 0L) < LYRIC_RETRY_MS) return cached
            }
        }
        val file = if (id.startsWith("local:")) local?.trackById(id)?.path else null
        if (file != null) {
            for (raw in embeddedTags(file)) {
                val found = LyricsProviders.embeddedLrc(raw) ?: continue
                return remember(id, LyricsResult(found.lines, null, found.source, found.wordSynced))
            }
        }
        var who = JsText.trim(artist ?: "")
        var alb = album
        var dur = if (duration != null && duration.isFinite()) JsText.round(duration).toInt() else 0
        val placeholder = who.isEmpty() || who.lowercase() in PLACEHOLDER_ARTISTS
        if (placeholder || (dur == 0 && YtVideo.VIDEO_ID.matches(id))) {
            val credits = resolveQueueCredits(id)
            if (credits != null) {
                if (placeholder) {
                    credits.str("artist")?.ifEmpty { null }?.let { who = it }
                    if (alb.isNullOrEmpty()) alb = credits.str("album")
                }
                if (dur == 0) dur = (credits["durationSec"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() ?: 0
            }
        }
        val found = lyricSweep(
            LyricQuery(id, title, who, alb, dur.toDouble()),
            FetchLyricsHelpers(ytMusicPlain = ::ytMusicPlain, ytTranscript = ::youTubeTranscript),
        )
        return remember(id, found?.let { LyricsResult(it.synced, it.plain, it.source, it.wordSynced) })
    }

    /** ReplayGain of a Local-library song (null when unknown), for the stream layer's loudness step. */
    suspend fun localGainDb(id: String): Double? = if (id.startsWith("local:")) local?.trackById(id)?.gainDb else null
}

// ---- lyrics (music-service.ts getLyrics and its helpers) ----

data class LyricsResult(val synced: List<LyricLine>?, val plain: String?, val source: String, val wordSynced: Boolean)

private val PLACEHOLDER_ARTISTS = setOf("unknown artist", "unknown", "various artists", "artist")
private val CAPTION_NOISE = Regex("^(\\[(music|applause|laughter|cheering|instrumental)\\]|[♪♫\\s]*)\\z", RegexOption.IGNORE_CASE)
private const val LYRIC_CACHE_MAX = 400
private const val LYRIC_RETRY_MS = 10 * 60 * 1000L

private fun collectByName(node: JsonElement?, key: String, out: MutableList<JsonObject> = ArrayList()): MutableList<JsonObject> {
    when (node) {
        is JsonArray -> node.forEach { collectByName(it, key, out) }
        is JsonObject -> {
            (node[key] as? JsonObject)?.let { out.add(it) }
            node.values.forEach { collectByName(it, key, out) }
        }
        else -> {}
    }
    return out
}

private fun runsText(node: JsonElement?): String {
    val o = node as? JsonObject ?: return (node as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    (o["simpleText"] as? JsonPrimitive)?.takeIf { it.isString }?.let { return it.content }
    val runs = o["runs"] as? JsonArray ?: return ""
    return runs.joinToString("") { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: "" }
}

private fun msToSeconds(v: JsonElement?): Double? {
    val p = v as? JsonPrimitive ?: return null
    val n = if (p.isString) p.content.trim().takeWhile { it.isDigit() || it == '-' }.toLongOrNull() else p.content.toDoubleOrNull()?.toLong()
    return n?.let { it / 1000.0 }
}

private val sharedLyricsEngine by lazy { LyricsEngine() }
private val lyricJson = Json { ignoreUnknownKeys = true }

/** Keep session maps bounded: FIFO-evict the oldest entry past [max]. */
fun <T> evictOldest(map: MutableMap<String, T>, max: Int) {
    while (map.size > max) {
        val oldest = map.keys.firstOrNull() ?: return
        map.remove(oldest)
    }
}
