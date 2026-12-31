package org.enfilade.mobile

import android.content.ComponentName
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.enfilade.mobile.api.AlbumDto
import org.enfilade.mobile.api.EnfiladeClient
import org.enfilade.mobile.api.TrackDto
import org.enfilade.mobile.playback.EnfiladeLibraryCache
import org.enfilade.mobile.playback.EnfiladeMediaService
import org.enfilade.mobile.player.QueueEngine
import org.enfilade.mobile.player.QueueItem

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

private enum class Tab(val label: String) {
    Albums("Albums"),
    Tracks("Tracks"),
    Search("Search"),
}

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

    var serverUrl by remember { mutableStateOf(prefs.getString("server_url", "http://127.0.0.1:8081") ?: "http://127.0.0.1:8081") }
    var username by remember { mutableStateOf(prefs.getString("username", "admin") ?: "admin") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var authed by remember { mutableStateOf(false) }
    var restoringSession by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var tab by remember { mutableStateOf(Tab.Albums) }
    var albums by remember { mutableStateOf<List<AlbumDto>>(emptyList()) }
    var albumSort by remember { mutableStateOf(AlbumSort.Artist) }
    var selectedAlbum by remember { mutableStateOf<AlbumDto?>(null) }
    var albumTracks by remember { mutableStateOf<List<TrackDto>>(emptyList()) }
    var tracks by remember { mutableStateOf<List<TrackDto>>(emptyList()) }
    var trackSort by remember { mutableStateOf(TrackSort.Artist) }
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

    val sortedAlbums = remember(albums, albumSort) {
        when (albumSort) {
            AlbumSort.Artist -> albums.sortedWith(compareBy({ it.artistName.lowercase() }, { it.title.lowercase() }))
            AlbumSort.Title -> albums.sortedBy { it.title.lowercase() }
        }
    }

    val sortedTracks = remember(tracks, trackSort) {
        when (trackSort) {
            TrackSort.Artist -> tracks.sortedWith(compareBy({ it.artist.lowercase() }, { it.albumTitle.lowercase() }, { it.title.lowercase() }))
            TrackSort.Title -> tracks.sortedBy { it.title.lowercase() }
            TrackSort.Album -> tracks.sortedWith(compareBy({ it.albumTitle.lowercase() }, { it.artist.lowercase() }, { it.title.lowercase() }))
        }
    }

    fun startTrackAtIndex(list: List<TrackDto>, index: Int, startMs: Long = 0L) {
        val c = controller ?: return
        val target = list.getOrNull(index) ?: return
        val isTranscodedAlac = target.codec.equals("alac", ignoreCase = true)
        nowPlaying = target
        transcodeOffsetMs = if (isTranscodedAlac) startMs else 0L
        positionMs = startMs
        durationMs = target.durationMs
        scope.launch {
            val url = withContext(Dispatchers.IO) {
                client.issueStreamUrl(target.id, target.codec, if (isTranscodedAlac) startMs else 0L)
            } ?: return@launch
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

    LaunchedEffect(Unit) {
        val savedAccess = prefs.getString("access_token", "").orEmpty()
        val savedRefresh = prefs.getString("refresh_token", "").orEmpty()
        if (savedAccess.isNotEmpty() || savedRefresh.isNotEmpty()) {
            restoringSession = true
            client.baseUrl = serverUrl.trim()
            client.restoreSession(savedAccess, savedRefresh)
            val (loadedAlbums, loadedTracks) = withContext(Dispatchers.IO) {
                if (savedAccess.isEmpty() && savedRefresh.isNotEmpty()) {
                    if (!client.refreshSession()) return@withContext emptyList<AlbumDto>() to emptyList<TrackDto>()
                }
                client.listAllAlbums() to client.listAllTracks()
            }
            if (loadedAlbums.isNotEmpty() || loadedTracks.isNotEmpty()) {
                albums = loadedAlbums
                tracks = loadedTracks
                EnfiladeLibraryCache.client = client
                EnfiladeLibraryCache.albums = loadedAlbums
                EnfiladeLibraryCache.tracks = loadedTracks
                authed = true
            }
            restoringSession = false
        }
    }

    fun playFromList(list: List<TrackDto>, startIndex: Int) {
        activeQueueTracks = list
        queueEngine.load(list.map { QueueItem(it.id, it.title, it.artist, it.durationMs) }, startIndex)
        startTrackAtIndex(list, startIndex)
    }

    fun playNextInQueue() {
        if (queueEngine.next()) {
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

    // Track MediaController state & auto-advance queue on track end.
    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    playNextInQueue()
                }
            }
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }

    LaunchedEffect(controller, isPlaying, isSeeking, transcodeOffsetMs) {
        val c = controller ?: return@LaunchedEffect
        while (true) {
            if (!isSeeking) {
                positionMs = (transcodeOffsetMs + c.currentPosition).coerceAtLeast(0L)
            }
            val d = c.duration
            if (d > 0L && transcodeOffsetMs == 0L) durationMs = d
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
                enabled = !restoringSession,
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
                            val (loadedAlbums, loadedTracks) = withContext(Dispatchers.IO) {
                                client.listAllAlbums() to client.listAllTracks()
                            }
                            albums = loadedAlbums
                            tracks = loadedTracks
                            EnfiladeLibraryCache.client = client
                            EnfiladeLibraryCache.albums = loadedAlbums
                            EnfiladeLibraryCache.tracks = loadedTracks
                            authed = true
                        } else {
                            error = client.lastError ?: "Login failed. Check URL and credentials."
                        }
                    }
                },
            ) {
                Text(if (restoringSession) "Restoring session..." else "Connect & Sign In")
            }
        }
        return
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
                        onPrev = { playPrevInQueue() },
                        onNext = { playNextInQueue() },
                        onTogglePlay = {
                            val c = controller ?: return@MiniPlayerBar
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
                    )
                }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = {
                                tab = t
                                if (t != Tab.Albums) selectedAlbum = null
                            },
                            icon = {
                                val glyph = when (t) {
                                    Tab.Albums -> "◉"
                                    Tab.Tracks -> "♪"
                                    Tab.Search -> "⌕"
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
            when (tab) {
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
                                            Text("Shuffle")
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(sortedAlbums, key = { it.id }) { al ->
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
                                Button(onClick = { playFromList(albumTracks, 0) }) {
                                    Text("Play Album")
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                            TrackList(
                                tracks = albumTracks,
                                activeTrackId = nowPlaying?.id,
                                onSelect = { idx -> playFromList(albumTracks, idx) },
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
                                if (tracks.isNotEmpty()) {
                                    Button(onClick = { playFromList(tracks.shuffled(), 0) }) {
                                        Text("Shuffle")
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        TrackList(
                            tracks = sortedTracks,
                            activeTrackId = nowPlaying?.id,
                            onSelect = { idx -> playFromList(sortedTracks, idx) },
                        )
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
                            onSelect = { idx -> playFromList(searchResults, idx) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackList(
    tracks: List<TrackDto>,
    activeTrackId: String?,
    onSelect: (Int) -> Unit,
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
                    Text(
                        "${track.artist}${if (track.codec.isNotEmpty()) " · ${track.codec.uppercase()}" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    formatTime(track.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ArtworkImage(
                    artworkId = track.artworkId,
                    client = client,
                    size = 40.dp,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${track.artist}${if (track.codec.isNotEmpty()) " · ${track.codec.uppercase()}" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onPrev) { Text("⏮") }
                    Button(onClick = onTogglePlay) {
                        Text(if (isPlaying) "Pause" else "Play")
                    }
                    TextButton(onClick = onNext) { Text("⏭") }
                }
            }
            if (durationMs > 0L) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatTime(positionMs), style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = positionMs.coerceIn(0L, durationMs).toFloat(),
                        onValueChange = { onSeekPreview(it.toLong()) },
                        onValueChangeFinished = onSeekCommit,
                        valueRange = 0f..durationMs.toFloat(),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Text(formatTime(durationMs), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
