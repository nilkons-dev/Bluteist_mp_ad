package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FolderBrowseTest {
    @Test fun listsFoldersAndCountsAudio() {
        val root = Files.createTempDirectory("fb").toFile().canonicalFile
        for (d in listOf("Track 10", "track 2", ".hidden", "Android")) File(root, d).mkdirs()
        File(root, "track 2/a.MP3").writeText("x")
        File(root, "track 2/.b.mp3").writeText("x")
        File(root, "c.flac").writeText("x")
        File(root, "d.txt").writeText("x")
        val b = FolderBrowse(root.path, "${root.path}-data", null, "${root.path}-volumes")
        val l = b.list()
        assertEquals(listOf("track 2", "Track 10"), l.dirs.map { it.name })
        assertEquals(listOf(1, 0), l.dirs.map { it.audio })
        assertEquals(1, l.audioCount)
        assertNull(l.parent)
        assertEquals(root.path, b.list(File(root, "track 2").path).parent)
        assertFalse(b.insideBrowsable("${root.path}/../elsewhere"))
        root.deleteRecursively()
    }
}
