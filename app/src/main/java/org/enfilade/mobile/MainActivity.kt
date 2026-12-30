package org.enfilade.mobile

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.enfilade.mobile.api.EnfiladeClient
import org.enfilade.mobile.api.TrackDto
import org.enfilade.mobile.playback.EnfiladeMediaService

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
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
    val client = remember { EnfiladeClient() }

    var serverUrl by remember { mutableStateOf("http://127.0.0.1:8081") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var authed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var tracks by remember { mutableStateOf<List<TrackDto>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var nowPlaying by remember { mutableStateOf<TrackDto?>(null) }
    var controller by remember { mutableStateOf<MediaController?>(null) }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, EnfiladeMediaService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
        onDispose { MediaController.releaseFuture(future) }
    }

    if (!authed) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("enfilade", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("Server URL") },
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
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    error = null
                    client.baseUrl = serverUrl.trim()
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { client.login(username.trim(), password) }
                        if (ok) {
                            password = ""
                            tracks = withContext(Dispatchers.IO) { client.listTracks() }
                            authed = true
                        } else {
                            error = "Login failed. Check URL and credentials."
                        }
                    }
                },
            ) {
                Text("Connect & Sign In")
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search") },
                modifier = Modifier.weight(1f),
            )
            Button(onClick = {
                scope.launch {
                    tracks = withContext(Dispatchers.IO) {
                        if (search.isBlank()) client.listTracks() else client.searchTracks(search.trim())
                    }
                }
            }) {
                Text("Go")
            }
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(tracks) { _, track ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch {
                                val url = withContext(Dispatchers.IO) { client.issueStreamUrl(track.id) } ?: return@launch
                                val item = MediaItem.Builder()
                                    .setMediaId(track.id)
                                    .setUri(url)
                                    .setMediaMetadata(
                                        MediaMetadata.Builder()
                                            .setTitle(track.title)
                                            .setArtist(track.artist)
                                            .setAlbumTitle(track.albumTitle)
                                            .build(),
                                    )
                                    .build()
                                controller?.run {
                                    setMediaItem(item)
                                    prepare()
                                    play()
                                }
                                nowPlaying = track
                            }
                        }
                        .padding(vertical = 10.dp),
                ) {
                    Text(track.title, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${track.artist}${if (track.codec.isNotEmpty()) " · ${track.codec.uppercase()}" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                HorizontalDivider()
            }
        }

        nowPlaying?.let { np ->
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(np.title, style = MaterialTheme.typography.titleSmall)
                    Text(np.artist, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = {
                    val c = controller ?: return@Button
                    if (c.isPlaying) c.pause() else c.play()
                }) {
                    Text("Play/Pause")
                }
            }
        }
    }
}
