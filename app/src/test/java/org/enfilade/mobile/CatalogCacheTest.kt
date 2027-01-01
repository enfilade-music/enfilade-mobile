package org.enfilade.mobile.playback

import org.enfilade.mobile.api.AlbumDto
import org.enfilade.mobile.api.PlaylistDto
import org.enfilade.mobile.api.TrackDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CatalogCacheTest {
    @Test
    fun savesLoadsAndClearsSnapshot() {
        val dir = Files.createTempDirectory("enfilade-catalog-test").toFile()
        try {
            val cache = CatalogCache(File(dir, "catalog.json"))
            assertNull(cache.load())

            val snapshot = CatalogSnapshot(
                albums = listOf(AlbumDto("a1", "Kind of Blue", "Miles Davis", 5, "art-1")),
                tracks = listOf(
                    TrackDto("t1", "So\tWhat\nLive\\1", "Miles Davis", "Kind of Blue", 540_000L, "flac", "art-1", 1, 1),
                ),
                playlists = listOf(PlaylistDto("p1", "Favorites", 1)),
                updatedAtMs = 123_456L,
            )
            cache.save(snapshot)

            val loaded = cache.load()
            assertNotNull(loaded)
            assertEquals(snapshot, loaded)

            cache.clear()
            assertNull(cache.load())
        } finally {
            dir.deleteRecursively()
        }
    }
}
