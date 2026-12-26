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
import kotlin.math.PI
import kotlin.math.acos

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

/** Main colour of the artwork, used for the tall capsule behind the record. */
@Composable
private fun artTint(uri: Any?): Color {
    val context = LocalContext.current
    val fallback = MaterialTheme.colorScheme.primary
    var tint by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(uri) {
        val request = ImageRequest.Builder(context).data(uri).size(24).allowHardware(false).build()
        val bitmap = ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        tint = bitmap?.let { bm ->
            var r = 0L; var g = 0L; var b = 0L
            for (x in 0 until bm.width) for (y in 0 until bm.height) {
                val pixel = bm.getPixel(x, y)
                r += android.graphics.Color.red(pixel)
                g += android.graphics.Color.green(pixel)
                b += android.graphics.Color.blue(pixel)
            }
            val n = bm.width * bm.height
            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (b / n).toInt(), hsv)
            if (hsv[1] > 0.12f) hsv[1] = maxOf(hsv[1], 0.65f)
            hsv[2] = 0.72f
            Color(android.graphics.Color.HSVToColor(hsv))
        }
    }
    return tint ?: fallback
}

// removes website names that some downloads add to their tags
private fun cleanName(text: String): String =
    text.replace(Regex("(?i)\\s*[-–|(\\[]*\\s*(www\\.)?(masstamilan|isaimini|starmusiq|tamilwire)[^,;&/]*"), "").trim()

/** Music director (from the file's composer tag) above the singers. */
@Composable
private fun CapsuleNames(ui: PlayerUi, modifier: Modifier) {
    val context = LocalContext.current
    var composer by remember(ui.mediaId) { mutableStateOf("") }
    LaunchedEffect(ui.mediaId) {
        composer = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val id = ui.mediaId.toString().toLongOrNull()
            if (id == null) "" else runCatching {
                val reader = android.media.MediaMetadataRetriever()
                try {
                    reader.setDataSource(context, android.net.Uri.parse("content://media/external/audio/media/$id"))
                    cleanName(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_COMPOSER) ?: "")
                } finally {
                    reader.release()
                }
            }.getOrDefault("")
        }
    }
    val all = cleanName(ui.artist).split(",").map { it.trim() }.filter { it.isNotEmpty() }
    // do not repeat the music director in the singer list
    val singers = all.filterNot { it.equals(composer, ignoreCase = true) }.ifEmpty { all }.joinToString(", ")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val faded = Color.White.copy(alpha = 0.6f)
        @Composable
        fun name(text: String) = Text(
            text.uppercase(), color = faded, fontSize = 22.sp, lineHeight = 27.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        if (composer.isNotEmpty()) {
            Icon(Icons.Filled.MusicNote, "Music", Modifier.size(28.dp), tint = faded)
            name(composer)
            Spacer(Modifier.height(16.dp))
        }
        if (singers.isNotEmpty()) {
            Icon(Icons.Filled.Mic, "Singer", Modifier.size(28.dp), tint = faded)
            name(singers)
        }
    }
}

/** Half circle under the record: drag along it to seek. */
@Composable
private fun HalfArcSeek(ui: PlayerUi, vm: MusicViewModel, ink: Color, modifier: Modifier) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val state by rememberUpdatedState(ui)
    val frac = drag ?: progress(ui)
    Canvas(
        modifier.seekGesture(
            { x, w -> (acos(((w / 2f - x) / (w * 0.46f)).coerceIn(-1f, 1f)) / PI.toFloat()) },
            { drag = it },
            { if (state.durationMs > 0) vm.seekTo((it * state.durationMs).toLong()) }
        )
    ) {
        val r = size.width * 0.46f
        val corner = Offset(center.x - r, center.y - r)
        val box = androidx.compose.ui.geometry.Size(2 * r, 2 * r)
        drawArc(ink.copy(alpha = 0.2f), 180f, -180f, false, corner, box, style = Stroke(1.5.dp.toPx()))
        drawArc(ink, 180f, -180f * frac, false, corner, box, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        val angle = PI.toFloat() * frac
        val dot = Offset(center.x - r * cos(angle), center.y + r * sin(angle))
        drawCircle(ink, 9.dp.toPx(), dot)
        drawCircle(Color.White, 4.dp.toPx(), dot)
    }
}

@Composable
fun NeumorphicNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.background
    val ink = MaterialTheme.colorScheme.onBackground
    val soft = ink.copy(alpha = 0.45f)
    val tint = artTint(ui.artwork)
    val context = LocalContext.current
    CompositionLocalProvider(LocalContentColor provides ink) {
        BoxWithConstraints(Modifier.fillMaxSize().background(paper)) {
            val disc = minOf(maxWidth * 0.6f, maxHeight * 0.32f)
            val capsule = disc + 36.dp
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomCenter) {
                    Box(
                        Modifier.padding(bottom = 24.dp).width(capsule).fillMaxHeight()
                            .shadow(12.dp, RoundedCornerShape(bottomStart = capsule / 2, bottomEnd = capsule / 2))
                            .clip(RoundedCornerShape(bottomStart = capsule / 2, bottomEnd = capsule / 2))
                    ) {
                        AsyncImage(
                            ImageRequest.Builder(context).data(ui.artwork).size(32).build(), null,
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                        )
                        Box(Modifier.fillMaxSize().background(tint.copy(alpha = 0.72f)))
                        CapsuleNames(ui, Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = disc + 34.dp))
                    }
                    // record with the artwork in the middle
                    Box(
                        Modifier.padding(bottom = 42.dp).size(disc).shadow(14.dp, CircleShape).clip(CircleShape)
                            .background(Color(0xFF141414)).padding(14.dp)
                    ) { Art(ui.artwork, Modifier.fillMaxSize().clip(CircleShape)) }
                    HalfArcSeek(ui, vm, ink, Modifier.size(disc + 84.dp))
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(4.dp), Arrangement.SpaceBetween) {
                        IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
                        MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
                    }
                }
                Text(fmtTime(ui.positionMs) + " / " + fmtTime(ui.durationMs), fontSize = 12.sp, color = soft)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(ui.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ui.artist, fontSize = 12.sp, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }) {
                        Icon(
                            if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite",
                            tint = if (isFav) accent else ink
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    ModeButtons(vm, ui, accent, soft, repeat = false)
                    Box(Modifier.size(54.dp).clip(CircleShape).tapHold({ vm.previous() }, { vm.skipBy(-skip) }), Alignment.Center) {
                        Icon(Icons.Filled.FastRewind, "Previous, hold to rewind", Modifier.size(32.dp))
                    }
                    Box(Modifier.size(64.dp).clip(CircleShape).background(ink).clickable { vm.togglePlay() }, Alignment.Center) {
                        Icon(if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", Modifier.size(34.dp), tint = paper)
                    }
                    Box(Modifier.size(54.dp).clip(CircleShape).tapHold({ vm.next() }, { vm.skipBy(skip) }), Alignment.Center) {
                        Icon(Icons.Filled.FastForward, "Next, hold to skip", Modifier.size(32.dp))
                    }
                    ModeButtons(vm, ui, accent, soft, repeat = true)
                }
                Spacer(Modifier.height(16.dp))
                // rounded tab at the bottom opens the lyrics
                Box(
                    Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(topStart = 56.dp, topEnd = 56.dp))
                        .background(Color(0xFF232323)).clickable(onClick = onLyrics),
                    Alignment.Center
                ) { Text("Lyrics", color = Color.White, fontSize = 15.sp) }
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
