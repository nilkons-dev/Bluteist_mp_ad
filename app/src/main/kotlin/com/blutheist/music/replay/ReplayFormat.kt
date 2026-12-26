package com.blutheist.music.replay

import com.blutheist.music.data.JournalEntry
import com.blutheist.music.recs.Recs
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** "week" is the listening journal's last seven days; the rest come from the stats buckets. */
enum class ReplayPeriod(val id: String) { WEEK("week"), MONTH("month"), LAST_MONTH("lastMonth"), YEAR("year"), ALL("all") }

@Serializable data class DayMs(val date: String, val ms: Double)
@Serializable data class ReplayTrack(val id: String, val title: String, val artist: String, val thumb: String = "", val ms: Double, val plays: Double)
@Serializable data class ReplayArtist(val name: String, val thumb: String? = null, val ms: Double, val plays: Double)
@Serializable data class ReplayAlbum(val name: String, val artist: String? = null, val thumb: String? = null, val ms: Double, val plays: Double)
/** How many different songs, artists and albums (the lists stop at 50). */
@Serializable data class ReplayCounts(val tracks: Int, val artists: Int, val albums: Int)

/** One period's listening, in the stats summary's shape. */
@Serializable data class ReplayData(
    val totalMs: Double = 0.0,
    val plays: Double = 0.0,
    val tracks: List<ReplayTrack> = emptyList(),
    val artists: List<ReplayArtist> = emptyList(),
    val albums: List<ReplayAlbum> = emptyList(),
    val hours: List<Double> = emptyList(),
    val days: List<DayMs> = emptyList(),
    val period: String = "month",
    val months: List<String> = emptyList(),
    val counts: ReplayCounts? = null,
)

data class Streaks(val active: Int, val longest: Int)
@Serializable data class StreakNow(val current: Int, val today: Boolean, val best: Int, val bestFrom: String? = null, val bestTo: String? = null)
/** One calendar slot: a day of the period ([ahead] while it's still to come). */
@Serializable data class CalendarDay(val date: String, val ms: Double, val ahead: Boolean)

/**
 * Replay's numbers and days (src/lib/replayFormat.ts). The arithmetic is native/src/replay.rs; this side supplies "today",
 * the time-zone rules and the locale's number format.
 */
object ReplayFormat {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; encodeDefaults = true }

    fun data(summary: JsonObject): ReplayData = json.decodeFromJsonElement(ReplayData.serializer(), summary)

    /** "42 min", "1 hr", "2.5 hrs", "1,204 hrs". */
    fun fmtHours(ms: Double): String {
        fun round(x: Double) = floor(x + 0.5)
        val h = ms / 3_600_000
        if (h < 1) return "${round(ms / 60000).toLong()} min"
        val v = if (h < 10) round(h * 10) / 10 else round(h)
        val text = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }.format(v)
        return "$text ${if (v == 1.0) "hr" else "hrs"}"
    }

    /** Local "YYYY-MM-DD", the shape the stats key their days by. */
    fun isoDay(date: LocalDate = LocalDate.now()): String = date.toString()

    private fun op(name: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonElement = Recs.op(name, buildJsonObject(build))
    private fun days(list: List<DayMs>): JsonElement = json.encodeToJsonElement(ListSerializer(DayMs.serializer()), list)

    /** The activity chart's days, quiet ones included at 0. */
    fun activityDays(period: ReplayPeriod, list: List<DayMs>, today: LocalDate = LocalDate.now()): List<DayMs> =
        json.decodeFromJsonElement(ListSerializer(DayMs.serializer()), op("replayActivityDays") { put("period", period.id); put("days", days(list)); put("today", isoDay(today)) })

    /** A cover colour made poster-bright; "R G B" in and out. */
    fun vividRgb(triplet: String, minS: Double, l: Double): String =
        op("replayVivid") { put("triplet", triplet); put("minS", minS); put("l", l) }.jsonPrimitive.content

    /** Top artists by artist, not by credit line; lines in [whole] (lower-case) stay one artist. */
    fun creditArtists(lines: List<ReplayArtist>, whole: Set<String> = emptySet()): List<ReplayArtist> {
        val result = op("replayCreditArtists") {
            put("lines", json.encodeToJsonElement(ListSerializer(ReplayArtist.serializer()), lines))
            put("whole", JsonArray(whole.map { JsonPrimitive(it) }))
        }
        return json.decodeFromJsonElement(ListSerializer(ReplayArtist.serializer()), result)
    }

    /** The hour listened to most (0–23); null with no listening at all. */
    fun peakHour(hours: List<Double>): Int? =
        op("replayPeakHour") { put("hours", JsonArray(hours.map { JsonPrimitive(it) })) }.let { if (it is JsonNull) null else it.jsonPrimitive.int }

    fun biggestDay(list: List<DayMs>): DayMs? =
        op("replayBiggestDay") { put("days", days(list)) }.let { if (it is JsonNull) null else json.decodeFromJsonElement(DayMs.serializer(), it) }

    fun streaks(list: List<DayMs>): Streaks {
        val o = op("replayStreaks") { put("days", days(list)) } as JsonObject
        return Streaks(o.getValue("active").jsonPrimitive.int, o.getValue("longest").jsonPrimitive.int)
    }

    fun streakNow(list: List<DayMs>, today: LocalDate = LocalDate.now()): StreakNow =
        json.decodeFromJsonElement(StreakNow.serializer(), op("replayStreakNow") { put("days", days(list)); put("today", isoDay(today)) })

    fun shiftDay(date: String, by: Int): String = isoDay(LocalDate.parse(date).plusDays(by.toLong()))

    /** The days a period's calendar shows, as (from, to). */
    fun periodRange(period: ReplayPeriod, today: LocalDate = LocalDate.now()): Pair<String, String> {
        val o = op("replayPeriodRange") { put("period", period.id); put("today", isoDay(today)) } as JsonObject
        return o.getValue("from").jsonPrimitive.content to o.getValue("to").jsonPrimitive.content
    }

    /** Whole calendar weeks starting on [firstDay] (0 Sunday … 6 Saturday); days outside the range are null. */
    fun calendarWeeks(from: String, to: String, list: List<DayMs>, today: String, firstDay: Int): List<List<CalendarDay?>> {
        val result = op("replayCalendar") { put("from", from); put("to", to); put("days", days(list)); put("today", today); put("firstDay", firstDay) }
        return json.decodeFromJsonElement(ListSerializer(ListSerializer(CalendarDay.serializer().nullable)), result)
    }

    /** The last seven days (today and the six before it) from the listening journal. */
    fun journalReplay(entries: List<JournalEntry>, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): ReplayData {
        val since = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
        val kept = entries.filter { it.at in since..now }
        val result = op("replayJournal") {
            put("entries", json.encodeToJsonElement(ListSerializer(JournalEntry.serializer()), kept))
            put("now", now)
            put("since", since)
            // the zone's offset when each listen started (daylight saving can differ between entries)
            put("offs", JsonArray(kept.map { e ->
                val began = (e.at - maxOf(0.0, e.heard.toDouble()) * 1000).toLong()
                JsonPrimitive(zone.rules.getOffset(Instant.ofEpochMilli(began)).totalSeconds / 60)
            }))
        }
        return json.decodeFromJsonElement(ReplayData.serializer(), result)
    }
}
