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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.clipToBounds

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
            text.uppercase(), color = faded, fontSize = 18.sp, lineHeight = 22.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        if (composer.isNotEmpty()) {
            Icon(Icons.Filled.MusicNote, "Music", Modifier.size(22.dp), tint = faded)
            name(composer)
            Spacer(Modifier.height(8.dp))
        }
        if (singers.isNotEmpty()) {
            Icon(Icons.Filled.Mic, "Singer", Modifier.size(22.dp), tint = faded)
            name(singers)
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
    val accent = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.background
    val ink = MaterialTheme.colorScheme.onBackground
    val soft = ink.copy(alpha = 0.45f)
    val tint = artTint(ui.artwork)
    val context = LocalContext.current
    CompositionLocalProvider(LocalContentColor provides ink) {
        BoxWithConstraints(Modifier.fillMaxSize().background(paper)) {
            val disc = minOf(maxWidth * 0.55f, maxHeight * 0.29f)
            val capsule = disc + 36.dp
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomCenter) {
                    Box(
                        Modifier.padding(bottom = 24.dp).width(capsule).fillMaxHeight()
                            .clip(RoundedCornerShape(bottomStart = capsule / 2, bottomEnd = capsule / 2))
                    ) {
                        AsyncImage(
                            ImageRequest.Builder(context).data(ui.artwork).size(32).build(), null,
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                        )
                        Box(Modifier.fillMaxSize().background(tint.copy(alpha = 0.72f)))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to paper, 0.08f to paper.copy(alpha = 0.85f), 0.34f to Color.Transparent)))
                        CapsuleNames(ui, Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = disc + 26.dp))
                    }
                    // record with the artwork in the middle
                    Box(
                        Modifier.padding(bottom = 42.dp).size(disc).shadow(14.dp, CircleShape).clip(CircleShape)
                            .background(Color(0xFF141414)).padding(14.dp)
                    ) { Art(ui.artwork, Modifier.fillMaxSize().clip(CircleShape)) }
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(4.dp), Arrangement.SpaceBetween) {
                        IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
                        Row {
                            ModeSwitch(vm, 0)
                            MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
                        }
                    }
                }
                Box(Modifier.padding(horizontal = 28.dp)) { LineSeek(ui, vm, ink, ink.copy(alpha = 0.2f)) }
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
// Vinyl (turntable with tonearm) and Walkman (cassette) screens, plus the mode switch
// ---------------------------------------------------------------------------------------
private val walkmanMode = mutableStateOf<Boolean?>(null)

private fun isWalkman(context: android.content.Context): Boolean =
    walkmanMode.value ?: context.getSharedPreferences("now_playing", android.content.Context.MODE_PRIVATE).getBoolean("walkman_screen", false)

/** 0 = Normal, 1 = Vinyl, 2 = Walkman. Each tap switches to the next one. */
@Composable
private fun ModeSwitch(vm: MusicViewModel, selected: Int) {
    val context = LocalContext.current
    val next = (selected + 1) % 3
    IconButton(onClick = {
        if (next > 0) {
            walkmanMode.value = next == 2
            context.getSharedPreferences("now_playing", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("walkman_screen", next == 2).apply()
        }
        vm.setVinyl(next > 0)
    }) { Icon(Icons.Filled.Album, "Change player style") }
}

@Composable
private fun rememberSpin(playing: Boolean): Float {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (playing) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                angle = (angle + (now - last) / 1_000_000_000f * 60f) % 360f
                last = now
            }
        }
    }
    return angle
}

@Composable
private fun PlainKey(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit, onHold: (() -> Unit)? = null) {
    Box(Modifier.size(56.dp).clip(CircleShape).tapHold(onClick, onHold), Alignment.Center) {
        Icon(icon, label, Modifier.size(size), tint = Color.White)
    }
}

/** Close-up of a record that fills the screen, with a tonearm that moves along with the song. */
@Composable
private fun CloseUpVinyl(ui: PlayerUi, angle: Float, frac: Float) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(Color(0xFF0D0D0D))) {
        val cx = maxWidth * 0.25f
        val cy = maxHeight * 0.42f
        val label = maxWidth * 0.42f
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(cx.toPx(), cy.toPx())
            val start = label.toPx() + 6.dp.toPx()
            var r = start
            var k = 0
            while (r < size.height) {
                val gap = k % 22 == 21
                drawCircle(if (gap) Color.Black else Color.White.copy(alpha = 0.07f), r, c, style = Stroke(if (gap) 4.dp.toPx() else 1.dp.toPx()))
                r += 4.dp.toPx()
                k++
            }
            val shine = Color.White.copy(alpha = 0.14f)
            val clear = Color.Transparent
            drawCircle(
                Brush.sweepGradient(listOf(clear, clear, shine, clear, clear, clear, shine, clear, clear), c),
                (start + size.height) / 2f, c, style = Stroke(size.height - start)
            )
        }
        Art(ui.artwork, Modifier.offset(cx - label, cy - label).requiredSize(label * 2).graphicsLayer { rotationZ = angle }.clip(CircleShape))
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(cx.toPx(), cy.toPx())
            drawCircle(Color(0xFFBDBDBD), 8.dp.toPx(), c)
            drawCircle(Color.Black, 8.dp.toPx(), c, style = Stroke(2.dp.toPx()))
            // needle moves from the outer groove towards the label
            val r = label.toPx() * (1.7f - 0.55f * frac)
            val needle = Offset(c.x + r * 0.87f, c.y + r * 0.45f)
            val pivot = Offset(size.width - 36.dp.toPx(), 92.dp.toPx())
            val elbow = Offset(pivot.x, needle.y - 90.dp.toPx())
            val metal = Color(0xFFD6D6D6)
            drawCircle(Color(0xFF2E2A28), 26.dp.toPx(), pivot)
            drawCircle(metal, 11.dp.toPx(), pivot)
            drawLine(metal, pivot, elbow, 6.dp.toPx(), StrokeCap.Round)
            drawLine(metal, elbow, needle, 6.dp.toPx(), StrokeCap.Round)
            drawLine(Color(0xFF3A3A3A), androidx.compose.ui.geometry.lerp(elbow, needle, 0.78f), needle, 18.dp.toPx(), StrokeCap.Round)
            drawCircle(Color.White, 3.dp.toPx(), needle)
        }
        // shade so the text and buttons stay readable
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.6f), 0.15f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.95f))))
    }
}

@Composable
fun TurntableNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    val walkman = isWalkman(LocalContext.current)
    val tint = artTint(ui.artwork)
    val angle = rememberSpin(ui.isPlaying)
    val frac = progress(ui)
    val favIcon = if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder
    val playIcon = if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow
    val favorite: () -> Unit = { songId?.let { vm.toggleFavorite(it) } }
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Row {
                ModeSwitch(vm, if (walkman) 2 else 1)
                MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
            }
        }
    }
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        if (!walkman) {
            Box(Modifier.fillMaxSize()) {
                CloseUpVinyl(ui, angle, frac)
                Column(Modifier.fillMaxSize()) {
                    header()
                    Spacer(Modifier.weight(1f))
                    Column(Modifier.align(Alignment.End).padding(end = 10.dp), Arrangement.spacedBy(4.dp)) {
                        PlainKey("Favorite", favIcon, 28.dp, favorite)
                        PlainKey("Previous, hold to rewind", Icons.Filled.FastRewind, 36.dp, { vm.previous() }, { vm.skipBy(-skip) })
                        PlainKey("Play/Pause", playIcon, 44.dp, { vm.togglePlay() })
                        PlainKey("Next, hold to skip", Icons.Filled.FastForward, 36.dp, { vm.next() }, { vm.skipBy(skip) })
                    }
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(ui.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ui.artist, fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            ModeButtons(vm, ui, Color.White, Color.White.copy(alpha = 0.35f), repeat = false)
                            ModeButtons(vm, ui, Color.White, Color.White.copy(alpha = 0.35f), repeat = true)
                        }
                        LineSeek(ui, vm, Color.White, Color.White.copy(alpha = 0.25f))
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            Text(fmtTime(ui.positionMs), fontSize = 12.sp)
                            Text("-" + fmtTime(maxOf(0L, ui.durationMs - ui.positionMs)), fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            RetroCassette(vm, ui, favIcon, playIcon, favorite, skip, angle, frac, onBack) {
                ModeSwitch(vm, 2)
                MoreMenu(abOn, sleepOn, onSpeed, onAb, onEq, onLyrics, onSleep, onBookmark, onRingtone)
            }
        }
    }
}

private val retroStripes = listOf(Color(0xFFF2B21B), Color(0xFFF26A1B), Color(0xFFD7261E))
private val retroOrange = Color(0xFFFF8A00)
private val retroCream = Color(0xFFEFE3C8)

@Composable
private fun RoundKey(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, size: androidx.compose.ui.unit.Dp, ring: Color, onClick: () -> Unit, onHold: (() -> Unit)? = null) {
    Box(
        Modifier.size(size).shadow(8.dp, CircleShape).clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color(0xFF3A3A3C), Color(0xFF151516))))
            .border(2.dp, ring, CircleShape).tapHold(onClick, onHold),
        Alignment.Center
    ) { Icon(icon, label, Modifier.size(size * 0.5f), tint = retroCream) }
}

@Composable
private fun RetroCassette(
    vm: MusicViewModel, ui: PlayerUi, favIcon: androidx.compose.ui.graphics.vector.ImageVector,
    playIcon: androidx.compose.ui.graphics.vector.ImageVector, favorite: () -> Unit, skip: Int,
    angle: Float, frac: Float, onBack: () -> Unit, actions: @Composable () -> Unit
) {
    val queue by vm.queue.collectAsState()
    val index by vm.queueIndex.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(index, queue.size) { if (index in queue.indices) list.scrollToItem(index) }
    Column(Modifier.fillMaxSize().background(Color(0xFF191817)).padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Text(
                "VIBE PLAY", Modifier.weight(1f).padding(start = 8.dp), color = retroCream,
                fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp
            )
            actions()
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            retroStripes.forEach { Box(Modifier.fillMaxWidth().height(3.dp).background(it)) }
        }
        TapeDeck(ui.title, angle, frac)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(ui.artwork, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(ui.title, color = retroCream, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ui.artist, color = retroCream.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = favorite) { Icon(favIcon, "Favorite", tint = retroOrange) }
        }
        LineSeek(ui, vm, retroOrange, Color(0xFF5A544C))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(fmtTime(ui.positionMs), color = retroCream, fontSize = 12.sp)
            Text(fmtTime(ui.durationMs), color = retroCream, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            RoundKey("Shuffle", Icons.Filled.Shuffle, 46.dp, if (ui.shuffle) retroOrange else Color.Black, { vm.toggleShuffle() })
            RoundKey("Previous, hold to rewind", Icons.Filled.FastRewind, 58.dp, Color.Black, { vm.previous() }, { vm.skipBy(-skip) })
            RoundKey("Play/Pause", playIcon, 72.dp, retroOrange, { vm.togglePlay() })
            RoundKey("Next, hold to skip", Icons.Filled.FastForward, 58.dp, Color.Black, { vm.next() }, { vm.skipBy(skip) })
            RoundKey(
                "Repeat", if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                46.dp, if (ui.repeatMode == Player.REPEAT_MODE_OFF) Color.Black else retroOrange, { vm.cycleRepeat() }
            )
        }
        // animated level bars (decoration that moves while a song plays)
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val step = size.width / 24f
            for (k in 0 until 24) {
                val wave = kotlin.math.abs(sin(Math.toRadians((angle * 6f + k * 47f).toDouble()))).toFloat()
                val h = if (ui.isPlaying) size.height * (0.15f + 0.85f * wave) else size.height * 0.15f
                drawRect(retroStripes[k % 3], Offset(k * step + step * 0.2f, size.height - h), androidx.compose.ui.geometry.Size(step * 0.6f, h))
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp), state = list) {
            itemsIndexed(queue) { i, entry ->
                val now = i == index
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .border(1.dp, if (now) retroOrange else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { vm.jumpTo(i) }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Art(entry.artwork, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(entry.title, color = if (now) retroOrange else retroCream, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(entry.artist, color = retroCream.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Cassette: both reels turn, and the tape winds from the left reel to the right one with the song. */
@Composable
private fun TapeDeck(title: String, angle: Float, frac: Float) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1.75f)) {
        val w = maxWidth
        val h = maxHeight
        Canvas(Modifier.fillMaxSize()) {
            fun box(x: Float, y: Float, bw: Float, bh: Float, color: Color, radius: Float) = drawRoundRect(
                color, Offset(size.width * x, size.height * y),
                androidx.compose.ui.geometry.Size(size.width * bw, size.height * bh),
                androidx.compose.ui.geometry.CornerRadius(radius)
            )
            box(0f, 0f, 1f, 1f, Color(0xFF0C0C0C), 16.dp.toPx())
            box(0.015f, 0.025f, 0.97f, 0.95f, Color(0xFF2A2927), 14.dp.toPx())
            box(0.07f, 0.09f, 0.86f, 0.72f, retroCream, 8.dp.toPx())
            retroStripes.forEachIndexed { i, c -> box(0.07f, 0.29f + i * 0.04f, 0.86f, 0.04f, c, 0f) }
            box(0.18f, 0.39f, 0.64f, 0.34f, Color(0xFF151413), size.height * 0.17f)
            val cy = size.height * 0.56f
            val full = size.height * 0.165f
            val hub = size.height * 0.095f
            // tape area (not radius) follows the song, like a real reel
            fun pack(amount: Float) = kotlin.math.sqrt(hub * hub + (full * full - hub * hub) * amount)
            for ((x, amount) in listOf(0.32f to 1f - frac, 0.68f to frac)) {
                val c = Offset(size.width * x, cy)
                val r = pack(amount)
                drawCircle(Color(0xFF5B3622), r, c)
                var ring = hub + 3.dp.toPx()
                while (ring < r) {
                    drawCircle(Color.Black.copy(alpha = 0.25f), ring, c, style = Stroke(1.dp.toPx()))
                    ring += 3.dp.toPx()
                }
                drawCircle(Color(0xFFD9D4C8), hub, c)
                drawCircle(Color(0xFF151413), hub * 0.68f, c)
                rotate(angle * 2f, c) {
                    for (k in 0..5) rotate(k * 60f, c) {
                        drawLine(Color(0xFFD9D4C8), Offset(c.x, c.y - hub * 0.72f), Offset(c.x, c.y - hub * 0.38f), 4.dp.toPx())
                    }
                }
            }
            box(0.45f, 0.48f, 0.10f, 0.16f, Color(0xFF3A2618), 3.dp.toPx())
            box(0.24f, 0.83f, 0.52f, 0.15f, Color(0xFF1B1A19), 6.dp.toPx())
            for (x in listOf(0.33f, 0.42f, 0.58f, 0.67f)) drawCircle(Color.Black, 5.dp.toPx(), Offset(size.width * x, size.height * 0.91f))
            for (x in listOf(0.04f, 0.96f)) for (y in listOf(0.07f, 0.92f)) drawCircle(Color(0xFF8A857C), 4.dp.toPx(), Offset(size.width * x, size.height * y))
        }
        Text(
            title, Modifier.offset(x = w * 0.11f, y = h * 0.12f).width(w * 0.78f), color = Color(0xFF1D2A52),
            fontSize = 18.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Cursive, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text("SIDE\n  A", Modifier.offset(x = w * 0.09f, y = h * 0.52f), color = Color(0xFF222222), fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Black)
        Text("C60", Modifier.offset(x = w * 0.835f, y = h * 0.6f), color = Color(0xFF222222), fontSize = 14.sp, fontWeight = FontWeight.Black)
    }
}
