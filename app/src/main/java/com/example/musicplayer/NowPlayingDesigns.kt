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

@Composable
private fun artColor(uri: Any?): Color {
    val context = LocalContext.current
    val fallback = MaterialTheme.colorScheme.primary
    var color by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(uri) {
        val request = ImageRequest.Builder(context).data(uri).size(24).allowHardware(false).build()
        val bmp = ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        color = bmp?.let { b ->
            var r = 0L; var g = 0L; var bl = 0L
            for (x in 0 until b.width) for (y in 0 until b.height) {
                val p = b.getPixel(x, y)
                r += android.graphics.Color.red(p); g += android.graphics.Color.green(p); bl += android.graphics.Color.blue(p)
            }
            val n = b.width * b.height
            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (bl / n).toInt(), hsv)
            if (hsv[1] > 0.12f) hsv[1] = maxOf(hsv[1], 0.6f)
            hsv[2] = 0.92f
            Color(android.graphics.Color.HSVToColor(hsv))
        }
    }
    var out = color ?: fallback
    // keep black text readable
    while (out.luminance() < 0.28f) out = lerp(out, Color.White, 0.1f)
    return out
}

@Composable
private fun RulerSeek(ui: PlayerUi, vm: MusicViewModel) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val state by rememberUpdatedState(ui)
    val frac = drag ?: progress(ui)
    Canvas(
        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)
            .seekGesture(
                { x, w -> (x / maxOf(1f, w)).coerceIn(0f, 1f) },
                { drag = it },
                { if (state.durationMs > 0) vm.seekTo((it * state.durationMs).toLong()) }
            )
    ) {
        for (i in 1 until 60) {
            val x = size.width * i / 60f
            val len = if (i % 5 == 0) size.height * 0.5f else size.height * 0.28f
            drawLine(Color.White.copy(alpha = if (i / 60f <= frac) 0.95f else 0.35f), Offset(x, 0f), Offset(x, len), 1.dp.toPx())
        }
        drawLine(Color(0xFFFF9800), Offset(size.width * frac, 0f), Offset(size.width * frac, size.height), 3.dp.toPx())
    }
}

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
private fun LineSeek(ui: PlayerUi, vm: MusicViewModel) {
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
        drawLine(Color(0xFF333333), Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
        drawLine(Color.White, Offset(0f, y), end, 3.dp.toPx())
        drawCircle(Color.White, 5.dp.toPx(), end)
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
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val artSize = minOf(maxWidth * 0.74f, maxOf(maxHeight - 490.dp, 150.dp))
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Art(ui.artwork, Modifier.size(artSize).clip(RoundedCornerShape(8.dp)))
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ModeButtons(vm, ui, accent, grey, repeat = true)
                    ModeButtons(vm, ui, accent, grey, repeat = false)
                }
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
                    MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Vinyl mode: colour screen (auto from artwork or picked), spinning disc, tiles, ruler
// ---------------------------------------------------------------------------------------
private val vinylColors = listOf(
    0xFFFFBC00, 0xFF3B82F6, 0xFF9CA3AF, 0xFFC4A0E0, 0xFFF4F4F4,
    0xFFF9A8C9, 0xFF4ADE80, 0xFFFB923C, 0xFFF87171, 0xFF5EEAD4
).map { Color(it) }

@Composable
private fun RowScope.Tile(onClick: () -> Unit, onHold: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.18f)).tapHold(onClick, onHold),
        Alignment.Center
    ) { content() }
}

@Composable
fun TurntableNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("now_playing", android.content.Context.MODE_PRIVATE) }
    // -1 = Auto (colour from the artwork)
    var picked by remember { mutableIntStateOf(prefs.getInt("vinyl_color", -1)) }
    fun pick(i: Int) {
        picked = i
        prefs.edit().putInt("vinyl_color", i).apply()
    }
    val auto = artColor(ui.artwork)
    val bg = vinylColors.getOrNull(picked) ?: auto
    val ink = Color(0xFF0C0C0C)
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
        Column(Modifier.fillMaxSize().background(bg).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ui.title, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ui.artist, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                val d = minOf(maxWidth, maxHeight) * 0.96f
                Box(
                    Modifier.size(d).shadow(20.dp, CircleShape).clip(CircleShape).graphicsLayer { rotationZ = angle },
                    Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val rr = size.minDimension / 2f
                        drawCircle(Color(0xFF161616))
                        for (i in 0..24) drawCircle(Color.White.copy(alpha = 0.05f), rr * (0.52f + i * 0.019f), style = Stroke(1.dp.toPx()))
                        drawLine(Color.White.copy(alpha = 0.25f), Offset(rr, 0f), Offset(rr, rr * 0.45f), 1.dp.toPx())
                    }
                    Art(ui.artwork, Modifier.size(d * 0.5f).clip(CircleShape))
                    Box(Modifier.size(10.dp).clip(CircleShape).background(bg))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtTime(ui.positionMs), fontSize = 12.sp)
                Text("Hold ◂◂ or ▸▸ to skip ${skip}s", fontSize = 12.sp)
                Text(fmtTime(ui.durationMs), fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(92.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Tile({ vm.previous() }, { vm.skipBy(-skip) }) { Icon(Icons.Filled.FastRewind, "Previous, hold to rewind", Modifier.size(44.dp)) }
                Tile({ vm.togglePlay() }) { Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(50.dp)) }
                Tile({ vm.next() }, { vm.skipBy(skip) }) { Icon(Icons.Filled.FastForward, "Next, hold to skip", Modifier.size(44.dp)) }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (i in -1 until vinylColors.size) {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(vinylColors.getOrNull(i) ?: auto)
                            .border(if (i == picked) 4.dp else 1.dp, ink, CircleShape).clickable { pick(i) },
                        Alignment.Center
                    ) {
                        if (i < 0) Text("A", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                ModeButtons(vm, ui, ink, faded, repeat = true)
                ModeButtons(vm, ui, ink, faded, repeat = false)
                IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }) {
                    Icon(if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite")
                }
                IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
                MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
            }
            RulerSeek(ui, vm)
        }
    }
}
