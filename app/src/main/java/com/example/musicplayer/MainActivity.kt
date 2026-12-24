package com.example.musicplayer

import android.Manifest
import android.app.Activity
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import android.graphics.Bitmap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.text.font.FontWeight
import java.text.Normalizer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.Player
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage

/** Lets the media notification ask the app to open the Now Playing screen. */
object NavEvents {
    val openNowPlaying = kotlinx.coroutines.flow.MutableStateFlow(false)
}

class MainActivity : ComponentActivity() {
    private fun handleIntent(i: android.content.Intent?) {
        if (i?.getBooleanExtra("open_now", false) == true) NavEvents.openNowPlaying.value = true
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            val vm: MusicViewModel = viewModel()
            val accent by vm.accent.collectAsState()
            val soft by vm.softDark.collectAsState()
            val light by vm.light.collectAsState()
            val bg = when {
                light -> Color(0xFFFAFAFC)
                soft -> Color(0xFF16161C)
                else -> Color.Black
            }
            val view = LocalView.current
            SideEffect {
                val w = (view.context as Activity).window
                w.statusBarColor = bg.toArgb()
                w.navigationBarColor = bg.toArgb()
                val ic = WindowCompat.getInsetsController(w, view)
                ic.isAppearanceLightStatusBars = light
                ic.isAppearanceLightNavigationBars = light
            }
            val scheme = if (light) {
                lightColorScheme(
                    primary = lerp(Color(accent), Color.Black, 0.35f), onPrimary = Color.White,
                    background = bg, surface = bg,
                    surfaceVariant = Color(0xFFECECF1),
                    onBackground = Color(0xFF111114), onSurface = Color(0xFF111114)
                )
            } else {
                darkColorScheme(
                    primary = Color(accent), onPrimary = Color.Black,
                    background = bg, surface = bg,
                    surfaceVariant = if (soft) Color(0xFF22222A) else Color(0xFF121212),
                    onBackground = Color.White, onSurface = Color.White
                )
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize(), color = bg) { App(vm) }
            }
        }
    }
}

private fun audioPermission() =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasAudio(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, audioPermission()) == PackageManager.PERMISSION_GRANTED

@Composable
fun App(vm: MusicViewModel) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasAudio(ctx)) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = hasAudio(ctx) }
    LaunchedEffect(granted) { if (granted) vm.loadSongs() }

    if (!granted) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
            Spacer(Modifier.height(16.dp))
            Text("Music access needed", fontSize = 22.sp)
            Spacer(Modifier.height(8.dp))
            Text("We only use this permission to find the music stored on your phone. No internet is used.")
            Spacer(Modifier.height(24.dp))
            Button(onClick = {
                val p = mutableListOf(audioPermission())
                if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
                launcher.launch(p.toTypedArray())
            }) { Text("Allow access") }
        }
        return
    }

    var tab by remember { mutableIntStateOf(1) }
    var showNow by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var showCutter by remember { mutableStateOf(false) }
    var pickSong by remember { mutableStateOf<Song?>(null) }
    var showStats by remember { mutableStateOf(false) }
    var showDupes by remember { mutableStateOf(false) }
    var showStorage by remember { mutableStateOf(false) }
    var showFolders by remember { mutableStateOf(false) }
    val openNowReq by NavEvents.openNowPlaying.collectAsState()
    LaunchedEffect(openNowReq) {
        if (openNowReq) {
            showQueue = false; showEq = false; showLyrics = false; showStats = false
            showDupes = false; showStorage = false; showFolders = false; showCutter = false
            showNow = true
            NavEvents.openNowPlaying.value = false
        }
    }
    val ui by vm.uiBase.collectAsState()
    val songs by vm.songs.collectAsState()
    val favs by vm.favorites.collectAsState()

    if (showCutter) {
        BackHandler { showCutter = false }
        RingtoneCutterScreen(vm) { showCutter = false }
        return
    }
    if (showLyrics) {
        BackHandler { showLyrics = false }
        LyricsScreen(vm) { showLyrics = false }
        return
    }
    if (showEq) {
        BackHandler { showEq = false }
        EqualizerScreen { showEq = false }
        return
    }
    if (showQueue) {
        BackHandler { showQueue = false }
        QueueScreen(vm) { showQueue = false }
        return
    }
    if (showDupes) {
        BackHandler { showDupes = false }
        DuplicatesScreen(vm) { showDupes = false }
        return
    }
    if (showFolders) {
        BackHandler { showFolders = false }
        FoldersScreen(vm) { showFolders = false }
        return
    }
    if (showStorage) {
        BackHandler { showStorage = false }
        StorageScreen(songs) { showStorage = false }
        return
    }
    if (showStats) {
        BackHandler { showStats = false }
        StatsScreen(songs, vm) { showStats = false }
        return
    }
    if (showNow) {
        BackHandler { showNow = false }
        NowPlaying(vm, onBack = { showNow = false }, onQueue = { showQueue = true }, onEq = { showEq = true }, onLyrics = { showLyrics = true }, onRingtone = { showCutter = true })
        return
    }

    val tabs = listOf(
        "Home" to Icons.Filled.Home, "Songs" to Icons.Filled.MusicNote,
        "Albums" to Icons.Filled.Album, "Playlists" to Icons.Filled.QueueMusic,
        "Settings" to Icons.Filled.Settings
    )
    pickSong?.let { s -> PlaylistPickerDialog(vm, s) { pickSong = null } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                if (ui.hasMedia) MiniPlayer(ui, vm) { showNow = true }
                NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                    tabs.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i },
                            icon = { Icon(icon, label) },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen(songs, favs, vm, { showStats = true }) { showNow = true }
                1 -> SongsScreen(songs, favs, vm, { pickSong = it }) { showNow = true }
                2 -> GroupsScreen(songs, favs, vm, { pickSong = it }) { showNow = true }
                3 -> PlaylistsScreen(songs, favs, vm, { pickSong = it }) { showNow = true }
                4 -> SettingsScreen(vm, { showDupes = true }, { showStorage = true }, { showFolders = true })
                else -> Center("${tabs[tab].first} - coming soon")
            }
        }
    }
}

@Composable
fun SongsScreen(
    songs: List<Song>, favs: Set<Long>, vm: MusicViewModel,
    onAddToPlaylist: (Song) -> Unit, onOpen: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    val shown = remember(songs, favs, query, onlyFav) {
        songs.filter { s ->
            (!onlyFav || s.id in favs) &&
                (query.isBlank() || s.title.contains(query, true) || s.artist.contains(query, true) ||
                    s.album.contains(query, true) || s.genre.contains(query, true))
        }
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search songs, artists, albums, genres") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        )
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !onlyFav, onClick = { onlyFav = false }, label = { Text("All ${songs.size}") })
            FilterChip(
                selected = onlyFav, onClick = { onlyFav = true },
                label = { Text("Favorites ${songs.count { it.id in favs }}") }
            )
        }
        if (shown.isEmpty()) {
            Center(if (onlyFav) "No favorites yet. Tap the heart on a song." else "No songs found")
        } else {
            val listState = rememberLazyListState()
            val scope = rememberCoroutineScope()
            val letters = remember { listOf('#') + ('A'..'Z').toList() }
            val firstIdx = remember(shown) {
                val m = LinkedHashMap<Char, Int>()
                shown.forEachIndexed { i, song ->
                    val k = indexKey(song.title)
                    if (!m.containsKey(k)) m[k] = i
                }
                m
            }
            val showIndex = shown.size >= 15 && query.isBlank()
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(end = if (showIndex) 22.dp else 0.dp)
                ) {
                    itemsIndexed(shown, key = { _, s -> s.id }) { i, s ->
                        SongRow(
                            song = s,
                            isFav = s.id in favs,
                            onClick = { vm.play(shown, i); onOpen() },
                            onFav = { vm.toggleFavorite(s.id) },
                            onPlayNext = { vm.playNext(s) },
                            onAddQueue = { vm.addToQueue(s) },
                            onAddToPlaylist = { onAddToPlaylist(s) }
                        )
                    }
                }
                if (showIndex) {
                    AlphabetIndex(
                        letters = letters,
                        active = firstIdx.keys,
                        onSelect = { c ->
                            val start = letters.indexOf(c)
                            val target = letters.drop(start).firstOrNull { it in firstIdx }?.let { firstIdx[it] }
                                ?: (firstIdx.values.maxOrNull() ?: 0)
                            scope.launch { listState.scrollToItem(target) }
                        },
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(0.9f).width(26.dp)
                    )
                }
            }
        }
    }
}

private fun indexKey(title: String): Char {
    val base = Normalizer.normalize(title.trim().take(1), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()
    return if (base != null && base in 'A'..'Z') base else '#'
}

@Composable
fun SongRow(
    song: Song, isFav: Boolean, onClick: () -> Unit, onFav: () -> Unit,
    onPlayNext: () -> Unit, onAddQueue: () -> Unit,
    onAddToPlaylist: () -> Unit, onRemove: (() -> Unit)? = null,
    extra: List<Pair<String, () -> Unit>> = emptyList()
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Art(song.artworkUri, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, fontSize = 13.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onFav) {
            Icon(
                if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                "Favorite",
                tint = if (isFav) MaterialTheme.colorScheme.primary else Color.Gray
            )
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, "More", tint = Color.Gray)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Play next") }, onClick = { menu = false; onPlayNext() })
                DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menu = false; onAddQueue() })
                DropdownMenuItem(text = { Text("Add to playlist") }, onClick = { menu = false; onAddToPlaylist() })
                if (onRemove != null) {
                    DropdownMenuItem(text = { Text("Remove from playlist") }, onClick = { menu = false; onRemove() })
                }
                extra.forEach { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QueueScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val queue by vm.queue.collectAsState()
    val current by vm.queueIndex.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var saveDlg by remember { mutableStateOf(false) }

    // Local copy so dragging feels instant; committed to the player when the drag ends.
    val local = remember { mutableStateListOf<QueueEntry>().apply { addAll(vm.queue.value) } }
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(queue) {
        if (dragging == null) { local.clear(); local.addAll(queue) }
    }
    LaunchedEffect(Unit) {
        val c = vm.queueIndex.value
        if (c > 0) listState.scrollToItem(c - 1)
    }

    fun keysOf(list: List<QueueEntry>): List<String> {
        val seen = HashMap<String, Int>()
        return list.map {
            val n = seen[it.mediaId] ?: 0
            seen[it.mediaId] = n + 1
            "${it.mediaId}#$n"
        }
    }
    val keys = keysOf(local)
    val currentKey = keysOf(queue).getOrNull(current)

    if (saveDlg) {
        NameDialog("Save queue as playlist", "Save", { saveDlg = false }) { vm.saveQueueAsPlaylist(it) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Text("Queue", fontSize = 32.sp, modifier = Modifier.weight(1f).padding(start = 4.dp))
            IconButton(onClick = { scope.launch { listState.animateScrollToItem(maxOf(0, current)) } }) {
                Icon(Icons.Filled.MyLocation, "Go to current song")
            }
            IconButton(onClick = { saveDlg = true }) {
                Icon(Icons.Filled.PlaylistAdd, "Save as playlist")
            }
            IconButton(onClick = { vm.clearQueueExceptCurrent() }) {
                Icon(Icons.Filled.DeleteSweep, "Clear queue")
            }
        }
        if (local.isEmpty()) {
            Center("Queue empty")
        } else {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(local, key = { i, _ -> keys.getOrElse(i) { "k$i" } }) { i, q ->
                    val idxState = rememberUpdatedState(i)
                    val isDrag = dragging == i
                    val isCurrent = keys.getOrNull(i) == currentKey
                    var menu by remember { mutableStateOf(false) }
                    Box(
                        Modifier.fillMaxWidth()
                            .zIndex(if (isDrag) 1f else 0f)
                            .graphicsLayer { translationY = if (isDrag) dragOffset else 0f }
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (isDrag) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                .combinedClickable(onClick = { vm.jumpTo(i) }, onLongClick = { menu = true })
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Art(q.artwork, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)))
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    q.title, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified
                                )
                                Text(
                                    q.artist, fontSize = 13.sp, color = Color.Gray,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                Icons.Filled.DragHandle, "Reorder", tint = Color.Gray,
                                modifier = Modifier.size(48.dp).padding(10.dp).pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = {
                                            dragging = idxState.value
                                            dragFrom = idxState.value
                                            dragOffset = 0f
                                        },
                                        onDragEnd = {
                                            val to = dragging
                                            val from = dragFrom
                                            dragging = null
                                            dragOffset = 0f
                                            if (to != null && to != from) vm.moveQueueItem(from, to)
                                        },
                                        onDragCancel = {
                                            dragging = null
                                            dragOffset = 0f
                                            local.clear(); local.addAll(vm.queue.value)
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            val from = dragging ?: return@detectDragGestures
                                            val infos = listState.layoutInfo.visibleItemsInfo
                                            val me = infos.firstOrNull { it.index == from } ?: return@detectDragGestures
                                            val centre = me.offset + me.size / 2f + dragOffset
                                            val target = infos.firstOrNull {
                                                it.index != from && centre >= it.offset && centre < it.offset + it.size
                                            }
                                            if (target != null) {
                                                local.add(target.index, local.removeAt(from))
                                                dragOffset -= (target.offset - me.offset)
                                                dragging = target.index
                                            }
                                        }
                                    )
                                }
                            )
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Remove from queue") },
                                onClick = { menu = false; vm.removeQueueItem(i) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NameDialog(title: String, confirm: String = "Create", onDismiss: () -> Unit, onConfirm: (String) -> Boolean) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it; error = false },
                singleLine = true, isError = error,
                placeholder = { Text("Playlist name") },
                supportingText = { if (error) Text("Name empty or already used") }
            )
        },
        confirmButton = {
            TextButton(onClick = { if (onConfirm(name.trim())) onDismiss() else error = true }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Boolean) {
    var name by remember { mutableStateOf(current) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename playlist") },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it; error = false },
                singleLine = true, isError = error,
                supportingText = { if (error) Text("Name empty or already used") }
            )
        },
        confirmButton = {
            TextButton(onClick = { if (onConfirm(name.trim())) onDismiss() else error = true }) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun PlaylistPickerDialog(vm: MusicViewModel, song: Song, onDismiss: () -> Unit) {
    val playlists by vm.playlists.collectAsState()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        NameDialog("New playlist", "Create", { creating = false }) { n ->
            val ok = vm.createPlaylist(n)
            if (ok) { vm.addToPlaylist(n.trim(), song.id); onDismiss() }
            ok
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "+ New playlist", color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 12.dp)
                )
                playlists.keys.forEach { name ->
                    Text(
                        name,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { vm.addToPlaylist(name, song.id); onDismiss() }
                            .padding(vertical = 12.dp)
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun BookmarkDialog(vm: MusicViewModel, songId: Long?, onDismiss: () -> Unit) {
    val all by vm.bookmarks.collectAsState()
    val ui by vm.ui.collectAsState()
    val list = songId?.let { all[it] } ?: emptyList()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bookmarks") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Add at ${fmt(ui.positionMs)}", color = Color.Gray, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Intro", "Favourite part", "Solo", "Chorus").forEach { l ->
                        AssistChip(onClick = { vm.addBookmark(l) }, label = { Text(l) })
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (list.isEmpty()) Text("No bookmarks yet", color = Color.Gray)
                list.forEachIndexed { i, b ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.seekTo(b.positionMs) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(fmt(b.positionMs), color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(52.dp))
                        Text(b.label, modifier = Modifier.weight(1f))
                        IconButton(onClick = { songId?.let { vm.deleteBookmark(it, i) } }) {
                            Icon(Icons.Filled.Close, "Delete", tint = Color.Gray)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
fun PlaylistRow(name: String, count: Int, favorite: Boolean, onClick: () -> Unit, onDelete: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            Alignment.Center
        ) {
            Icon(
                if (favorite) Icons.Filled.Favorite else Icons.Filled.QueueMusic, null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$count songs", fontSize = 13.sp, color = Color.Gray)
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete playlist", tint = Color.Gray) }
        }
    }
}

@Composable
fun PlaylistsScreen(
    songs: List<Song>, favs: Set<Long>, vm: MusicViewModel,
    onAddToPlaylist: (Song) -> Unit, onOpen: () -> Unit
) {
    val playlists by vm.playlists.collectAsState()
    val bookmarks by vm.bookmarks.collectAsState()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var plMenu by remember { mutableStateOf(false) }
    val byId = remember(songs) { songs.associateBy { it.id } }

    if (creating) NameDialog("New playlist", "Create", { creating = false }) { vm.createPlaylist(it) }
    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete playlist?") },
            text = { Text("\"$n\" will be deleted. Your songs are not deleted.") },
            confirmButton = {
                TextButton(onClick = { vm.deletePlaylist(n); if (open == n) open = null; deleting = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }

    renaming?.let { old ->
        RenameDialog(old, { renaming = null }) { new ->
            val ok = vm.renamePlaylist(old, new)
            if (ok && open == old) open = new.trim()
            ok
        }
    }

    val current = open
    if (current != null) {
        val list = if (current == "Favorites") songs.filter { it.id in favs }
        else (playlists[current] ?: emptyList()).mapNotNull { byId[it] }
        BackHandler { open = null }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { open = null }) { Icon(Icons.Filled.ArrowBack, "Back") }
                Text(current, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (list.isNotEmpty()) Button(onClick = { vm.play(list, 0); onOpen() }) { Text("Play all") }
                if (current != "Favorites") {
                    Box {
                        IconButton(onClick = { plMenu = true }) { Icon(Icons.Filled.MoreVert, "Playlist options") }
                        DropdownMenu(expanded = plMenu, onDismissRequest = { plMenu = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { plMenu = false; renaming = current })
                            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { plMenu = false; vm.duplicatePlaylist(current) })
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { plMenu = false; deleting = current })
                        }
                    }
                }
            }
            if (list.isEmpty()) {
                Center(if (current == "Favorites") "Tap the heart on a song to add it here" else "Empty. Use the ⋯ menu on a song and choose Add to playlist")
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(list, key = { i, s -> "${s.id}#$i" }) { i, s ->
                        SongRow(
                            song = s, isFav = s.id in favs,
                            onClick = { vm.play(list, i); onOpen() },
                            onFav = { vm.toggleFavorite(s.id) },
                            onPlayNext = { vm.playNext(s) },
                            onAddQueue = { vm.addToQueue(s) },
                            onAddToPlaylist = { onAddToPlaylist(s) },
                            onRemove = if (current == "Favorites") null else ({ vm.removeFromPlaylist(current, s.id) }),
                            extra = if (current == "Favorites") emptyList() else listOf(
                                "Move up" to { vm.movePlaylistItem(current, s.id, -1) },
                                "Move down" to { vm.movePlaylistItem(current, s.id, 1) }
                            )
                        )
                    }
                }
            }
        }
    } else {
        val flat = bookmarks.flatMap { (id, l) -> l.mapNotNull { b -> byId[id]?.let { it to b } } }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Playlists", fontSize = 32.sp, modifier = Modifier.weight(1f))
                    Button(onClick = { creating = true }) { Text("New") }
                }
            }
            item { PlaylistRow("Favorites", songs.count { it.id in favs }, true, { open = "Favorites" }, null) }
            items(playlists.keys.toList()) { name ->
                PlaylistRow(name, playlists[name]?.size ?: 0, false, { open = name }, { deleting = name })
            }
            item { Text("Bookmarks", fontSize = 20.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 4.dp)) }
            if (flat.isEmpty()) {
                item { Text("Tap the bookmark icon in Now Playing to save a moment", color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp)) }
            }
            items(flat.size) { idx ->
                val (s, b) = flat[idx]
                Row(
                    Modifier.fillMaxWidth().clickable { vm.play(listOf(s), 0, b.positionMs); onOpen() }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Bookmark, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(b.label)
                        Text("${s.title} \u00B7 ${fmt(b.positionMs)}", fontSize = 13.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

data class Group(val key: String, val title: String, val subtitle: String, val artwork: Any?, val songs: List<Song>)

private fun buildGroups(songs: List<Song>, mode: Int): List<Group> {
    val raw: List<Group> = when (mode) {
        0 -> songs.groupBy { it.albumId }.map { (id, l) ->
            Group("a$id", l.first().album, "${l.first().artist} \u00B7 ${l.size} songs", l.first().artworkUri, l)
        }
        1 -> songs.groupBy { it.artist }.map { (name, l) ->
            Group("r$name", name, "${l.size} songs", l.first().artworkUri, l)
        }
        else -> songs.groupBy { it.genre.ifBlank { "Unknown genre" } }.map { (name, l) ->
            Group("g$name", name, "${l.size} songs", l.first().artworkUri, l)
        }
    }
    return raw.sortedBy { it.title.lowercase() }
}

@Composable
fun GroupsScreen(
    songs: List<Song>, favs: Set<Long>, vm: MusicViewModel,
    onAddToPlaylist: (Song) -> Unit, onOpen: () -> Unit
) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = remember(songs, mode) { buildGroups(songs, mode) }
    val opened = groups.firstOrNull { it.key == openKey }

    if (songs.isEmpty()) { Center("No songs found"); return }

    if (opened != null) {
        val list = opened.songs
        BackHandler { openKey = null }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { openKey = null }) { Icon(Icons.Filled.ArrowBack, "Back") }
                Column(Modifier.weight(1f)) {
                    Text(opened.title, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(opened.subtitle, fontSize = 13.sp, color = Color.Gray, maxLines = 1)
                }
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { vm.play(list, 0); onOpen() }) { Text("Play") }
                OutlinedButton(onClick = { vm.play(list.shuffled(), 0); onOpen() }) { Text("Shuffle") }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(list, key = { i, s -> "${s.id}#$i" }) { i, s ->
                    SongRow(
                        song = s, isFav = s.id in favs,
                        onClick = { vm.play(list, i); onOpen() },
                        onFav = { vm.toggleFavorite(s.id) },
                        onPlayNext = { vm.playNext(s) },
                        onAddQueue = { vm.addToQueue(s) },
                        onAddToPlaylist = { onAddToPlaylist(s) }
                    )
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("Albums") })
                FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("Artists") })
                FilterChip(selected = mode == 2, onClick = { mode = 2 }, label = { Text("Genres") })
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(groups.size) { i ->
                    val g = groups[i]
                    Column(Modifier.clickable { openKey = g.key }) {
                        Art(g.artwork, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)))
                        Spacer(Modifier.height(6.dp))
                        Text(g.title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(g.subtitle, fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun StatBox(label: String, value: Int, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp)) {
        Text("$value", fontSize = 22.sp)
        Text(label, fontSize = 12.sp, color = Color.Gray)
    }
}

@Composable
fun SongCarousel(list: List<Song>, vm: MusicViewModel, onOpen: () -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(list) { i, s ->
            Column(Modifier.width(128.dp).clickable { vm.play(list, i); onOpen() }) {
                Art(s.artworkUri, Modifier.size(128.dp).clip(RoundedCornerShape(18.dp)))
                Spacer(Modifier.height(6.dp))
                Text(s.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.artist, fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun homeLabel(id: String) = when (id) {
    "stats" -> "Library stats"
    "shuffle" -> "Shuffle all button"
    "recent" -> "Recently played"
    "added" -> "Recently added"
    "fav" -> "Favorites"
    else -> id
}

@Composable
fun HomeScreen(songs: List<Song>, favs: Set<Long>, vm: MusicViewModel, onStats: () -> Unit, onOpen: () -> Unit) {
    val recentIds by vm.recent.collectAsState()
    val layout by vm.homeLayout.collectAsState()
    val byId = remember(songs) { songs.associateBy { it.id } }
    val recent = recentIds.mapNotNull { byId[it] }
    val added = remember(songs) { songs.sortedByDescending { it.dateAdded }.take(15) }
    val favSongs = songs.filter { it.id in favs }
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when {
        hour < 12 -> "Good morning"
        hour < 17 -> "Good afternoon"
        else -> "Good evening"
    }
    if (songs.isEmpty()) { Center("No songs found"); return }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(greeting, fontSize = 32.sp)
                    Text("Your offline collection", fontSize = 13.sp, color = Color.Gray)
                }
                IconButton(onClick = onStats) { Icon(Icons.Filled.BarChart, "Statistics") }
            }
        }
        layout.filter { it.visible }.forEach { sec ->
            when (sec.id) {
                "stats" -> {
                    item {
                        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatBox("Songs", songs.size, Modifier.weight(1f))
                            StatBox("Albums", songs.map { it.albumId }.distinct().size, Modifier.weight(1f))
                            StatBox("Favorites", favSongs.size, Modifier.weight(1f))
                        }
                    }
                }
                "shuffle" -> {
                    item {
                        Button(onClick = { vm.play(songs.shuffled(), 0); onOpen() }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                            Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Shuffle all")
                        }
                    }
                }
                "recent" -> {
                    if (recent.isNotEmpty()) {
                        item { Text("Recently played", fontSize = 20.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 10.dp)) }
                        item { SongCarousel(recent, vm, onOpen) }
                    }
                }
                "added" -> {
                    item { Text("Recently added", fontSize = 20.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 10.dp)) }
                    item { SongCarousel(added, vm, onOpen) }
                }
                "fav" -> {
                    if (favSongs.isNotEmpty()) {
                        item { Text("Favorites", fontSize = 20.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 10.dp)) }
                        item { SongCarousel(favSongs, vm, onOpen) }
                    }
                }
                else -> {}
            }
        }
    }
}

@Composable
fun SleepTimerDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val left by SleepTimer.leftMs.collectAsState()
    val eos by SleepTimer.endOfSong.collectAsState()
    val active = left > 0 || eos
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column {
                if (left > 0) Text("Music stops in ${fmt(left)}", color = MaterialTheme.colorScheme.primary)
                if (eos) Text("Music stops after this song", color = MaterialTheme.colorScheme.primary)
                listOf(15, 30, 45, 60).forEach { m ->
                    Text(
                        "$m minutes",
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                SleepTimer.start(m)
                                Toast.makeText(ctx, "Sleep timer: $m min", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                            .padding(vertical = 12.dp)
                    )
                }
                Text(
                    "End of this song",
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            SleepTimer.stopAfterCurrentSong()
                            Toast.makeText(ctx, "Will stop after this song", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                        .padding(vertical = 12.dp)
                )
            }
        },
        confirmButton = {
            if (active) TextButton(onClick = { SleepTimer.cancel(); onDismiss() }) { Text("Turn off") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

private fun hm(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "${s / 3600}h ${(s % 3600) / 60}m" else "${s / 60}m ${s % 60}s"
}

@Composable
fun StatText(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp)) {
        Text(value, fontSize = 22.sp)
        Text(label, fontSize = 12.sp, color = Color.Gray)
    }
}

@Composable
fun StatsScreen(songs: List<Song>, vm: MusicViewModel, onBack: () -> Unit) {
    val history by vm.history.collectAsState()
    var range by rememberSaveable { mutableIntStateOf(7) }
    var confirmClear by remember { mutableStateOf(false) }
    var card by remember { mutableStateOf<Bitmap?>(null) }
    val ctx = LocalContext.current
    val accentArgb = MaterialTheme.colorScheme.primary.toArgb()
    val byId = remember(songs) { songs.associateBy { it.id } }

    val since = if (range == 0) 0L else System.currentTimeMillis() - range * 86_400_000L
    val plays = history.filter { it.time >= since }
    val totalMs = plays.sumOf { it.listenedMs }
    val topSongs = plays.groupBy { it.songId }.entries.sortedByDescending { it.value.size }.take(5)
    val topArtists = plays.groupBy { it.artist }.entries.sortedByDescending { it.value.size }.take(5)

    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val dayStart = cal.timeInMillis
    val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
    val timeFmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
    val days = (6 downTo 0).map { i ->
        val st = dayStart - i * 86_400_000L
        val mins = history.filter { it.time >= st && it.time < st + 86_400_000L }.sumOf { it.listenedMs } / 60000f
        dayFmt.format(Date(st)) to mins
    }
    val maxMins = maxOf(1f, days.maxOf { it.second })

    val tz = java.util.TimeZone.getDefault()
    val dayIdx = { t: Long -> (t + tz.getOffset(t)) / 86_400_000L }
    val daySet = history.map { dayIdx(it.time) }.toSortedSet()
    val todayIdx = dayIdx(System.currentTimeMillis())
    var streakCur = 0
    var dd = if (todayIdx in daySet) todayIdx else todayIdx - 1
    while (dd in daySet) { streakCur++; dd-- }
    var streakBest = 0
    var run = 0
    var prevDay = Long.MIN_VALUE
    for (x in daySet) {
        run = if (x == prevDay + 1) run + 1 else 1
        if (run > streakBest) streakBest = run
        prevDay = x
    }
    val milestone = listOf(1000, 500, 250, 100, 50, 10).firstOrNull { history.size >= it }

    card?.let { bmp ->
        AlertDialog(
            onDismissRequest = { card = null },
            title = { Text("Your recap") },
            text = {
                Image(
                    bitmap = bmp.asImageBitmap(), contentDescription = "Recap card",
                    modifier = Modifier.fillMaxWidth().aspectRatio(1080f / 1350f).clip(RoundedCornerShape(16.dp))
                )
            },
            confirmButton = { TextButton(onClick = { ShareCard.share(ctx, bmp); card = null }) { Text("Share") } },
            dismissButton = { TextButton(onClick = { card = null }) { Text("Close") } }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear listening history?") },
            text = { Text("Your statistics will be reset. Your songs are not affected.") },
            confirmButton = { TextButton(onClick = { vm.clearHistory(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Statistics", fontSize = 28.sp, modifier = Modifier.weight(1f))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = range == 7, onClick = { range = 7 }, label = { Text("7 days") })
                    FilterChip(selected = range == 30, onClick = { range = 30 }, label = { Text("30 days") })
                    FilterChip(selected = range == 0, onClick = { range = 0 }, label = { Text("All time") })
                }
            }
            item {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatText("Listening time", hm(totalMs), Modifier.weight(1f))
                    StatText("Plays", "${plays.size}", Modifier.weight(1f))
                }
            }
            item {
                Column {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatText("Current streak", "$streakCur days", Modifier.weight(1f))
                        StatText("Best streak", "$streakBest days", Modifier.weight(1f))
                    }
                    if (milestone != null) {
                        Text(
                            "Milestone: $milestone plays reached", fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 8.dp)
                        )
                    }
                    AssistChip(
                        onClick = {
                            val label = when (range) { 7 -> "Last 7 days"; 30 -> "Last 30 days"; else -> "All time" }
                            card = ShareCard.create(
                                label, hm(totalMs), plays.size,
                                topSongs.map { it.value.first().title to it.value.size },
                                topArtists.firstOrNull()?.key, streakCur, accentArgb
                            )
                        },
                        label = { Text("Create recap card") },
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp)
                    )
                }
            }
            item {
                Text("Last 7 days", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 20.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(130.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    days.forEach { (label, mins) ->
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.fillMaxWidth().height(maxOf(3.dp, (90f * mins / maxMins).dp))
                                    .clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primary)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(label, fontSize = 11.sp, color = Color.Gray, maxLines = 1)
                        }
                    }
                }
                Text("Minutes listened per day", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(start = 20.dp))
            }
            if (plays.isEmpty()) {
                item {
                    Text(
                        "Nothing here yet. A play is counted after 10 seconds of listening.",
                        color = Color.Gray, modifier = Modifier.padding(20.dp)
                    )
                }
            } else {
                item { Text("Top songs", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp)) }
                items(topSongs.size) { i ->
                    val e = topSongs[i]
                    val song = byId[e.key]
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Art(song?.artworkUri, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(song?.title ?: e.value.first().title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song?.artist ?: e.value.first().artist, fontSize = 12.sp, color = Color.Gray, maxLines = 1)
                        }
                        Text("${e.value.size} plays", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
                item { Text("Top artists", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp)) }
                items(topArtists.size) { i ->
                    val e = topArtists[i]
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(e.key.ifBlank { "Unknown artist" }, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${e.value.size} plays", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
                item { Text("History", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp)) }
                val recentPlays = plays.takeLast(10).reversed()
                items(recentPlays.size) { i ->
                    val e = recentPlays[i]
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.artist, fontSize = 12.sp, color = Color.Gray, maxLines = 1)
                        }
                        Text(timeFmt.format(Date(e.time)), fontSize = 12.sp, color = Color.Gray)
                    }
                }
                item {
                    TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(start = 12.dp, top = 12.dp)) {
                        Text("Clear history")
                    }
                }
            }
        }
    }
}

@Composable
fun FoldersScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val folders by vm.folders.collectAsState()
    val excluded by vm.excluded.collectAsState()
    var withSub by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Folder exclusion", fontSize = 28.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.loadSongs() }) { Icon(Icons.Filled.Refresh, "Rescan library") }
        }
        Text(
            "Turn a folder off to hide its songs in this app. Your files are never deleted or moved.",
            fontSize = 13.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 20.dp)
        )
        Row(
            Modifier.fillMaxWidth().clickable { withSub = !withSub }.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = withSub, onCheckedChange = { withSub = it })
            Text("Apply to subfolders too")
        }
        Text(
            "${folders.count { it.path !in excluded }} of ${folders.size} folders shown",
            fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )
        if (folders.isEmpty()) {
            Center("No music folders found")
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(folders.size) { i ->
                    val f = folders[i]
                    val on = f.path !in excluded
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Folder, null, tint = if (on) MaterialTheme.colorScheme.primary else Color.Gray)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                f.path.removePrefix("/storage/emulated/0/").ifBlank { "/" },
                                fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (on) Color.Unspecified else Color.Gray
                            )
                            Text("${f.count} songs \u00B7 ${fmtSize(f.size)}", fontSize = 12.sp, color = Color.Gray)
                        }
                        Switch(checked = on, onCheckedChange = { vm.setFolderExcluded(f.path, !it, withSub) })
                    }
                }
            }
        }
    }
}

fun fmtSize(b: Long): String = when {
    b >= 1_000_000_000L -> "%.2f GB".format(b / 1e9)
    b >= 1_000_000L -> "%.1f MB".format(b / 1e6)
    else -> "${b / 1000} KB"
}

@Composable
fun ToolRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            Text(subtitle, fontSize = 12.sp, color = Color.Gray)
        }
        Icon(Icons.Filled.KeyboardArrowRight, null, tint = Color.Gray)
    }
}

@Composable
fun BarRow(label: String, value: Long, total: Long) {
    val frac = if (total > 0) (value.toFloat() / total).coerceIn(0.01f, 1f) else 0.01f
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        Row {
            Text(label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${fmtSize(value)} \u00B7 ${if (total > 0) (value * 100 / total) else 0}%", fontSize = 12.sp, color = Color.Gray)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
fun StorageScreen(songs: List<Song>, onBack: () -> Unit) {
    val total = songs.sumOf { it.size }
    val byExt = songs.groupBy { it.ext.ifBlank { "other" } }
        .map { it.key to it.value.sumOf { s -> s.size } }.sortedByDescending { it.second }
    val byFolder = songs.groupBy { it.folder.ifBlank { "Unknown folder" } }
        .map { it.key to it.value.sumOf { s -> s.size } }.sortedByDescending { it.second }.take(8)
    val largest = songs.sortedByDescending { it.size }.take(10)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Storage analyzer", fontSize = 28.sp, modifier = Modifier.weight(1f))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatText("Music size", fmtSize(total), Modifier.weight(1f))
                    StatText("Audio files", "${songs.size}", Modifier.weight(1f))
                }
                Text(
                    "Only music files indexed by Android are counted. This is not a full phone cleaner.",
                    fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
            item { Text("By format", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp)) }
            items(byExt.size) { i -> BarRow(byExt[i].first.uppercase(), byExt[i].second, total) }
            item { Text("By folder", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp)) }
            items(byFolder.size) { i -> BarRow(byFolder[i].first, byFolder[i].second, total) }
            item { Text("Largest files", fontSize = 18.sp, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp)) }
            items(largest.size) { i ->
                val s = largest[i]
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.folder, fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(fmtSize(s.size), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun DuplicatesScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val groups by vm.dupes.collectAsState()
    val progress by vm.scanProgress.collectAsState()
    val songs by vm.songs.collectAsState()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirm by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            selected = emptySet()
            vm.loadSongs()
        }
    }
    LaunchedEffect(songs) { vm.scanDuplicates() }

    val all = groups?.flatMap { it.songs } ?: emptyList()
    val picked = all.filter { it.id in selected }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${picked.size} files?") },
            text = {
                Text(
                    "${fmtSize(picked.sumOf { it.size })} will be freed. These files are deleted from your phone. " +
                        "Android will ask you to confirm. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    if (Build.VERSION.SDK_INT >= 30) {
                        val pi = MediaStore.createDeleteRequest(ctx.contentResolver, picked.map { it.uri })
                        launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    } else {
                        Toast.makeText(ctx, "On Android 10 or older, delete these files from your file manager.", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Duplicate finder", fontSize = 28.sp, modifier = Modifier.weight(1f))
        }
        val g = groups
        if (g == null) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(
                    if (progress.second > 0) "Comparing files ${progress.first}/${progress.second}" else "Scanning your library...",
                    color = Color.Gray
                )
            }
        } else if (g.isEmpty()) {
            Center("No duplicates found")
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    Text(
                        "Nothing is selected or deleted automatically. Pick the files you want to remove.",
                        fontSize = 13.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 20.dp)
                    )
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (g.any { it.exact }) {
                            AssistChip(
                                onClick = { selected = g.filter { it.exact }.flatMap { it.songs.drop(1) }.map { it.id }.toSet() },
                                label = { Text("Select extra copies") }
                            )
                        }
                        if (selected.isNotEmpty()) AssistChip(onClick = { selected = emptySet() }, label = { Text("Clear selection") })
                    }
                }
                items(g.size) { gi ->
                    val grp = g[gi]
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)
                    ) {
                        Text(
                            if (grp.exact) "Identical files" else "Possible duplicates",
                            fontSize = 12.sp,
                            color = if (grp.exact) MaterialTheme.colorScheme.primary else Color.Gray
                        )
                        Text(grp.songs.first().title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        grp.songs.forEach { s ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    selected = if (s.id in selected) selected - s.id else selected + s.id
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = s.id in selected,
                                    onCheckedChange = { selected = if (it) selected + s.id else selected - s.id }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(s.fileName.ifBlank { s.title }, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${s.folder} \u00B7 ${fmtSize(s.size)} \u00B7 ${fmt(s.durationMs)}",
                                        fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (picked.isNotEmpty()) {
                Button(
                    onClick = { confirm = true },
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                ) { Text("Delete selected (${picked.size}) \u00B7 ${fmtSize(picked.sumOf { it.size })}") }
            }
        }
    }
}

private fun hzLabel(hz: Int) = if (hz >= 1000) "%.1f kHz".format(hz / 1000f) else "$hz Hz"

@Composable
fun SpeedDialog(vm: MusicViewModel, onDismiss: () -> Unit) {
    val ui by vm.ui.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speed & pitch") },
        text = {
            Column {
                Text("Speed  ${"%.2f".format(ui.speed)}x")
                Slider(
                    value = ui.speed, onValueChange = { vm.setSpeedPitch(it, ui.pitch) },
                    valueRange = 0.5f..2f, steps = 14
                )
                Text("Pitch  ${"%.2f".format(ui.pitch)}")
                Slider(
                    value = ui.pitch, onValueChange = { vm.setSpeedPitch(ui.speed, it) },
                    valueRange = 0.5f..2f, steps = 14
                )
                Text("Normal music playback is 1.00 speed and 1.00 pitch.", fontSize = 12.sp, color = Color.Gray)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { vm.setSpeedPitch(1f, 1f) }) { Text("Reset") } }
    )
}

@Composable
fun AbDialog(vm: MusicViewModel, onDismiss: () -> Unit) {
    val a by vm.abA.collectAsState()
    val b by vm.abB.collectAsState()
    val ui by vm.ui.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("A-B repeat") },
        text = {
            Column {
                Text("Now: ${fmt(ui.positionMs)}", color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                Text("A: ${a?.let { fmt(it) } ?: "not set"}      B: ${b?.let { fmt(it) } ?: "not set"}")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.setAbA() }) { Text("Set A") }
                    Button(onClick = { vm.setAbB() }) { Text("Set B") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Play the song, tap Set A at the start of the part you like, then Set B at the end. " +
                        "That part repeats until you clear it or change the song.",
                    fontSize = 12.sp, color = Color.Gray
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { vm.clearAb() }) { Text("Clear") } }
    )
}

@Composable
fun EqualizerScreen(onBack: () -> Unit) {
    val available by AudioFx.available.collectAsState()
    val enabled by AudioFx.enabled.collectAsState()
    val levels by AudioFx.levels.collectAsState()
    val info by AudioFx.info.collectAsState()
    val bass by AudioFx.bassStrength.collectAsState()
    val bassOk by AudioFx.bassSupported.collectAsState()
    val inf = info
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Equalizer", fontSize = 28.sp, modifier = Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = { AudioFx.setEnabled(it) }, enabled = available)
        }
        if (!available || inf == null) {
            Text(
                "The equalizer is not available right now. Start playing a song and open this screen again. " +
                    "Some devices do not support it.",
                color = Color.Gray, modifier = Modifier.padding(20.dp)
            )
        } else {
            Text("Presets", fontSize = 16.sp, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistChip(onClick = { AudioFx.flat(); AudioFx.setEnabled(true) }, label = { Text("Flat") })
                inf.presets.forEachIndexed { i, name ->
                    AssistChip(onClick = { AudioFx.usePreset(i); AudioFx.setEnabled(true) }, label = { Text(name) })
                }
            }
            Text("Bands", fontSize = 16.sp, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp))
            inf.freqsHz.forEachIndexed { i, hz ->
                val level = levels.getOrElse(i) { 0 }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(hzLabel(hz), fontSize = 13.sp, modifier = Modifier.width(64.dp))
                    Slider(
                        value = level.toFloat(),
                        onValueChange = { AudioFx.setBand(i, it.toInt()); if (!enabled) AudioFx.setEnabled(true) },
                        valueRange = inf.minLevel.toFloat()..inf.maxLevel.toFloat(),
                        modifier = Modifier.weight(1f)
                    )
                    Text("%+.0f dB".format(level / 100f), fontSize = 12.sp, color = Color.Gray, modifier = Modifier.width(52.dp))
                }
            }
            if (bassOk) {
                Text("Bass boost", fontSize = 16.sp, modifier = Modifier.padding(start = 20.dp, top = 20.dp))
                Slider(
                    value = bass.toFloat(),
                    onValueChange = { AudioFx.setBass(it.toInt()); if (!enabled) AudioFx.setEnabled(true) },
                    valueRange = 0f..1000f,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
            Text(
                "Effects depend on your phone and audio output. Settings are saved on this device.",
                fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(20.dp)
            )
        }
    }
}

@Composable
fun VinylArt(artwork: Any?, playing: Boolean, modifier: Modifier) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (playing) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                angle = (angle + (now - last) / 1_000_000_000f * 36f) % 360f
                last = now
            }
        }
    }
    Box(modifier.aspectRatio(1f), Alignment.Center) {
        Box(Modifier.fillMaxSize().rotate(angle), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(Color(0xFF0B0B0B), radius = r)
                for (i in 1..7) {
                    drawCircle(Color(0xFF1B1B1B), radius = r * (0.42f + i * 0.07f), style = Stroke(width = 2f))
                }
            }
            Art(artwork, Modifier.fillMaxSize(0.38f).clip(CircleShape))
            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(0xFF0B0B0B)))
        }
    }
}

@Composable
fun LyricsScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val state by vm.lyrics.collectAsState()
    val listState = rememberLazyListState()
    var menu by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attachLyrics(uri)
    }
    LaunchedEffect(ui.mediaId) { vm.loadLyrics() }

    val songId = ui.mediaId.toLongOrNull()
    val current = state
    val loading = current == null || current.songId != songId
    val lyrics = if (loading) null else current?.lyrics
    val activeIdx = if (lyrics != null && lyrics.synced) {
        lyrics.lines.indexOfLast { (it.timeMs ?: Long.MAX_VALUE) <= ui.positionMs }
    } else -1
    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) listState.animateScrollToItem(maxOf(0, activeIdx - 2))
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Column(Modifier.weight(1f)) {
                Text("Lyrics", fontSize = 24.sp)
                Text(ui.title, fontSize = 13.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Lyrics options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Add lyrics file (.lrc or .txt)") },
                        onClick = { menu = false; picker.launch(arrayOf("*/*")) }
                    )
                    DropdownMenuItem(
                        text = { Text("Remove saved lyrics") },
                        onClick = { menu = false; vm.removeLyrics() }
                    )
                }
            }
        }
        if (loading) {
            Center("Looking for lyrics...")
        } else if (lyrics == null) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No lyrics found", fontSize = 20.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "The app looks inside the song's tags and for a .lrc file with the same name. " +
                        "You can also add a .lrc or .txt file yourself.",
                    color = Color.Gray, fontSize = 13.sp
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Add lyrics file") }
            }
        } else {
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(lyrics.lines) { i, l ->
                    val active = i == activeIdx
                    Text(
                        l.text.ifBlank { "\u266A" },
                        fontSize = if (active) 24.sp else 20.sp,
                        color = when {
                            !lyrics.synced -> Color.Unspecified
                            active -> MaterialTheme.colorScheme.primary
                            else -> Color.Gray
                        },
                        modifier = Modifier.fillMaxWidth().clickable(enabled = l.timeMs != null) {
                            l.timeMs?.let { vm.seekTo(it) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun SkipButton(seconds: Int, forward: Boolean, boxSize: Dp = 44.dp, onClick: () -> Unit) {
    val desc = if (forward) "Skip forward $seconds seconds" else "Skip back $seconds seconds"
    IconButton(onClick = onClick, Modifier.size(boxSize)) {
        if (seconds == 10) {
            Icon(if (forward) Icons.Filled.Forward10 else Icons.Filled.Replay10, desc, Modifier.size(boxSize * 0.73f))
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Filled.Replay, desc,
                    Modifier.size(boxSize * 0.73f).graphicsLayer { scaleX = if (forward) -1f else 1f }
                )
                Text("$seconds", fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun AlphabetIndex(letters: List<Char>, active: Set<Char>, onSelect: (Char) -> Unit, modifier: Modifier) {
    var touched by remember { mutableStateOf<Char?>(null) }
    val select by rememberUpdatedState(onSelect)
    Box(modifier) {
        touched?.let { c ->
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = (-76).dp).size(56.dp)
                    .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primary),
                Alignment.Center
            ) { Text("$c", fontSize = 28.sp, color = MaterialTheme.colorScheme.onPrimary) }
        }
        Column(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    fun pick(y: Float) {
                        val i = (y / size.height * letters.size).toInt().coerceIn(0, letters.size - 1)
                        touched = letters[i]
                        select(letters[i])
                    }
                    pick(down.position.y)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        pick(ch.position.y)
                    }
                    touched = null
                }
            },
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            letters.forEach { c ->
                Text(
                    "$c", fontSize = 10.sp,
                    color = if (c in active) MaterialTheme.colorScheme.primary else Color.Gray
                )
            }
        }
    }
}

@Composable
fun VinylNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    val lyricsState by vm.lyrics.collectAsState()
    LaunchedEffect(ui.mediaId) { vm.loadLyrics() }
    val ls = lyricsState
    val lyrics = if (ls != null && ls.songId == songId) ls.lyrics else null
    val activeIdx = if (lyrics != null && lyrics.synced) {
        lyrics.lines.indexOfLast { (it.timeMs ?: Long.MAX_VALUE) <= ui.positionMs }
    } else -1
    val line1 = lyrics?.lines?.getOrNull(maxOf(activeIdx, 0))?.text?.ifBlank { "\u266A" }
    val line2 = lyrics?.lines?.getOrNull(maxOf(activeIdx, 0) + 1)?.text
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val onBg = MaterialTheme.colorScheme.onBackground
    val durState = rememberUpdatedState(ui.durationMs)

    Column(Modifier.fillMaxSize().padding(top = 8.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onSleep) {
                Icon(Icons.Filled.Bedtime, "Sleep timer", tint = if (sleepOn) primary else LocalContentColor.current)
            }
            IconButton(onClick = onRingtone) { Icon(Icons.Filled.ContentCut, "Cut as ringtone") }
            IconButton(onClick = onBookmark) { Icon(Icons.Filled.BookmarkBorder, "Bookmarks") }
            IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
        }
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(
                ui.title.uppercase(), fontSize = 26.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(ui.artist, fontSize = 15.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${fmt(ui.positionMs)} / ${fmt(ui.durationMs)}", fontSize = 12.sp, color = Color.Gray)
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val d = minOf(maxHeight, maxWidth)
            var angle by remember { mutableFloatStateOf(0f) }
            var dragFrac by remember { mutableStateOf<Float?>(null) }
            LaunchedEffect(ui.isPlaying) {
                if (ui.isPlaying) {
                    var last = withFrameNanos { it }
                    while (true) {
                        val now = withFrameNanos { it }
                        angle = (angle + (now - last) / 1_000_000_000f * 30f) % 360f
                        last = now
                    }
                }
            }
            val frac = dragFrac ?: if (ui.durationMs > 0) (ui.positionMs.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f

            // Big round artwork with a progress arc around it (drag the arc to seek)
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = 84.dp).requiredSize(d)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            fun fracAt(p: Offset): Float? {
                                val dx = p.x - cx
                                val dy = p.y - cy
                                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                                if (dist < size.width * 0.40f || dist > size.width * 0.56f) return null
                                var deg = Math.toDegrees(kotlin.math.atan2(dy, dx).toDouble()).toFloat()
                                if (deg < 0f) deg += 360f
                                return if (deg >= 180f) (deg - 180f) / 180f else null
                            }
                            val f0 = fracAt(down.position) ?: return@awaitEachGesture
                            down.consume()
                            dragFrac = f0
                            var lastFrac = f0
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                ch.consume()
                                fracAt(ch.position)?.let { lastFrac = it; dragFrac = it }
                            }
                            dragFrac = null
                            val dur = durState.value
                            if (dur > 0) vm.seekTo((lastFrac * dur).toLong())
                        }
                    },
                Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension * 0.47f
                    val sw = 5.dp.toPx()
                    drawCircle(track.copy(alpha = 0.55f), radius = size.minDimension * 0.45f)
                    drawArc(
                        track, 180f, 180f, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r),
                        style = Stroke(width = sw, cap = StrokeCap.Round)
                    )
                    if (frac > 0f) {
                        drawArc(
                            primary, 180f, 180f * frac, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r),
                            style = Stroke(width = sw, cap = StrokeCap.Round)
                        )
                    }
                    val a = Math.toRadians((180f + 180f * frac).toDouble())
                    drawCircle(
                        primary, radius = sw * 1.7f,
                        center = Offset(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * kotlin.math.sin(a).toFloat())
                    )
                }
                Box(Modifier.size(d * 0.82f).rotate(angle).clip(CircleShape)) {
                    Art(ui.artwork, Modifier.fillMaxSize())
                }
                Box(Modifier.size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background))
            }

            // Vertical control capsule: skip buttons outside, previous/next next to play
            val btn = minOf(maxOf((maxHeight - 32.dp) / 5.8f, 34.dp), 48.dp)
            Column(
                Modifier.align(Alignment.CenterStart).padding(start = 16.dp).width(56.dp)
                    .clip(RoundedCornerShape(28.dp)).background(track).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = { vm.toggleShuffle() }, Modifier.size(btn)) {
                    Icon(Icons.Filled.Shuffle, "Shuffle", tint = if (ui.shuffle) primary else Color.Gray)
                }
                SkipButton(skip, forward = true, boxSize = btn) { vm.skipBy(skip) }
                FilledIconButton(
                    onClick = { vm.togglePlay() }, Modifier.size(btn * 1.2f),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = primary, contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(btn * 0.7f))
                }
                SkipButton(skip, forward = false, boxSize = btn) { vm.skipBy(-skip) }
                IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }, Modifier.size(btn)) {
                    Icon(
                        if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite",
                        tint = if (isFav) primary else Color.Gray
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (line1 != null) {
                Text(line1, fontSize = 16.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line2 != null) {
                    Text(
                        line2, fontSize = 16.sp, textAlign = TextAlign.Center, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = onBg.copy(alpha = 0.4f)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.previous() }, Modifier.size(52.dp)) {
                    Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(34.dp))
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = onLyrics) { Text("See all lyrics") }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { vm.next() }, Modifier.size(52.dp)) {
                    Icon(Icons.Filled.SkipNext, "Next", Modifier.size(34.dp))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssistChip(
                onClick = onSpeed,
                label = { Text(if (ui.speed != 1f || ui.pitch != 1f) "%.2fx".format(ui.speed) else "Speed") }
            )
            AssistChip(onClick = onAb, label = { Text(if (abOn) "A-B on" else "A-B repeat") })
            AssistChip(onClick = onEq, label = { Text("Equalizer") })
            AssistChip(
                onClick = { vm.cycleRepeat() },
                label = { Text(when (ui.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeat one"; Player.REPEAT_MODE_ALL -> "Repeat all"; else -> "Repeat off" }) }
            )
        }
    }
}

@Composable
fun SettingsScreen(vm: MusicViewModel, onDupes: () -> Unit, onStorage: () -> Unit, onFolders: () -> Unit) {
    val accent by vm.accent.collectAsState()
    val soft by vm.softDark.collectAsState()
    var showBackup by remember { mutableStateOf(false) }
    var showHome by remember { mutableStateOf(false) }
    val light by vm.light.collectAsState()
    val vinyl by vm.vinyl.collectAsState()
    val skip by vm.skipSec.collectAsState()
    val layout by vm.homeLayout.collectAsState()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup(uri)
    }
    if (showBackup) {
        AlertDialog(
            onDismissRequest = { showBackup = false },
            title = { Text("Backup & restore") },
            text = {
                Column {
                    Text(
                        "A backup file keeps your playlists, favorites, bookmarks, statistics and settings. " +
                            "Restoring merges the file into this app and deletes nothing.",
                        fontSize = 13.sp, color = Color.Gray
                    )
                    Text(
                        "Create backup", color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showBackup = false
                            exportLauncher.launch("music-player-backup.json")
                        }.padding(top = 18.dp, bottom = 12.dp)
                    )
                    Text(
                        "Restore from backup", color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showBackup = false
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        }.padding(vertical = 12.dp)
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showBackup = false }) { Text("Close") } }
        )
    }
    if (showHome) {
        AlertDialog(
            onDismissRequest = { showHome = false },
            title = { Text("Customize Home") },
            text = {
                Column {
                    layout.forEach { sec ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(homeLabel(sec.id), modifier = Modifier.weight(1f), fontSize = 14.sp)
                            IconButton(onClick = { vm.moveHome(sec.id, -1) }, Modifier.size(36.dp)) {
                                Icon(Icons.Filled.KeyboardArrowUp, "Move up", tint = Color.Gray)
                            }
                            IconButton(onClick = { vm.moveHome(sec.id, 1) }, Modifier.size(36.dp)) {
                                Icon(Icons.Filled.KeyboardArrowDown, "Move down", tint = Color.Gray)
                            }
                            Switch(checked = sec.visible, onCheckedChange = { vm.setHomeVisible(sec.id, it) })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHome = false }) { Text("Done") } }
        )
    }
    val colors = ACCENTS.map { it.color }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Accent colour - ${ACCENTS.firstOrNull { it.color == accent }?.name ?: ""}", fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            colors.forEach { c ->
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color(c))
                        .then(if (c == accent) Modifier.border(3.dp, MaterialTheme.colorScheme.onBackground, CircleShape) else Modifier)
                        .clickable { vm.setAccent(c) }
                )
            }
        }
        Text("Background", fontSize = 16.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !light && !soft, onClick = { vm.setLight(false); vm.setSoftDark(false) }, label = { Text("AMOLED Black") })
            FilterChip(selected = !light && soft, onClick = { vm.setLight(false); vm.setSoftDark(true) }, label = { Text("Soft Dark") })
            FilterChip(selected = light, onClick = { vm.setLight(true) }, label = { Text("Light") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Vinyl mode", fontSize = 16.sp)
                Text("Show a spinning record on Now Playing", fontSize = 12.sp, color = Color.Gray)
            }
            Switch(checked = vinyl, onCheckedChange = { vm.setVinyl(it) })
        }
        Text("Skip buttons", fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = skip == 10, onClick = { vm.setSkipSec(10) }, label = { Text("10 seconds") })
            FilterChip(selected = skip == 15, onClick = { vm.setSkipSec(15) }, label = { Text("15 seconds") })
        }
        ToolRow(Icons.Filled.Dashboard, "Customize Home", "Show, hide and reorder Home sections", { showHome = true })
        Text("Library tools", fontSize = 16.sp)
        ToolRow(Icons.Filled.ContentCopy, "Duplicate finder", "Find identical or repeated songs", onDupes)
        ToolRow(Icons.Filled.PieChart, "Storage analyzer", "See how much space your music uses", onStorage)
        ToolRow(Icons.Filled.Folder, "Folder exclusion", "Hide folders like WhatsApp Audio or Ringtones", onFolders)
        ToolRow(Icons.Filled.Backup, "Backup & restore", "Save or restore playlists, favorites and settings", { showBackup = true })
        Text("MUSIC PLAYER - VIBE PLAY", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun Center(text: String) = Box(Modifier.fillMaxSize(), Alignment.Center) { Text(text, color = Color.Gray) }

@Composable
fun Art(uri: Any?, modifier: Modifier) {
    Box(modifier.background(Color(0xFF1A1A1A)), Alignment.Center) {
        Icon(Icons.Filled.MusicNote, null, tint = Color.DarkGray)
        AsyncImage(uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun MiniPlayer(ui: PlayerUi, vm: MusicViewModel, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Art(ui.artwork, Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(ui.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ui.artist, fontSize = 12.sp, color = Color.Gray, maxLines = 1)
        }
        IconButton(onClick = { vm.togglePlay() }) {
            Icon(
                if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                "Play/Pause", tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
fun NowPlaying(vm: MusicViewModel, onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val favs by vm.favorites.collectAsState()
    val songId = ui.mediaId.toLongOrNull()
    val isFav = songId != null && songId in favs
    var showBm by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    val sleepLeft by SleepTimer.leftMs.collectAsState()
    val sleepEos by SleepTimer.endOfSong.collectAsState()
    val sleepOn = sleepLeft > 0 || sleepEos
    if (showSleep) SleepTimerDialog { showSleep = false }
    var showSpeed by remember { mutableStateOf(false) }
    val vinyl by vm.vinyl.collectAsState()
    val skip by vm.skipSec.collectAsState()
    var showAb by remember { mutableStateOf(false) }
    val abA by vm.abA.collectAsState()
    if (showSpeed) SpeedDialog(vm) { showSpeed = false }
    if (showAb) AbDialog(vm) { showAb = false }
    if (showBm) BookmarkDialog(vm, songId) { showBm = false }
    if (vinyl) {
        VinylNowPlaying(
            vm = vm, ui = ui, isFav = isFav, songId = songId, skip = skip,
            abOn = abA != null, sleepOn = sleepOn,
            onBack = onBack, onQueue = onQueue, onEq = onEq, onLyrics = onLyrics, onRingtone = onRingtone,
            onSleep = { showSleep = true }, onBookmark = { showBm = true },
            onSpeed = { showSpeed = true }, onAb = { showAb = true }
        )
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showSleep = true }) {
                Icon(
                    Icons.Filled.Bedtime, "Sleep timer",
                    tint = if (sleepOn) MaterialTheme.colorScheme.primary else LocalContentColor.current
                )
            }
            IconButton(onClick = onRingtone) { Icon(Icons.Filled.ContentCut, "Cut as ringtone") }
            IconButton(onClick = { showBm = true }) { Icon(Icons.Filled.BookmarkBorder, "Bookmarks") }
            IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
            IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }) {
                Icon(
                    if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    "Favorite",
                    tint = if (isFav) MaterialTheme.colorScheme.primary else Color.Gray
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (vinyl) {
            VinylArt(ui.artwork, ui.isPlaying, Modifier.fillMaxWidth(0.92f))
        } else {
            Art(ui.artwork, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)))
        }
        Spacer(Modifier.height(28.dp))
        Text(ui.title, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(ui.artist, color = Color.Gray, maxLines = 1)
        Spacer(Modifier.height(20.dp))
        Slider(
            value = ui.positionMs.toFloat().coerceAtMost(ui.durationMs.toFloat().coerceAtLeast(1f)),
            onValueChange = { vm.seekTo(it.toLong()) },
            valueRange = 0f..ui.durationMs.toFloat().coerceAtLeast(1f)
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(fmt(ui.positionMs), fontSize = 12.sp, color = Color.Gray)
            Text(fmt(ui.durationMs), fontSize = 12.sp, color = Color.Gray)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = { vm.toggleShuffle() }, Modifier.size(38.dp)) {
                Icon(
                    Icons.Filled.Shuffle, "Shuffle",
                    tint = if (ui.shuffle) MaterialTheme.colorScheme.primary else Color.Gray
                )
            }
            SkipButton(skip, forward = false) { vm.skipBy(-skip) }
            IconButton(onClick = { vm.previous() }, Modifier.size(44.dp)) {
                Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(30.dp))
            }
            FilledIconButton(
                onClick = { vm.togglePlay() }, Modifier.size(62.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(36.dp))
            }
            IconButton(onClick = { vm.next() }, Modifier.size(44.dp)) {
                Icon(Icons.Filled.SkipNext, "Next", Modifier.size(30.dp))
            }
            SkipButton(skip, forward = true) { vm.skipBy(skip) }
            IconButton(onClick = { vm.cycleRepeat() }, Modifier.size(38.dp)) {
                Icon(
                    if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    "Repeat",
                    tint = if (ui.repeatMode == Player.REPEAT_MODE_OFF) Color.Gray else MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(
                onClick = { showSpeed = true },
                label = { Text(if (ui.speed != 1f || ui.pitch != 1f) "%.2fx".format(ui.speed) else "Speed") }
            )
            AssistChip(onClick = { showAb = true }, label = { Text(if (abA != null) "A-B on" else "A-B repeat") })
            AssistChip(onClick = onEq, label = { Text("Equalizer") })
            AssistChip(onClick = onLyrics, label = { Text("Lyrics") })
        }
    }
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
