package org.enfilade.mobile.playback

import java.io.File

/**
 * Local file cache for offline playback on Android.
 * Writes atomically via a .tmp sibling file and never touches server source audio.
 * When [maxBytes] > 0, evicts least-recently-used entries (by lastModified) after writes.
 */
class OfflineCache(
    private val rootDir: File,
    private val maxBytes: Long = 0L,
) {
    private val safeIdRegex = Regex("[^a-zA-Z0-9_-]")

    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    private fun filePrefix(trackId: String): String = trackId.replace(safeIdRegex, "_")

    private fun extForCodec(codec: String): String = when (codec.lowercase()) {
        "alac", "aac" -> "m4a"
        "flac" -> "flac"
        "mp3" -> "mp3"
        "ogg", "vorbis" -> "ogg"
        "opus" -> "opus"
        "wav" -> "wav"
        else -> "bin"
    }

    fun localFile(trackId: String): File? {
        val prefix = "${filePrefix(trackId)}."
        val found = rootDir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".tmp")
        }
        if (found != null && maxBytes > 0L) {
            found.setLastModified(System.currentTimeMillis())
        }
        return found
    }

    fun isDownloaded(trackId: String): Boolean {
        val prefix = "${filePrefix(trackId)}."
        return rootDir.listFiles()?.any {
            it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".tmp")
        } == true
    }

    fun listDownloadedIds(): Set<String> {
        return rootDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") && it.name.contains('.') }
            ?.map { it.name.substringBefore('.') }
            ?.toSet()
            ?: emptySet()
    }

    fun totalSizeBytes(): Long {
        return rootDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun save(trackId: String, codec: String, bytes: ByteArray): File {
        if (!rootDir.exists()) rootDir.mkdirs()
        delete(trackId)
        val ext = extForCodec(codec)
        val target = File(rootDir, "${filePrefix(trackId)}.$ext")
        val tmp = File(rootDir, "${filePrefix(trackId)}.$ext.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        target.setLastModified(System.currentTimeMillis())
        if (maxBytes > 0L) {
            evictIfNeeded(protect = target)
        }
        return target
    }

    private fun evictIfNeeded(protect: File) {
        val files = rootDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.toMutableList()
            ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortBy { it.lastModified() }
        for (f in files) {
            if (total <= maxBytes) break
            if (f.absolutePath == protect.absolutePath) continue
            val len = f.length()
            if (f.delete()) {
                total -= len
            }
        }
    }

    fun delete(trackId: String): Boolean {
        val file = localFile(trackId) ?: return false
        return file.delete()
    }
}
