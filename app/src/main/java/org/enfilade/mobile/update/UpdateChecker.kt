package org.enfilade.mobile.update

import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AppRelease(
    val version: String,
    val tagName: String,
    val apkUrl: String,
    val htmlUrl: String,
    val notes: String,
)

/**
 * Checks GitHub Releases for a newer sideloadable APK and downloads it atomically.
 * Zero extra dependencies; never runs when offline mode is enabled.
 */
object UpdateChecker {
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/enfilade-music/enfilade-mobile/releases/latest"

    fun isNewerVersion(current: String, candidate: String): Boolean {
        val cur = parseSemver(current)
        val cand = parseSemver(candidate)
        for (i in 0 until maxOf(cur.size, cand.size)) {
            val a = cur.getOrElse(i) { 0 }
            val b = cand.getOrElse(i) { 0 }
            if (b != a) return b > a
        }
        return false
    }

    private fun parseSemver(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (cleaned.isEmpty()) return listOf(0)
        return cleaned.split('.').map { it.toIntOrNull() ?: 0 }
    }

    fun checkLatestRelease(currentVersion: String): AppRelease? {
        val conn = (URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "enfilade-mobile/$currentVersion")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            if (tag.isEmpty() || !isNewerVersion(currentVersion, tag)) return null

            val assets = json.optJSONArray("assets") ?: return null
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name").lowercase()
                if (name.endsWith(".apk")) {
                    apkUrl = asset.optString("browser_download_url")
                    if (apkUrl.isNotEmpty()) break
                }
            }
            if (apkUrl.isEmpty()) return null

            AppRelease(
                version = tag.removePrefix("v").removePrefix("V"),
                tagName = tag,
                apkUrl = apkUrl,
                htmlUrl = json.optString("html_url"),
                notes = json.optString("body"),
            )
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun downloadApk(apkUrl: String, destFile: File): Boolean {
        destFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(destFile.parentFile, "${destFile.name}.tmp")
        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 10_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "enfilade-mobile")
        }
        return try {
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (!tmp.renameTo(destFile)) {
                tmp.copyTo(destFile, overwrite = true)
                tmp.delete()
            }
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        } finally {
            conn.disconnect()
        }
    }
}
