package com.example.musicplayer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: MusicViewModel = viewModel()
            val accent by vm.accent.collectAsState()
            val soft by vm.softDark.collectAsState()
            val bg = if (soft) Color(0xFF16161C) else Color.Black
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(accent),
                    background = bg,
                    surface = bg,
                    surfaceVariant = if (soft) Color(0xFF22222A) else Color(0xFF121212),
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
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
            Text("Music access venum", fontSize = 22.sp)
            Spacer(Modifier.height(8.dp))
            Text("Unga phone la irukkura songs ah scan panna mattum use pannuvom. Internet use illa.")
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
    val ui by vm.ui.collectAsState()
    val songs by vm.songs.collectAsState()
    val favs by vm.favorites.collectAsState()

    if (showQueue) {
        BackHandler { showQueue = false }
        QueueScreen(vm) { showQueue = false }
        return
    }
    if (showNow) {
        BackHandler { showNow = false }
        NowPlaying(vm, onBack = { showNow = false }, onQueue = { showQueue = true })
        return
    }

    val tabs = listOf(
        "Home" to Icons.Filled.Home, "Songs" to Icons.Filled.MusicNote,
        "Albums" to Icons.Filled.Album, "Playlists" to Icons.Filled.QueueMusic,
        "Settings" to Icons.Filled.Settings
    )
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
                1 -> SongsScreen(songs, favs, vm) { showNow = true }
                4 -> SettingsScreen(vm)
                else -> Center("${tabs[tab].first} - coming soon")
            }
        }
    }
}

@Composable
fun SongsScreen(songs: List<Song>, favs: Set<Long>, vm: MusicViewModel, onOpen: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFav by rememberSaveable { mutableStateOf(false) }
    val shown = songs.filter { s ->
        (!onlyFav || s.id in favs) &&
            (query.isBlank() || s.title.contains(query, true) || s.artist.contains(query, true))
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search songs or artists") },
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
            Center(if (onlyFav) "Favorites onnum illa. Song la heart tap pannunga" else "Songs onnum kedaikala")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(shown, key = { _, s -> s.id }) { i, s ->
                    SongRow(
                        song = s,
                        isFav = s.id in favs,
                        onClick = { vm.play(shown, i); onOpen() },
                        onFav = { vm.toggleFavorite(s.id) },
                        onPlayNext = { vm.playNext(s) },
                        onAddQueue = { vm.addToQueue(s) }
                    )
                }
            }
        }
    }
}

@Composable
fun SongRow(
    song: Song, isFav: Boolean, onClick: () -> Unit, onFav: () -> Unit,
    onPlayNext: () -> Unit, onAddQueue: () -> Unit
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
            }
        }
    }
}

@Composable
fun QueueScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val queue by vm.queue.collectAsState()
    val current by vm.queueIndex.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Text("Up next \u00B7 ${queue.size}", fontSize = 20.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.clearQueueExceptCurrent() }) { Text("Clear") }
        }
        if (queue.isEmpty()) {
            Center("Queue empty")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(queue) { i, q ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.jumpTo(i) }
                            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Art(q.artwork, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                q.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (i == current) MaterialTheme.colorScheme.primary else Color.Unspecified
                            )
                            Text(q.artist, fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { vm.moveQueueItem(i, i - 1) }, Modifier.size(36.dp)) {
                            Icon(Icons.Filled.KeyboardArrowUp, "Move up", tint = Color.Gray)
                        }
                        IconButton(onClick = { vm.moveQueueItem(i, i + 1) }, Modifier.size(36.dp)) {
                            Icon(Icons.Filled.KeyboardArrowDown, "Move down", tint = Color.Gray)
                        }
                        IconButton(onClick = { vm.removeQueueItem(i) }, Modifier.size(36.dp)) {
                            Icon(Icons.Filled.Close, "Remove", tint = Color.Gray)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: MusicViewModel) {
    val accent by vm.accent.collectAsState()
    val soft by vm.softDark.collectAsState()
    val colors = listOf(0xFF8B5CF6, 0xFF3B82F6, 0xFF22C55E, 0xFFF97316, 0xFFEC4899).map { it.toInt() }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Accent colour", fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            colors.forEach { c ->
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color(c))
                        .then(if (c == accent) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                        .clickable { vm.setAccent(c) }
                )
            }
        }
        Text("Background", fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !soft, onClick = { vm.setSoftDark(false) }, label = { Text("AMOLED Black") })
            FilterChip(selected = soft, onClick = { vm.setSoftDark(true) }, label = { Text("Soft Dark") })
        }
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
fun NowPlaying(vm: MusicViewModel, onBack: () -> Unit, onQueue: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val favs by vm.favorites.collectAsState()
    val songId = ui.mediaId.toLongOrNull()
    val isFav = songId != null && songId in favs
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Spacer(Modifier.weight(1f))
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
        Art(ui.artwork, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)))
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
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            IconButton(onClick = { vm.previous() }, Modifier.size(56.dp)) {
                Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp))
            }
            FilledIconButton(
                onClick = { vm.togglePlay() }, Modifier.size(72.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.Black
                )
            ) {
                Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(40.dp))
            }
            IconButton(onClick = { vm.next() }, Modifier.size(56.dp)) {
                Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp))
            }
        }
    }
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
