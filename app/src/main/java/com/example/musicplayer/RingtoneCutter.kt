package com.example.musicplayer

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteOrder

// ------------------------------------------------------------------------------------------
// MP3 frame cutter: copies whole MP3 frames, so there is no re-encoding and no quality loss.
// ------------------------------------------------------------------------------------------
class Mp3Info(
    val data: ByteArray,
    val offsets: IntArray,
    val lengths: IntArray,
    val startsMs: LongArray,
    val durationMs: Long
)

object Mp3Cutter {
    private val br1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    private val br2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    private val sr1 = intArrayOf(44100, 48000, 32000, 0)
    private val sr2 = intArrayOf(22050, 24000, 16000, 0)
    private val sr25 = intArrayOf(11025, 12000, 8000, 0)

    private fun isSync(d: ByteArray, p: Int): Boolean =
        p + 1 < d.size && (d[p].toInt() and 0xFF) == 0xFF && (d[p + 1].toInt() and 0xE0) == 0xE0

    private fun isInfoFrame(d: ByteArray, p: Int, len: Int): Boolean {
        val end = minOf(p + 48, p + len - 4)
        var i = p + 4
        while (i < end) {
            val c = d[i].toInt()
            if (c == 'X'.code && d[i + 1].toInt() == 'i'.code && d[i + 2].toInt() == 'n'.code && d[i + 3].toInt() == 'g'.code) return true
            if (c == 'I'.code && d[i + 1].toInt() == 'n'.code && d[i + 2].toInt() == 'f'.code && d[i + 3].toInt() == 'o'.code) return true
            i++
        }
        return false
    }

    fun parse(context: Context, uri: Uri): Mp3Info? {
        val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (data.size < 4 || data.size > 120_000_000) return null
        var pos = 0
        if (data.size > 10 && data[0] == 'I'.code.toByte() && data[1] == 'D'.code.toByte() && data[2] == '3'.code.toByte()) {
            val size = ((data[6].toInt() and 0x7F) shl 21) or ((data[7].toInt() and 0x7F) shl 14) or
                ((data[8].toInt() and 0x7F) shl 7) or (data[9].toInt() and 0x7F)
            pos = 10 + size
            if ((data[5].toInt() and 0x10) != 0) pos += 10
        }
        val offs = ArrayList<Int>()
        val lens = ArrayList<Int>()
        val starts = ArrayList<Long>()
        var timeMs = 0.0
        while (pos + 4 <= data.size) {
            if (!isSync(data, pos)) { pos++; continue }
            val b2 = data[pos + 1].toInt() and 0xFF
            val b3 = data[pos + 2].toInt() and 0xFF
            val verBits = (b2 shr 3) and 3
            val layerBits = (b2 shr 1) and 3
            if (verBits == 1 || layerBits != 1) { pos++; continue }
            val brIdx = (b3 shr 4) and 0xF
            val srIdx = (b3 shr 2) and 3
            val pad = (b3 shr 1) and 1
            if (brIdx == 0 || brIdx == 15 || srIdx == 3) { pos++; continue }
            val v1 = verBits == 3
            val bitrate = (if (v1) br1[brIdx] else br2[brIdx]) * 1000
            val rate = when (verBits) { 3 -> sr1[srIdx]; 2 -> sr2[srIdx]; else -> sr25[srIdx] }
            val len = (if (v1) 144 else 72) * bitrate / rate + pad
            if (len < 24) { pos++; continue }
            if (pos + len > data.size) break
            val next = pos + len
            val nextOk = next >= data.size - 1 || isSync(data, next) ||
                (next + 2 < data.size && data[next] == 'T'.code.toByte() &&
                    data[next + 1] == 'A'.code.toByte() && data[next + 2] == 'G'.code.toByte())
            if (!nextOk) { pos++; continue }
            if (!isInfoFrame(data, pos, len)) {
                offs += pos
                lens += len
                starts += timeMs.toLong()
                timeMs += (if (v1) 1152 else 576) * 1000.0 / rate
            }
            pos = next
        }
        if (offs.isEmpty()) return null
        return Mp3Info(data, offs.toIntArray(), lens.toIntArray(), starts.toLongArray(), timeMs.toLong())
    }

    /** Returns the bytes of the frames that start inside [startMs, endMs). */
    fun cut(info: Mp3Info, startMs: Long, endMs: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        for (i in info.offsets.indices) {
            val t = info.startsMs[i]
            if (t >= startMs && t < endMs) out.write(info.data, info.offsets[i], info.lengths[i])
        }
        return if (out.size() > 0) out.toByteArray() else null
    }
}

// ------------------------------------------------------------------------------------------
// Waveform: decodes with Android's own decoder and keeps only the peaks. Display only.
// ------------------------------------------------------------------------------------------
object Waveform {
    fun compute(context: Context, uri: Uri, durationMs: Long, buckets: Int): FloatArray? {
        var ex: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            ex = MediaExtractor()
            ex.setDataSource(context, uri, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return null
            ex.selectTrack(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var channels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val peaks = FloatArray(buckets)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var frames = 0L
            val started = System.nanoTime()
            while (!outputDone) {
                if (System.nanoTime() - started > 90_000_000_000L) break
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii) ?: return null
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi >= 0) {
                    val out = codec.getOutputBuffer(oi)
                    if (out != null && info.size > 0) {
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        val sb = out.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val frameCount = sb.remaining() / maxOf(1, channels)
                        val total = maxOf(1L, durationMs * rate / 1000L)
                        var f = 0
                        while (f < frameCount) {
                            var m = 0
                            for (c in 0 until channels) {
                                val v = kotlin.math.abs(sb.get(f * channels + c).toInt())
                                if (v > m) m = v
                            }
                            val b = (((frames + f) * buckets) / total).toInt().coerceIn(0, buckets - 1)
                            val pv = m / 32768f
                            if (pv > peaks[b]) peaks[b] = pv
                            f += 8
                        }
                        frames += frameCount
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
            }
            val mx = peaks.maxOrNull() ?: 0f
            if (mx <= 0f) return null
            for (i in peaks.indices) peaks[i] = Math.pow((peaks[i] / mx).toDouble(), 0.7).toFloat()
            return peaks
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { ex?.release() } catch (e: Exception) { }
        }
    }
}

// ------------------------------------------------------------------------------------------
// Saves into the Ringtones folder (Android 10+ needs no permission for this).
// ------------------------------------------------------------------------------------------
object RingtoneSaver {
    fun save(context: Context, bytes: ByteArray, songTitle: String): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        val clean = songTitle.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }
            .trim().ifEmpty { "song" }.take(40)
        val name = "$clean ringtone.mp3"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.TITLE, "$clean ringtone")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Ringtones/")
            put(MediaStore.Audio.Media.IS_RINGTONE, 1)
            put(MediaStore.Audio.Media.IS_MUSIC, 0)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val out = resolver.openOutputStream(uri) ?: throw IllegalStateException("no stream")
            out.use { it.write(bytes) }
            val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            name
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (e2: Exception) { }
            null
        }
    }
}

// ------------------------------------------------------------------------------------------
// Screen
// ------------------------------------------------------------------------------------------
private fun fmtP(ms: Long): String {
    val t = ms / 100
    return "%d:%02d.%d".format(t / 600, (t / 10) % 60, t % 10)
}

private fun clampL(v: Long, lo: Long, hi: Long): Long = if (hi < lo) lo else v.coerceIn(lo, hi)

@Composable
fun RingtoneCutterScreen(vm: MusicViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val songs by vm.songs.collectAsState()
    val songId = ui.mediaId.toLongOrNull()
    val song = songs.firstOrNull { it.id == songId }
    val startPos = remember { ui.positionMs }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Ringtone cutter", fontSize = 26.sp, modifier = Modifier.weight(1f))
        }
        if (song == null) {
            Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
                Text("Play a song first, then open the ringtone cutter.", color = Color.Gray)
            }
        } else {
            key(song.id) { CutterContent(song, startPos, vm) }
        }
    }
}

@Composable
private fun CutterContent(song: Song, initialPos: Long, vm: MusicViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isMp3 = song.ext == "mp3"
    var info by remember { mutableStateOf<Mp3Info?>(null) }
    var loading by remember { mutableStateOf(true) }
    var analyzing by remember { mutableStateOf(true) }
    var peaks by remember { mutableStateOf<FloatArray?>(null) }
    var duration by remember { mutableStateOf(song.durationMs) }
    var startMs by remember { mutableStateOf(0L) }
    var endMs by remember { mutableStateOf(0L) }
    var previewing by remember { mutableStateOf(false) }
    var playMs by remember { mutableStateOf(0L) }
    var ready by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var savedName by remember { mutableStateOf<String?>(null) }

    val player = remember {
        MediaPlayer().apply {
            setOnSeekCompleteListener { mp -> mp.start() }
        }
    }
    DisposableEffect(Unit) { onDispose { try { player.release() } catch (e: Exception) { } } }

    fun stopPreview() {
        try { if (player.isPlaying) player.pause() } catch (e: Exception) { }
        previewing = false
    }

    LaunchedEffect(song.id) {
        vm.pausePlayback()
        val d0 = song.durationMs
        val s0 = clampL(initialPos, 0L, maxOf(0L, d0 - 5000L))
        startMs = s0
        endMs = minOf(d0, s0 + 30_000L)
        // prepare the preview player
        withContext(Dispatchers.IO) {
            try {
                player.reset()
                player.setDataSource(ctx, song.uri)
                player.prepare()
                ready = true
            } catch (e: Exception) { ready = false }
        }
        player.setOnCompletionListener { previewing = false }
        // read the MP3 frames (needed for saving)
        if (isMp3) {
            val i = withContext(Dispatchers.IO) { try { Mp3Cutter.parse(ctx, song.uri) } catch (e: Throwable) { null } }
            info = i
            if (i != null) {
                duration = i.durationMs
                endMs = minOf(endMs, duration)
                startMs = clampL(startMs, 0L, maxOf(0L, endMs - 1000L))
            }
        }
        loading = false
        peaks = withContext(Dispatchers.Default) { Waveform.compute(ctx, song.uri, duration, 360) }
        analyzing = false
    }

    LaunchedEffect(previewing) {
        while (previewing) {
            playMs = try { player.currentPosition.toLong() } catch (e: Exception) { 0L }
            if (playMs >= endMs) stopPreview()
            delay(40)
        }
    }

    if (savedName != null) {
        AlertDialog(
            onDismissRequest = { savedName = null },
            title = { Text("Ringtone saved") },
            text = {
                Text(
                    "Saved as \"$savedName\" in your Ringtones folder. To use it: Settings, Sound, Phone ringtone, " +
                        "then choose it from the list. Your original song was not changed."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    savedName = null
                    try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)) } catch (e: Exception) { }
                }) { Text("Open sound settings") }
            },
            dismissButton = { TextButton(onClick = { savedName = null }) { Text("Done") } }
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text(song.title, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(song.artist, fontSize = 13.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(16.dp))

        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            WaveformSelector(
                peaks = peaks, durationMs = duration, startMs = startMs, endMs = endMs,
                playMs = if (previewing) playMs else null,
                onChange = { s, e -> if (previewing) stopPreview(); startMs = s; endMs = e },
                modifier = Modifier.fillMaxSize()
            )
            if (analyzing) {
                Row(Modifier.align(Alignment.TopEnd).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Drawing waveform...", fontSize = 11.sp, color = Color.Gray)
                }
            }
        }
        Text(
            "Drag the left or right line on the waveform to choose the part you want.",
            fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 6.dp)
        )

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Nudge("Start", fmtP(startMs),
                onMinus = { if (previewing) stopPreview(); startMs = clampL(startMs - 100, 0L, maxOf(0L, endMs - 1000L)) },
                onPlus = { if (previewing) stopPreview(); startMs = clampL(startMs + 100, 0L, maxOf(0L, endMs - 1000L)) })
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Length", fontSize = 12.sp, color = Color.Gray)
                Text("%.1f s".format((endMs - startMs) / 1000f), fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
            }
            Nudge("End", fmtP(endMs),
                onMinus = { if (previewing) stopPreview(); endMs = clampL(endMs - 100, startMs + 1000L, duration) },
                onPlus = { if (previewing) stopPreview(); endMs = clampL(endMs + 100, startMs + 1000L, duration) })
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                enabled = ready,
                onClick = {
                    if (previewing) stopPreview()
                    else {
                        try {
                            vm.pausePlayback()
                            previewing = true
                            player.seekTo(startMs, MediaPlayer.SEEK_CLOSEST)
                        } catch (e: Exception) { previewing = false }
                    }
                }
            ) {
                Icon(if (previewing) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (previewing) "Stop" else "Preview")
            }
            Button(
                enabled = isMp3 && info != null && !saving && endMs > startMs && Build.VERSION.SDK_INT >= 29,
                onClick = {
                    stopPreview()
                    scope.launch {
                        saving = true
                        val result = withContext(Dispatchers.IO) {
                            val i = info
                            val bytes = if (i == null) null else Mp3Cutter.cut(i, startMs, endMs)
                            if (bytes == null) null else RingtoneSaver.save(ctx, bytes, song.title)
                        }
                        saving = false
                        if (result == null) Toast.makeText(ctx, "Could not save the ringtone", Toast.LENGTH_LONG).show()
                        else savedName = result
                    }
                }
            ) {
                Icon(Icons.Filled.ContentCut, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (saving) "Saving..." else "Save as ringtone")
            }
        }

        Spacer(Modifier.height(14.dp))
        val note = when {
            !isMp3 -> "This song is ${song.ext.uppercase().ifBlank { "not an MP3" }}. Saving as a ringtone works with MP3 files only for now. You can still preview the part."
            Build.VERSION.SDK_INT < 29 -> "Saving ringtones needs Android 10 or newer."
            loading -> "Reading the MP3 file..."
            info == null -> "This MP3 file could not be read, so it cannot be cut."
            else -> "The ringtone is saved as an MP3 in your Ringtones folder. Your original song is never changed, and there is no quality loss."
        }
        Text(note, fontSize = 12.sp, color = Color.Gray)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Nudge(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 12.sp, color = Color.Gray)
        Text(value, fontSize = 18.sp)
        Row {
            IconButton(onClick = onMinus, Modifier.size(40.dp)) { Icon(Icons.Filled.KeyboardArrowLeft, "$label earlier") }
            IconButton(onClick = onPlus, Modifier.size(40.dp)) { Icon(Icons.Filled.KeyboardArrowRight, "$label later") }
        }
    }
}

@Composable
private fun WaveformSelector(
    peaks: FloatArray?, durationMs: Long, startMs: Long, endMs: Long, playMs: Long?,
    onChange: (Long, Long) -> Unit, modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.28f)
    val curS by rememberUpdatedState(startMs)
    val curE by rememberUpdatedState(endMs)
    val curD by rememberUpdatedState(durationMs)
    val cb by rememberUpdatedState(onChange)
    Canvas(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val w = size.width.toFloat()
                val d = curD
                if (d <= 0L || w <= 0f) return@awaitEachGesture
                val xs = curS.toFloat() / d * w
                val xe = curE.toFloat() / d * w
                val moveStart = kotlin.math.abs(down.position.x - xs) <= kotlin.math.abs(down.position.x - xe)
                down.consume()
                fun moveTo(x: Float) {
                    val t = ((x.coerceIn(0f, w) / w) * d).toLong()
                    if (moveStart) cb(clampL(t, 0L, maxOf(0L, curE - 1000L)), curE)
                    else cb(curS, clampL(t, curS + 1000L, d))
                }
                moveTo(down.position.x)
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    ch.consume()
                    moveTo(ch.position.x)
                }
            }
        }
    ) {
        val w = size.width
        val h = size.height
        val n = peaks?.size ?: 0
        if (peaks != null && n > 0 && durationMs > 0) {
            val barW = w / n
            for (i in 0 until n) {
                val t = (i + 0.5f) / n * durationMs
                val inSel = t >= startMs && t <= endMs
                val bh = maxOf(4f, peaks[i] * h * 0.85f)
                drawRect(
                    if (inSel) primary else dim,
                    Offset(i * barW + barW * 0.15f, (h - bh) / 2f),
                    Size(barW * 0.7f, bh)
                )
            }
        } else {
            drawLine(dim, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 4f)
        }
        if (durationMs > 0) {
            val xs = startMs.toFloat() / durationMs * w
            val xe = endMs.toFloat() / durationMs * w
            drawLine(primary, Offset(xs, 0f), Offset(xs, h), strokeWidth = 6f)
            drawLine(primary, Offset(xe, 0f), Offset(xe, h), strokeWidth = 6f)
            drawCircle(primary, 14f, Offset(xs, 14f))
            drawCircle(primary, 14f, Offset(xe, h - 14f))
            if (playMs != null) {
                val xp = playMs.toFloat() / durationMs * w
                drawLine(Color.White, Offset(xp, 0f), Offset(xp, h), strokeWidth = 3f)
            }
        }
    }
}
