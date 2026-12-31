package org.enfilade.mobile.playback

import java.io.File

/**
 * Local file cache for offline playback on Android.
 * Writes atomically via a .tmp sibling file and never touches server source audio.
 */
class OfflineCache(private val rootDir: File) {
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
        return rootDir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".tmp")
        }
    }

    fun isDownloaded(trackId: String): Boolean = localFile(trackId) != null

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
        return target
    }

    fun delete(trackId: String): Boolean {
        val file = localFile(trackId) ?: return false
        return file.delete()
    }
}
