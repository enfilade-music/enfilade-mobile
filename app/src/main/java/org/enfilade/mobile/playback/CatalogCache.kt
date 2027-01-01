package org.enfilade.mobile.playback

import org.enfilade.mobile.api.AlbumDto
import org.enfilade.mobile.api.PlaylistDto
import org.enfilade.mobile.api.TrackDto
import java.io.File

data class CatalogSnapshot(
    val albums: List<AlbumDto>,
    val tracks: List<TrackDto>,
    val playlists: List<PlaylistDto>,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Atomic, zero-dependency disk cache for library metadata (albums, tracks, playlists).
 * Uses an escaped line-oriented format so it parses quickly on mobile startup and works
 * identically in Android runtime and plain JVM unit tests.
 */
class CatalogCache(private val file: File) {
    fun load(): CatalogSnapshot? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val albums = mutableListOf<AlbumDto>()
            val tracks = mutableListOf<TrackDto>()
            val playlists = mutableListOf<PlaylistDto>()
            var updatedAtMs = 0L

            file.forEachLine(Charsets.UTF_8) { line ->
                if (line.isEmpty()) return@forEachLine
                val parts = line.split('\t')
                when (parts.firstOrNull()) {
                    "V1" -> updatedAtMs = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                    "A" -> if (parts.size >= 6) {
                        albums.add(
                            AlbumDto(
                                id = unesc(parts[1]),
                                title = unesc(parts[2]),
                                artistName = unesc(parts[3]),
                                trackCount = parts[4].toIntOrNull() ?: 0,
                                artworkId = unesc(parts[5]),
                            ),
                        )
                    }
                    "T" -> if (parts.size >= 10) {
                        tracks.add(
                            TrackDto(
                                id = unesc(parts[1]),
                                title = unesc(parts[2]),
                                artist = unesc(parts[3]),
                                albumTitle = unesc(parts[4]),
                                durationMs = parts[5].toLongOrNull() ?: 0L,
                                codec = unesc(parts[6]),
                                artworkId = unesc(parts[7]),
                                trackNumber = parts[8].toIntOrNull() ?: 0,
                                discNumber = parts[9].toIntOrNull() ?: 1,
                            ),
                        )
                    }
                    "P" -> if (parts.size >= 4) {
                        playlists.add(
                            PlaylistDto(
                                id = unesc(parts[1]),
                                name = unesc(parts[2]),
                                itemCount = parts[3].toIntOrNull() ?: 0,
                            ),
                        )
                    }
                }
            }

            CatalogSnapshot(
                albums = albums,
                tracks = tracks,
                playlists = playlists,
                updatedAtMs = updatedAtMs,
            )
        }.getOrNull()
    }

    fun save(snapshot: CatalogSnapshot) {
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { out ->
            out.append("V1\t").append(snapshot.updatedAtMs.toString()).append('\n')
            snapshot.albums.forEach { a ->
                out.append("A\t")
                    .append(esc(a.id)).append('\t')
                    .append(esc(a.title)).append('\t')
                    .append(esc(a.artistName)).append('\t')
                    .append(a.trackCount.toString()).append('\t')
                    .append(esc(a.artworkId)).append('\n')
            }
            snapshot.tracks.forEach { t ->
                out.append("T\t")
                    .append(esc(t.id)).append('\t')
                    .append(esc(t.title)).append('\t')
                    .append(esc(t.artist)).append('\t')
                    .append(esc(t.albumTitle)).append('\t')
                    .append(t.durationMs.toString()).append('\t')
                    .append(esc(t.codec)).append('\t')
                    .append(esc(t.artworkId)).append('\t')
                    .append(t.trackNumber.toString()).append('\t')
                    .append(t.discNumber.toString()).append('\n')
            }
            snapshot.playlists.forEach { p ->
                out.append("P\t")
                    .append(esc(p.id)).append('\t')
                    .append(esc(p.name)).append('\t')
                    .append(p.itemCount.toString()).append('\n')
            }
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun clear() {
        if (file.exists()) file.delete()
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
    }

    private fun unesc(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> append('\\')
                    't' -> append('\t')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    else -> append(s[i + 1])
                }
                i += 2
            } else {
                append(ch)
                i += 1
            }
        }
    }
}
