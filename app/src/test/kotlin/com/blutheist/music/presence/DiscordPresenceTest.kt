package com.blutheist.music.presence

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordPresenceTest {
    private val song = PresenceSong(
        videoId = "dQw4w9WgXcQ", title = "Song", artist = "Artist", album = "Album",
        artworkUrl = "https://example.com/a.jpg", durationMs = 200_000, positionMs = 50_000, playing = true,
        audio = AudioInfo(sampleRateHz = 44_100),
    )

    @Test fun playingCard() {
        val a = DiscordPresence.buildActivity(song, 1_000_000)
        assertEquals("Blutheist \u00B7 Song", a.getValue("name").jsonPrimitive.content)
        assertEquals("Artist \u00B7 44.1 kHz", a.getValue("state").jsonPrimitive.content)
        val times = a.getValue("timestamps").jsonObject
        assertEquals("950", times.getValue("start").jsonPrimitive.content)
        assertEquals("1150", times.getValue("end").jsonPrimitive.content)
        assertEquals(2, a.getValue("buttons").jsonArray.size)
    }

    @Test fun pausedCardHasNoBar() {
        val a = DiscordPresence.buildActivity(song.copy(playing = false), 1_000_000)
        assertNull(a["timestamps"])
        assertTrue(a.getValue("state").jsonPrimitive.content.startsWith("Paused"))
    }

    @Test fun localSongUsesLogoAndProjectLink() {
        val a = DiscordPresence.buildActivity(song.copy(videoId = null, artworkUrl = "localart://abc"), 0)
        val assets = a.getValue("assets").jsonObject
        assertEquals(DiscordPresence.LOGO_URL, assets.getValue("large_image").jsonPrimitive.content)
        assertEquals(DiscordPresence.LOGO_URL, assets.getValue("small_image").jsonPrimitive.content)
        val first = a.getValue("buttons").jsonArray[0].jsonObject
        assertEquals(DiscordPresence.PROJECT_URL, first.getValue("url").jsonPrimitive.content)
    }

    @Test fun losslessLine() {
        assertEquals(
            "Hi-Res Lossless \u00B7 24-bit \u00B7 96 kHz",
            DiscordPresence.qualityLine(AudioInfo(sampleRateHz = 96_000, bitDepth = 24, lossless = true)),
        )
        assertEquals("", DiscordPresence.qualityLine(AudioInfo()))
    }

    @Test fun pausedVisibility() {
        assertTrue(DiscordPresence.shouldShow(true, false, null))
        assertFalse(DiscordPresence.shouldShow(false, false, 0))
        assertTrue(DiscordPresence.shouldShow(false, true, 0))
        assertFalse(DiscordPresence.shouldShow(false, true, null))
        assertFalse(DiscordPresence.shouldShow(false, true, DiscordPresence.PAUSED_CARD_TTL_MS))
    }

    @Test fun nullActivityClears() {
        val frame = Json.parseToJsonElement(DiscordPresence.frame(null, 7, "n")).jsonObject
        assertEquals(JsonNull, frame.getValue("args").jsonObject.getValue("activity"))
    }
}
