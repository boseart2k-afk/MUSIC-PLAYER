package com.example.musicplayer

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

data class PlayerUi(
    val hasMedia: Boolean = false,
    val mediaId: String = "",
    val title: String = "",
    val artist: String = "",
    val artwork: Uri? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    val pitch: Float = 1f
)

data class QueueEntry(
    val mediaId: String,
    val title: String,
    val artist: String,
    val artwork: Uri?
)

data class LyricsState(val songId: Long, val lyrics: Lyrics?)

data class AccentOption(val name: String, val color: Int)

/** Violet is the signature/default colour. */
val ACCENTS = listOf(
    AccentOption("Violet", 0xFF8B5CF6.toInt()),
    AccentOption("Champagne Gold", 0xFFE6C98A.toInt()),
    AccentOption("Teal", 0xFF2DD4BF.toInt()),
    AccentOption("Rose Pink", 0xFFFF6B9D.toInt()),
    AccentOption("Ice Blue", 0xFF8CD3FF.toInt())
)

data class HomeSection(val id: String, val visible: Boolean)

data class Bookmark(val positionMs: Long, val label: String)

data class FolderInfo(val path: String, val count: Int, val size: Long)

data class DupGroup(val songs: List<Song>, val exact: Boolean)

data class PlayEvent(
    val songId: Long,
    val title: String,
    val artist: String,
    val time: Long,
    val listenedMs: Long
)

class MusicViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private var rawSongs: List<Song> = emptyList()

    private val _excluded = MutableStateFlow<Set<String>>(prefs.getStringSet("excluded", emptySet())?.toSet() ?: emptySet())
    val excluded: StateFlow<Set<String>> = _excluded.asStateFlow()

    private val _folders = MutableStateFlow<List<FolderInfo>>(emptyList())
    val folders: StateFlow<List<FolderInfo>> = _folders.asStateFlow()

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    /** Same as ui but without the playback position, so list screens are not redrawn every 500 ms. */
    val uiBase: StateFlow<PlayerUi> = _ui.map { it.copy(positionMs = 0L) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerUi())

    private val _favorites = MutableStateFlow<Set<Long>>(
        (prefs.getStringSet("favs", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()
    )
    val favorites: StateFlow<Set<Long>> = _favorites.asStateFlow()

    private val _accent = MutableStateFlow(
        prefs.getInt("accent", ACCENTS[0].color).let { c -> if (ACCENTS.any { it.color == c }) c else ACCENTS[0].color }
    )
    val accent: StateFlow<Int> = _accent.asStateFlow()

    private val _softDark = MutableStateFlow(prefs.getBoolean("softDark", false))
    val softDark: StateFlow<Boolean> = _softDark.asStateFlow()

    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()

    private val _queueIndex = MutableStateFlow(0)
    val queueIndex: StateFlow<Int> = _queueIndex.asStateFlow()

    private val _playlists = MutableStateFlow(loadPlaylists())
    val playlists: StateFlow<Map<String, List<Long>>> = _playlists.asStateFlow()

    private val _bookmarks = MutableStateFlow(loadBookmarks())
    val bookmarks: StateFlow<Map<Long, List<Bookmark>>> = _bookmarks.asStateFlow()

    private val _recent = MutableStateFlow(
        (prefs.getString("recent", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }
    )
    val recent: StateFlow<List<Long>> = _recent.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<PlayEvent>> = _history.asStateFlow()
    private var trackId = ""
    private var accMs = 0L
    private var counted = false
    private var historyDirty = false
    private var tick = 0
    private var pendingMs = 0L
    private var queueSaveJob: Job? = null

    private val _dupes = MutableStateFlow<List<DupGroup>?>(null)
    val dupes: StateFlow<List<DupGroup>?> = _dupes.asStateFlow()
    private val _scanProgress = MutableStateFlow(0 to 0)
    val scanProgress: StateFlow<Pair<Int, Int>> = _scanProgress.asStateFlow()
    private var scanJob: Job? = null

    private var loadedOnce = false
    private var refreshJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshJob?.cancel()
            refreshJob = viewModelScope.launch {
                delay(2000)
                if (loadedOnce) loadSongs()
            }
        }
    }

    init {
        app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
    }

    private val _light = MutableStateFlow(prefs.getBoolean("light", false))
    val light: StateFlow<Boolean> = _light.asStateFlow()

    private val defaultHome = listOf("stats", "shuffle", "recent", "added", "fav")
    private val _homeLayout = MutableStateFlow(loadHome())
    val homeLayout: StateFlow<List<HomeSection>> = _homeLayout.asStateFlow()

    private val _abA = MutableStateFlow<Long?>(null)
    val abA: StateFlow<Long?> = _abA.asStateFlow()
    private val _abB = MutableStateFlow<Long?>(null)
    val abB: StateFlow<Long?> = _abB.asStateFlow()
    private var abJob: Job? = null

    private val _lyrics = MutableStateFlow<LyricsState?>(null)
    val lyrics: StateFlow<LyricsState?> = _lyrics.asStateFlow()

    private val _vinyl = MutableStateFlow(prefs.getBoolean("vinyl", false))
    val vinyl: StateFlow<Boolean> = _vinyl.asStateFlow()

    private val _skipSec = MutableStateFlow(prefs.getInt("skip", 10))
    val skipSec: StateFlow<Int> = _skipSec.asStateFlow()

    private var restored = false
    private var controller: MediaController? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refresh(player)
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                refreshQueue(player)
            } else if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                _queueIndex.value = player.currentMediaItemIndex
            }
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) clearAb()
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) scheduleQueueSave()
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) savePosition(player)
            if (player.isPlaying &&
                events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)
            ) {
                player.currentMediaItem?.mediaId?.toLongOrNull()?.let { addRecent(it) }
            }
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying) { applyPending(); persistHistory() }
        }
    }

    init {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            val c = future.get()
            controller = c
            c.shuffleModeEnabled = prefs.getBoolean("shuffle", false)
            c.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
            c.addListener(listener)
            refresh(c)
            refreshQueue(c)
            tryRestore()
        }, ContextCompat.getMainExecutor(app))

        viewModelScope.launch {
            while (true) {
                controller?.let { if (it.isPlaying) { refresh(it); trackListening(it, 500L) } }
                tick++
                if (historyDirty && tick % 120 == 0) persistHistory()
                delay(500)
            }
        }
    }

    fun loadSongs() {
        viewModelScope.launch {
            rawSongs = try {
                SongRepository.loadSongs(getApplication())
            } catch (e: SecurityException) {
                emptyList()
            }
            loadedOnce = true
            applyExclusions()
            tryRestore()
        }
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
    fun play(list: List<Song>, index: Int, startMs: Long = 0L) {
        val c = controller ?: return
        viewModelScope.launch {
            val items = withContext(Dispatchers.Default) { list.map { it.toMediaItem() } }
            c.setMediaItems(items, index, startMs)
            c.prepare()
            c.play()
        }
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

    // ---------- Playlists ----------
    fun createPlaylist(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n == "Favorites" || _playlists.value.containsKey(n)) return false
        updatePlaylists(_playlists.value + (n to emptyList()))
        return true
    }

    fun deletePlaylist(name: String) = updatePlaylists(_playlists.value - name)

    fun addToPlaylist(name: String, songId: Long) {
        val cur = _playlists.value[name] ?: return
        if (songId in cur) { toast("Already in $name"); return }
        updatePlaylists(_playlists.value + (name to (cur + songId)))
        toast("Added to $name")
    }

    fun removeFromPlaylist(name: String, songId: Long) {
        val cur = _playlists.value[name] ?: return
        updatePlaylists(_playlists.value + (name to cur.filter { it != songId }))
    }

    fun renamePlaylist(old: String, new: String): Boolean {
        val n = new.trim()
        if (n.isEmpty() || n == "Favorites" || (n != old && _playlists.value.containsKey(n))) return false
        val m = LinkedHashMap<String, List<Long>>()
        _playlists.value.forEach { (k, v) -> m[if (k == old) n else k] = v }
        updatePlaylists(m)
        return true
    }

    fun duplicatePlaylist(name: String) {
        val ids = _playlists.value[name] ?: return
        var n = "$name (copy)"
        var i = 2
        while (_playlists.value.containsKey(n)) { n = "$name (copy $i)"; i++ }
        updatePlaylists(_playlists.value + (n to ids))
        toast("Duplicated as $n")
    }

    fun movePlaylistItem(name: String, songId: Long, delta: Int) {
        val list = (_playlists.value[name] ?: return).toMutableList()
        val from = list.indexOf(songId)
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        updatePlaylists(_playlists.value + (name to list))
    }

    fun saveQueueAsPlaylist(name: String): Boolean {
        val ids = _queue.value.mapNotNull { it.mediaId.toLongOrNull() }.distinct()
        if (ids.isEmpty() || !createPlaylist(name)) return false
        updatePlaylists(_playlists.value + (name.trim() to ids))
        toast("Queue saved as playlist")
        return true
    }

    private fun updatePlaylists(m: Map<String, List<Long>>) {
        _playlists.value = m
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        prefs.edit().putString("playlists", o.toString()).apply()
    }

    private fun loadPlaylists(): Map<String, List<Long>> {
        val out = LinkedHashMap<String, List<Long>>()
        try {
            val o = JSONObject(prefs.getString("playlists", "{}") ?: "{}")
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val a = o.getJSONArray(k)
                out[k] = (0 until a.length()).map { i -> a.getLong(i) }
            }
        } catch (e: Exception) { }
        return out
    }

    // ---------- Bookmarks ----------
    fun addBookmark(label: String) {
        val c = controller ?: return
        val id = c.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val list = (_bookmarks.value[id] ?: emptyList()) + Bookmark(c.currentPosition, label)
        updateBookmarks(_bookmarks.value + (id to list.sortedBy { it.positionMs }))
        toast("Bookmark added")
    }

    fun deleteBookmark(songId: Long, index: Int) {
        val list = _bookmarks.value[songId] ?: return
        updateBookmarks(_bookmarks.value + (songId to list.filterIndexed { i, _ -> i != index }))
    }

    private fun updateBookmarks(m: Map<Long, List<Bookmark>>) {
        _bookmarks.value = m
        val o = JSONObject()
        m.forEach { (id, list) ->
            val arr = JSONArray()
            list.forEach { b -> arr.put(JSONObject().put("p", b.positionMs).put("l", b.label)) }
            o.put(id.toString(), arr)
        }
        prefs.edit().putString("bookmarks", o.toString()).apply()
    }

    private fun loadBookmarks(): Map<Long, List<Bookmark>> {
        val out = LinkedHashMap<Long, List<Bookmark>>()
        try {
            val o = JSONObject(prefs.getString("bookmarks", "{}") ?: "{}")
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val a = o.getJSONArray(k)
                val id = k.toLongOrNull() ?: continue
                out[id] = (0 until a.length()).map { i ->
                    val b = a.getJSONObject(i)
                    Bookmark(b.getLong("p"), b.getString("l"))
                }
            }
        } catch (e: Exception) { }
        return out
    }

    // ---------- Queue saving (debounced, so big libraries do not cause hiccups) ----------
    private fun scheduleQueueSave() {
        queueSaveJob?.cancel()
        queueSaveJob = viewModelScope.launch {
            delay(2000)
            val c = controller ?: return@launch
            if (c.mediaItemCount == 0) return@launch
            val ids = (0 until c.mediaItemCount).joinToString(",") { c.getMediaItemAt(it).mediaId }
            prefs.edit().putString("queue", ids).apply()
            savePosition(c)
        }
    }

    private fun savePosition(p: Player) {
        if (p.mediaItemCount == 0) return
        prefs.edit().putInt("qindex", p.currentMediaItemIndex).putLong("qpos", p.currentPosition).apply()
    }

    // ---------- Queue restore ----------
    private fun persistQueue(p: Player) {
        if (p.mediaItemCount == 0) return
        val ids = (0 until p.mediaItemCount).joinToString(",") { p.getMediaItemAt(it).mediaId }
        prefs.edit()
            .putString("queue", ids)
            .putInt("qindex", p.currentMediaItemIndex)
            .putLong("qpos", p.currentPosition)
            .apply()
    }

    private fun tryRestore() {
        val c = controller ?: return
        val all = _songs.value
        if (restored || all.isEmpty()) return
        restored = true
        if (c.mediaItemCount > 0) return
        val byId = all.associateBy { it.id }
        val list = (prefs.getString("queue", "") ?: "").split(",")
            .mapNotNull { it.toLongOrNull() }.mapNotNull { byId[it] }
        if (list.isEmpty()) return
        val idx = prefs.getInt("qindex", 0).coerceIn(0, list.size - 1)
        c.setMediaItems(list.map { it.toMediaItem() }, idx, prefs.getLong("qpos", 0L))
        c.prepare()
    }

    // ---------- Backup / restore ----------
    private fun songKey(s: Song) = norm(s.title) + "|" + norm(s.artist)

    private fun idArr(ids: Collection<Long>): JSONArray {
        val byId = rawSongs.associateBy { it.id }
        val arr = JSONArray()
        ids.forEach { id ->
            val s = byId[id]
            arr.put(JSONObject().put("id", id).put("t", s?.title ?: "").put("a", s?.artist ?: ""))
        }
        return arr
    }

    private fun resolveId(o: JSONObject, byId: Map<Long, Song>, byKey: Map<String, Song>): Long? {
        val id = o.optLong("id", -1)
        val t = o.optString("t", "")
        val a = o.optString("a", "")
        val s = byId[id]
        if (s != null && (t.isEmpty() || norm(s.title) == norm(t))) return s.id
        if (t.isNotEmpty()) byKey[norm(t) + "|" + norm(a)]?.let { return it.id }
        return null
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val root = JSONObject()
                    root.put("app", "musicplayer")
                    root.put("version", 1)
                    root.put("created", System.currentTimeMillis())
                    root.put("favorites", idArr(_favorites.value))
                    val pl = JSONObject()
                    _playlists.value.forEach { (n, ids) -> pl.put(n, idArr(ids)) }
                    root.put("playlists", pl)
                    val bm = JSONArray()
                    val byId = rawSongs.associateBy { it.id }
                    _bookmarks.value.forEach { (id, list) ->
                        val s = byId[id]
                        list.forEach { b ->
                            bm.put(
                                JSONObject().put("id", id).put("t", s?.title ?: "").put("a", s?.artist ?: "")
                                    .put("p", b.positionMs).put("l", b.label)
                            )
                        }
                    }
                    root.put("bookmarks", bm)
                    root.put(
                        "settings",
                        JSONObject().put("accent", _accent.value).put("softDark", _softDark.value).put("light", _light.value)
                            .put("excluded", JSONArray(_excluded.value.toList()))
                    )
                    val hist = JSONArray()
                    _history.value.forEach { e ->
                        hist.put(
                            JSONObject().put("i", e.songId).put("t", e.title).put("a", e.artist)
                                .put("w", e.time).put("m", e.listenedMs)
                        )
                    }
                    root.put("history", hist)
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri)
                    if (out == null) false else {
                        out.use { it.write(root.toString(2).toByteArray(Charsets.UTF_8)) }
                        true
                    }
                } catch (e: Exception) { false }
            }
            toast(if (ok) "Backup saved" else "Backup failed")
        }
    }

    /** Merges a backup into the current data. Nothing is deleted. */
    fun importBackup(uri: Uri) {
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    val text = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: return@withContext "Could not read the file"
                    val root = JSONObject(text)
                    if (root.optString("app") != "musicplayer") return@withContext "This is not a Music Player backup"
                    val byId = rawSongs.associateBy { it.id }
                    val byKey = rawSongs.associateBy { songKey(it) }
                    var skipped = 0

                    val favs = _favorites.value.toMutableSet()
                    var favAdded = 0
                    root.optJSONArray("favorites")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val id = resolveId(arr.getJSONObject(i), byId, byKey)
                            if (id == null) skipped++ else if (favs.add(id)) favAdded++
                        }
                    }

                    val pls = LinkedHashMap<String, List<Long>>(_playlists.value)
                    var plCount = 0
                    root.optJSONObject("playlists")?.let { o ->
                        val keys = o.keys()
                        while (keys.hasNext()) {
                            val name = keys.next()
                            val arr = o.getJSONArray(name)
                            val ids = ArrayList<Long>()
                            for (i in 0 until arr.length()) {
                                val id = resolveId(arr.getJSONObject(i), byId, byKey)
                                if (id == null) skipped++ else ids += id
                            }
                            pls[name] = ((pls[name] ?: emptyList()) + ids).distinct()
                            plCount++
                        }
                    }

                    val bms = LinkedHashMap<Long, List<Bookmark>>(_bookmarks.value)
                    var bmAdded = 0
                    root.optJSONArray("bookmarks")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            val id = resolveId(o, byId, byKey)
                            if (id == null) { skipped++; continue }
                            val b = Bookmark(o.getLong("p"), o.getString("l"))
                            val cur = bms[id] ?: emptyList()
                            if (cur.none { it.positionMs == b.positionMs && it.label == b.label }) {
                                bms[id] = (cur + b).sortedBy { it.positionMs }
                                bmAdded++
                            }
                        }
                    }

                    val hist = _history.value.toMutableList()
                    val known = hist.map { it.time }.toHashSet()
                    root.optJSONArray("history")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            val w = o.getLong("w")
                            if (known.add(w)) {
                                hist += PlayEvent(o.getLong("i"), o.getString("t"), o.getString("a"), w, o.getLong("m"))
                            }
                        }
                    }

                    _favorites.value = favs
                    prefs.edit().putStringSet("favs", favs.map { it.toString() }.toSet()).apply()
                    updatePlaylists(pls)
                    updateBookmarks(bms)
                    _history.value = hist.sortedBy { it.time }.takeLast(3000)
                    persistHistory()
                    root.optJSONObject("settings")?.let { st ->
                        if (st.has("accent") && ACCENTS.any { it.color == st.getInt("accent") }) setAccent(st.getInt("accent"))
                        if (st.has("softDark")) setSoftDark(st.getBoolean("softDark"))
                        if (st.has("light")) setLight(st.getBoolean("light"))
                        st.optJSONArray("excluded")?.let { ex ->
                            val set = HashSet<String>(_excluded.value)
                            for (i in 0 until ex.length()) set += ex.getString(i)
                            _excluded.value = set
                            prefs.edit().putStringSet("excluded", set).apply()
                            applyExclusions()
                        }
                    }
                    "Restored: $plCount playlists, $favAdded favorites, $bmAdded bookmarks" +
                        if (skipped > 0) " ($skipped songs not found on this phone)" else ""
                } catch (e: Exception) { "Backup file is damaged or unreadable" }
            }
            toast(msg)
        }
    }

    // ---------- Folder exclusion (hides songs in this app only, never touches the files) ----------
    private fun applyExclusions() {
        val ex = _excluded.value
        _songs.value = rawSongs.filter { it.dir !in ex }
        _folders.value = rawSongs.groupBy { it.dir }
            .map { (d, l) -> FolderInfo(d, l.size, l.sumOf { it.size }) }
            .sortedBy { it.path.lowercase() }
    }

    fun setFolderExcluded(path: String, exclude: Boolean, withSubfolders: Boolean) {
        val targets = if (withSubfolders) {
            _folders.value.map { it.path }.filter { it == path || it.startsWith("$path/") }
        } else listOf(path)
        val set = _excluded.value.toMutableSet()
        if (exclude) set.addAll(targets) else set.removeAll(targets.toSet())
        _excluded.value = set
        prefs.edit().putStringSet("excluded", set).apply()
        applyExclusions()
    }

    // ---------- Duplicate finder ----------
    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun sha256(uri: Uri): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) { null }

    /** Never deletes anything. Finds identical files (same size + same SHA-256) and likely duplicates (same title, artist, similar length). */
    fun scanDuplicates() {
        scanJob?.cancel()
        _dupes.value = null
        scanJob = viewModelScope.launch(Dispatchers.IO) {
            val all = _songs.value
            val sameSize = all.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
            val total = sameSize.sumOf { it.size }
            var done = 0
            _scanProgress.value = 0 to total
            val result = ArrayList<DupGroup>()
            val exactIds = HashSet<Long>()
            for (g in sameSize) {
                val byHash = HashMap<String, MutableList<Song>>()
                for (s in g) {
                    sha256(s.uri)?.let { byHash.getOrPut(it) { mutableListOf() }.add(s) }
                    done++
                    _scanProgress.value = done to total
                }
                for (same in byHash.values) {
                    if (same.size > 1) {
                        result += DupGroup(same, true)
                        same.forEach { exactIds += it.id }
                    }
                }
            }
            val rest = all.filter { it.id !in exactIds }
            rest.groupBy { norm(it.title) + "|" + norm(it.artist) }
                .filter { !it.key.startsWith("|") && it.value.size > 1 }
                .values.forEach { g ->
                    val d = g.map { it.durationMs }
                    if (d.max() - d.min() <= 2000) result += DupGroup(g, false)
                }
            _dupes.value = result.sortedWith(compareByDescending<DupGroup> { it.exact }.thenByDescending { it.songs.first().size })
        }
    }

    // ---------- Statistics ----------
    /** A play is counted after 10 seconds of real listening, so accidental taps do not inflate stats. */
    private fun trackListening(c: Player, dt: Long) {
        val id = c.currentMediaItem?.mediaId ?: return
        if (id != trackId) { applyPending(); trackId = id; accMs = 0; counted = false }
        accMs += dt
        if (!counted) {
            if (accMs >= 10_000) {
                counted = true
                val sid = id.toLongOrNull() ?: return
                val ev = PlayEvent(
                    sid,
                    c.mediaMetadata.title?.toString().orEmpty(),
                    c.mediaMetadata.artist?.toString().orEmpty(),
                    System.currentTimeMillis(),
                    accMs
                )
                _history.value = (_history.value + ev).takeLast(3000)
                historyDirty = true
            }
        } else {
            pendingMs += dt
            if (pendingMs >= 10_000) applyPending()
        }
    }

    /** Adds the collected listening time to the latest play in one go (instead of copying the list every tick). */
    private fun applyPending() {
        val add = pendingMs
        pendingMs = 0L
        if (add <= 0L) return
        val cur = _history.value
        if (cur.isEmpty()) return
        val list = cur.toMutableList()
        list[list.lastIndex] = list.last().copy(listenedMs = list.last().listenedMs + add)
        _history.value = list
        historyDirty = true
    }

    private fun historyJson(snap: List<PlayEvent>): String {
        val arr = JSONArray()
        snap.forEach { e ->
            arr.put(
                JSONObject().put("i", e.songId).put("t", e.title).put("a", e.artist)
                    .put("w", e.time).put("m", e.listenedMs)
            )
        }
        return arr.toString()
    }

    private fun persistHistory() {
        historyDirty = false
        val snap = _history.value
        viewModelScope.launch(Dispatchers.Default) {
            prefs.edit().putString("history", historyJson(snap)).apply()
        }
    }

    private fun persistHistoryNow() {
        historyDirty = false
        prefs.edit().putString("history", historyJson(_history.value)).apply()
    }

    private fun loadHistory(): List<PlayEvent> {
        val out = ArrayList<PlayEvent>()
        try {
            val arr = JSONArray(prefs.getString("history", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += PlayEvent(o.getLong("i"), o.getString("t"), o.getString("a"), o.getLong("w"), o.getLong("m"))
            }
        } catch (e: Exception) { }
        return out
    }

    fun clearHistory() {
        _history.value = emptyList()
        accMs = 0
        pendingMs = 0L
        counted = false
        historyDirty = false
        prefs.edit().remove("history").apply()
    }

    private fun addRecent(id: Long) {
        if (_recent.value.firstOrNull() == id) return
        val list = (listOf(id) + _recent.value.filter { it != id }).take(20)
        _recent.value = list
        prefs.edit().putString("recent", list.joinToString(",")).apply()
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

    fun toggleShuffle() {
        val c = controller ?: return
        val on = !c.shuffleModeEnabled
        c.shuffleModeEnabled = on
        prefs.edit().putBoolean("shuffle", on).apply()
        toast(if (on) "Shuffle on" else "Shuffle off")
    }

    fun cycleRepeat() {
        val c = controller ?: return
        val mode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        c.repeatMode = mode
        prefs.edit().putInt("repeat", mode).apply()
        toast(
            when (mode) {
                Player.REPEAT_MODE_ALL -> "Repeat all"
                Player.REPEAT_MODE_ONE -> "Repeat one"
                else -> "Repeat off"
            }
        )
    }

    fun setLight(value: Boolean) {
        _light.value = value
        prefs.edit().putBoolean("light", value).apply()
    }

    // ---------- Home layout ----------
    private fun loadHome(): List<HomeSection> {
        val saved = (prefs.getString("home", "") ?: "").split(",").mapNotNull { part ->
            val x = part.split(":")
            if (x.size == 2 && x[0] in defaultHome) HomeSection(x[0], x[1] == "1") else null
        }
        val ids = saved.map { it.id }
        return saved + defaultHome.filter { it !in ids }.map { HomeSection(it, true) }
    }

    private fun saveHome(list: List<HomeSection>) {
        _homeLayout.value = list
        prefs.edit().putString("home", list.joinToString(",") { "${it.id}:${if (it.visible) 1 else 0}" }).apply()
    }

    fun setHomeVisible(id: String, visible: Boolean) =
        saveHome(_homeLayout.value.map { if (it.id == id) it.copy(visible = visible) else it })

    fun moveHome(id: String, delta: Int) {
        val l = _homeLayout.value.toMutableList()
        val i = l.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in l.indices) return
        l.add(j, l.removeAt(i))
        saveHome(l)
    }

    // ---------- Speed / pitch ----------
    fun setSpeedPitch(speed: Float, pitch: Float) {
        controller?.playbackParameters = PlaybackParameters(speed, pitch)
    }

    // ---------- A-B repeat ----------
    fun setAbA() {
        val c = controller ?: return
        val pos = c.currentPosition
        _abA.value = pos
        val b = _abB.value
        if (b != null && b <= pos) _abB.value = null
        restartAb()
    }

    fun setAbB() {
        val c = controller ?: return
        val a = _abA.value
        if (a == null) { toast("Set point A first"); return }
        val pos = c.currentPosition
        if (pos <= a + 500) { toast("Point B must be after A"); return }
        _abB.value = pos
        restartAb()
    }

    fun clearAb() {
        _abA.value = null
        _abB.value = null
        abJob?.cancel()
        abJob = null
    }

    private fun restartAb() {
        abJob?.cancel()
        val a = _abA.value
        val b = _abB.value
        if (a == null || b == null) return
        abJob = viewModelScope.launch {
            while (true) {
                val c = controller
                if (c != null && c.isPlaying && c.currentPosition >= b) c.seekTo(a)
                delay(100)
            }
        }
        toast("A-B repeat on")
    }

    fun setVinyl(value: Boolean) {
        _vinyl.value = value
        prefs.edit().putBoolean("vinyl", value).apply()
    }

    // ---------- Lyrics ----------
    fun loadLyrics() {
        val id = controller?.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val song = rawSongs.firstOrNull { it.id == id }
        viewModelScope.launch {
            val l = withContext(Dispatchers.IO) {
                if (song == null) null else LyricsLoader.load(getApplication(), song)
            }
            _lyrics.value = LyricsState(id, l)
        }
    }

    fun attachLyrics(uri: Uri) {
        val id = controller?.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val text = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: return@withContext false
                    if (LyricsLoader.parse(text) == null) return@withContext false
                    LyricsLoader.save(getApplication(), id, text)
                    true
                } catch (e: Exception) { false }
            }
            toast(if (ok) "Lyrics added" else "That file has no readable lyrics")
            if (ok) loadLyrics()
        }
    }

    fun removeLyrics() {
        val id = controller?.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        LyricsLoader.delete(getApplication(), id)
        toast("Saved lyrics removed")
        loadLyrics()
    }

    fun setSkipSec(v: Int) {
        _skipSec.value = v
        prefs.edit().putInt("skip", v).apply()
    }

    /** Positive = forward, negative = back. */
    fun skipBy(seconds: Int) {
        val c = controller ?: return
        val dur = c.duration
        var t = c.currentPosition + seconds * 1000L
        t = if (dur > 0) t.coerceIn(0L, dur) else t.coerceAtLeast(0L)
        c.seekTo(t)
    }

    fun pausePlayback() { controller?.pause() }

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
            durationMs = p.duration.coerceAtLeast(0),
            shuffle = p.shuffleModeEnabled,
            repeatMode = p.repeatMode,
            speed = p.playbackParameters.speed,
            pitch = p.playbackParameters.pitch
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
        applyPending()
        persistHistoryNow()
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
        controller?.release()
        super.onCleared()
    }
}
