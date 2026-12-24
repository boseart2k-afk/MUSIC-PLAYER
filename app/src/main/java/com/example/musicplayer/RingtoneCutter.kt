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
import androidx.compose.foundation.horizontalScroll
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
    var viewStart by remember { mutableStateOf(0L) }
    var viewEnd by remember { mutableStateOf(song.durationMs) }
    var previewing by remember { mutableStateOf(false) }
    var stopAtEnd by remember { mutableStateOf(true) }
    var playMs by remember { mutableStateOf(0L) }
    var ready by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var savedName by remember { mutableStateOf<String?>(null) }

    val player = remember {
        MediaPlayer().apply { setOnSeekCompleteListener { mp -> mp.start() } }
    }
    DisposableEffect(Unit) { onDispose { try { player.release() } catch (e: Exception) { } } }

    fun stopPreview() {
        try { if (player.isPlaying) player.pause() } catch (e: Exception) { }
        previewing = false
    }

    fun setView(vs: Long, ve: Long) {
        val d = duration
        val minWin = minOf(2000L, d)
        val win = (ve - vs).coerceIn(minWin, maxOf(minWin, d))
        val s0 = vs.coerceIn(0L, maxOf(0L, d - win))
        viewStart = s0
        viewEnd = s0 + win
    }

    fun fitSelection() {
        val pad = maxOf(1500L, (endMs - startMs) / 4)
        setView(startMs - pad, endMs + pad)
    }

    fun zoomAround(centerMs: Long, factor: Float) {
        val oldWin = viewEnd - viewStart
        val win = (oldWin * factor).toLong()
        val frac = if (oldWin > 0) (centerMs - viewStart).toFloat() / oldWin else 0.5f
        val s0 = centerMs - (frac * win).toLong()
        setView(s0, s0 + win)
    }

    fun startPlayback(from: Long, stopAtSelectionEnd: Boolean) {
        try {
            vm.pausePlayback()
            stopAtEnd = stopAtSelectionEnd
            previewing = true
            player.seekTo(from, MediaPlayer.SEEK_CLOSEST)
        } catch (e: Exception) { previewing = false }
    }

    LaunchedEffect(song.id) {
        vm.pausePlayback()
        val d0 = song.durationMs
        val s0 = clampL(initialPos, 0L, maxOf(0L, d0 - 5000L))
        startMs = s0
        endMs = minOf(d0, s0 + 30_000L)
        viewStart = 0L
        viewEnd = d0
        fitSelection()
        withContext(Dispatchers.IO) {
            try {
                player.reset()
                player.setDataSource(ctx, song.uri)
                player.prepare()
                ready = true
            } catch (e: Exception) { ready = false }
        }
        player.setOnCompletionListener { previewing = false }
        if (isMp3) {
            val i = withContext(Dispatchers.IO) { try { Mp3Cutter.parse(ctx, song.uri) } catch (e: Throwable) { null } }
            info = i
            if (i != null) {
                duration = i.durationMs
                endMs = minOf(endMs, duration)
                startMs = clampL(startMs, 0L, maxOf(0L, endMs - 1000L))
                fitSelection()
            }
        }
        loading = false
        val buckets = (duration / 20L).toInt().coerceIn(360, 60000)
        peaks = withContext(Dispatchers.Default) { Waveform.compute(ctx, song.uri, duration, buckets) }
        analyzing = false
    }

    LaunchedEffect(previewing) {
        while (previewing) {
            playMs = try { player.currentPosition.toLong() } catch (e: Exception) { 0L }
            if (stopAtEnd && playMs >= endMs) stopPreview()
            // keep the moving position visible
            val win = viewEnd - viewStart
            if (playMs < viewStart || playMs > viewEnd - win / 10) setView(playMs - win / 5, playMs - win / 5 + win)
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
        Spacer(Modifier.height(12.dp))

        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            WaveformSelector(
                peaks = peaks, durationMs = duration, startMs = startMs, endMs = endMs,
                playMs = if (previewing) playMs else null,
                viewStart = viewStart, viewEnd = viewEnd,
                onChange = { s, e -> if (previewing && stopAtEnd) stopPreview(); startMs = s; endMs = e },
                onView = { vs, ve -> setView(vs, ve) },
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
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtP(viewStart), fontSize = 11.sp, color = Color.Gray)
            val zoom = if (viewEnd > viewStart) duration.toFloat() / (viewEnd - viewStart) else 1f
            Text("zoom %.1fx".format(zoom), fontSize = 11.sp, color = Color.Gray)
            Text(fmtP(viewEnd), fontSize = 11.sp, color = Color.Gray)
        }

        // zoom tools
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { zoomAround((viewStart + viewEnd) / 2, 2f) }) { Icon(Icons.Filled.ZoomOut, "Zoom out") }
            IconButton(onClick = { zoomAround((viewStart + viewEnd) / 2, 0.5f) }) { Icon(Icons.Filled.ZoomIn, "Zoom in") }
            AssistChip(onClick = { fitSelection() }, label = { Text("Fit selection") })
            AssistChip(onClick = { setView(0L, duration) }, label = { Text("Whole song") })
        }
        Text(
            "Pinch with two fingers to zoom. Drag the waveform to move. Drag the lines to set start and end, or tap to place the nearest line.",
            fontSize = 12.sp, color = Color.Gray
        )

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Nudge("Start", fmtP(startMs),
                onMinus = { if (previewing && stopAtEnd) stopPreview(); startMs = clampL(startMs - 100, 0L, maxOf(0L, endMs - 1000L)) },
                onPlus = { if (previewing && stopAtEnd) stopPreview(); startMs = clampL(startMs + 100, 0L, maxOf(0L, endMs - 1000L)) })
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Length", fontSize = 12.sp, color = Color.Gray)
                Text("%.1f s".format((endMs - startMs) / 1000f), fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
            }
            Nudge("End", fmtP(endMs),
                onMinus = { if (previewing && stopAtEnd) stopPreview(); endMs = clampL(endMs - 100, startMs + 1000L, duration) },
                onPlus = { if (previewing && stopAtEnd) stopPreview(); endMs = clampL(endMs + 100, startMs + 1000L, duration) })
        }

        // length presets
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(10, 15, 20, 30, 40).forEach { sec ->
                AssistChip(
                    onClick = {
                        if (previewing && stopAtEnd) stopPreview()
                        val len = sec * 1000L
                        val e = minOf(duration, startMs + len)
                        endMs = e
                        startMs = maxOf(0L, e - len)
                    },
                    label = { Text("${sec}s") }
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                enabled = ready,
                onClick = { if (previewing) stopPreview() else startPlayback(startMs, true) }
            ) {
                Icon(if (previewing) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (previewing) "Stop" else "Preview")
            }
            OutlinedButton(
                enabled = ready && !previewing,
                onClick = { startPlayback(maxOf(0L, startMs - 2000L), false) }
            ) { Text("Listen on") }
        }
        if (previewing) {
            Spacer(Modifier.height(8.dp))
            Text("Tap while the song plays to mark the exact spot:", fontSize = 12.sp, color = Color.Gray)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { startMs = clampL(playMs, 0L, maxOf(0L, endMs - 1000L)) }) { Text("Start here") }
                FilledTonalButton(onClick = { endMs = clampL(playMs, startMs + 1000L, duration) }) { Text("End here") }
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            modifier = Modifier.fillMaxWidth(),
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

        Spacer(Modifier.height(10.dp))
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
    viewStart: Long, viewEnd: Long,
    onChange: (Long, Long) -> Unit, onView: (Long, Long) -> Unit, modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.28f)
    val curS by rememberUpdatedState(startMs)
    val curE by rememberUpdatedState(endMs)
    val curD by rememberUpdatedState(durationMs)
    val curVS by rememberUpdatedState(viewStart)
    val curVE by rememberUpdatedState(viewEnd)
    val cb by rememberUpdatedState(onChange)
    val viewCb by rememberUpdatedState(onView)
    Canvas(
        modifier.pointerInput(Unit) {
            val grab = 30.dp.toPx()
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown()
                val w = size.width.toFloat()
                val d = curD
                if (d <= 0L || w <= 0f) return@awaitEachGesture
                fun msAt(x: Float): Long = curVS + ((x.coerceIn(0f, w) / w) * (curVE - curVS)).toLong()
                val win0 = (curVE - curVS).toFloat()
                val xs = (curS - curVS).toFloat() / win0 * w
                val xe = (curE - curVS).toFloat() / win0 * w
                val ds = kotlin.math.abs(down.position.x - xs)
                val de = kotlin.math.abs(down.position.x - xe)
                val mode = when {
                    ds <= grab && ds <= de -> 1
                    de <= grab -> 2
                    else -> 0
                }
                down.consume()
                var moved = false
                var multi = false
                var lastX = down.position.x
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        multi = true
                        moved = true
                        val a = pressed[0]
                        val b = pressed[1]
                        val dist = kotlin.math.abs(a.position.x - b.position.x)
                        val prev = kotlin.math.abs(a.previousPosition.x - b.previousPosition.x)
                        if (dist > 20f && prev > 20f) {
                            val cx = (a.position.x + b.position.x) / 2f
                            val win = curVE - curVS
                            val centerMs = curVS + (cx / w * win).toLong()
                            val newWin = (win * (prev / dist)).toLong()
                            val newVs = centerMs - (cx / w * newWin).toLong()
                            viewCb(newVs, newVs + newWin)
                        }
                        ev.changes.forEach { it.consume() }
                        continue
                    }
                    if (multi) { pressed[0].consume(); continue }
                    val ch = pressed[0]
                    if (!moved && kotlin.math.abs(ch.position.x - down.position.x) > slop) moved = true
                    if (mode == 1) {
                        cb(clampL(msAt(ch.position.x), 0L, maxOf(0L, curE - 500L)), curE)
                        moved = true
                    } else if (mode == 2) {
                        cb(curS, clampL(msAt(ch.position.x), curS + 500L, d))
                        moved = true
                    } else if (moved) {
                        val delta = (-(ch.position.x - lastX) / w * (curVE - curVS)).toLong()
                        viewCb(curVS + delta, curVE + delta)
                    }
                    lastX = ch.position.x
                    ch.consume()
                }
                if (!moved && !multi && mode == 0) {
                    val t = msAt(down.position.x)
                    if (kotlin.math.abs(t - curS) <= kotlin.math.abs(t - curE)) cb(clampL(t, 0L, maxOf(0L, curE - 500L)), curE)
                    else cb(curS, clampL(t, curS + 500L, d))
                }
            }
        }
    ) {
        val w = size.width
        val h = size.height
        val win = (viewEnd - viewStart).toFloat()
        if (peaks != null && peaks.isNotEmpty() && durationMs > 0 && win > 0f) {
            val bucketMs = durationMs.toFloat() / peaks.size
            val barPx = 3.dp.toPx()
            val gap = 1.dp.toPx()
            val nBars = maxOf(1, (w / barPx).toInt())
            for (i in 0 until nBars) {
                val t0 = viewStart + win * i / nBars
                val t1 = viewStart + win * (i + 1) / nBars
                val i0 = (t0 / bucketMs).toInt().coerceIn(0, peaks.size - 1)
                val i1 = (t1 / bucketMs).toInt().coerceIn(i0, peaks.size - 1)
                var m = 0f
                for (k in i0..i1) if (peaks[k] > m) m = peaks[k]
                val mid = (t0 + t1) / 2f
                val inSel = mid >= startMs && mid <= endMs
                val bh = maxOf(4f, m * h * 0.85f)
                drawRect(if (inSel) primary else dim, Offset(i * barPx, (h - bh) / 2f), Size(barPx - gap, bh))
            }
        } else {
            drawLine(dim, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 4f)
        }
        if (durationMs > 0 && win > 0f) {
            val xs = (startMs - viewStart).toFloat() / win * w
            val xe = (endMs - viewStart).toFloat() / win * w
            if (xs in 0f..w) {
                drawLine(primary, Offset(xs, 0f), Offset(xs, h), strokeWidth = 6f)
                drawCircle(primary, 14f, Offset(xs, 14f))
            }
            if (xe in 0f..w) {
                drawLine(primary, Offset(xe, 0f), Offset(xe, h), strokeWidth = 6f)
                drawCircle(primary, 14f, Offset(xe, h - 14f))
            }
            if (playMs != null) {
                val xp = (playMs - viewStart).toFloat() / win * w
                if (xp in 0f..w) drawLine(Color.White, Offset(xp, 0f), Offset(xp, h), strokeWidth = 3f)
            }
        }
    }
}
