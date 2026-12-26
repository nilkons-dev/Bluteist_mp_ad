package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder
import java.util.Base64

class PlayerResponseTest {
    /** `{ xtags: [ {key, value}, … ] }` as youtubei.js decodes it. */
    private fun xtagsOf(vararg pairs: Pair<String, String>): String {
        val out = java.io.ByteArrayOutputStream()
        for ((k, v) in pairs) {
            val inner = java.io.ByteArrayOutputStream()
            inner.write(10); inner.write(k.length); inner.write(k.toByteArray())
            inner.write(18); inner.write(v.length); inner.write(v.toByteArray())
            out.write(10); out.write(inner.size()); out.write(inner.toByteArray())
        }
        return URLEncoder.encode(Base64.getEncoder().encodeToString(out.toByteArray()), "UTF-8")
    }

    private val sample = """
    {"playabilityStatus":{"status":"OK"},
     "videoDetails":{"videoId":"abcdefghijk","title":"Song","author":"Artist - Topic","channelId":"UC1","lengthSeconds":"200",
       "thumbnail":{"thumbnails":[{"url":"https://t/small.jpg","width":120,"height":90},{"url":"https://t/big.jpg","width":480,"height":360}]}},
     "streamingData":{"adaptiveFormats":[
       {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":151105,"averageBitrate":130000,"contentLength":"3900000","audioQuality":"AUDIO_QUALITY_MEDIUM","url":"https://v/251","loudnessDb":3.34},
       {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":130613,"contentLength":"3400000","audioQuality":"AUDIO_QUALITY_MEDIUM","url":"https://v/140","trackAbsoluteLoudnessLkfs":-7.5},
       {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":160000,"audioQuality":"AUDIO_QUALITY_MEDIUM","url":"https://v/251-drc","isDrc":true},
       {"itag":137,"mimeType":"video/mp4","bitrate":4000000,"qualityLabel":"1080p","url":"https://v/137"},
       {"itag":139,"mimeType":"audio/mp4","bitrate":50000,"audioQuality":"AUDIO_QUALITY_LOW","signatureCipher":"s=abc&url=x"}
     ]}}
    """.trimIndent()

    @Test fun parsesVideoAndAudioRenditionsOnly() {
        val info = PlayerResponse.parse(sample)!!
        assertEquals("Song", info.video.title)
        assertEquals("OK", info.video.playabilityStatus)
        assertEquals("https://t/big.jpg", info.video.thumbnailUrl)
        assertEquals(200.0, info.video.durationSec!!, 0.0)
        // video-only and ciphered (no direct URL) formats are not renditions
        assertEquals(listOf("https://v/251", "https://v/140", "https://v/251-drc"), info.renditions.map { it.url })
        val opus = info.renditions[0]
        assertEquals(3_900_000L, opus.contentLength)
        assertEquals(130000, opus.averageBitrate)
        assertEquals(3.34, opus.loudnessDb!!, 0.0)
        assertEquals(-7.5, info.renditions[1].absoluteLoudnessLkfs!!, 0.0)
        assertTrue(info.renditions[2].isDrc)
        assertEquals(false, info.renditions[2].isOriginal)
        assertEquals(true, info.renditions[0].isOriginal)
    }

    @Test fun plainTrackIsPickedOverDrc() {
        val picked = StreamPick.pickAudio(PlayerResponse.parse(sample)!!.renditions)!!
        assertEquals("https://v/251", picked.url)
    }

    @Test fun xtagsDecode() {
        val tags = PlayerResponse.xtags(xtagsOf("acont" to "dubbed", "lang" to "en"))
        assertEquals("dubbed", tags["acont"])
        assertEquals("en", tags["lang"])
        assertTrue(PlayerResponse.xtags("").isEmpty())
        assertTrue(PlayerResponse.xtags("%%%not base64").isEmpty())
    }

    @Test fun dubbedAndDrcByXtags() {
        val body = """{"streamingData":{"adaptiveFormats":[
          {"itag":251,"mimeType":"audio/webm","bitrate":1,"audioQuality":"A","url":"https://v/d","xtags":"${xtagsOf("acont" to "dubbed")}"},
          {"itag":251,"mimeType":"audio/webm","bitrate":1,"audioQuality":"A","url":"https://v/c","xtags":"${xtagsOf("drc" to "1")}"},
          {"itag":251,"mimeType":"audio/webm","bitrate":1,"audioQuality":"A","url":"https://v/o","xtags":"${xtagsOf("acont" to "original")}"}]}}"""
        val r = PlayerResponse.parse(body)!!.renditions
        assertEquals(false, r[0].isOriginal)
        assertTrue(r[1].isDrc)
        assertEquals(true, r[2].isOriginal)
    }

    @Test fun progressiveFormatsOnlyWhenNoAdaptiveOnes() {
        val body = """{"streamingData":{"formats":[{"itag":18,"mimeType":"audio/mp4","bitrate":1,"audioQuality":"A","url":"https://v/p"}]}}"""
        assertEquals(1, PlayerResponse.parse(body)!!.renditions.size)
    }

    @Test fun garbageIsNull() {
        assertNull(PlayerResponse.parse("not json"))
        assertNotNull(PlayerResponse.parse("{}"))
        assertFalse(PlayerResponse.parse("{}")!!.renditions.isNotEmpty())
    }

    @Test fun clientRequests() {
        val body = StreamClient.IOS.body("abcdefghijk", "VISITOR", "US", "en")
        assertTrue(body.contains("\"videoId\":\"abcdefghijk\""))
        assertTrue(body.contains("\"clientName\":\"iOS\""))
        assertTrue(body.contains("\"contentCheckOk\":true"))
        val h = StreamClient.ANDROID_VR.headers("VISITOR")
        assertEquals("28", h["X-Youtube-Client-Name"])
        assertEquals("VISITOR", h["X-Goog-Visitor-Id"])
        assertTrue(h["User-Agent"]!!.startsWith("com.google.android.apps.youtube.vr.oculus/"))
        assertEquals(listOf("VISIONOS", "IOS", "ANDROID_VR", "WEB", "YTMUSIC", "ANDROID", "TV"), StreamClient.ROTATION.map { it.name })
    }
}
