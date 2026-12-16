package com.example.musicplayer

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PlayerUi(
    val hasMedia: Boolean = false,
    val mediaId: String = "",
    val title: String = "",
    val artist: String = "",
    val artwork: Uri? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0
)

data class QueueEntry(
    val mediaId: String,
    val title: String,
    val artist: String,
    val artwork: Uri?
)

class MusicViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    private val _favorites = MutableStateFlow<Set<Long>>(
        (prefs.getStringSet("favs", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()
    )
    val favorites: StateFlow<Set<Long>> = _favorites.asStateFlow()

    private val _accent = MutableStateFlow(prefs.getInt("accent", 0xFF8B5CF6.toInt()))
    val accent: StateFlow<Int> = _accent.asStateFlow()

    private val _softDark = MutableStateFlow(prefs.getBoolean("softDark", false))
    val softDark: StateFlow<Boolean> = _softDark.asStateFlow()

    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()

    private val _queueIndex = MutableStateFlow(0)
    val queueIndex: StateFlow<Int> = _queueIndex.asStateFlow()

    private var controller: MediaController? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refresh(player)
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                refreshQueue(player)
            }
        }
    }

    init {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            val c = future.get()
            controller = c
            c.addListener(listener)
            refresh(c)
            refreshQueue(c)
        }, ContextCompat.getMainExecutor(app))

        viewModelScope.launch {
            while (true) {
                controller?.let { if (it.isPlaying) refresh(it) }
                delay(500)
            }
        }
    }

    fun loadSongs() {
        viewModelScope.launch { _songs.value = SongRepository.loadSongs(getApplication()) }
    }

    private fun Song.toMediaItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setArtworkUri(artworkUri)
                    .build()
            ).build()

    private fun toast(msg: String) =
        Toast.makeText(getApplication<Application>(), msg, Toast.LENGTH_SHORT).show()

    /** Plays [index] of [list] (the list the user is currently looking at). */
    fun play(list: List<Song>, index: Int) {
        val c = controller ?: return
        c.setMediaItems(list.map { it.toMediaItem() }, index, 0L)
        c.prepare()
        c.play()
    }

    fun playNext(song: Song) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) { play(listOf(song), 0); return }
        c.addMediaItem(c.currentMediaItemIndex + 1, song.toMediaItem())
        toast("Plays next")
    }

    fun addToQueue(song: Song) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) { play(listOf(song), 0); return }
        c.addMediaItem(song.toMediaItem())
        toast("Added to queue")
    }

    fun jumpTo(index: Int) {
        val c = controller ?: return
        c.seekToDefaultPosition(index)
        c.play()
    }

    fun moveQueueItem(from: Int, to: Int) {
        val c = controller ?: return
        if (to in 0 until c.mediaItemCount) c.moveMediaItem(from, to)
    }

    fun removeQueueItem(index: Int) { controller?.removeMediaItem(index) }

    fun clearQueueExceptCurrent() {
        val c = controller ?: return
        val cur = c.currentMediaItemIndex
        if (cur < c.mediaItemCount - 1) c.removeMediaItems(cur + 1, c.mediaItemCount)
        if (cur > 0) c.removeMediaItems(0, cur)
    }

    fun toggleFavorite(id: Long) {
        val set = _favorites.value.toMutableSet()
        if (!set.add(id)) set.remove(id)
        _favorites.value = set
        prefs.edit().putStringSet("favs", set.map { it.toString() }.toSet()).apply()
    }

    fun setAccent(color: Int) {
        _accent.value = color
        prefs.edit().putInt("accent", color).apply()
    }

    fun setSoftDark(value: Boolean) {
        _softDark.value = value
        prefs.edit().putBoolean("softDark", value).apply()
    }

    fun togglePlay() { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
    fun next() { controller?.seekToNextMediaItem() }
    fun previous() { controller?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }

    private fun refresh(p: Player) {
        _ui.value = PlayerUi(
            hasMedia = p.currentMediaItem != null,
            mediaId = p.currentMediaItem?.mediaId.orEmpty(),
            title = p.mediaMetadata.title?.toString().orEmpty(),
            artist = p.mediaMetadata.artist?.toString().orEmpty(),
            artwork = p.mediaMetadata.artworkUri,
            isPlaying = p.isPlaying,
            positionMs = p.currentPosition,
            durationMs = p.duration.coerceAtLeast(0)
        )
    }

    private fun refreshQueue(p: Player) {
        _queue.value = (0 until p.mediaItemCount).map { i ->
            val m = p.getMediaItemAt(i)
            QueueEntry(
                mediaId = m.mediaId,
                title = m.mediaMetadata.title?.toString().orEmpty(),
                artist = m.mediaMetadata.artist?.toString().orEmpty(),
                artwork = m.mediaMetadata.artworkUri
            )
        }
        _queueIndex.value = p.currentMediaItemIndex
    }

    override fun onCleared() {
        controller?.release()
        super.onCleared()
    }
}
