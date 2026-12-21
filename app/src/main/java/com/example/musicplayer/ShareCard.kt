package com.example.musicplayer

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast

/** Draws a listening recap image on the device. Nothing is uploaded; sharing starts only when the user taps Share. */
object ShareCard {
    fun create(
        period: String,
        listening: String,
        plays: Int,
        topSongs: List<Pair<String, Int>>,
        topArtist: String?,
        streak: Int,
        accent: Int
    ): Bitmap {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), accent, 0xFF0A0A10.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        fun text(s: String, x: Float, y: Float, size: Float, bold: Boolean = false, alpha: Int = 255, maxW: Float = 920f) {
            tp.textSize = size
            tp.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            tp.color = Color.WHITE
            tp.alpha = alpha
            c.drawText(TextUtils.ellipsize(s, tp, maxW, TextUtils.TruncateAt.END).toString(), x, y, tp)
        }

        text("My Music Wrapped", 80f, 170f, 76f, true)
        text(period, 80f, 240f, 44f, alpha = 200)
        text(listening, 80f, 460f, 140f, true)
        text("listening time", 80f, 520f, 44f, alpha = 200)
        text("$plays plays", 80f, 640f, 70f, true)
        if (streak > 0) text("$streak day listening streak", 80f, 720f, 48f, alpha = 230)
        if (topSongs.isNotEmpty()) text("Top songs", 80f, 840f, 46f, alpha = 200)
        topSongs.take(3).forEachIndexed { i, (name, n) ->
            val y = 920f + i * 80f
            text("${i + 1}. $name", 80f, y, 52f, true, maxW = 760f)
            text("${n}x", 900f, y, 44f, alpha = 200, maxW = 120f)
        }
        if (topArtist != null) text("Top artist: $topArtist", 80f, 1200f, 52f, true)
        text("Made with my offline Music Player", 80f, 1290f, 34f, alpha = 150)
        return bmp
    }

    fun share(context: Context, bmp: Bitmap) {
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(context, "Sharing the card needs Android 10 or newer", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "music-recap-${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MusicPlayer")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
            context.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share your recap"))
        } catch (e: Exception) {
            Toast.makeText(context, "Could not create the card", Toast.LENGTH_SHORT).show()
        }
    }
}
