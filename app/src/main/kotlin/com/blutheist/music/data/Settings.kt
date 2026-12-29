package com.blutheist.music.data

import com.blutheist.music.util.runQuietly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The look: follow the phone, or always light / dark. Values are the original's strings. */
@Serializable enum class ThemeMode { @kotlinx.serialization.SerialName("system") SYSTEM, @kotlinx.serialization.SerialName("light") LIGHT, @kotlinx.serialization.SerialName("dark") DARK }
@Serializable enum class StreamQuality { @kotlinx.serialization.SerialName("low") LOW, @kotlinx.serialization.SerialName("medium") MEDIUM, @kotlinx.serialization.SerialName("high") HIGH, @kotlinx.serialization.SerialName("lossless") LOSSLESS }
@Serializable enum class DownloadQuality { @kotlinx.serialization.SerialName("standard") STANDARD, @kotlinx.serialization.SerialName("high") HIGH, @kotlinx.serialization.SerialName("lossless") LOSSLESS }
@Serializable enum class LoudnessLevel { @kotlinx.serialization.SerialName("off") OFF, @kotlinx.serialization.SerialName("quiet") QUIET, @kotlinx.serialization.SerialName("normal") NORMAL, @kotlinx.serialization.SerialName("loud") LOUD }

object SettingsLabels {
    val loudness = mapOf(LoudnessLevel.OFF to "Off", LoudnessLevel.QUIET to "Quiet", LoudnessLevel.NORMAL to "Normal", LoudnessLevel.LOUD to "Loud")
    val streamQuality = mapOf(StreamQuality.LOW to "Low", StreamQuality.MEDIUM to "Medium", StreamQuality.HIGH to "High", StreamQuality.LOSSLESS to "Lossless")
    val downloadQuality = mapOf(DownloadQuality.STANDARD to "Standard", DownloadQuality.HIGH to "High", DownloadQuality.LOSSLESS to "Lossless")
}

/** A saved equalizer curve: one dB value per band. */
@Serializable data class EqPreset(val name: String, val gains: List<Double>)

const val EQ_PRESET_LIMIT = 20

/** User settings (src/stores/settings.ts): same keys, defaults and value rules, so the saved file and backups carry over. */
@Serializable
data class Settings(
    val downloadDir: String? = null,
    val downloadQuality: DownloadQuality = DownloadQuality.LOSSLESS,
    val exportDownloads: Boolean = false,

    val streamingQuality: StreamQuality = StreamQuality.HIGH,
    val crossfadeSeconds: Double = 0.0,
    val smartFade: Boolean = false,
    val skipSilence: Boolean = false,
    val autoplay: Boolean = true,
    val discordEnabled: Boolean = true,
    val discordShowPaused: Boolean = false,
    val discordAppId: String = "",
    val playbackSpeed: Double = 1.0,
    val audioSinkId: String = "",
    val eqEnabled: Boolean = false,
    val eqGains: List<Double> = List(10) { 0.0 },
    val eqPresets: List<EqPreset> = emptyList(),
    val eqAutoHeadroom: Boolean = true,
    val loudnessLevel: LoudnessLevel = LoudnessLevel.LOUD,

    val matchLanguage: String = "",

    val reduceAnimation: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val introSound: Boolean = true,
    val reduceDynamicBlur: Boolean = false,
    val liquidGlass: Boolean = true,
    val fullBleedArtwork: Boolean = true,
    val legacyMeshGradient: Boolean = false,
    val animatedCanvas: Boolean = false,
    val syncedLyrics: Boolean = true,
    val blurUnfocusedLyrics: Boolean = true,
    val romanizeLyrics: Boolean = false,
    val lyricsOffset: Double = 0.0,

    val localMusicFolder: String? = null,
    val filterNonMusicAudio: Boolean = true,

    val dontRepeatSuggestions: Boolean = false,
    val hideVolumeBar: Boolean = false,
    val closeToTray: Boolean = true,
)

/** The settings store: a StateFlow, every change saved at once (the original's settings store is not coalesced). */
class SettingsStore(
    private val files: DataFiles,
    private val scope: CoroutineScope,
    /** The launch animation reads this before the app is up (original: localStorage `blutheist.introSound`). */
    private val onIntroSound: (Boolean) -> Unit = {},
) {
    companion object {
        const val NAME = "settings"
        const val VERSION = 2
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true; isLenient = true }

        /** Stored `state` → Settings. Version 2 dropped the 8D audio feature: its keys are discarded. */
        fun decode(stored: JsonElement?): Settings {
            val state = ((stored as? JsonObject)?.get("state") as? JsonObject) ?: return Settings()
            val clean = JsonObject(state.filterKeys { !it.startsWith("eightD") })
            return try { json.decodeFromJsonElement(Settings.serializer(), clean) } catch (_: Exception) { decodeFieldwise(clean) }
        }

        /** One wrong-typed field must not lose the rest: keep every field that decodes, default the others. */
        private fun decodeFieldwise(state: JsonObject): Settings {
            var s = Settings()
            for ((k, v) in state) {
                val probe = JsonObject(mapOf(k to v))
                s = try {
                    val one = json.decodeFromJsonElement(Settings.serializer(), JsonObject(json.encodeToJsonElement(Settings.serializer(), s).let { (it as JsonObject).toMap() + probe.toMap() }))
                    one
                } catch (_: Exception) { s }
            }
            return s
        }

        fun encode(s: Settings): JsonElement = buildJsonObject {
            put("state", json.encodeToJsonElement(Settings.serializer(), s))
            put("version", VERSION)
        }
    }

    private val _state = MutableStateFlow(Settings())
    val state: StateFlow<Settings> = _state

    fun hydrate() { _state.value = decode(files.read(NAME)) }

    private fun set(f: (Settings) -> Settings) {
        val next = f(_state.value)
        if (next == _state.value) return
        _state.value = next
        val doc = encode(next)
        scope.launch { runQuietly { files.write(NAME, doc); StoreWrites.note(NAME) } }
    }

    fun setDownloadDir(v: String?) = set { it.copy(downloadDir = v) }
    fun setDownloadQuality(v: DownloadQuality) = set { it.copy(downloadQuality = v) }
    fun setExportDownloads(v: Boolean) = set { it.copy(exportDownloads = v) }
    fun setStreamingQuality(v: StreamQuality) = set { it.copy(streamingQuality = v) }
    fun setCrossfadeSeconds(v: Double) = set { it.copy(crossfadeSeconds = v) }
    fun setSmartFade(v: Boolean) = set { it.copy(smartFade = v) }
    fun setSkipSilence(v: Boolean) = set { it.copy(skipSilence = v) }
    fun setAutoplay(v: Boolean) = set { it.copy(autoplay = v) }
    fun setDiscordEnabled(v: Boolean) = set { it.copy(discordEnabled = v) }
    fun setDiscordShowPaused(v: Boolean) = set { it.copy(discordShowPaused = v) }
    fun setDiscordAppId(v: String) = set { it.copy(discordAppId = v.filter { c -> c in '0'..'9' }.take(22)) }
    fun setPlaybackSpeed(v: Double) = set { it.copy(playbackSpeed = minOf(2.0, maxOf(0.5, v))) }
    fun setAudioSinkId(v: String) = set { it.copy(audioSinkId = v) }
    fun setEqEnabled(v: Boolean) = set { it.copy(eqEnabled = v) }
    fun setEqGains(g: List<Double>) = set { it.copy(eqGains = g.map { x -> minOf(12.0, maxOf(-12.0, x)) }) }
    fun saveEqPreset(name: String, gains: List<Double>) = set { s ->
        s.copy(eqPresets = (s.eqPresets.filter { it.name != name } + EqPreset(name, gains.toList())).takeLast(EQ_PRESET_LIMIT))
    }
    fun renameEqPreset(from: String, to: String) = set { s ->
        s.copy(eqPresets = s.eqPresets.filter { it.name != to || it.name == from }.map { if (it.name == from) it.copy(name = to) else it })
    }
    fun deleteEqPreset(name: String) = set { s -> s.copy(eqPresets = s.eqPresets.filter { it.name != name }) }
    fun setEqAutoHeadroom(v: Boolean) = set { it.copy(eqAutoHeadroom = v) }
    fun setLoudnessLevel(v: LoudnessLevel) = set { it.copy(loudnessLevel = v) }
    fun setMatchLanguage(v: String) = set { it.copy(matchLanguage = v) }
    fun setReduceAnimation(v: Boolean) = set { it.copy(reduceAnimation = v) }
    fun setThemeMode(v: ThemeMode) = set { it.copy(themeMode = v) }
    fun setIntroSound(v: Boolean) { runQuietly { onIntroSound(v) }; set { it.copy(introSound = v) } }
    fun setReduceDynamicBlur(v: Boolean) = set { it.copy(reduceDynamicBlur = v) }
    fun setLiquidGlass(v: Boolean) = set { it.copy(liquidGlass = v) }
    fun setFullBleedArtwork(v: Boolean) = set { it.copy(fullBleedArtwork = v) }
    fun setLegacyMeshGradient(v: Boolean) = set { it.copy(legacyMeshGradient = v) }
    fun setAnimatedCanvas(v: Boolean) = set { it.copy(animatedCanvas = v) }
    fun setSyncedLyrics(v: Boolean) = set { it.copy(syncedLyrics = v) }
    fun setBlurUnfocusedLyrics(v: Boolean) = set { it.copy(blurUnfocusedLyrics = v) }
    fun setRomanizeLyrics(v: Boolean) = set { it.copy(romanizeLyrics = v) }
    fun setLyricsOffset(seconds: Double) = set { it.copy(lyricsOffset = jsRound(minOf(3.0, maxOf(-3.0, seconds)) * 20).toDouble() / 20) }
    fun setLocalMusicFolder(v: String?) = set { it.copy(localMusicFolder = v) }
    fun setFilterNonMusicAudio(v: Boolean) = set { it.copy(filterNonMusicAudio = v) }
    fun setDontRepeatSuggestions(v: Boolean) = set { it.copy(dontRepeatSuggestions = v) }
    fun setHideVolumeBar(v: Boolean) = set { it.copy(hideVolumeBar = v) }
    fun setCloseToTray(v: Boolean) = set { it.copy(closeToTray = v) }

    /** Replace everything (backup restore / cloud sync); saved like any change. */
    fun replace(next: Settings) = set { next }
}
