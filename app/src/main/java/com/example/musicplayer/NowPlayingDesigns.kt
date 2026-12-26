package com.example.musicplayer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import android.graphics.drawable.BitmapDrawable
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import coil.compose.AsyncImage

private fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

// Drag or tap: reports a 0..1 position while dragging, then seeks on release
private fun Modifier.seekGesture(fracAt: (Float, Float) -> Float, onDrag: (Float?) -> Unit, onDone: (Float) -> Unit) =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var last = fracAt(down.position.x, size.width.toFloat())
            onDrag(last)
            while (true) {
                val ch = awaitPointerEvent().changes.firstOrNull() ?: break
                if (!ch.pressed) break
                ch.consume()
                last = fracAt(ch.position.x, size.width.toFloat())
                onDrag(last)
            }
            onDone(last)
            onDrag(null)
        }
    }

private fun progress(ui: PlayerUi): Float =
    if (ui.durationMs > 0) (ui.positionMs.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f

/** Tap = onClick, long press = onHold (used for previous/next song vs. skip seconds). */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.tapHold(onClick: () -> Unit, onHold: (() -> Unit)? = null) =
    combinedClickable(onClick = onClick, onLongClick = onHold)

/** Speed, A-B, equalizer, lyrics, sleep timer, bookmarks and ringtone, behind one button. */
@Composable
private fun MoreMenu(
    abOn: Boolean, sleepOn: Boolean, onSpeed: () -> Unit, onAb: () -> Unit, onEq: () -> Unit,
    onLyrics: () -> Unit, onSleep: () -> Unit, onBookmark: () -> Unit, onRingtone: () -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreHoriz, "More tools") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                "Speed and pitch" to onSpeed,
                (if (abOn) "A-B repeat (on)" else "A-B repeat") to onAb,
                "Equalizer" to onEq,
                "Lyrics" to onLyrics,
                (if (sleepOn) "Sleep timer (on)" else "Sleep timer") to onSleep,
                "Bookmarks" to onBookmark,
                "Cut as ringtone" to onRingtone
            ).forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
            }
        }
    }
}

@Composable
private fun ModeButtons(vm: MusicViewModel, ui: PlayerUi, on: Color, off: Color, repeat: Boolean) {
    if (repeat) {
        IconButton(onClick = { vm.cycleRepeat() }) {
            Icon(
                if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Repeat",
                tint = if (ui.repeatMode == Player.REPEAT_MODE_OFF) off else on
            )
        }
    } else {
        IconButton(onClick = { vm.toggleShuffle() }) {
            Icon(Icons.Filled.Shuffle, "Shuffle", tint = if (ui.shuffle) on else off)
        }
    }
}

// ---------------------------------------------------------------------------------------
// Normal mode: black screen, square artwork and a click wheel
// ---------------------------------------------------------------------------------------
@Composable
private fun LineSeek(ui: PlayerUi, vm: MusicViewModel, on: Color = Color.White, off: Color = Color(0xFF333333)) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val state by rememberUpdatedState(ui)
    val frac = drag ?: progress(ui)
    Canvas(
        Modifier.fillMaxWidth().height(28.dp).seekGesture(
            { x, w -> (x / maxOf(1f, w)).coerceIn(0f, 1f) },
            { drag = it },
            { if (state.durationMs > 0) vm.seekTo((it * state.durationMs).toLong()) }
        )
    ) {
        val y = size.height / 2f
        val end = Offset(size.width * frac, y)
        drawLine(off, Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
        drawLine(on, Offset(0f, y), end, 3.dp.toPx())
        drawCircle(on, 7.dp.toPx(), end)
    }
}

/** Wave-shaped seek bar. The bar heights are a pattern per song, not the real audio. */
@Composable
private fun WaveSeek(ui: PlayerUi, vm: MusicViewModel, on: Color) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val state by rememberUpdatedState(ui)
    val frac = drag ?: progress(ui)
    val bars = remember(ui.mediaId, ui.title) {
        val random = java.util.Random((ui.mediaId.hashCode() * 31 + ui.title.hashCode()).toLong())
        List(64) { 0.2f + random.nextFloat() * 0.8f }
    }
    Canvas(
        Modifier.fillMaxSize().seekGesture(
            { x, w -> (x / maxOf(1f, w)).coerceIn(0f, 1f) },
            { drag = it },
            { if (state.durationMs > 0) vm.seekTo((it * state.durationMs).toLong()) }
        )
    ) {
        val step = size.width / bars.size
        bars.forEachIndexed { i, h ->
            val x = step * (i + 0.5f)
            val half = size.height * h / 2f
            drawLine(
                if ((i + 0.5f) / bars.size <= frac) on else Color.White.copy(alpha = 0.3f),
                Offset(x, size.height / 2f - half), Offset(x, size.height / 2f + half), step * 0.6f, StrokeCap.Round
            )
        }
    }
}

@Composable
fun NeumorphicNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    val queue by vm.queue.collectAsState()
    val index by vm.queueIndex.collectAsState()
    val accent = MaterialTheme.colorScheme.primary
    val soft = Color.White.copy(alpha = 0.6f)
    val context = LocalContext.current
    val list = rememberLazyListState()
    LaunchedEffect(index, queue.size) {
        if (index in queue.indices) list.scrollToItem(maxOf(0, index - 1))
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF15131C))) {
        // tiny version of the artwork stretched to full screen gives a soft blurred backdrop
        AsyncImage(
            ImageRequest.Builder(context).data(ui.artwork).size(16).build(), null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f)))
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
                    Spacer(Modifier.width(48.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Now Playing", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        if (queue.isNotEmpty()) Text("${index + 1} of ${queue.size} songs", fontSize = 12.sp, color = soft)
                    }
                    IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
                    MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    val card = minOf(maxWidth * 0.72f, 320.dp, LocalConfiguration.current.screenHeightDp.dp * 0.36f)
                    val screenW = maxWidth
                    var moved by remember { mutableFloatStateOf(0f) }
                    Box(
                        Modifier.fillMaxWidth().height(card).pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { moved = 0f },
                                onDragEnd = { if (moved < -80f) vm.next() else if (moved > 80f) vm.previous() }
                            ) { change, amount -> change.consume(); moved += amount }
                        },
                        Alignment.Center
                    ) {
                        // previous and next covers peeking from the sides
                        for (side in listOf(-1, 1)) {
                            queue.getOrNull(index + side)?.let { entry ->
                                Art(
                                    entry.artwork,
                                    Modifier.offset(x = (screenW / 2 - card * 0.39f - 6.dp) * side.toFloat())
                                        .size(card * 0.78f).alpha(0.45f).clip(RoundedCornerShape(10.dp))
                                        .clickable { vm.jumpTo(index + side) }
                                )
                            }
                        }
                        Box(Modifier.size(card).shadow(16.dp, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp))) {
                            Art(ui.artwork, Modifier.fillMaxSize())
                            Column(
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                                    .padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(ui.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ui.artist, fontSize = 13.sp, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }, Modifier.align(Alignment.TopEnd)) {
                                Icon(
                                    if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite",
                                    tint = if (isFav) accent else Color.White
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtTime(ui.positionMs), fontSize = 12.sp)
                    Box(Modifier.weight(1f).height(44.dp).padding(horizontal = 10.dp)) { WaveSeek(ui, vm, accent) }
                    Text(fmtTime(ui.durationMs), fontSize = 12.sp)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                ) {
                    ModeButtons(vm, ui, accent, soft, repeat = false)
                    Box(Modifier.size(56.dp).clip(CircleShape).tapHold({ vm.previous() }, { vm.skipBy(-skip) }), Alignment.Center) {
                        Icon(Icons.Filled.FastRewind, "Previous, hold to rewind", Modifier.size(34.dp))
                    }
                    RingKey(76.dp, Color.White, { vm.togglePlay() }) {
                        Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(42.dp))
                    }
                    Box(Modifier.size(56.dp).clip(CircleShape).tapHold({ vm.next() }, { vm.skipBy(skip) }), Alignment.Center) {
                        Icon(Icons.Filled.FastForward, "Next, hold to skip", Modifier.size(34.dp))
                    }
                    ModeButtons(vm, ui, accent, soft, repeat = true)
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp), state = list) {
                    itemsIndexed(queue) { i, entry ->
                        val color = if (i == index) accent else Color.White
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.jumpTo(i) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.width(44.dp)) {
                                if (i == index) Icon(Icons.Filled.GraphicEq, "Playing", tint = accent)
                                else Text("${i + 1}.", fontSize = 14.sp, color = soft)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, fontSize = 15.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.artist, fontSize = 12.sp, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Vinyl mode: a new colour for every song, realistic record, clean progress line
// ---------------------------------------------------------------------------------------
// background colour to ink colour
private val vinylThemes = listOf(
    Color(0xFFFCEE21) to Color(0xFFC62828),
    Color(0xFF8FD3FF) to Color(0xFF0D3B66),
    Color(0xFFFFB3C7) to Color(0xFF880E4F),
    Color(0xFFA8E6A1) to Color(0xFF1B5E20),
    Color(0xFFCDB8FF) to Color(0xFF311B92),
    Color(0xFFFFBE85) to Color(0xFF6D2C00),
    Color(0xFF8EEBDD) to Color(0xFF004D40),
    Color(0xFFFF9E94) to Color(0xFF5D0A0A)
)

@Composable
private fun VinylRecord(artwork: Any?, angle: Float, size: Dp) {
    Box(Modifier.size(size).shadow(16.dp, CircleShape).clip(CircleShape).background(Color.White).padding(size * 0.03f), Alignment.Center) {
        // spinning disc with grooves and gaps between tracks
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }.clip(CircleShape), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                drawCircle(Color(0xFF121212))
                for (i in 0..44) drawCircle(Color.White.copy(alpha = 0.06f), r * (0.60f + i * 0.0085f), style = Stroke(0.6.dp.toPx()))
                for (band in listOf(0.70f, 0.84f, 0.975f)) drawCircle(Color.Black, r * band, style = Stroke(2.5.dp.toPx()))
            }
            Art(artwork, Modifier.size(size * 0.55f).clip(CircleShape))
        }
        // light reflection stays still while the record turns
        Canvas(Modifier.fillMaxSize()) {
            val hole = this.size.minDimension * 0.19f
            val ring = this.size.minDimension / 2f - hole
            val shine = Color.White.copy(alpha = 0.16f)
            val clear = Color.Transparent
            drawCircle(
                Brush.sweepGradient(listOf(clear, clear, shine, clear, clear, clear, shine, clear, clear)),
                radius = hole + ring / 2f, style = Stroke(ring)
            )
            drawCircle(Color(0xFFBDBDBD), 6.dp.toPx())
            drawCircle(Color.Black, 6.dp.toPx(), style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
private fun RingKey(size: Dp, ink: Color, onClick: () -> Unit, onHold: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).border(1.5.dp, ink, CircleShape).tapHold(onClick, onHold), Alignment.Center) { content() }
}

@Composable
fun TurntableNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    // same song keeps its colour, the next song gets another one
    val theme = vinylThemes[Math.floorMod(ui.mediaId.hashCode() * 31 + ui.title.hashCode(), vinylThemes.size)]
    val bg = theme.first
    val ink = theme.second
    val faded = ink.copy(alpha = 0.4f)
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(ui.isPlaying) {
        if (ui.isPlaying) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                angle = (angle + (now - last) / 1_000_000_000f * 33f) % 360f
                last = now
            }
        }
    }
    CompositionLocalProvider(LocalContentColor provides ink) {
        Column(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(bg, lerp(bg, Color.White, 0.85f))))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ui.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ui.artist, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                VinylRecord(ui.artwork, angle, minOf(maxWidth, maxHeight))
            }
            LineSeek(ui, vm, ink, Color.Gray.copy(alpha = 0.4f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtTime(ui.positionMs), fontSize = 13.sp)
                Text("-" + fmtTime(maxOf(0L, ui.durationMs - ui.positionMs)), fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                ModeButtons(vm, ui, ink, faded, repeat = true)
                RingKey(58.dp, ink, { vm.previous() }, { vm.skipBy(-skip) }) {
                    Icon(Icons.Filled.SkipPrevious, "Previous, hold to rewind", Modifier.size(28.dp))
                }
                RingKey(76.dp, ink, { vm.togglePlay() }) {
                    Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(40.dp))
                }
                RingKey(58.dp, ink, { vm.next() }, { vm.skipBy(skip) }) {
                    Icon(Icons.Filled.SkipNext, "Next, hold to skip", Modifier.size(28.dp))
                }
                ModeButtons(vm, ui, ink, faded, repeat = false)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }) {
                    Icon(if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite")
                }
                IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
            }
        }
    }
}
