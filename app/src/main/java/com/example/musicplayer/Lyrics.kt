package com.example.musicplayer

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream

data class LyricLine(val timeMs: Long?, val text: String)
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean)

/**
 * Finds lyrics fully offline, in this order:
 * 1. a file the user attached inside this app
 * 2. a .lrc file next to the song (only if Android lets the app read it)
 * 3. lyrics embedded in the song's ID3 tag (MP3)
 */
object LyricsLoader {
    private val tagRe = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val offsetRe = Regex("^\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE)
    private val metaRe = Regex("^\\[[A-Za-z]+:.*]$")

    private fun dir(context: Context) = File(context.filesDir, "lyrics")

    fun save(context: Context, songId: Long, text: String) {
        val d = dir(context)
        d.mkdirs()
        File(d, "$songId.lrc").writeText(text)
    }

    fun delete(context: Context, songId: Long) {
        File(dir(context), "$songId.lrc").delete()
    }

    fun load(context: Context, song: Song): Lyrics? {
        try {
            val f = File(dir(context), "${song.id}.lrc")
            if (f.exists()) parse(f.readText())?.let { return it }
        } catch (e: Exception) { }
        try {
            if (song.path.isNotEmpty()) {
                val sib = File(song.path.substringBeforeLast('.') + ".lrc")
                if (sib.exists() && sib.canRead()) parse(sib.readText())?.let { return it }
            }
        } catch (e: Exception) { }
        try {
            readUslt(context, song.uri)?.let { t -> parse(t)?.let { return it } }
        } catch (e: Exception) { }
        return null
    }

    fun parse(text: String): Lyrics? {
        var offset = 0L
        val timed = ArrayList<LyricLine>()
        val plain = ArrayList<LyricLine>()
        for (raw in text.replace("\r", "").lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val off = offsetRe.find(line)
            if (off != null) {
                offset = off.groupValues[1].toLongOrNull() ?: 0L
                continue
            }
            val tags = tagRe.findAll(line).toList()
            if (tags.isNotEmpty()) {
                val content = tagRe.replace(line, "").trim()
                for (m in tags) {
                    val min = m.groupValues[1].toLong()
                    val sec = m.groupValues[2].toLong()
                    val frac = m.groupValues[3]
                    val ms = when (frac.length) {
                        0 -> 0L
                        1 -> frac.toLong() * 100
                        2 -> frac.toLong() * 10
                        else -> frac.take(3).toLong()
                    }
                    timed += LyricLine(min * 60_000 + sec * 1000 + ms, content)
                }
            } else if (!metaRe.matches(line)) {
                plain += LyricLine(null, line)
            }
        }
        if (timed.isNotEmpty()) {
            val fixed = timed.map { LyricLine(((it.timeMs ?: 0L) - offset).coerceAtLeast(0L), it.text) }
            return Lyrics(fixed.sortedBy { it.timeMs }, true)
        }
        return if (plain.isNotEmpty()) Lyrics(plain, false) else null
    }

    // ---- ID3v2 USLT (unsynchronised lyrics) reader ----
    private fun syncsafe(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0x7F) shl 21) or ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or (b[o + 3].toInt() and 0x7F)

    private fun be32(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun readUpTo(ins: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = ins.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    private fun readUslt(context: Context, uri: Uri): String? {
        context.contentResolver.openInputStream(uri)?.use { ins ->
            val h = ByteArray(10)
            if (readUpTo(ins, h) < 10) return null
            if (h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return null
            val ver = h[3].toInt()
            if (ver < 3) return null
            val flags = h[5].toInt()
            val size = syncsafe(h, 6)
            val body = ByteArray(minOf(size, 3_000_000))
            val len = readUpTo(ins, body)
            var pos = 0
            if ((flags and 0x40) != 0 && len >= 4) {
                pos += if (ver == 4) syncsafe(body, 0) else be32(body, 0) + 4
            }
            while (pos + 10 <= len) {
                if (body[pos].toInt() == 0) break
                val id = String(body, pos, 4, Charsets.ISO_8859_1)
                val fsize = if (ver == 4) syncsafe(body, pos + 4) else be32(body, pos + 4)
                val start = pos + 10
                if (fsize <= 0 || start + fsize > len) break
                if (id == "USLT") return decodeUslt(body, start, start + fsize)
                pos = start + fsize
            }
        }
        return null
    }

    private fun decodeUslt(b: ByteArray, start: Int, end: Int): String? {
        if (end - start < 5) return null
        val enc = b[start].toInt()
        var i = start + 4
        if (enc == 0 || enc == 3) {
            while (i < end && b[i].toInt() != 0) i++
            i += 1
        } else {
            while (i + 1 < end && !(b[i].toInt() == 0 && b[i + 1].toInt() == 0)) i += 2
            i += 2
        }
        if (i >= end) return null
        val cs = when (enc) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        val s = String(b, i, end - i, cs).trim('\u0000', ' ', '\n', '\r')
        return s.ifBlank { null }
    }
}
