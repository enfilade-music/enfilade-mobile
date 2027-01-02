package org.enfilade.mobile

import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import androidx.core.content.FileProvider
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.enfilade.mobile.api.AlbumDto
import org.enfilade.mobile.api.EnfiladeClient
import org.enfilade.mobile.api.PlaylistDto
import org.enfilade.mobile.api.TrackDto
import org.enfilade.mobile.playback.CatalogCache
import org.enfilade.mobile.playback.CatalogSnapshot
import org.enfilade.mobile.playback.EnfiladeLibraryCache
import org.enfilade.mobile.playback.EnfiladeMediaService
import org.enfilade.mobile.playback.KeyValueStore
import org.enfilade.mobile.playback.OfflineCache
import org.enfilade.mobile.playback.OfflineScrobbleQueue
import org.enfilade.mobile.playback.PendingPlaybackEvent
import org.enfilade.mobile.player.QueueEngine
import org.enfilade.mobile.player.QueueItem
import org.enfilade.mobile.player.RepeatMode
import org.enfilade.mobile.update.AppRelease
import org.enfilade.mobile.update.UpdateChecker

private val EnfiladeDarkColors = darkColorScheme(
    primary = Color(0xFF6AA6FF),
    onPrimary = Color(0xFF0B0E14),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFE8ECF1),
    surface = Color(0xFF171A21),
    onSurface = Color(0xFFE8ECF1),
    surfaceVariant = Color(0xFF202530),
    onSurfaceVariant = Color(0xFF9AA4B6),
)

private sealed class PlaySource {
    data object AllTracks : PlaySource()
    data class Album(val album: AlbumDto, val artistName: String? = null) : PlaySource()
    data class Artist(val artistName: String) : PlaySource()
    data class Playlist(val playlist: PlaylistDto) : PlaySource()
}

private enum class Tab(val label: String) {
    Artists("Artists"),
    Albums("Albums"),
    Tracks("Tracks"),
    Playlists("Playlists"),
    Search("Search"),
    Profile("Profile"),
}

private fun scrobbleThresholdMs(durationMs: Long): Long {
    if (durationMs <= 0L) return 240_000L
    return minOf(durationMs / 2L, 240_000L)
}

private data class ArtistSummary(
    val name: String,
    val albumCount: Int,
    val trackCount: Int,
    val artworkId: String,
)

private enum class TrackSort(val label: String) {
    Artist("Artist"),
    Title("Title"),
    Album("Album"),
}

private enum class AlbumSort(val label: String) {
    Artist("Artist"),
    Title("Title"),
}

private val artworkCache = LruCache<String, ImageBitmap>(120)

private fun artistSortKey(name: String): String {
    return name.trim().replace(Regex("^(the|a)\\s+", RegexOption.IGNORE_CASE), "").lowercase()
}

private fun artistSortBucket(key: String): Int {
    val ch = key.firstOrNull() ?: return 2
    return when {
        ch in '0'..'9' -> 0
        ch in 'a'..'z' -> 1
        else -> 2
    }
}

private val artistNameComparator = Comparator<String> { a, b ->
    val ka = artistSortKey(a)
    val kb = artistSortKey(b)
    val bucketCmp = artistSortBucket(ka).compareTo(artistSortBucket(kb))
    if (bucketCmp != 0) bucketCmp else ka.compareTo(kb)
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = EnfiladeDarkColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    EnfiladeApp()
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EnfiladeApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences("enfilade_prefs", android.content.Context.MODE_PRIVATE) }
    val client = remember {
        EnfiladeClient().apply {
            onTokensChanged = { access, refresh ->
                prefs.edit()
                    .putString("access_token", access)
                    .putString("refresh_token", refresh)
                    .apply()
            }
        }
    }
    val queueEngine = remember { QueueEngine() }
    val offlineCache = remember(context) { OfflineCache(java.io.File(context.filesDir, "offline_audio")) }
    val autoCache = remember(context) {
        OfflineCache(
            java.io.File(context.filesDir, "auto_audio_cache"),
            maxBytes = 5L * 1024L * 1024L * 1024L,
        )
    }
    val catalogCache = remember(context) { CatalogCache(java.io.File(context.filesDir, "catalog_cache.json")) }
    val scrobbleQueue = remember(prefs) {
        OfflineScrobbleQueue(
            object : KeyValueStore {
                override fun getString(key: String): String? = prefs.getString(key, null)
                override fun putString(key: String, value: String) {
                    prefs.edit().putString(key, value).apply()
                }
            },
        )
    }

    fun recordOrQueueEvent(trackId: String, playedMs: Long, positionMs: Long, completed: Boolean) {
        val startedAt = java.time.Instant.now().toString()
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                client.recordPlaybackEvent(trackId, playedMs, positionMs, completed, startedAt)
            }.isSuccess
            if (!ok) {
                scrobbleQueue.enqueue(PendingPlaybackEvent(trackId, playedMs, positionMs, completed, startedAt))
            }
        }
    }

    var serverUrl by remember { mutableStateOf(prefs.getString("server_url", "http://127.0.0.1:8081") ?: "http://127.0.0.1:8081") }
    var username by remember { mutableStateOf(prefs.getString("username", "admin") ?: "admin") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val hasSavedTokens = remember(prefs) {
        prefs.getString("access_token", "").orEmpty().isNotEmpty() ||
            prefs.getString("refresh_token", "").orEmpty().isNotEmpty()
    }
    var authed by remember { mutableStateOf(hasSavedTokens) }
    var isAdmin by remember { mutableStateOf(false) }
    var isLoadingLibrary by remember { mutableStateOf(false) }
    var offlineMode by remember { mutableStateOf(prefs.getBoolean("offline_mode", false)) }
    var error by remember { mutableStateOf<String?>(null) }

    var tab by remember { mutableStateOf(Tab.Artists) }
    var albums by remember { mutableStateOf<List<AlbumDto>>(emptyList()) }
    var albumSort by remember { mutableStateOf(AlbumSort.Artist) }
    var selectedArtist by remember { mutableStateOf<String?>(null) }
    var selectedAlbum by remember { mutableStateOf<AlbumDto?>(null) }
    var albumTracks by remember { mutableStateOf<List<TrackDto>>(emptyList()) }
    var tracks by remember { mutableStateOf<List<TrackDto>>(emptyList()) }
    var trackSort by remember { mutableStateOf(TrackSort.Artist) }
    var playlists by remember { mutableStateOf<List<PlaylistDto>>(emptyList()) }
    var favoritePlaylistId by remember { mutableStateOf<String?>(null) }
    var favoriteTrackIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var downloadedIds by remember { mutableStateOf(offlineCache.listDownloadedIds()) }
    var autoCachedIds by remember { mutableStateOf(autoCache.listDownloadedIds()) }
    var downloadingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var newPlaylistName by remember { mutableStateOf("") }
    var selectedPlaylist by remember { mutableStateOf<PlaylistDto?>(null) }
    var selectedPlaylistTrackIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingPlaylistTrack by remember { mutableStateOf<TrackDto?>(null) }
    var pendingDeletePlaylist by remember { mutableStateOf<PlaylistDto?>(null) }
    var pendingAlbumMenu by remember { mutableStateOf<AlbumDto?>(null) }
    var pendingUploadAlbumId by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<AppRelease?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showLastFmDialog by remember { mutableStateOf(false) }
    var listenBrainzEnabled by remember { mutableStateOf(false) }
    var showListenBrainzDialog by remember { mutableStateOf(false) }
    var previousTab by remember { mutableStateOf(Tab.Artists) }
    var meProfile by remember { mutableStateOf<org.enfilade.mobile.api.UserProfileDto?>(null) }
    var lbStatus by remember { mutableStateOf<org.enfilade.mobile.api.ListenBrainzStatusDto?>(null) }
    var lbUsernameInput by remember { mutableStateOf("") }
    var lbTokenInput by remember { mutableStateOf("") }
    var lbBusy by remember { mutableStateOf(false) }
    var lbMessage by remember { mutableStateOf<String?>(null) }
    var recentHistory by remember { mutableStateOf<List<org.enfilade.mobile.api.SmartPlaylistEntryDto>>(emptyList()) }
    var mostPlayed by remember { mutableStateOf<List<org.enfilade.mobile.api.SmartPlaylistEntryDto>>(emptyList()) }
    var neverPlayed by remember { mutableStateOf<List<org.enfilade.mobile.api.SmartPlaylistEntryDto>>(emptyList()) }
    var loadingHistory by remember { mutableStateOf(false) }
    var lastFmEnabled by remember { mutableStateOf(false) }
    var lastFmStatus by remember { mutableStateOf<org.enfilade.mobile.api.LastFmStatusDto?>(null) }
    var lastFmUsernameInput by remember { mutableStateOf("") }
    var lastFmSessionKeyInput by remember { mutableStateOf("") }
    var lastFmBusy by remember { mutableStateOf(false) }
    var lastFmMessage by remember { mutableStateOf<String?>(null) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var playSource by remember { mutableStateOf<PlaySource?>(null) }
    var repeatMode by remember { mutableStateOf(RepeatMode.Off) }
    var scrobbledTrackId by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<TrackDto>>(emptyList()) }
    var activeQueueTracks by remember { mutableStateOf<List<TrackDto>>(emptyList()) }

    var nowPlaying by remember { mutableStateOf<TrackDto?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var transcodeOffsetMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var controller by remember { mutableStateOf<MediaController?>(null) }

    val visibleTracks = remember(tracks, offlineMode, downloadedIds, autoCachedIds) {
        if (offlineMode) tracks.filter { downloadedIds.contains(it.id) || autoCachedIds.contains(it.id) } else tracks
    }

    val visibleAlbums = remember(albums, visibleTracks, offlineMode) {
        if (offlineMode) {
            val titles = visibleTracks.map { it.albumTitle }.toSet()
            albums.filter { titles.contains(it.title) }
        } else {
            albums
        }
    }

    val artistsSummary = remember(visibleTracks) {
        visibleTracks
            .groupBy { it.artist.ifBlank { "Unknown Artist" } }
            .map { (name, list) ->
                ArtistSummary(
                    name = name,
                    albumCount = list.map { it.albumTitle }.filter { it.isNotBlank() }.toSet().size,
                    trackCount = list.size,
                    artworkId = list.firstOrNull { it.artworkId.isNotEmpty() }?.artworkId.orEmpty(),
                )
            }
            .sortedWith(compareBy(artistNameComparator) { it.name })
    }

    val sortedAlbums = remember(visibleAlbums, albumSort) {
        when (albumSort) {
            AlbumSort.Artist -> visibleAlbums.sortedWith(compareBy({ artistSortBucket(artistSortKey(it.artistName)) }, { artistSortKey(it.artistName) }, { it.title.lowercase() }))
            AlbumSort.Title -> visibleAlbums.sortedBy { it.title.lowercase() }
        }
    }

    val sortedTracks = remember(visibleTracks, trackSort) {
        when (trackSort) {
            TrackSort.Artist -> visibleTracks.sortedWith(
                compareBy(
                    { artistSortBucket(artistSortKey(it.artist)) },
                    { artistSortKey(it.artist) },
                    { it.albumTitle.lowercase() },
                    { it.discNumber },
                    { it.trackNumber },
                    { it.title.lowercase() },
                ),
            )
            TrackSort.Title -> visibleTracks.sortedBy { it.title.lowercase() }
            TrackSort.Album -> visibleTracks.sortedWith(
                compareBy(
                    { it.albumTitle.lowercase() },
                    { artistSortBucket(artistSortKey(it.artist)) },
                    { artistSortKey(it.artist) },
                    { it.discNumber },
                    { it.trackNumber },
                    { it.title.lowercase() },
                ),
            )
        }
    }

    fun toggleOfflineDownload(track: TrackDto) {
        if (downloadingIds.contains(track.id)) return
        if (downloadedIds.contains(track.id)) {
            offlineCache.delete(track.id)
            downloadedIds = offlineCache.listDownloadedIds()
            return
        }
        downloadingIds = downloadingIds + track.id
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val bytes = client.downloadTrackBytes(track.id) ?: return@withContext false
                offlineCache.save(track.id, track.codec, bytes)
                true
            }
            downloadingIds = downloadingIds - track.id
            if (saved) downloadedIds = offlineCache.listDownloadedIds()
        }
    }

    fun preloadNextTrack(list: List<TrackDto>, currentIndex: Int) {
        val c = controller ?: return
        val nextIndex = when {
            repeatMode == RepeatMode.One -> currentIndex
            currentIndex + 1 < list.size -> currentIndex + 1
            repeatMode == RepeatMode.All && list.isNotEmpty() -> 0
            else -> return
        }
        val nextTrack = list.getOrNull(nextIndex) ?: return
        val cachedFile = offlineCache.localFile(nextTrack.id) ?: autoCache.localFile(nextTrack.id)
        if (cachedFile == null && nextTrack.codec.equals("alac", ignoreCase = true)) {
            return
        }
        val currentId = list.getOrNull(currentIndex)?.id
        scope.launch {
            val url = if (cachedFile != null) {
                cachedFile.toURI().toString()
            } else {
                withContext(Dispatchers.IO) { client.issueStreamUrl(nextTrack.id, nextTrack.codec, 0L) }
                    ?: return@launch
            }
            // Only append if the same track is still playing and queue doesn't already have a next item.
            if (nowPlaying?.id != currentId || c.mediaItemCount > 1) return@launch
            val nextItem = MediaItem.Builder()
                .setMediaId(nextTrack.id)
                .setUri(url)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(nextTrack.title)
                        .setArtist(nextTrack.artist)
                        .setAlbumTitle(nextTrack.albumTitle)
                        .build(),
                )
                .build()
            c.addMediaItem(nextItem)
        }
    }

    fun startTrackAtIndex(list: List<TrackDto>, index: Int, startMs: Long = 0L) {
        val c = controller ?: return
        val target = list.getOrNull(index) ?: return
        val cachedFile = offlineCache.localFile(target.id) ?: autoCache.localFile(target.id)
        val isTranscodedAlac = cachedFile == null && target.codec.equals("alac", ignoreCase = true)
        nowPlaying = target
        transcodeOffsetMs = if (isTranscodedAlac) startMs else 0L
        positionMs = startMs
        durationMs = target.durationMs
        scrobbledTrackId = null
        scope.launch {
            val url = if (cachedFile != null) {
                cachedFile.toURI().toString()
            } else {
                withContext(Dispatchers.IO) {
                    client.issueStreamUrl(target.id, target.codec, if (isTranscodedAlac) startMs else 0L)
                } ?: return@launch
            }
            val item = MediaItem.Builder()
                .setMediaId(target.id)
                .setUri(url)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(target.title)
                        .setArtist(target.artist)
                        .setAlbumTitle(target.albumTitle)
                        .build(),
                )
                .build()
            c.setMediaItem(item)
            c.prepare()
            if (!isTranscodedAlac && startMs > 0L) {
                c.seekTo(startMs)
            }
            c.play()
            preloadNextTrack(list, index)
            // Background LRU auto-cache (5 GB cap) for played direct-stream tracks.
            if (cachedFile == null && !isTranscodedAlac && !offlineMode) {
                launch(Dispatchers.IO) {
                    val bytes = client.downloadTrackBytes(target.id) ?: return@launch
                    autoCache.save(target.id, target.codec, bytes)
                    autoCachedIds = autoCache.listDownloadedIds()
                }
            }
        }
    }

    fun seekToPosition(targetMs: Long) {
        val np = nowPlaying ?: return
        if (np.codec.equals("alac", ignoreCase = true)) {
            startTrackAtIndex(activeQueueTracks.ifEmpty { listOf(np) }, if (activeQueueTracks.isEmpty()) 0 else queueEngine.currentIndex, targetMs)
        } else {
            controller?.seekTo(targetMs)
            positionMs = targetMs
        }
    }

    suspend fun loadPlaylistsAndFavorites() {
        val loaded = withContext(Dispatchers.IO) {
            val existing = client.listPlaylists()
            val fav = existing.firstOrNull { it.name.equals("Favorites", ignoreCase = true) }
                ?: client.createPlaylist("Favorites")
            val finalList = if (existing.any { it.name.equals("Favorites", ignoreCase = true) }) {
                existing
            } else {
                client.listPlaylists()
            }
            val sorted = finalList.sortedWith(
                compareBy<PlaylistDto> { if (it.name.equals("Favorites", ignoreCase = true)) 0 else 1 }
                    .thenBy { it.name.lowercase() },
            )
            val favIds = fav?.let { client.getPlaylistTrackIds(it.id).toSet() } ?: emptySet()
            Triple(sorted, fav?.id, favIds)
        }
        playlists = loaded.first
        favoritePlaylistId = loaded.second
        favoriteTrackIds = loaded.third
    }

    fun toggleFavorite(track: TrackDto) {
        val wasFav = favoriteTrackIds.contains(track.id)
        favoriteTrackIds = if (wasFav) favoriteTrackIds - track.id else favoriteTrackIds + track.id
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                val favId = favoritePlaylistId ?: run {
                    val existing = client.listPlaylists().firstOrNull { it.name.equals("Favorites", ignoreCase = true) }
                        ?: client.createPlaylist("Favorites")
                    existing?.id
                } ?: return@withContext null
                val currentIds = client.getPlaylistTrackIds(favId)
                val nextIds = if (wasFav) currentIds.filterNot { it == track.id } else (currentIds + track.id).distinct()
                client.replacePlaylistItems(favId, nextIds)
                val list = client.listPlaylists().sortedWith(
                    compareBy<PlaylistDto> { if (it.name.equals("Favorites", ignoreCase = true)) 0 else 1 }
                        .thenBy { it.name.lowercase() },
                )
                Triple(list, favId, nextIds.toSet())
            }
            if (updated != null) {
                playlists = updated.first
                favoritePlaylistId = updated.second
                favoriteTrackIds = updated.third
                if (selectedPlaylist?.id == updated.second) {
                    selectedPlaylistTrackIds = updated.third.toList()
                }
            }
        }
    }

    fun downloadTracksBatch(list: List<TrackDto>) {
        val pending = list.filter { !downloadedIds.contains(it.id) && !downloadingIds.contains(it.id) }
        if (pending.isEmpty()) return
        downloadingIds = downloadingIds + pending.map { it.id }
        scope.launch {
            pending.forEach { tr ->
                val saved = withContext(Dispatchers.IO) {
                    val bytes = client.downloadTrackBytes(tr.id) ?: return@withContext false
                    offlineCache.save(tr.id, tr.codec, bytes)
                    true
                }
                downloadingIds = downloadingIds - tr.id
                if (saved) downloadedIds = offlineCache.listDownloadedIds()
            }
        }
    }

    suspend fun refreshLibrary() {
        if (offlineMode) return
        isLoadingLibrary = true
        try {
            val (loadedAlbums, loadedTracks) = coroutineScope {
                val albumsJob = async(Dispatchers.IO) { client.listAllAlbums() }
                val tracksJob = async(Dispatchers.IO) { client.listAllTracks() }
                val roleJob = async(Dispatchers.IO) { client.getMeRole() }
                val meJob = async(Dispatchers.IO) { client.getMe() }
                val lastFmJob = async(Dispatchers.IO) { runCatching { client.isLastFmEnabled() }.getOrDefault(false) }
                val featuresJob = async(Dispatchers.IO) { runCatching { client.getServerFeatures() }.getOrDefault(emptySet()) }
                val playlistsJob = async { runCatching { loadPlaylistsAndFavorites() } }
                val a = albumsJob.await()
                val t = tracksJob.await()
                val role = roleJob.await()
                if (role != null) isAdmin = role == "admin"
                meProfile = meJob.await()
                lastFmEnabled = lastFmJob.await()
                listenBrainzEnabled = featuresJob.await().contains("listenbrainz")
                playlistsJob.await()
                a to t
            }
            if (loadedAlbums.isNotEmpty() || loadedTracks.isNotEmpty()) {
                albums = loadedAlbums
                tracks = loadedTracks
                EnfiladeLibraryCache.client = client
                EnfiladeLibraryCache.albums = loadedAlbums
                EnfiladeLibraryCache.tracks = loadedTracks
                withContext(Dispatchers.IO) {
                    catalogCache.save(CatalogSnapshot(loadedAlbums, loadedTracks, playlists))
                }
            }
        } finally {
            isLoadingLibrary = false
        }
    }

    val coverPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val albumId = pendingUploadAlbumId
        pendingUploadAlbumId = null
        if (uri == null || albumId == null) return@rememberLauncherForActivityResult
        scope.launch {
            val uploaded = withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                client.uploadAlbumArtwork(albumId, bytes, mime)
            }
            if (uploaded != null) runCatching { refreshLibrary() }
        }
    }

    LaunchedEffect(authed, offlineMode) {
        if (!authed || offlineMode) return@LaunchedEffect
        // Flush any queued offline scrobbles without blocking UI or library loading.
        launch(Dispatchers.IO) {
            scrobbleQueue.flush { ev ->
                runCatching {
                    client.recordPlaybackEvent(ev.trackId, ev.playedMs, ev.positionMs, ev.completed, ev.startedAt)
                }.isSuccess
            }
        }
        while (true) {
            delay(30_000L)
            runCatching { refreshLibrary() }
        }
    }

    LaunchedEffect(Unit) {
        // Check GitHub Releases once on app startup for a newer sideloadable APK.
        launch(Dispatchers.IO) {
            val currentVer = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.1.0"
            }.getOrDefault("0.1.0")
            val newer = UpdateChecker.checkLatestRelease(currentVer)
            if (newer != null) availableUpdate = newer
        }
        val savedAccess = prefs.getString("access_token", "").orEmpty()
        val savedRefresh = prefs.getString("refresh_token", "").orEmpty()
        if (savedAccess.isNotEmpty() || savedRefresh.isNotEmpty()) {
            client.baseUrl = serverUrl.trim()
            client.restoreSession(savedAccess, savedRefresh)
            EnfiladeLibraryCache.client = client
            // Hydrate immediately from disk catalog cache for instant startup & offline browse.
            val cached = withContext(Dispatchers.IO) { catalogCache.load() }
            if (cached != null) {
                albums = cached.albums
                tracks = cached.tracks
                playlists = cached.playlists
                EnfiladeLibraryCache.albums = cached.albums
                EnfiladeLibraryCache.tracks = cached.tracks
            }
            authed = true
            if (offlineMode) return@LaunchedEffect
            isLoadingLibrary = true
            launch {
                val hasToken = if (savedAccess.isEmpty() && savedRefresh.isNotEmpty()) {
                    withContext(Dispatchers.IO) { client.refreshSession() }
                } else {
                    true
                }
                if (!hasToken) {
                    isLoadingLibrary = false
                    if (cached == null) {
                        authed = false
                        error = "Session expired. Please sign in again."
                    }
                    return@launch
                }
                runCatching { refreshLibrary() }
                if (albums.isEmpty() && tracks.isEmpty() && client.lastError?.startsWith("HTTP 401") == true) {
                    authed = false
                    error = "Session expired. Please sign in again."
                }
            }
        }
    }

    fun playFromList(list: List<TrackDto>, startIndex: Int, source: PlaySource? = null) {
        if (source != null) playSource = source
        activeQueueTracks = list
        queueEngine.load(list.map { QueueItem(it.id, it.title, it.artist, it.durationMs) }, startIndex)
        startTrackAtIndex(list, startIndex)
    }

    fun openAlbumByTrack(track: TrackDto) {
        val match = albums.firstOrNull {
            it.title == track.albumTitle && (it.artistName.isBlank() || it.artistName == track.artist)
        } ?: albums.firstOrNull { it.title == track.albumTitle } ?: return
        showNowPlaying = false
        selectedPlaylist = null
        selectedArtist = null
        selectedAlbum = match
        tab = Tab.Albums
        scope.launch {
            albumTracks = withContext(Dispatchers.IO) { client.getAlbumTracks(match.id) }
        }
    }

    fun openArtistPage(name: String) {
        showNowPlaying = false
        selectedAlbum = null
        selectedPlaylist = null
        selectedArtist = name
        tab = Tab.Artists
    }

    fun openPlaySource() {
        val src = playSource ?: return
        showNowPlaying = false
        when (src) {
            is PlaySource.Album -> {
                selectedPlaylist = null
                selectedArtist = src.artistName
                selectedAlbum = src.album
                tab = if (src.artistName != null) Tab.Artists else Tab.Albums
                scope.launch {
                    albumTracks = withContext(Dispatchers.IO) { client.getAlbumTracks(src.album.id) }
                }
            }
            is PlaySource.Artist -> openArtistPage(src.artistName)
            is PlaySource.Playlist -> {
                selectedAlbum = null
                selectedArtist = null
                selectedPlaylist = src.playlist
                tab = Tab.Playlists
                scope.launch {
                    selectedPlaylistTrackIds = withContext(Dispatchers.IO) { client.getPlaylistTrackIds(src.playlist.id) }
                }
            }
            PlaySource.AllTracks -> {
                selectedAlbum = null
                selectedArtist = null
                selectedPlaylist = null
                tab = Tab.Tracks
            }
        }
    }

    fun playNextInQueue(fromTrackEnd: Boolean = false) {
        if (fromTrackEnd) {
            val finished = nowPlaying
            if (finished != null) {
                scrobbledTrackId = null
                recordOrQueueEvent(finished.id, finished.durationMs, finished.durationMs, true)
            }
        }
        if (queueEngine.next(fromTrackEnd = fromTrackEnd)) {
            startTrackAtIndex(activeQueueTracks, queueEngine.currentIndex)
        }
    }

    fun playPrevInQueue() {
        if (queueEngine.previous(positionMs)) {
            startTrackAtIndex(activeQueueTracks, queueEngine.currentIndex)
        } else {
            controller?.seekTo(0L)
            positionMs = 0L
        }
    }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, EnfiladeMediaService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
        onDispose { MediaController.releaseFuture(future) }
    }

    // Track MediaController state, gapless auto-transitions & queue end.
    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        EnfiladeLibraryCache.onSkipNext = { scope.launch { playNextInQueue() } }
        EnfiladeLibraryCache.onSkipPrevious = { scope.launch { playPrevInQueue() } }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && mediaItem != null) {
                    val finished = nowPlaying
                    if (finished != null) {
                        scrobbledTrackId = null
                        recordOrQueueEvent(finished.id, finished.durationMs, finished.durationMs, true)
                    }
                    if (queueEngine.next(fromTrackEnd = true)) {
                        val next = activeQueueTracks.getOrNull(queueEngine.currentIndex)
                        if (next != null) {
                            nowPlaying = next
                            transcodeOffsetMs = 0L
                            positionMs = 0L
                            durationMs = next.durationMs
                            // Drop the finished item so the controller stays compact, then preload the next.
                            if (c.mediaItemCount > 1 && c.currentMediaItemIndex > 0) {
                                c.removeMediaItem(0)
                            }
                            preloadNextTrack(activeQueueTracks, queueEngine.currentIndex)
                        }
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    playNextInQueue(fromTrackEnd = true)
                }
            }
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }

    LaunchedEffect(controller, isPlaying, isSeeking, transcodeOffsetMs, nowPlaying?.id) {
        val c = controller ?: return@LaunchedEffect
        while (true) {
            if (!isSeeking) {
                positionMs = (transcodeOffsetMs + c.currentPosition).coerceAtLeast(0L)
            }
            val d = c.duration
            if (d > 0L && transcodeOffsetMs == 0L) durationMs = d
            val np = nowPlaying
            if (np != null && scrobbledTrackId != np.id) {
                val effectiveDur = if (durationMs > 0L) durationMs else np.durationMs
                if (positionMs >= scrobbleThresholdMs(effectiveDur)) {
                    scrobbledTrackId = np.id
                    val played = positionMs
                    recordOrQueueEvent(np.id, played, played, false)
                }
            }
            delay(if (isPlaying) 400L else 1000L)
        }
    }

    if (!authed) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("enfilade", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(
                "Self-hosted music library",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("Server URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                ),
                trailingIcon = {
                    TextButton(onClick = { showPassword = !showPassword }) {
                        Text(if (showPassword) "Hide" else "Show")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                modifier = Modifier.fillMaxWidth().height(48.dp),
                onClick = {
                    error = null
                    client.baseUrl = serverUrl.trim()
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { client.login(username.trim(), password) }
                        if (ok) {
                            prefs.edit()
                                .putString("server_url", client.baseUrl)
                                .putString("username", username.trim())
                                .apply()
                            password = ""
                            EnfiladeLibraryCache.client = client
                            authed = true
                            launch { runCatching { refreshLibrary() } }
                        } else {
                            error = client.lastError ?: "Login failed. Check URL and credentials."
                        }
                    }
                },
            ) {
                Text("Connect & Sign In")
            }
        }
        return
    }

    BackHandler(
        enabled = pendingPlaylistTrack != null ||
            pendingDeletePlaylist != null ||
            pendingAlbumMenu != null ||
            showNowPlaying ||
            selectedAlbum != null ||
            selectedArtist != null ||
            selectedPlaylist != null ||
            tab != Tab.Artists,
    ) {
        when {
            pendingPlaylistTrack != null -> pendingPlaylistTrack = null
            pendingDeletePlaylist != null -> pendingDeletePlaylist = null
            pendingAlbumMenu != null -> pendingAlbumMenu = null
            showNowPlaying -> showNowPlaying = false
            selectedAlbum != null -> selectedAlbum = null
            selectedArtist != null -> selectedArtist = null
            selectedPlaylist != null -> selectedPlaylist = null
            tab != Tab.Artists -> tab = Tab.Artists
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                nowPlaying?.let { np ->
                    MiniPlayerBar(
                        track = np,
                        client = client,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        durationMs = durationMs.coerceAtLeast(np.durationMs),
                        onOpen = { showNowPlaying = true },
                        onNext = { playNextInQueue() },
                        onTogglePlay = {
                            val c = controller ?: return@MiniPlayerBar
                            if (c.isPlaying) c.pause() else c.play()
                        },
                    )
                }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Tab.entries.filter { it != Tab.Profile }.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = {
                                tab = t
                                if (t != Tab.Albums && t != Tab.Artists) {
                                    selectedAlbum = null
                                    selectedArtist = null
                                } else if (t == Tab.Albums) {
                                    selectedArtist = null
                                } else if (t == Tab.Artists) {
                                    selectedAlbum = null
                                }
                            },
                            icon = {
                                val glyph = when (t) {
                                    Tab.Artists -> "☺"
                                    Tab.Albums -> "◉"
                                    Tab.Tracks -> "♪"
                                    Tab.Playlists -> "≡"
                                    Tab.Search -> "⌕"
                                    Tab.Profile -> "●"
                                }
                                Text(glyph)
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tab == Tab.Profile) {
                        TextButton(onClick = { tab = previousTab }) {
                            Text("← Back")
                        }
                    } else {
                        val initial = (meProfile?.username?.ifBlank { username } ?: username)
                            .trim()
                            .firstOrNull()
                            ?.uppercaseChar()
                            ?.toString()
                            ?: "U"
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .size(34.dp)
                                .clickable {
                                    previousTab = tab
                                    tab = Tab.Profile
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    initial,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                Tab.Artists -> {
                    val artistName = selectedArtist
                    val album = selectedAlbum
                    if (album != null) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { selectedAlbum = null }) {
                                Text("← ${artistName ?: "Artists"}")
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ArtworkImage(artworkId = album.artworkId, client = client, size = 72.dp)
                                Spacer(Modifier.width(14.dp))
                                Column {
                                    Text(album.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${album.artistName} · ${albumTracks.size} tracks",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            if (albumTracks.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { playFromList(albumTracks, 0, PlaySource.Album(album, artistName)) }) { Text("Play Album") }
                                    TextButton(onClick = { playFromList(albumTracks.shuffled(), 0, PlaySource.Album(album, artistName)) }) { ShuffleIcon() }
                                    val allCached = albumTracks.all { downloadedIds.contains(it.id) }
                                    if (!offlineMode && !allCached) {
                                        TextButton(onClick = { downloadTracksBatch(albumTracks) }) { Text("↓ Save") }
                                    } else if (allCached) {
                                        TextButton(enabled = false, onClick = {}) { Text("✓ Offline") }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                            TrackList(
                                tracks = albumTracks,
                                activeTrackId = nowPlaying?.id,
                                favoriteTrackIds = favoriteTrackIds,
                                onToggleFavorite = { toggleFavorite(it) },
                                onSelect = { idx -> playFromList(albumTracks, idx, PlaySource.Album(album, artistName)) },
                                onAddToPlaylist = { pendingPlaylistTrack = it },
                            )
                        }
                    } else if (artistName == null) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    if (isLoadingLibrary && visibleTracks.isEmpty()) "Artists" else "Artists (${artistsSummary.size})",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (listenBrainzEnabled) {
                                        TextButton(onClick = {
                                            showListenBrainzDialog = true
                                            lbMessage = null
                                            scope.launch {
                                                runCatching { withContext(Dispatchers.IO) { client.getListenBrainzStatus() } }
                                                    .onSuccess { lbStatus = it }
                                                    .onFailure { lbMessage = it.message ?: "Failed to load status" }
                                            }
                                        }) {
                                            Text("LB")
                                        }
                                    }
                                    if (lastFmEnabled) {
                                        TextButton(onClick = {
                                            showLastFmDialog = true
                                            lastFmMessage = null
                                            scope.launch {
                                                runCatching { withContext(Dispatchers.IO) { client.getLastFmStatus() } }
                                                    .onSuccess { lastFmStatus = it }
                                                    .onFailure { lastFmMessage = it.message ?: "Failed to load status" }
                                            }
                                        }) {
                                            Text("Last.fm")
                                        }
                                    }
                                    TextButton(onClick = {
                                        val next = !offlineMode
                                        offlineMode = next
                                        prefs.edit().putBoolean("offline_mode", next).apply()
                                    }) {
                                        Text(if (offlineMode) "Offline" else "Online")
                                    }
                                    if (!offlineMode && tracks.isNotEmpty()) {
                                        TextButton(onClick = { scope.launch { runCatching { refreshLibrary() } } }) {
                                            Text("↻")
                                        }
                                    }
                                    if (visibleTracks.isNotEmpty()) {
                                        Button(onClick = { playFromList(visibleTracks.shuffled(), 0) }) {
                                            ShuffleIcon()
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            availableUpdate?.let { upd ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            updateError = null
                                            showUpdateDialog = true
                                        },
                                ) {
                                    Text(
                                        "Update available: ${upd.tagName} — Tap to install",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (isLoadingLibrary && tracks.isEmpty()) {
                                Text(
                                    "Loading library...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(artistsSummary, key = { it.name }) { ar ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedArtist = ar.name },
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            ArtworkImage(artworkId = ar.artworkId, client = client, size = 48.dp)
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    ar.name,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    "${ar.albumCount} albums · ${ar.trackCount} tracks",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val artistTracks = remember(tracks, artistName) {
                            tracks
                                .filter { it.artist.ifBlank { "Unknown Artist" } == artistName }
                                .sortedWith(compareBy({ it.albumTitle.lowercase() }, { it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))
                        }
                        val artistAlbumTitles = remember(artistTracks) {
                            artistTracks.map { it.albumTitle }.filter { it.isNotBlank() }.toSet()
                        }
                        val artistAlbums = remember(albums, artistName, artistAlbumTitles) {
                            albums
                                .filter { it.artistName == artistName || artistAlbumTitles.contains(it.title) }
                                .sortedBy { it.title.lowercase() }
                        }
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { selectedArtist = null }) {
                                Text("← Artists")
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(artistName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${artistAlbums.size} albums · ${artistTracks.size} tracks",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (artistTracks.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Button(onClick = { playFromList(artistTracks, 0, PlaySource.Artist(artistName)) }) {
                                            Text("Play")
                                        }
                                        TextButton(onClick = { playFromList(artistTracks.shuffled(), 0, PlaySource.Artist(artistName)) }) {
                                            ShuffleIcon()
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            availableUpdate?.let { upd ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            updateError = null
                                            showUpdateDialog = true
                                        },
                                ) {
                                    Text(
                                        "Update available: ${upd.tagName} — Tap to install",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (isLoadingLibrary && tracks.isEmpty()) {
                                Text(
                                    "Loading library...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (artistAlbums.size > 1) {
                                    item {
                                        Text(
                                            "Albums",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    items(artistAlbums, key = { "al-${it.id}" }) { al ->
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedAlbum = al
                                                    scope.launch {
                                                        albumTracks = withContext(Dispatchers.IO) {
                                                            client.getAlbumTracks(al.id)
                                                        }
                                                    }
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                ArtworkImage(artworkId = al.artworkId, client = client, size = 44.dp)
                                                Spacer(Modifier.width(12.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(al.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text("${al.trackCount} tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                        }
                                    }
                                    item {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "All Tracks",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                items(artistTracks.size, key = { "tr-${artistTracks[it].id}" }) { idx ->
                                    val tr = artistTracks[idx]
                                    val active = tr.id == nowPlaying?.id
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (active) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth().clickable { playFromList(artistTracks, idx, PlaySource.Artist(artistName)) },
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    tr.title,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    tr.albumTitle,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Text(
                                                formatTime(tr.durationMs),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            TextButton(onClick = { toggleFavorite(tr) }) {
                                                Text(if (favoriteTrackIds.contains(tr.id)) "♥" else "♡")
                                            }
                                            TextButton(onClick = { pendingPlaylistTrack = tr }) {
                                                Text("+")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Tab.Albums -> {
                    val album = selectedAlbum
                    if (album == null) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Albums (${sortedAlbums.size})",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = {
                                        albumSort = if (albumSort == AlbumSort.Artist) AlbumSort.Title else AlbumSort.Artist
                                    }) {
                                        Text("Sort: ${albumSort.label}")
                                    }
                                    if (tracks.isNotEmpty()) {
                                        Button(onClick = { playFromList(tracks.shuffled(), 0) }) {
                                            ShuffleIcon()
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            availableUpdate?.let { upd ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            updateError = null
                                            showUpdateDialog = true
                                        },
                                ) {
                                    Text(
                                        "Update available: ${upd.tagName} — Tap to install",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (isLoadingLibrary && tracks.isEmpty()) {
                                Text(
                                    "Loading library...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(sortedAlbums, key = { it.id }) { al ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .combinedClickable(
                                                onClick = {
                                                    selectedAlbum = al
                                                    scope.launch {
                                                        albumTracks = withContext(Dispatchers.IO) {
                                                            client.getAlbumTracks(al.id)
                                                        }
                                                    }
                                                },
                                                onLongClick = {
                                                    pendingAlbumMenu = al
                                                },
                                            ),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            ArtworkImage(
                                                artworkId = al.artworkId,
                                                client = client,
                                                size = 48.dp,
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    al.title,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    al.artistName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "${al.trackCount}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { selectedAlbum = null }) {
                                Text("← Albums")
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ArtworkImage(
                                    artworkId = album.artworkId,
                                    client = client,
                                    size = 72.dp,
                                )
                                Spacer(Modifier.width(14.dp))
                                Column {
                                    Text(album.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${album.artistName} · ${albumTracks.size} tracks",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            if (albumTracks.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { playFromList(albumTracks, 0, PlaySource.Album(album)) }) {
                                        Text("Play Album")
                                    }
                                    TextButton(onClick = { playFromList(albumTracks.shuffled(), 0, PlaySource.Album(album)) }) {
                                        Text("Shuffle Album")
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                            TrackList(
                                tracks = albumTracks,
                                activeTrackId = nowPlaying?.id,
                                favoriteTrackIds = favoriteTrackIds,
                                onToggleFavorite = { toggleFavorite(it) },
                                onSelect = { idx -> playFromList(albumTracks, idx, PlaySource.Album(album)) },
                                onAddToPlaylist = { pendingPlaylistTrack = it },
                            )
                        }
                    }
                }

                Tab.Tracks -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "Tracks (${sortedTracks.size})",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    trackSort = when (trackSort) {
                                        TrackSort.Artist -> TrackSort.Title
                                        TrackSort.Title -> TrackSort.Album
                                        TrackSort.Album -> TrackSort.Artist
                                    }
                                }) {
                                    Text("Sort: ${trackSort.label}")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (listenBrainzEnabled) {
                                        TextButton(onClick = {
                                            showListenBrainzDialog = true
                                            lbMessage = null
                                            scope.launch {
                                                runCatching { withContext(Dispatchers.IO) { client.getListenBrainzStatus() } }
                                                    .onSuccess { lbStatus = it }
                                                    .onFailure { lbMessage = it.message ?: "Failed to load status" }
                                            }
                                        }) {
                                            Text("LB")
                                        }
                                    }
                                    if (lastFmEnabled) {
                                        TextButton(onClick = {
                                            showLastFmDialog = true
                                            lastFmMessage = null
                                            scope.launch {
                                                runCatching { withContext(Dispatchers.IO) { client.getLastFmStatus() } }
                                                    .onSuccess { lastFmStatus = it }
                                                    .onFailure { lastFmMessage = it.message ?: "Failed to load status" }
                                            }
                                        }) {
                                            Text("Last.fm")
                                        }
                                    }
                                    TextButton(onClick = {
                                        val next = !offlineMode
                                        offlineMode = next
                                        prefs.edit().putBoolean("offline_mode", next).apply()
                                    }) {
                                        Text(if (offlineMode) "Offline" else "Online")
                                    }
                                    if (!offlineMode && tracks.isNotEmpty()) {
                                        TextButton(onClick = { scope.launch { runCatching { refreshLibrary() } } }) {
                                            Text("↻")
                                        }
                                    }
                                    if (visibleTracks.isNotEmpty()) {
                                        Button(onClick = { playFromList(visibleTracks.shuffled(), 0) }) {
                                            ShuffleIcon()
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        TrackList(
                            tracks = sortedTracks,
                            activeTrackId = nowPlaying?.id,
                            favoriteTrackIds = favoriteTrackIds,
                            onToggleFavorite = { toggleFavorite(it) },
                            onSelect = { idx -> playFromList(sortedTracks, idx, PlaySource.AllTracks) },
                            onAddToPlaylist = { pendingPlaylistTrack = it },
                        )
                    }
                }

                Tab.Playlists -> {
                    val pl = selectedPlaylist
                    if (pl == null) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Playlists (${playlists.size})",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = newPlaylistName,
                                    onValueChange = { newPlaylistName = it },
                                    placeholder = { Text("New playlist name") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(onClick = {
                                    val name = newPlaylistName.trim()
                                    if (name.isEmpty()) return@Button
                                    newPlaylistName = ""
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            client.createPlaylist(name)
                                            playlists = client.listPlaylists()
                                        }
                                    }
                                }) { Text("Create") }
                            }
                            Spacer(Modifier.height(10.dp))
                            availableUpdate?.let { upd ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            updateError = null
                                            showUpdateDialog = true
                                        },
                                ) {
                                    Text(
                                        "Update available: ${upd.tagName} — Tap to install",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (isLoadingLibrary && tracks.isEmpty()) {
                                Text(
                                    "Loading library...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(playlists, key = { it.id }) { item ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            selectedPlaylist = item
                                            scope.launch {
                                                selectedPlaylistTrackIds = withContext(Dispatchers.IO) {
                                                    client.getPlaylistTrackIds(item.id)
                                                }
                                            }
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.name, style = MaterialTheme.typography.titleMedium)
                                                Text(
                                                    "${item.itemCount} tracks · ${item.visibility}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                TextButton(onClick = {
                                                    val nextVis = when (item.visibility) {
                                                        "private" -> "shared"
                                                        "shared" -> "public"
                                                        else -> "private"
                                                    }
                                                    scope.launch {
                                                        val updated = withContext(Dispatchers.IO) {
                                                            client.updatePlaylistVisibility(item.id, item.name, nextVis)
                                                        }
                                                        if (updated != null) {
                                                            playlists = playlists.map {
                                                                if (it.id == item.id) it.copy(visibility = updated.visibility) else it
                                                            }
                                                        }
                                                    }
                                                }) { Text(item.visibility) }
                                                if (!item.name.equals("Favorites", ignoreCase = true)) {
                                                    TextButton(onClick = {
                                                        pendingDeletePlaylist = item
                                                    }) { Text("Delete") }
                                                }
                                            }
                                        }
                                    }
                                }
                                item(key = "history-header") {
                                    Spacer(Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text("Listening History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                        TextButton(
                                            enabled = !loadingHistory && !offlineMode,
                                            onClick = {
                                                loadingHistory = true
                                                scope.launch {
                                                    val (rec, top, never) = withContext(Dispatchers.IO) {
                                                        Triple(
                                                            client.getRecentlyPlayed(20),
                                                            client.getMostPlayed(20),
                                                            client.getNeverPlayed(20),
                                                        )
                                                    }
                                                    recentHistory = rec
                                                    mostPlayed = top
                                                    neverPlayed = never
                                                    loadingHistory = false
                                                }
                                            },
                                        ) {
                                            Text(if (loadingHistory) "Loading..." else if (recentHistory.isEmpty() && mostPlayed.isEmpty()) "Load" else "Refresh")
                                        }
                                    }
                                }
                                if (recentHistory.isNotEmpty()) {
                                    item(key = "recent-title") {
                                        Text("Recently Played", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    itemsIndexed(recentHistory, key = { _, e -> "r-${e.trackId}" }) { _, entry ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(entry.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${entry.playCount}×", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (mostPlayed.isNotEmpty()) {
                                    item(key = "most-title") {
                                        Spacer(Modifier.height(6.dp))
                                        Text("Most Played", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    itemsIndexed(mostPlayed, key = { _, e -> "m-${e.trackId}" }) { _, entry ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(entry.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${entry.playCount}×", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (neverPlayed.isNotEmpty()) {
                                    item(key = "never-title") {
                                        Spacer(Modifier.height(6.dp))
                                        Text("Never Played", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    itemsIndexed(neverPlayed, key = { _, e -> "n-${e.trackId}" }) { _, entry ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    val idx = tracks.indexOfFirst { it.id == entry.trackId }
                                                    if (idx >= 0) playFromList(tracks, idx)
                                                }
                                                .padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(entry.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Play", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val plTracks = remember(selectedPlaylistTrackIds, tracks) {
                            val byId = tracks.associateBy { it.id }
                            selectedPlaylistTrackIds.mapNotNull { byId[it] }
                        }
                        Column(modifier = Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { selectedPlaylist = null }) { Text("← Playlists") }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                    Text("${plTracks.size} tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (plTracks.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Button(onClick = { playFromList(plTracks, 0, PlaySource.Playlist(pl)) }) { Text("Play") }
                                        TextButton(onClick = { playFromList(plTracks.shuffled(), 0, PlaySource.Playlist(pl)) }) { ShuffleIcon() }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            TrackList(
                                tracks = plTracks,
                                activeTrackId = nowPlaying?.id,
                                onSelect = { idx -> playFromList(plTracks, idx, PlaySource.Playlist(pl)) },
                            )
                        }
                    }
                }

                Tab.Search -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Spacer(Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                label = { Text("Track, album, artist...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                modifier = Modifier.height(56.dp),
                                onClick = {
                                    val q = search.trim()
                                    if (q.isEmpty()) return@Button
                                    scope.launch {
                                        searchResults = withContext(Dispatchers.IO) { client.searchTracks(q) }
                                    }
                                },
                            ) {
                                Text("Go")
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        TrackList(
                            tracks = searchResults,
                            activeTrackId = nowPlaying?.id,
                            favoriteTrackIds = favoriteTrackIds,
                            onToggleFavorite = { toggleFavorite(it) },
                            onSelect = { idx -> playFromList(searchResults, idx) },
                            onAddToPlaylist = { pendingPlaylistTrack = it },
                            onOpenArtist = { openArtistPage(it) },
                            onOpenAlbum = { openAlbumByTrack(it) },
                        )
                    }
                }

                Tab.Profile -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Account", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    meProfile?.username?.ifBlank { username } ?: username.ifBlank { "User" },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "${meProfile?.role ?: if (isAdmin) "admin" else "member"} · ${client.baseUrl}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Library", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${artistsSummary.size} artists · ${albums.size} albums · ${tracks.size} tracks · ${playlists.size} playlists · ${downloadedIds.size} offline",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        val next = !offlineMode
                                        offlineMode = next
                                        prefs.edit().putBoolean("offline_mode", next).apply()
                                    }) {
                                        Text(if (offlineMode) "Switch to Online" else "Switch to Offline")
                                    }
                                    if (!offlineMode) {
                                        TextButton(onClick = { scope.launch { runCatching { refreshLibrary() } } }) {
                                            Text("Refresh")
                                        }
                                    }
                                }
                            }
                        }
                        if (listenBrainzEnabled || lastFmEnabled) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Scrobbling", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (listenBrainzEnabled) {
                                            Button(onClick = {
                                                showListenBrainzDialog = true
                                                lbMessage = null
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { client.getListenBrainzStatus() } }
                                                        .onSuccess { lbStatus = it }
                                                        .onFailure { lbMessage = it.message ?: "Failed to load status" }
                                                }
                                            }) { Text("ListenBrainz") }
                                        }
                                        if (lastFmEnabled) {
                                            Button(onClick = {
                                                showLastFmDialog = true
                                                lastFmMessage = null
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { client.getLastFmStatus() } }
                                                        .onSuccess { lastFmStatus = it }
                                                        .onFailure { lastFmMessage = it.message ?: "Failed to load status" }
                                                }
                                            }) { Text("Last.fm") }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                prefs.edit()
                                    .remove("access_token")
                                    .remove("refresh_token")
                                    .apply()
                                controller?.stop()
                                authed = false
                                tab = Tab.Artists
                            },
                        ) {
                            Text("Sign out")
                        }
                    }
                }
                    }
                }
            }
        }
    }

    val fullScreenTrack = nowPlaying
    if (showNowPlaying && fullScreenTrack != null) {
        NowPlayingScreen(
            track = fullScreenTrack,
            client = client,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs.coerceAtLeast(fullScreenTrack.durationMs),
            repeatMode = repeatMode,
            queuePosition = if (activeQueueTracks.isNotEmpty() && queueEngine.currentIndex >= 0) {
                "${queueEngine.currentIndex + 1} / ${activeQueueTracks.size}"
            } else {
                ""
            },
            onClose = { showNowPlaying = false },
            onCycleRepeat = { repeatMode = queueEngine.cycleRepeatMode() },
            onPrev = { playPrevInQueue() },
            onNext = { playNextInQueue() },
            onTogglePlay = {
                val c = controller ?: return@NowPlayingScreen
                if (c.isPlaying) c.pause() else c.play()
            },
            onSeekPreview = { targetMs ->
                isSeeking = true
                positionMs = targetMs
            },
            onSeekCommit = {
                isSeeking = false
                seekToPosition(positionMs)
            },
            onAddToPlaylist = { pendingPlaylistTrack = fullScreenTrack },
            isFavorite = favoriteTrackIds.contains(fullScreenTrack.id),
            onToggleFavorite = { toggleFavorite(fullScreenTrack) },
            isDownloaded = downloadedIds.contains(fullScreenTrack.id),
            isDownloading = downloadingIds.contains(fullScreenTrack.id),
            onToggleDownload = { toggleOfflineDownload(fullScreenTrack) },
            onOpenSource = { openPlaySource() },
            onOpenArtist = {
                val firstArtist = fullScreenTrack.artist.split(",").firstOrNull()?.trim().orEmpty().ifEmpty { "Unknown Artist" }
                openArtistPage(firstArtist)
            },
        )
    }

    val trackToAdd = pendingPlaylistTrack
    if (trackToAdd != null) {
        AlertDialog(
            onDismissRequest = { pendingPlaylistTrack = null },
            title = { Text("Add to playlist") },
            text = {
                if (playlists.isEmpty()) {
                    Text("No playlists yet. Create one in the Playlists tab.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            trackToAdd.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        playlists.forEach { pl ->
                            TextButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    pendingPlaylistTrack = null
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            val ids = client.getPlaylistTrackIds(pl.id)
                                            if (!ids.contains(trackToAdd.id)) {
                                                client.replacePlaylistItems(pl.id, ids + trackToAdd.id)
                                            }
                                            playlists = client.listPlaylists()
                                            if (selectedPlaylist?.id == pl.id) {
                                                selectedPlaylistTrackIds = client.getPlaylistTrackIds(pl.id)
                                            }
                                        }
                                    }
                                },
                            ) {
                                Text("${pl.name} (${pl.itemCount})")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingPlaylistTrack = null }) { Text("Close") }
            },
        )
    }

    val playlistToDelete = pendingDeletePlaylist
    if (playlistToDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDeletePlaylist = null },
            title = { Text("Delete playlist?") },
            text = { Text("Delete \"${playlistToDelete.name}\" (${playlistToDelete.itemCount} tracks)?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePlaylist = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                client.deletePlaylist(playlistToDelete.id)
                                playlists = client.listPlaylists()
                            }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlaylist = null }) { Text("Cancel") }
            },
        )
    }

    val menuAlbum = pendingAlbumMenu
    if (menuAlbum != null) {
        AlertDialog(
            onDismissRequest = { pendingAlbumMenu = null },
            title = { Text(menuAlbum.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            pendingAlbumMenu = null
                            scope.launch {
                                val list = withContext(Dispatchers.IO) { client.getAlbumTracks(menuAlbum.id) }
                                if (list.isNotEmpty()) playFromList(list, 0, PlaySource.Album(menuAlbum, selectedArtist))
                            }
                        },
                    ) { Text("Play Album") }
                    TextButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            pendingAlbumMenu = null
                            scope.launch {
                                val list = withContext(Dispatchers.IO) { client.getAlbumTracks(menuAlbum.id) }
                                if (list.isNotEmpty()) playFromList(list.shuffled(), 0, PlaySource.Album(menuAlbum, selectedArtist))
                            }
                        },
                    ) { Text("Shuffle Album") }
                    if (isAdmin && menuAlbum.artworkId.isEmpty()) {
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                pendingAlbumMenu = null
                                scope.launch {
                                    val fetched = withContext(Dispatchers.IO) { client.fetchAlbumArtwork(menuAlbum.id) }
                                    if (fetched != null) runCatching { refreshLibrary() }
                                }
                            },
                        ) { Text("Fetch Cover Art") }
                    }
                    if (isAdmin) {
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                pendingUploadAlbumId = menuAlbum.id
                                pendingAlbumMenu = null
                                coverPickerLauncher.launch("image/*")
                            },
                        ) { Text("Upload Cover Art") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingAlbumMenu = null }) { Text("Close") }
            },
        )
    }

    val upd = availableUpdate
    if (showUpdateDialog && upd != null) {
        AlertDialog(
            onDismissRequest = { if (!downloadingUpdate) showUpdateDialog = false },
            title = { Text("Update ${upd.tagName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (upd.notes.isNotBlank()) {
                        Text(upd.notes.take(400), style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("A newer version of enfilade is available.", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (downloadingUpdate) {
                        Text("Downloading APK...", color = MaterialTheme.colorScheme.primary)
                    }
                    updateError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !downloadingUpdate,
                    onClick = {
                        downloadingUpdate = true
                        updateError = null
                        scope.launch {
                            val apkFile = java.io.File(context.cacheDir, "updates/enfilade-${upd.version}.apk")
                            val ok = withContext(Dispatchers.IO) {
                                UpdateChecker.downloadApk(upd.apkUrl, apkFile)
                            }
                            downloadingUpdate = false
                            if (!ok) {
                                updateError = "Download failed. Try again later."
                                return@launch
                            }
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                apkFile,
                            )
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "application/vnd.android.package-archive")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(intent) }
                                .onSuccess { showUpdateDialog = false }
                                .onFailure { updateError = "Could not launch installer: ${it.message}" }
                        }
                    },
                ) {
                    Text(if (downloadingUpdate) "Downloading..." else "Download & Install")
                }
            },
            dismissButton = {
                TextButton(enabled = !downloadingUpdate, onClick = { showUpdateDialog = false }) {
                    Text("Later")
                }
            },
        )
    }

    if (showLastFmDialog) {
        AlertDialog(
            onDismissRequest = { if (!lastFmBusy) showLastFmDialog = false },
            title = { Text("Last.fm Scrobbling") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val st = lastFmStatus
                    Text(
                        when {
                            st?.connected == true && st.username.isNotBlank() -> "Connected as ${st.username}"
                            st?.connected == true -> "Connected"
                            else -> "Not connected"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (st != null && !st.serverEnabled) {
                        Text(
                            "Server Last.fm API credentials are not configured.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = lastFmUsernameInput,
                        onValueChange = { lastFmUsernameInput = it },
                        label = { Text("Last.fm username (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = lastFmSessionKeyInput,
                        onValueChange = { lastFmSessionKeyInput = it },
                        label = { Text("Session key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (st?.connected == true) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                enabled = !lastFmBusy,
                                onClick = {
                                    lastFmBusy = true
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { client.flushScrobbles() } }
                                            .onSuccess { res ->
                                                lastFmMessage = if (res != null) {
                                                    "Flush: ${res.accepted} accepted, ${res.skipped} skipped, ${res.ignored} ignored"
                                                } else {
                                                    "Flush returned empty response"
                                                }
                                            }
                                            .onFailure { lastFmMessage = it.message ?: "Flush failed" }
                                        lastFmBusy = false
                                    }
                                },
                            ) { Text("Flush now") }
                            TextButton(
                                enabled = !lastFmBusy,
                                onClick = {
                                    lastFmBusy = true
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { client.deleteLastFmAccount() } }
                                            .onSuccess {
                                                lastFmStatus = org.enfilade.mobile.api.LastFmStatusDto(
                                                    serverEnabled = lastFmStatus?.serverEnabled ?: false,
                                                    connected = false,
                                                    username = "",
                                                )
                                                lastFmMessage = "Unlinked"
                                            }
                                            .onFailure { lastFmMessage = it.message ?: "Failed to unlink" }
                                        lastFmBusy = false
                                    }
                                },
                            ) { Text("Disconnect") }
                        }
                    }
                    lastFmMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !lastFmBusy && lastFmSessionKeyInput.isNotBlank(),
                    onClick = {
                        val sk = lastFmSessionKeyInput.trim()
                        val user = lastFmUsernameInput.trim()
                        lastFmBusy = true
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { client.setLastFmAccount(sk, user) } }
                                .onSuccess { st ->
                                    if (st != null) lastFmStatus = st
                                    lastFmSessionKeyInput = ""
                                    lastFmMessage = "Last.fm account linked"
                                }
                                .onFailure { lastFmMessage = it.message ?: "Failed to link Last.fm" }
                            lastFmBusy = false
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(enabled = !lastFmBusy, onClick = { showLastFmDialog = false }) {
                    Text("Close")
                }
            },
        )
    }

    if (showListenBrainzDialog) {
        AlertDialog(
            onDismissRequest = { if (!lbBusy) showListenBrainzDialog = false },
            title = { Text("ListenBrainz Scrobbling") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val st = lbStatus
                    Text(
                        when {
                            st?.connected == true && st.username.isNotBlank() -> "Connected as ${st.username}"
                            st?.connected == true -> "Connected"
                            else -> "Not connected"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = lbUsernameInput,
                        onValueChange = { lbUsernameInput = it },
                        label = { Text("ListenBrainz username (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = lbTokenInput,
                        onValueChange = { lbTokenInput = it },
                        label = { Text("User token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (st?.connected == true) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                enabled = !lbBusy,
                                onClick = {
                                    lbBusy = true
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { client.flushListenBrainz() } }
                                            .onSuccess { res ->
                                                lbMessage = if (res != null) {
                                                    "Flush: ${res.accepted} accepted, ${res.skipped} skipped"
                                                } else {
                                                    "Flush returned empty response"
                                                }
                                            }
                                            .onFailure { lbMessage = it.message ?: "Flush failed" }
                                        lbBusy = false
                                    }
                                },
                            ) { Text("Flush now") }
                            TextButton(
                                enabled = !lbBusy,
                                onClick = {
                                    lbBusy = true
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { client.deleteListenBrainzAccount() } }
                                            .onSuccess {
                                                lbStatus = org.enfilade.mobile.api.ListenBrainzStatusDto(connected = false, username = "")
                                                lbMessage = "Unlinked"
                                            }
                                            .onFailure { lbMessage = it.message ?: "Failed to unlink" }
                                        lbBusy = false
                                    }
                                },
                            ) { Text("Disconnect") }
                        }
                    }
                    lbMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !lbBusy && lbTokenInput.isNotBlank(),
                    onClick = {
                        val tok = lbTokenInput.trim()
                        val user = lbUsernameInput.trim()
                        lbBusy = true
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { client.setListenBrainzAccount(tok, user) } }
                                .onSuccess { st ->
                                    if (st != null) lbStatus = st
                                    lbTokenInput = ""
                                    lbMessage = "ListenBrainz account linked"
                                }
                                .onFailure { lbMessage = it.message ?: "Failed to link ListenBrainz" }
                            lbBusy = false
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(enabled = !lbBusy, onClick = { showListenBrainzDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
private fun TrackList(
    tracks: List<TrackDto>,
    activeTrackId: String?,
    onSelect: (Int) -> Unit,
    favoriteTrackIds: Set<String> = emptySet(),
    onToggleFavorite: ((TrackDto) -> Unit)? = null,
    onAddToPlaylist: ((TrackDto) -> Unit)? = null,
    onOpenArtist: ((String) -> Unit)? = null,
    onOpenAlbum: ((TrackDto) -> Unit)? = null,
) {
    LazyColumn {
        itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
            val isActive = track.id == activeTrackId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(index) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            track.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (onOpenArtist != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onOpenArtist != null) Modifier.clickable { onOpenArtist(track.artist) } else Modifier,
                        )
                        if (track.albumTitle.isNotEmpty() && onOpenAlbum != null) {
                            Text(
                                " · ",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                track.albumTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).clickable { onOpenAlbum(track) },
                            )
                        }
                        if (track.codec.isNotEmpty()) {
                            Text(
                                " · ${track.codec.uppercase()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    formatTime(track.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onToggleFavorite != null) {
                    TextButton(onClick = { onToggleFavorite(track) }) {
                        Text(if (favoriteTrackIds.contains(track.id)) "♥" else "♡")
                    }
                }
                if (onAddToPlaylist != null) {
                    TextButton(onClick = { onAddToPlaylist(track) }) {
                        Text("+")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

@Composable
private fun ArtworkImage(
    artworkId: String,
    client: EnfiladeClient,
    size: Dp,
) {
    var bitmap by remember(artworkId) { mutableStateOf(artworkCache.get(artworkId)) }
    LaunchedEffect(artworkId) {
        if (artworkId.isNotEmpty() && bitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                val bytes = client.fetchArtworkBytes(artworkId) ?: return@withContext null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
            if (loaded != null) {
                artworkCache.put(artworkId, loaded)
                bitmap = loaded
            }
        }
    }
    val img = bitmap
    if (img != null) {
        Image(
            bitmap = img,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(8.dp)),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text("♪", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MiniPlayerBar(
    track: TrackDto,
    client: EnfiladeClient,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onOpen: () -> Unit,
    onNext: () -> Unit,
    onTogglePlay: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().clickable { onOpen() },
    ) {
        Column {
            if (durationMs > 0L) {
                val progress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.surface)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .height(2.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtworkImage(
                    artworkId = track.artworkId,
                    client = client,
                    size = 44.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onTogglePlay) {
                    Text(if (isPlaying) "Pause" else "Play")
                }
                TextButton(onClick = onNext) {
                    Text("⏭")
                }
            }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    track: TrackDto,
    client: EnfiladeClient,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    repeatMode: RepeatMode,
    queuePosition: String,
    onClose: () -> Unit,
    onCycleRepeat: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: () -> Unit,
    onAddToPlaylist: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onToggleDownload: () -> Unit,
    onOpenSource: () -> Unit,
    onOpenArtist: () -> Unit,
) {
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 150.dp.toPx() } }
    var rawDragPx by remember { mutableStateOf(0f) }
    val animatedOffsetPx by animateFloatAsState(targetValue = rawDragPx, label = "npDragOffset")
    val dragProgress = (rawDragPx / (dismissThresholdPx * 1.5f)).coerceIn(0f, 1f)

    Surface(
        color = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = (dragProgress * 28f).dp, topEnd = (dragProgress * 28f).dp),
        tonalElevation = if (rawDragPx > 0f) 8.dp else 0.dp,
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, animatedOffsetPx.roundToInt()) }
            .pointerInput(dismissThresholdPx) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (rawDragPx >= dismissThresholdPx) {
                            rawDragPx = 0f
                            onClose()
                        } else {
                            rawDragPx = 0f
                        }
                    },
                    onDragCancel = { rawDragPx = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        rawDragPx = (rawDragPx + dragAmount).coerceAtLeast(0f)
                    },
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onClose) {
                    Text("↓ Close")
                }
                if (queuePosition.isNotEmpty()) {
                    Text(
                        queuePosition,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onToggleDownload, enabled = !isDownloading) {
                        Text(
                            when {
                                isDownloading -> "…"
                                isDownloaded -> "✓ Offline"
                                else -> "↓"
                            },
                        )
                    }
                    TextButton(onClick = onToggleFavorite) {
                        Text(if (isFavorite) "♥" else "♡", style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(onClick = onAddToPlaylist) {
                        Text("+ Playlist")
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ArtworkImage(
                    artworkId = track.artworkId,
                    client = client,
                    size = 280.dp,
                )
                Spacer(Modifier.height(24.dp))
                Text(
                    track.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpenSource() },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    track.artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpenArtist() },
                )
                if (track.albumTitle.isNotEmpty() || track.codec.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        listOfNotNull(
                            track.albumTitle.ifBlank { null },
                            track.codec.ifBlank { null }?.uppercase(),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                if (durationMs > 0L) {
                    Slider(
                        value = positionMs.coerceIn(0L, durationMs).toFloat(),
                        onValueChange = { onSeekPreview(it.toLong()) },
                        onValueChangeFinished = onSeekCommit,
                        valueRange = 0f..durationMs.toFloat(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(formatTime(positionMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatTime(durationMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = onCycleRepeat) {
                        Text(
                            when (repeatMode) {
                                RepeatMode.Off -> "↻ Off"
                                RepeatMode.All -> "↻ All"
                                RepeatMode.One -> "↻ 1"
                            },
                        )
                    }
                    TextButton(onClick = onPrev) { Text("⏮", style = MaterialTheme.typography.titleLarge) }
                    Button(
                        onClick = onTogglePlay,
                        modifier = Modifier.height(56.dp),
                    ) {
                        Text(if (isPlaying) "Pause" else "Play", style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(onClick = onNext) { Text("⏭", style = MaterialTheme.typography.titleLarge) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ShuffleIcon(size: Dp = 18.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val p1 = Path().apply {
            moveTo(w * 0.12f, h * 0.28f)
            lineTo(w * 0.30f, h * 0.28f)
            lineTo(w * 0.68f, h * 0.72f)
            lineTo(w * 0.88f, h * 0.72f)
        }
        val p2 = Path().apply {
            moveTo(w * 0.12f, h * 0.72f)
            lineTo(w * 0.30f, h * 0.72f)
            lineTo(w * 0.68f, h * 0.28f)
            lineTo(w * 0.88f, h * 0.28f)
        }
        val a1 = Path().apply {
            moveTo(w * 0.76f, h * 0.15f)
            lineTo(w * 0.89f, h * 0.28f)
            lineTo(w * 0.76f, h * 0.41f)
        }
        val a2 = Path().apply {
            moveTo(w * 0.76f, h * 0.59f)
            lineTo(w * 0.89f, h * 0.72f)
            lineTo(w * 0.76f, h * 0.85f)
        }
        drawPath(p1, color = tint, style = stroke)
        drawPath(p2, color = tint, style = stroke)
        drawPath(a1, color = tint, style = stroke)
        drawPath(a2, color = tint, style = stroke)
    }
}
