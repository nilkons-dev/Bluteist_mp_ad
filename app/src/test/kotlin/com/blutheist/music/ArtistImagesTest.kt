package com.blutheist.music

import com.blutheist.music.backend.Track
import com.blutheist.music.recs.ArtistAbout
import com.blutheist.music.recs.ArtistAboutCache
import com.blutheist.music.recs.ArtistImages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistImagesTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun pageGivesPhotoAndAlbumOnce() = runBlocking {
        var reads = 0
        val images = ArtistImages(CoroutineScope(Dispatchers.Default), { obj("{}") }) {
            reads++
            obj("""{"artist":{"thumb":"p"},"songs":[{"title":" Song ","album":"Al"}]}""")
        }
        val t = Track(id = "a", title = "song", artist = "X", artistId = "UC1")
        assertEquals("p", images.panelData(t).artistImage)
        assertEquals("Al", images.panelData(t).albumFill)
        assertEquals(1, reads)
    }

    @Test fun listenersLabel() {
        assertEquals("332M monthly listeners", ArtistAboutCache.monthlyListenersLabel(ArtistAbout("i", "n", monthlyListeners = "332M monthly audience")))
        assertNull(ArtistAboutCache.monthlyListenersLabel(null))
    }
}
