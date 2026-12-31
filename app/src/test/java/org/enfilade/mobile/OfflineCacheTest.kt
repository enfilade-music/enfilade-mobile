package org.enfilade.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OfflineCacheTest {
    @Test
    fun savesListsAndDeletesCachedTrack() {
        val dir = Files.createTempDirectory("enfilade-offline-test").toFile()
        try {
            val cache = OfflineCache(dir)
            assertFalse(cache.isDownloaded("track-1"))
            assertNull(cache.localFile("track-1"))

            val saved = cache.save("track-1", "mp3", byteArrayOf(1, 2, 3, 4))
            assertTrue(saved.exists())
            assertTrue(saved.name.endsWith(".mp3"))
            assertTrue(cache.isDownloaded("track-1"))
            assertNotNull(cache.localFile("track-1"))
            assertEquals(setOf("track-1"), cache.listDownloadedIds())
            assertEquals(4L, cache.totalSizeBytes())

            assertTrue(cache.delete("track-1"))
            assertFalse(cache.isDownloaded("track-1"))
            assertEquals(0L, cache.totalSizeBytes())
        } finally {
            dir.deleteRecursively()
        }
    }
}
