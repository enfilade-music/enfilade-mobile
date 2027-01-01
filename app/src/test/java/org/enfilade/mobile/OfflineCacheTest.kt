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

    @Test
    fun evictsLeastRecentlyUsedWhenMaxBytesExceeded() {
        val dir = Files.createTempDirectory("enfilade-lru-test").toFile()
        try {
            val cache = OfflineCache(dir, maxBytes = 10L)
            val f1 = cache.save("t1", "mp3", byteArrayOf(1, 2, 3, 4))
            f1.setLastModified(1_000L)
            val f2 = cache.save("t2", "mp3", byteArrayOf(5, 6, 7, 8))
            f2.setLastModified(2_000L)
            // Touch t1 so t2 becomes least recently used.
            assertNotNull(cache.localFile("t1"))
            f1.setLastModified(3_000L)

            // Saving t3 (4 bytes) brings total to 12 > 10, so t2 must be evicted.
            cache.save("t3", "mp3", byteArrayOf(9, 10, 11, 12))
            assertTrue(cache.isDownloaded("t1"))
            assertFalse(cache.isDownloaded("t2"))
            assertTrue(cache.isDownloaded("t3"))
            assertEquals(8L, cache.totalSizeBytes())
        } finally {
            dir.deleteRecursively()
        }
    }
}
