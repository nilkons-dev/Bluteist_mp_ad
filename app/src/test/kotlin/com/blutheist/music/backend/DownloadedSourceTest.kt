package com.blutheist.music.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadedSourceTest {
    private val roots = listOf("/data/app/files")

    @Test fun ownPlayableFilesAndMediaStoreOnly() {
        assertTrue(DownloadedSource.accept("/data/app/files/Music/a.m4a", roots))
        assertTrue(DownloadedSource.accept("content://media/external/audio/media/7", roots))
        assertFalse(DownloadedSource.accept("content://com.other/a.m4a", roots))
        assertFalse(DownloadedSource.accept("/data/app/files/../secret.m4a", roots))
        assertFalse(DownloadedSource.accept("/data/app/files-evil/a.m4a", roots))
        assertFalse(DownloadedSource.accept("/data/app/files/a.txt", roots))
        assertFalse(DownloadedSource.accept("a.m4a", roots))
    }
}
