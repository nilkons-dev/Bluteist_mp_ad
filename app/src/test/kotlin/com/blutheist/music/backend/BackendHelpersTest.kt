package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendHelpersTest {
    // ported from tests/local-paths.test.mjs
    @Test fun childAtAnyDepth() {
        assertTrue(LocalPaths.isUnderPath("D:\\Music\\English\\Pop", "D:\\Music"))
        assertTrue(LocalPaths.isUnderPath("D:\\Music", "D:\\Music"))
    }
    @Test fun siblingsAndPrefixSharingAreNotUnder() {
        assertFalse(LocalPaths.isUnderPath("D:\\Music\\English", "D:\\Music\\Hindi"))
        assertFalse(LocalPaths.isUnderPath("E:\\Music\\English", "D:\\Music"))
        assertFalse(LocalPaths.isUnderPath("D:\\Music2\\a.mp3", "D:\\Music"))
        assertFalse(LocalPaths.isUnderPath("/home/user/MusicX/song.mp3", "/home/user/Music"))
    }
    @Test fun caseInsensitiveAndMixedSeparators() {
        assertTrue(LocalPaths.isUnderPath("d:\\music\\english\\song.mp3", "D:\\MUSIC"))
        assertTrue(LocalPaths.isUnderPath("D:\\Music\\english\\song.mp3", "D:/Music"))
        assertTrue(LocalPaths.isUnderPath("/home/user/Music/english/song.mp3", "/home/user/Music"))
    }
    @Test fun emptyInputsAreNeverUnder() {
        assertFalse(LocalPaths.isUnderPath("", "D:\\Music"))
        assertFalse(LocalPaths.isUnderPath("D:\\Music", ""))
        assertFalse(LocalPaths.isUnderPath(null, "D:\\Music"))
        assertFalse(LocalPaths.isUnderPath("D:\\Music", null))
    }

    @Test fun audioTypes() {
        assertTrue(AudioTypes.isPlayable("a/b/Song.MP3"))
        assertEquals("audio/mp4", AudioTypes.mime("x.m4a"))
        assertEquals("application/octet-stream", AudioTypes.mime("x.txt"))
        assertTrue(AudioTypes.isKnown("x.wma")); assertFalse(AudioTypes.isPlayable("x.wma"))
        assertEquals("WMA", AudioTypes.unplayableFormat("x.wma"))
        assertEquals("ALAC", AudioTypes.unplayableFormat("x.m4a", "alac"))
        assertNull(AudioTypes.unplayableFormat("x.mp3"))
        assertFalse(AudioTypes.isKnown(".mp3"))   // a dotfile has no extension
    }

    @Test fun hanFoldTraditionalToSimplified() {
        assertEquals("龙卷风", HanFold.fold("龍捲風"))
        assertEquals("周杰伦", HanFold.fold("周杰倫"))
        assertEquals("abc 123 あいう", HanFold.fold("abc 123 あいう"))
    }
}
