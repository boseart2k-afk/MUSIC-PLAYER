package com.example.musicplayer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.media3.common.Player
import kotlinx.coroutines.delay

private fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

// ---------------------------------------------------------------------------------------
// Shared building blocks (soft "neumorphic" buttons, seek bar, control rows)
// ---------------------------------------------------------------------------------------
@Composable
private fun raisedBrush(): Brush {
    val sv = MaterialTheme.colorScheme.surfaceVariant
    return Brush.linearGradient(listOf(lerp(sv, Color.White, 0.10f), lerp(sv, Color.Black, 0.30f)))
}

@Composable
private fun insetBrush(): Brush {
    val sv = MaterialTheme.colorScheme.surfaceVariant
    return Brush.linearGradient(listOf(lerp(sv, Color.Black, 0.35f), lerp(sv, Color.White, 0.08f)))
}

@Composable
private fun NeuButton(size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size)
            .shadow(8.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CircleShape)
            .background(raisedBrush())
            .clickable(onClick = onClick),
        Alignment.Center
    ) { content() }
}

@Composable
private fun SeekBar(position: Long, duration: Long, onSeek: (Long) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.14f)
    var drag by remember { mutableStateOf<Float?>(null) }
    var pending by remember { mutableStateOf<Float?>(null) }
    val durS by rememberUpdatedState(duration)
    val seekS by rememberUpdatedState(onSeek)
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(900)
            pending = null
        }
    }
    val frac = drag ?: pending ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Canvas(
        Modifier.fillMaxWidth().height(36.dp).pointerInput(Unit) {
            val pad = 10.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                val w = size.width.toFloat()
                fun fracAt(x: Float): Float = ((x - pad) / maxOf(1f, w - 2 * pad)).coerceIn(0f, 1f)
                down.consume()
                var last = fracAt(down.position.x)
                drag = last
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    ch.consume()
                    last = fracAt(ch.position.x)
                    drag = last
                }
                drag = null
                if (durS > 0) {
                    pending = last
                    seekS((last * durS).toLong())
                }
            }
        }
    ) {
        val pad = 10.dp.toPx()
        val cy = size.height / 2f
        val tw = size.width - 2 * pad
        val th = 6.dp.toPx()
        drawLine(track, Offset(pad, cy), Offset(pad + tw, cy), strokeWidth = th, cap = StrokeCap.Round)
        val xEnd = pad + tw * frac
        if (frac > 0f) {
            drawLine(
                Brush.horizontalGradient(listOf(lerp(primary, Color.White, 0.35f), primary), startX = pad, endX = pad + tw),
                Offset(pad, cy), Offset(xEnd, cy), strokeWidth = th, cap = StrokeCap.Round
            )
        }
        drawCircle(primary.copy(alpha = 0.22f), 15.dp.toPx(), Offset(xEnd, cy))
        drawCircle(primary, 8.dp.toPx(), Offset(xEnd, cy))
    }
}

@Composable
private fun SeekWithTimes(ui: PlayerUi, vm: MusicViewModel) {
    Column(Modifier.fillMaxWidth()) {
        SeekBar(ui.positionMs, ui.durationMs) { vm.seekTo(it) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtTime(ui.positionMs), fontSize = 12.sp, color = Color.Gray)
            Text(fmtTime(ui.durationMs), fontSize = 12.sp, color = Color.Gray)
        }
    }
}

/** Skip back, previous, play/pause, next, skip forward. */
@Composable
private fun MainControls(vm: MusicViewModel, ui: PlayerUi, skip: Int) {
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        SkipButton(skip, forward = false) { vm.skipBy(-skip) }
        NeuButton(56.dp, { vm.previous() }) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(28.dp)) }
        Box(
            Modifier.size(76.dp)
                .shadow(14.dp, CircleShape, ambientColor = primary, spotColor = primary)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(lerp(primary, Color.White, 0.30f), primary)))
                .clickable { vm.togglePlay() },
            Alignment.Center
        ) {
            Icon(
                if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause",
                Modifier.size(38.dp), tint = MaterialTheme.colorScheme.onPrimary
            )
        }
        NeuButton(56.dp, { vm.next() }) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(28.dp)) }
        SkipButton(skip, forward = true) { vm.skipBy(skip) }
    }
}

/** Shuffle, repeat, favorite, sleep timer, bookmark, ringtone cutter. */
@Composable
private fun UtilityRow(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, sleepOn: Boolean,
    onSleep: () -> Unit, onBookmark: () -> Unit, onRingtone: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.toggleShuffle() }) {
            Icon(Icons.Filled.Shuffle, "Shuffle", tint = if (ui.shuffle) primary else Color.Gray)
        }
        IconButton(onClick = { vm.cycleRepeat() }) {
            Icon(
                if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Repeat",
                tint = if (ui.repeatMode == Player.REPEAT_MODE_OFF) Color.Gray else primary
            )
        }
        IconButton(onClick = { songId?.let { vm.toggleFavorite(it) } }) {
            Icon(
                if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite",
                tint = if (isFav) primary else Color.Gray
            )
        }
        IconButton(onClick = onSleep) {
            Icon(Icons.Filled.Bedtime, "Sleep timer", tint = if (sleepOn) primary else Color.Gray)
        }
        IconButton(onClick = onBookmark) { Icon(Icons.Filled.BookmarkBorder, "Bookmarks", tint = Color.Gray) }
        IconButton(onClick = onRingtone) { Icon(Icons.Filled.ContentCut, "Cut as ringtone", tint = Color.Gray) }
    }
}

@Composable
private fun ToolChips(ui: PlayerUi, abOn: Boolean, onSpeed: () -> Unit, onAb: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AssistChip(onClick = onSpeed, label = { Text(if (ui.speed != 1f || ui.pitch != 1f) "%.2fx".format(ui.speed) else "Speed") })
        AssistChip(onClick = onAb, label = { Text(if (abOn) "A-B on" else "A-B repeat") })
        AssistChip(onClick = onEq, label = { Text("Equalizer") })
        AssistChip(onClick = onLyrics, label = { Text("Lyrics") })
    }
}

// ---------------------------------------------------------------------------------------
// Normal mode: dark soft-UI player (round artwork in a tray, gradient seek bar, round buttons)
// ---------------------------------------------------------------------------------------
@Composable
fun NeumorphicNowPlaying(
    vm: MusicViewModel, ui: PlayerUi, isFav: Boolean, songId: Long?, skip: Int,
    abOn: Boolean, sleepOn: Boolean,
    onBack: () -> Unit, onQueue: () -> Unit, onEq: () -> Unit, onLyrics: () -> Unit, onRingtone: () -> Unit,
    onSleep: () -> Unit, onBookmark: () -> Unit, onSpeed: () -> Unit, onAb: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NeuButton(44.dp, onBack) { Icon(Icons.Filled.ArrowBack, "Back", Modifier.size(22.dp)) }
            Text(
                "PLAYING NOW", Modifier.weight(1f), fontSize = 12.sp, letterSpacing = 2.sp,
                fontWeight = FontWeight.SemiBold, color = Color.Gray, textAlign = TextAlign.Center
            )
            NeuButton(44.dp, onQueue) { Icon(Icons.Filled.QueueMusic, "Queue", Modifier.size(22.dp)) }
        }
        Spacer(Modifier.height(18.dp))

        BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) {
            val d = minOf(maxWidth * 0.80f, 320.dp)
            Box(
                Modifier.size(d)
                    .shadow(18.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(CircleShape)
                    .background(insetBrush())
                    .padding(d * 0.045f),
                Alignment.Center
            ) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0xFF0A0A0A)).padding(3.dp)) {
                    Art(ui.artwork, Modifier.fillMaxSize().clip(CircleShape))
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            ui.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(ui.artist, fontSize = 15.sp, color = Color.Gray, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)

        Spacer(Modifier.height(14.dp))
        SeekWithTimes(ui, vm)
        Spacer(Modifier.height(6.dp))
        MainControls(vm, ui, skip)
        Spacer(Modifier.height(8.dp))
        UtilityRow(vm, ui, isFav, songId, sleepOn, onSleep, onBookmark, onRingtone)
        ToolChips(ui, abOn, onSpeed, onAb, onEq, onLyrics)
        Spacer(Modifier.height(16.dp))
    }
}

// ---------------------------------------------------------------------------------------
// Vinyl mode: turntable with a spinning record and a tonearm that follows the song
// ---------------------------------------------------------------------------------------
private fun armHead(p: Offset, c: Offset, l: Float, r: Float): Offset {
    val dx = c.x - p.x
    val dy = c.y - p.y
    val pc = kotlin.math.sqrt(dx * dx + dy * dy)
    val cosD = ((pc * pc + l * l - r * r) / (2f * pc * l)).coerceIn(-1f, 1f)
    val delta = kotlin.math.acos(cosD)
    val base = kotlin.math.atan2(dy, dx)
    val a1 = base + delta
    val a2 = base - delta
    val h1 = Offset(p.x + l * kotlin.math.cos(a1), p.y + l * kotlin.math.sin(a1))
    val h2 = Offset(p.x + l * kotlin.math.cos(a2), p.y + l * kotlin.math.sin(a2))
    return if (h1.y > h2.y) h1 else h2
}

@Composable
fun TurntableNowPlaying(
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
    val lyricLine = lyrics?.lines?.getOrNull(maxOf(activeIdx, 0))?.text?.ifBlank { "\u266A" }

    val primary = MaterialTheme.colorScheme.primary
    val sv = MaterialTheme.colorScheme.surfaceVariant
    val bg = MaterialTheme.colorScheme.background
    val armColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f)
    val armDark = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.45f)

    Column(Modifier.fillMaxSize().padding(top = 8.dp, bottom = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "Back") }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, "Queue") }
        }
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(ui.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ui.artist, fontSize = 14.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.padding(horizontal = 20.dp)) { SeekWithTimes(ui, vm) }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
            val dens = LocalDensity.current.density
            val wPx = maxWidth.value * dens
            val hPx = maxHeight.value * dens
            val diam = minOf(wPx * 0.80f, hPx * 0.94f)
            val r = diam / 2f
            val center = Offset(wPx * 0.45f, hPx * 0.52f)
            val pivot = Offset(wPx - 30f * dens, 30f * dens)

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
            val frac = if (ui.durationMs > 0) (ui.positionMs.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f
            val headTarget = if (ui.isPlaying) r * (0.93f - 0.47f * frac) else r * 1.18f
            val headR by animateFloatAsState(headTarget, tween(700), label = "tonearm")

            // platter
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(sv, r * 1.07f, center)
                drawCircle(Color.Black.copy(alpha = 0.25f), r * 1.07f, center, style = Stroke(2.dp.toPx()))
            }
            // spinning record
            Box(
                Modifier.offset(x = ((center.x - r) / dens).dp, y = ((center.y - r) / dens).dp)
                    .size((diam / dens).dp)
                    .graphicsLayer { rotationZ = angle }
                    .clip(CircleShape)
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val rr = size.minDimension / 2f
                    drawCircle(Color(0xFF0B0B0E))
                    for (i in 0..14) {
                        drawCircle(Color.White.copy(alpha = 0.035f), radius = rr * (0.44f + i * 0.036f), style = Stroke(1.dp.toPx()))
                    }
                    drawCircle(
                        brush = Brush.sweepGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.08f), Color.Transparent, Color.White.copy(alpha = 0.06f), Color.Transparent)
                        ),
                        radius = rr
                    )
                }
                Art(ui.artwork, Modifier.align(Alignment.Center).fillMaxSize(0.40f).clip(CircleShape))
                Box(Modifier.align(Alignment.Center).size(10.dp).clip(CircleShape).background(bg))
            }
            // tonearm (moves across the record while the song plays, lifts away when paused)
            Canvas(Modifier.fillMaxSize()) {
                val dx = center.x - pivot.x
                val dy = center.y - pivot.y
                val pc = kotlin.math.sqrt(dx * dx + dy * dy)
                val armLen = maxOf(pc - 0.4f * r, r * 0.6f)
                val head = armHead(pivot, center, armLen, headR)
                val ax = head.x - pivot.x
                val ay = head.y - pivot.y
                val al = maxOf(1f, kotlin.math.sqrt(ax * ax + ay * ay))
                val ux = ax / al
                val uy = ay / al
                val shell = 16.dp.toPx()
                val back = Offset(head.x - ux * shell, head.y - uy * shell)
                drawLine(armDark, pivot, Offset(pivot.x - ux * 34.dp.toPx(), pivot.y - uy * 34.dp.toPx()), strokeWidth = 12.dp.toPx(), cap = StrokeCap.Round)
                drawLine(armColor, pivot, back, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                drawLine(armColor, back, head, strokeWidth = 12.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(sv, 22.dp.toPx(), pivot)
                drawCircle(armColor, 11.dp.toPx(), pivot)
                drawCircle(bg, 4.dp.toPx(), pivot)
                drawCircle(primary, 3.dp.toPx(), head)
            }
        }

        if (lyricLine != null) {
            Text(
                lyricLine, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            MainControls(vm, ui, skip)
            UtilityRow(vm, ui, isFav, songId, sleepOn, onSleep, onBookmark, onRingtone)
            ToolChips(ui, abOn, onSpeed, onAb, onEq, onLyrics)
        }
    }
}
