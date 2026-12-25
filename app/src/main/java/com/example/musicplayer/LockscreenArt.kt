package com.example.musicplayer

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

/** Artwork for the lockscreen and notification: plain album art, or drawn as a cassette player. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LockscreenArtLoader(private val context: Context) : BitmapLoader {
    private val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> { style(BitmapFactory.decodeByteArray(data, 0, data.size), "", "")!! }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> { style(read(uri), "", "")!! }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            val data = metadata.artworkData
            val art = if (data != null) BitmapFactory.decodeByteArray(data, 0, data.size)
            else metadata.artworkUri?.let { read(it) }
            style(art, metadata.title?.toString() ?: "", metadata.artist?.toString() ?: "")!!
        }

    private fun read(uri: Uri): Bitmap? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    private fun walkman(): Boolean =
        context.getSharedPreferences("now_playing", Context.MODE_PRIVATE).getBoolean("walkman", false)

    // Regular style returns the artwork unchanged (null when the song has none)
    private fun style(art: Bitmap?, title: String, artist: String): Bitmap? {
        if (!walkman()) return art
        val out = Bitmap.createBitmap(768, 768, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun box(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
            p.color = color
            c.drawRoundRect(RectF(l, t, r, b), radius, radius, p)
        }
        fun dot(x: Float, y: Float, radius: Float, color: Int) {
            p.color = color
            c.drawCircle(x, y, radius, p)
        }
        val dark = Color.rgb(30, 32, 36)
        val cream = Color.rgb(240, 232, 212)

        c.drawColor(Color.rgb(47, 74, 102)) // player body
        box(40f, 40f, 728f, 728f, 36f, dark) // cassette shell
        box(76f, 76f, 692f, 560f, 20f, cream) // paper label

        // album art printed on the label
        val window = RectF(100f, 100f, 668f, 390f)
        box(window.left, window.top, window.right, window.bottom, 8f, Color.rgb(80, 90, 105))
        if (art != null) {
            val h = (art.width * window.height() / window.width()).toInt().coerceIn(1, art.height)
            val top = (art.height - h) / 2
            c.drawBitmap(art, Rect(0, top, art.width, top + h), window, Paint(Paint.FILTER_BITMAP_FLAG))
        }

        // tape window with two reels
        box(150f, 410f, 618f, 540f, 65f, dark)
        for (x in listOf(220f, 548f)) {
            dot(x, 475f, 50f, cream)
            dot(x, 475f, 20f, dark)
            p.color = dark
            p.strokeWidth = 10f
            c.drawLine(x - 44f, 475f, x + 44f, 475f, p)
            c.drawLine(x, 431f, x, 519f, p)
        }
        box(300f, 448f, 468f, 502f, 8f, Color.rgb(110, 75, 55))

        // song name under the label
        p.textAlign = Paint.Align.CENTER
        fun line(text: String, y: Float, size: Float, color: Int) {
            p.textSize = size
            p.color = color
            var t = text
            while (t.length > 1 && p.measureText(t) > 600f) t = t.dropLast(2) + "…"
            c.drawText(t, 384f, y, p)
        }
        line(title, 625f, 44f, Color.WHITE)
        line(artist, 675f, 30f, Color.LTGRAY)
        for (x in listOf(74f, 694f)) {
            dot(x, 74f, 12f, Color.GRAY)
            dot(x, 694f, 12f, Color.GRAY)
        }
        return out
    }
}
