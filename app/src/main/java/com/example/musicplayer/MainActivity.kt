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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

private val Accent = Color(0xFF1ED6A0)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent, background = Color.Black, surface = Color.Black,
                    onBackground = Color.White, onSurface = Color.White
                )
            ) { Surface(Modifier.fillMaxSize(), color = Color.Black) { App() } }
        }
    }
}

private fun audioPermission() =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasAudio(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, audioPermission()) == PackageManager.PERMISSION_GRANTED

@Composable
fun App(vm: MusicViewModel = viewModel()) {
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
            Icon(Icons.Filled.MusicNote, null, tint = Accent, modifier = Modifier.size(64.dp))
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
    val ui by vm.ui.collectAsState()
    val songs by vm.songs.collectAsState()

    if (showNow) {
        BackHandler { showNow = false }
        NowPlaying(vm) { showNow = false }
        return
    }

    val tabs = listOf(
        "Home" to Icons.Filled.Home, "Songs" to Icons.Filled.MusicNote,
        "Albums" to Icons.Filled.Album, "Playlists" to Icons.Filled.QueueMusic,
        "Settings" to Icons.Filled.Settings
    )
    Scaffold(
        containerColor = Color.Black,
        bottomBar = {
            Column {
                if (ui.hasMedia) MiniPlayer(ui, vm) { showNow = true }
                NavigationBar(containerColor = Color.Black) {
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
            if (tab == 1) {
                if (songs.isEmpty()) Center("Songs onnum kedaikala")
                else LazyColumn {
                    itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.play(i); showNow = true }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Art(s.artworkUri, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(s.artist, fontSize = 13.sp, color = Color.Gray, maxLines = 1)
                            }
                        }
                    }
                }
            } else Center("${tabs[tab].first} - coming soon")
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
        Modifier.fillMaxWidth().background(Color(0xFF121212)).clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Art(ui.artwork, Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(ui.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ui.artist, fontSize = 12.sp, color = Color.Gray, maxLines = 1)
        }
        IconButton(onClick = vm::togglePlay) {
            Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", tint = Accent)
        }
    }
}

@Composable
fun NowPlaying(vm: MusicViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth()) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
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
            IconButton(onClick = vm::previous, Modifier.size(56.dp)) {
                Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp))
            }
            FilledIconButton(
                onClick = vm::togglePlay, Modifier.size(72.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent, contentColor = Color.Black)
            ) {
                Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(40.dp))
            }
            IconButton(onClick = vm::next, Modifier.size(56.dp)) {
                Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp))
            }
        }
    }
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
