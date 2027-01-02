package org.enfilade.mobile.api

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class TrackDto(
    val id: String,
    val title: String,
    val artist: String,
    val albumTitle: String,
    val durationMs: Long,
    val codec: String,
    val artworkId: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
)

data class AlbumDto(
    val id: String,
    val title: String,
    val artistName: String,
    val trackCount: Int,
    val artworkId: String = "",
)

data class PlaylistDto(
    val id: String,
    val name: String,
    val itemCount: Int,
    val visibility: String = "private",
)

data class SmartPlaylistEntryDto(
    val trackId: String,
    val title: String,
    val playCount: Int,
)

data class LastFmStatusDto(
    val serverEnabled: Boolean,
    val connected: Boolean,
    val username: String = "",
)

data class ListenBrainzStatusDto(
    val connected: Boolean,
    val username: String = "",
)

data class UserProfileDto(
    val id: String,
    val username: String,
    val role: String,
)

data class ScrobbleFlushResultDto(
    val submitted: Int,
    val accepted: Int,
    val ignored: Int,
    val skipped: Int,
)

/**
 * Minimal /api/v1 client using JDK HttpURLConnection and org.json (zero extra dependencies).
 * Follows the enfilade-spec OpenAPI 3.1 contract.
 */
class EnfiladeClient(
    @Volatile var baseUrl: String = "http://10.0.2.2:8080",
) {
    @Volatile var accessToken: String = ""
        private set

    @Volatile var refreshToken: String = ""
        private set

    @Volatile var lastError: String? = null
        private set

    var onTokensChanged: ((accessToken: String, refreshToken: String) -> Unit)? = null

    fun restoreSession(access: String, refresh: String) {
        accessToken = access
        refreshToken = refresh
    }

    fun clearSession() {
        accessToken = ""
        refreshToken = ""
        onTokensChanged?.invoke("", "")
    }

    fun refreshSession(): Boolean = tryRefresh()

    fun login(username: String, password: String): Boolean {
        lastError = null
        val body = JSONObject()
            .put("username", username)
            .put("password", password)
            .put("device_name", "enfilade-android")
            .put("platform", "android")
            .put("client_name", "enfilade-mobile")
            .put("client_version", "0.1.0")

        val resp = request("POST", "/api/v1/auth/login", body.toString(), auth = false)
            ?: return false
        val json = JSONObject(resp)
        accessToken = json.optString("access_token")
        refreshToken = json.optString("refresh_token")
        onTokensChanged?.invoke(accessToken, refreshToken)
        return accessToken.isNotEmpty()
    }

    fun listAlbums(limit: Int = 100): List<AlbumDto> {
        val resp = request("GET", "/api/v1/albums?limit=$limit") ?: return emptyList()
        val items = JSONObject(resp).optJSONArray("items") ?: JSONArray()
        return buildList(items.length()) {
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                add(
                    AlbumDto(
                        id = o.getString("id"),
                        title = o.getString("title"),
                        artistName = o.optString("artist_name", "Unknown Artist"),
                        trackCount = o.optInt("track_count", 0),
                        artworkId = o.optString("artwork_id", ""),
                    ),
                )
            }
        }
    }

    fun listTracks(limit: Int = 200, cursor: String = ""): Pair<List<TrackDto>, String?> {
        val cParam = if (cursor.isNotEmpty()) "&cursor=${URLEncoder.encode(cursor, "UTF-8")}" else ""
        val resp = request("GET", "/api/v1/tracks?limit=$limit$cParam") ?: return emptyList<TrackDto>() to null
        val json = JSONObject(resp)
        val tracks = parseTracks(json.optJSONArray("items") ?: JSONArray())
        val hasMore = json.optBoolean("has_more", false)
        val next = if (hasMore) json.optString("next_cursor").ifEmpty { null } else null
        return tracks to next
    }

    fun listAllTracks(pageSize: Int = 500, maxPages: Int = 20): List<TrackDto> {
        val all = mutableListOf<TrackDto>()
        var cursor = ""
        for (page in 0 until maxPages) {
            val (items, next) = listTracks(pageSize, cursor)
            all.addAll(items)
            if (next.isNullOrEmpty()) break
            cursor = next
        }
        return all.distinctBy { it.id }
    }

    fun listAllAlbums(pageSize: Int = 500, maxPages: Int = 20): List<AlbumDto> {
        val all = mutableListOf<AlbumDto>()
        var cursor = ""
        for (page in 0 until maxPages) {
            val cParam = if (cursor.isNotEmpty()) "&cursor=${URLEncoder.encode(cursor, "UTF-8")}" else ""
            val resp = request("GET", "/api/v1/albums?limit=$pageSize$cParam") ?: break
            val json = JSONObject(resp)
            val items = json.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                all.add(
                    AlbumDto(
                        id = o.getString("id"),
                        title = o.getString("title"),
                        artistName = o.optString("artist_name", "Unknown Artist"),
                        trackCount = o.optInt("track_count", 0),
                        artworkId = o.optString("artwork_id", ""),
                    ),
                )
            }
            if (!json.optBoolean("has_more", false)) break
            val next = json.optString("next_cursor")
            if (next.isEmpty()) break
            cursor = next
        }
        return all.distinctBy { it.id }
    }

    fun getAlbumTracks(albumId: String): List<TrackDto> {
        val resp = request("GET", "/api/v1/albums/$albumId") ?: return emptyList()
        return parseTracks(JSONObject(resp).optJSONArray("tracks") ?: JSONArray())
    }

    fun searchTracks(query: String): List<TrackDto> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val resp = request("GET", "/api/v1/search?q=$encoded&limit=50") ?: return emptyList()
        return parseTracks(JSONObject(resp).optJSONArray("tracks") ?: JSONArray())
    }

    fun issueStreamUrl(trackId: String, codec: String = "", startMs: Long = 0L): String? {
        val resp = request("POST", "/api/v1/tracks/$trackId/stream-token") ?: return null
        val token = JSONObject(resp).optString("stream_token")
        if (token.isEmpty()) return null
        val cleanBase = baseUrl.trimEnd('/')
        // Android stock ExoPlayer lacks an ALAC decoder; request lossless FLAC transcode.
        return if (codec.equals("alac", ignoreCase = true)) {
            val seekParam = if (startMs > 0L) "&start_ms=$startMs" else ""
            "$cleanBase/api/v1/tracks/$trackId/stream?st=$token&mode=transcode&codec=flac$seekParam"
        } else {
            "$cleanBase/api/v1/tracks/$trackId/stream?st=$token&mode=direct"
        }
    }

    fun fetchArtworkBytes(artworkId: String): ByteArray? {
        if (artworkId.isEmpty()) return null
        return requestBytes("/api/v1/artwork/${URLEncoder.encode(artworkId, "UTF-8")}")
    }

    fun getMeRole(): String? {
        val resp = request("GET", "/api/v1/users/me") ?: return null
        return runCatching { JSONObject(resp).optString("role").ifBlank { null } }.getOrNull()
    }

    fun getMe(): UserProfileDto? {
        val resp = request("GET", "/api/v1/users/me") ?: return null
        return runCatching {
            val o = JSONObject(resp)
            UserProfileDto(
                id = o.optString("id", ""),
                username = o.optString("username", ""),
                role = o.optString("role", "member"),
            )
        }.getOrNull()
    }

    fun fetchAlbumArtwork(albumId: String): String? {
        if (albumId.isEmpty()) return null
        val resp = request("POST", "/api/v1/albums/${URLEncoder.encode(albumId, "UTF-8")}/fetch-artwork", "{}") ?: return null
        return runCatching { JSONObject(resp).optString("artwork_id").ifBlank { null } }.getOrNull()
    }

    fun uploadAlbumArtwork(albumId: String, bytes: ByteArray, contentType: String = "image/jpeg", retried: Boolean = false): String? {
        if (albumId.isEmpty() || bytes.isEmpty()) return null
        val usedToken = accessToken
        val url = URL(baseUrl.trimEnd('/') + "/api/v1/albums/${URLEncoder.encode(albumId, "UTF-8")}/artwork")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            if (usedToken.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $usedToken")
            }
        }
        return try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code == 401 && !retried && tryRefresh(usedToken)) {
                return uploadAlbumArtwork(albumId, bytes, contentType, retried = true)
            }
            if (code !in 200..299) {
                lastError = "HTTP $code"
                return null
            }
            val resp = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            runCatching { JSONObject(resp).optString("artwork_id").ifBlank { null } }.getOrNull()
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            null
        } finally {
            conn.disconnect()
        }
    }

    fun downloadTrackBytes(trackId: String): ByteArray? {
        if (trackId.isEmpty()) return null
        val path = "/api/v1/tracks/${URLEncoder.encode(trackId, "UTF-8")}/stream?mode=direct"
        return requestBytes(path)
    }

    fun listPlaylists(): List<PlaylistDto> {
        val resp = request("GET", "/api/v1/playlists") ?: return emptyList()
        val items = JSONObject(resp).optJSONArray("items") ?: return emptyList()
        return buildList(items.length()) {
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                add(
                    PlaylistDto(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        itemCount = o.optInt("item_count", 0),
                        visibility = o.optString("visibility", "private"),
                    ),
                )
            }
        }
    }

    fun createPlaylist(name: String): PlaylistDto? {
        val body = JSONObject().put("name", name).put("visibility", "private").toString()
        val resp = request("POST", "/api/v1/playlists", body) ?: return null
        val o = JSONObject(resp)
        return PlaylistDto(
            id = o.getString("id"),
            name = o.getString("name"),
            itemCount = o.optInt("item_count", 0),
        )
    }

    fun getPlaylistTrackIds(id: String): List<String> {
        val resp = request("GET", "/api/v1/playlists/${URLEncoder.encode(id, "UTF-8")}") ?: return emptyList()
        val items = JSONObject(resp).optJSONArray("items") ?: return emptyList()
        return buildList(items.length()) {
            for (i in 0 until items.length()) {
                add(items.getJSONObject(i).getString("track_id"))
            }
        }
    }

    fun replacePlaylistItems(id: String, trackIds: List<String>) {
        val arr = JSONArray()
        trackIds.forEach { arr.put(it) }
        val body = JSONObject().put("track_ids", arr).toString()
        request("PUT", "/api/v1/playlists/${URLEncoder.encode(id, "UTF-8")}/items", body)
    }

    fun deletePlaylist(id: String) {
        request("DELETE", "/api/v1/playlists/${URLEncoder.encode(id, "UTF-8")}")
    }

    fun updatePlaylistVisibility(id: String, name: String, visibility: String): PlaylistDto? {
        val body = JSONObject()
            .put("name", name)
            .put("description", "")
            .put("visibility", visibility)
            .toString()
        val resp = request("PATCH", "/api/v1/playlists/${URLEncoder.encode(id, "UTF-8")}", body) ?: return null
        val o = JSONObject(resp)
        return PlaylistDto(
            id = o.optString("id", id),
            name = o.optString("name", name),
            itemCount = o.optInt("item_count", 0),
            visibility = o.optString("visibility", visibility),
        )
    }

    fun getRecentlyPlayed(limit: Int = 20): List<SmartPlaylistEntryDto> =
        fetchSmartList("/api/v1/playlists/smart/recently-played?limit=$limit")

    fun getMostPlayed(limit: Int = 20): List<SmartPlaylistEntryDto> =
        fetchSmartList("/api/v1/playlists/smart/most-played?limit=$limit")

    fun getNeverPlayed(limit: Int = 20): List<SmartPlaylistEntryDto> =
        fetchSmartList("/api/v1/playlists/smart/never-played?limit=$limit")

    fun getTracksByYear(fromYear: Int = 0, toYear: Int = 0, limit: Int = 50): List<SmartPlaylistEntryDto> {
        val params = buildList {
            add("limit=$limit")
            if (fromYear > 0) add("from=$fromYear")
            if (toYear > 0) add("to=$toYear")
        }.joinToString("&")
        return fetchSmartList("/api/v1/playlists/smart/by-year?$params")
    }

    private fun fetchSmartList(path: String): List<SmartPlaylistEntryDto> {
        val resp = request("GET", path) ?: return emptyList()
        val items = JSONObject(resp).optJSONArray("items") ?: return emptyList()
        return buildList(items.length()) {
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                add(
                    SmartPlaylistEntryDto(
                        trackId = o.getString("track_id"),
                        title = o.optString("title", ""),
                        playCount = o.optInt("play_count", 0),
                    ),
                )
            }
        }
    }

    fun recordPlaybackEvent(trackId: String, playedMs: Long, positionMs: Long, completed: Boolean, startedAt: String? = null) {
        val obj = JSONObject()
            .put("track_id", trackId)
            .put("played_ms", playedMs)
            .put("position_ms", positionMs)
            .put("completed", completed)
        if (!startedAt.isNullOrBlank()) {
            obj.put("started_at", startedAt)
        }
        request("POST", "/api/v1/playback/events", obj.toString())
    }

    fun getLastFmStatus(): LastFmStatusDto? {
        val resp = request("GET", "/api/v1/playback/lastfm") ?: return null
        val o = JSONObject(resp)
        return LastFmStatusDto(
            serverEnabled = o.optBoolean("server_enabled", false),
            connected = o.optBoolean("connected", false),
            username = o.optString("username", ""),
        )
    }

    fun isLastFmEnabled(): Boolean {
        val resp = request("GET", "/api/v1/server/info") ?: return false
        return runCatching {
            JSONObject(resp).optJSONObject("features")?.optBoolean("lastfm", false) ?: false
        }.getOrDefault(false)
    }

    fun getServerFeatures(): Set<String> {
        val resp = request("GET", "/api/v1/server/info") ?: return emptySet()
        return runCatching {
            val features = JSONObject(resp).optJSONObject("features") ?: return emptySet()
            buildSet {
                val keys = features.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (features.optBoolean(k, false)) add(k)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun getListenBrainzStatus(): ListenBrainzStatusDto? {
        val resp = request("GET", "/api/v1/playback/listenbrainz") ?: return null
        val o = JSONObject(resp)
        return ListenBrainzStatusDto(
            connected = o.optBoolean("connected", false),
            username = o.optString("username", ""),
        )
    }

    fun setListenBrainzAccount(token: String, username: String = ""): ListenBrainzStatusDto? {
        val body = JSONObject().put("token", token).put("username", username).toString()
        val resp = request("PUT", "/api/v1/playback/listenbrainz", body) ?: return null
        val o = JSONObject(resp)
        return ListenBrainzStatusDto(
            connected = o.optBoolean("connected", false),
            username = o.optString("username", ""),
        )
    }

    fun deleteListenBrainzAccount() {
        request("DELETE", "/api/v1/playback/listenbrainz")
    }

    fun flushListenBrainz(): ScrobbleFlushResultDto? {
        val resp = request("POST", "/api/v1/playback/listenbrainz/flush", "{}") ?: return null
        val o = JSONObject(resp)
        return ScrobbleFlushResultDto(
            submitted = o.optInt("Submitted", 0),
            accepted = o.optInt("Accepted", 0),
            ignored = o.optInt("Ignored", 0),
            skipped = o.optInt("Skipped", 0),
        )
    }

    fun setLastFmAccount(sessionKey: String, username: String = ""): LastFmStatusDto? {
        val body = JSONObject()
            .put("session_key", sessionKey)
            .put("username", username)
            .toString()
        val resp = request("PUT", "/api/v1/playback/lastfm", body) ?: return null
        val o = JSONObject(resp)
        return LastFmStatusDto(
            serverEnabled = o.optBoolean("server_enabled", false),
            connected = o.optBoolean("connected", false),
            username = o.optString("username", ""),
        )
    }

    fun deleteLastFmAccount() {
        request("DELETE", "/api/v1/playback/lastfm")
    }

    fun flushScrobbles(): ScrobbleFlushResultDto? {
        val resp = request("POST", "/api/v1/playback/scrobbles/flush", "{}") ?: return null
        val o = JSONObject(resp)
        return ScrobbleFlushResultDto(
            submitted = o.optInt("Submitted", 0),
            accepted = o.optInt("Accepted", 0),
            ignored = o.optInt("Ignored", 0),
            skipped = o.optInt("Skipped", 0),
        )
    }

    private fun parseTracks(items: JSONArray): List<TrackDto> = buildList(items.length()) {
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            val artistsArr = o.optJSONArray("artists")
            val artist = if (artistsArr != null && artistsArr.length() > 0) {
                (0 until artistsArr.length()).joinToString(", ") { artistsArr.getString(it) }
            } else {
                "Unknown Artist"
            }
            val files = o.optJSONArray("files")
            val codec = if (files != null && files.length() > 0) {
                files.getJSONObject(0).optString("codec", "")
            } else {
                ""
            }
            add(
                TrackDto(
                    id = o.getString("id"),
                    title = o.getString("title"),
                    artist = artist,
                    albumTitle = o.optString("album_title", ""),
                    durationMs = o.optLong("duration_ms", 0L),
                    codec = codec,
                    artworkId = o.optString("artwork_id", ""),
                    trackNumber = o.optInt("track_number", 0),
                    discNumber = o.optInt("disc_number", 1),
                ),
            )
        }
    }

    private val refreshLock = Any()

    private fun tryRefresh(failedAccessToken: String = accessToken): Boolean {
        synchronized(refreshLock) {
            // Another concurrent request already rotated tokens while we waited on the lock.
            if (accessToken.isNotEmpty() && accessToken != failedAccessToken) {
                return true
            }
            if (refreshToken.isEmpty()) return false
            val body = JSONObject().put("refresh_token", refreshToken).toString()
            val resp = request("POST", "/api/v1/auth/refresh", body, auth = false, retried = true)
                ?: return false
            val json = JSONObject(resp)
            val newAccess = json.optString("access_token")
            val newRefresh = json.optString("refresh_token")
            if (newAccess.isEmpty()) return false
            accessToken = newAccess
            if (newRefresh.isNotEmpty()) refreshToken = newRefresh
            onTokensChanged?.invoke(accessToken, refreshToken)
            return true
        }
    }

    private fun requestBytes(path: String, retried: Boolean = false): ByteArray? {
        val usedToken = accessToken
        val url = URL(baseUrl.trimEnd('/') + path)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            if (usedToken.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $usedToken")
            }
        }
        return try {
            val code = conn.responseCode
            if (code == 401 && !retried && tryRefresh(usedToken)) {
                return requestBytes(path, retried = true)
            }
            if (code !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun request(
        method: String,
        path: String,
        body: String? = null,
        auth: Boolean = true,
        retried: Boolean = false,
    ): String? {
        val usedToken = accessToken
        val url = URL(baseUrl.trimEnd('/') + path)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            if (auth && usedToken.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $usedToken")
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code == 401 && auth && !retried && tryRefresh(usedToken)) {
                return request(method, path, body, auth, retried = true)
            }
            if (code !in 200..299) {
                val errBody = runCatching {
                    BufferedReader(InputStreamReader(conn.errorStream ?: conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                }.getOrDefault("")
                val msg = runCatching {
                    val o = JSONObject(errBody)
                    listOf(o.optString("code"), o.optString("detail").ifEmpty { o.optString("title") })
                        .filter { it.isNotEmpty() }
                        .joinToString(": ")
                }.getOrDefault("")
                lastError = "HTTP $code${if (msg.isNotEmpty()) " ($msg)" else ""}"
                return null
            }
            if (code == 204) {
                return ""
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            null
        } finally {
            conn.disconnect()
        }
    }
}
