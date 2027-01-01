package org.enfilade.mobile.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import org.enfilade.mobile.MainActivity
import org.enfilade.mobile.api.AlbumDto
import org.enfilade.mobile.api.EnfiladeClient
import org.enfilade.mobile.api.TrackDto

/**
 * Shared in-memory snapshot populated by MainActivity so Android Auto can
 * browse Albums and Tracks directly through EnfiladeMediaService.
 */
object EnfiladeLibraryCache {
    @Volatile var client: EnfiladeClient? = null
    @Volatile var albums: List<AlbumDto> = emptyList()
    @Volatile var tracks: List<TrackDto> = emptyList()
    @Volatile var onSkipNext: (() -> Unit)? = null
    @Volatile var onSkipPrevious: (() -> Unit)? = null
}

/**
 * Media3 MediaLibraryService providing:
 * - Background playback with automatic audio focus handling
 * - Lock-screen & Bluetooth media controls
 * - Android Auto browsable media tree (sideload-ready via Developer Mode)
 */
class EnfiladeMediaService : MediaLibraryService() {
    private var mediaLibrarySession: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        // Expose Next/Previous commands in system media notification even when ExoPlayer
        // currently holds only one MediaItem (the app manages the queue via QueueEngine).
        val player = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                -> true
                else -> super.isCommandAvailable(command)
            }

            override fun seekToNext() {
                EnfiladeLibraryCache.onSkipNext?.invoke() ?: super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                EnfiladeLibraryCache.onSkipNext?.invoke() ?: super.seekToNextMediaItem()
            }

            override fun seekToPrevious() {
                EnfiladeLibraryCache.onSkipPrevious?.invoke() ?: super.seekToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                EnfiladeLibraryCache.onSkipPrevious?.invoke() ?: super.seekToPreviousMediaItem()
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, player, libraryCallback)
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaLibrarySession?.player ?: return
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaLibrarySession?.run {
            player.release()
            release()
            mediaLibrarySession = null
        }
        super.onDestroy()
    }

    private fun browsableItem(id: String, title: String, subtitle: String? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build(),
            )
            .build()

    private fun playableItem(track: TrackDto): MediaItem =
        MediaItem.Builder()
            .setMediaId("track:${track.id}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.albumTitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            )
            .build()

    private fun paginate(items: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        if (pageSize <= 0) return ImmutableList.copyOf(items)
        val from = (page * pageSize).coerceAtLeast(0).coerceAtMost(items.size)
        val to = (from + pageSize).coerceAtMost(items.size)
        return ImmutableList.copyOf(items.subList(from, to))
    }

    private val libraryCallback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return Futures.immediateFuture(LibraryResult.ofItem(browsableItem("root", "enfilade"), params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return when {
                parentId == "root" -> {
                    val nodes = listOf(
                        browsableItem("albums", "Albums", "${EnfiladeLibraryCache.albums.size}"),
                        browsableItem("tracks", "Tracks", "${EnfiladeLibraryCache.tracks.size}"),
                    )
                    Futures.immediateFuture(LibraryResult.ofItemList(paginate(nodes, page, pageSize), params))
                }

                parentId == "albums" -> {
                    val nodes = EnfiladeLibraryCache.albums
                        .sortedWith(compareBy({ it.artistName.lowercase() }, { it.title.lowercase() }))
                        .map { browsableItem("album:${it.id}", it.title, it.artistName) }
                    Futures.immediateFuture(LibraryResult.ofItemList(paginate(nodes, page, pageSize), params))
                }

                parentId == "tracks" -> {
                    val nodes = EnfiladeLibraryCache.tracks
                        .sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
                        .map { playableItem(it) }
                    Futures.immediateFuture(LibraryResult.ofItemList(paginate(nodes, page, pageSize), params))
                }

                parentId.startsWith("album:") -> {
                    val albumId = parentId.removePrefix("album:")
                    val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
                    Thread {
                        val api = EnfiladeLibraryCache.client
                        val tracks = api?.getAlbumTracks(albumId).orEmpty()
                        val items = paginate(tracks.map { playableItem(it) }, page, pageSize)
                        future.set(LibraryResult.ofItemList(items, params))
                    }.start()
                    future
                }

                else -> Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val future = SettableFuture.create<MutableList<MediaItem>>()
            Thread {
                val api = EnfiladeLibraryCache.client
                val trackById = EnfiladeLibraryCache.tracks.associateBy { it.id }
                val resolved = mediaItems.map { item ->
                    if (item.localConfiguration != null) {
                        item
                    } else {
                        val rawId = item.mediaId.removePrefix("track:")
                        val codec = trackById[rawId]?.codec.orEmpty()
                        val url = api?.issueStreamUrl(rawId, codec)
                        if (url != null) {
                            item.buildUpon().setUri(url).build()
                        } else {
                            item
                        }
                    }
                }.toMutableList()
                future.set(resolved)
            }.start()
            return future
        }
    }
}
