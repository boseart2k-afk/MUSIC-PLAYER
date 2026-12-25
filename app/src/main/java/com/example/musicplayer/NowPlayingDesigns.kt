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

@Composable
private fun BoxScope.WheelKey(place: Alignment, onClick: () -> Unit, onHold: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(Modifier.align(place).padding(6.dp).size(70.dp).clip(CircleShape).tapHold(onClick, onHold), Alignment.Center) { content() }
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
    val grey = Color(0xFF999999)
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
                    Spacer(Modifier.weight(1f))
                    ModeButtons(vm, ui, accent, grey, repeat = true)
                    ModeButtons(vm, ui, accent, grey, repeat = false)
                    MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomCenter) {
                    Art(ui.artwork, Modifier.size(minOf(maxWidth * 0.86f, maxHeight)).clip(RoundedCornerShape(8.dp)))
                }
                Spacer(Modifier.height(14.dp))
                Text(ui.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ui.artist, fontSize = 13.sp, color = grey, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                LineSeek(ui, vm)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtTime(ui.positionMs), fontSize = 12.sp, color = grey)
                    Text(if (queue.isEmpty()) "" else "${index + 1} of ${queue.size}", fontSize = 12.sp, color = grey)
                    Text(fmtTime(ui.durationMs), fontSize = 12.sp, color = grey)
                }
                Spacer(Modifier.height(20.dp))
                Box(Modifier.size(250.dp).clip(CircleShape).background(Color(0xFF171717))) {
                    WheelKey(Alignment.TopCenter, onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
                    WheelKey(Alignment.CenterStart, { vm.previous() }, { vm.skipBy(-skip) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.FastRewind, "Previous, hold to rewind", Modifier.size(30.dp))
                            Text("hold −$skip", fontSize = 9.sp, color = grey)
                        }
                    }
                    WheelKey(Alignment.CenterEnd, { vm.next() }, { vm.skipBy(skip) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.FastForward, "Next, hold to skip", Modifier.size(30.dp))
                            Text("hold +$skip", fontSize = 9.sp, color = grey)
                        }
                    }
                    WheelKey(Alignment.BottomCenter, { vm.togglePlay() }) {
                        Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(34.dp))
                    }
                    Box(
                        Modifier.align(Alignment.Center).size(90.dp).clip(CircleShape).background(Color.Black)
                            .clickable { songId?.let { vm.toggleFavorite(it) } },
                        Alignment.Center
                    ) {
                        Icon(
                            if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite",
                            Modifier.size(30.dp), tint = if (isFav) accent else grey
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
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
private fun VinylRecord(artwork: Any?, angle: Float, label: Color, size: Dp) {
    Box(Modifier.size(size).shadow(16.dp, CircleShape).clip(CircleShape).background(Color.White).padding(size * 0.03f), Alignment.Center) {
        // spinning disc with grooves and gaps between tracks
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }.clip(CircleShape), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                drawCircle(Color(0xFF121212))
                for (i in 0..44) drawCircle(Color.White.copy(alpha = 0.06f), r * (0.46f + i * 0.0115f), style = Stroke(0.6.dp.toPx()))
                for (band in listOf(0.56f, 0.70f, 0.84f, 0.975f)) drawCircle(Color.Black, r * band, style = Stroke(2.5.dp.toPx()))
                drawCircle(label, r * 0.43f)
                drawCircle(Color.Black, r * 0.43f, style = Stroke(3.dp.toPx()))
            }
            Art(artwork, Modifier.size(size * 0.34f).clip(CircleShape))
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
                VinylRecord(ui.artwork, angle, bg, minOf(maxWidth, maxHeight) * 0.95f)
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
