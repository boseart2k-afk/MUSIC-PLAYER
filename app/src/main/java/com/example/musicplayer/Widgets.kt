package com.example.musicplayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews
import androidx.media3.common.Player
import java.util.concurrent.Executors

private const val PREV = "com.example.musicplayer.widget.PREV"
private const val PLAY = "com.example.musicplayer.widget.PLAY"
private const val NEXT = "com.example.musicplayer.widget.NEXT"

/** Draws all three widgets and passes their button taps to the player. */
object PlayerWidgets {
    /** Set by PlaybackService while it is running. */
    var player: Player? = null
    private val executor = Executors.newSingleThreadExecutor()

    fun update(context: Context) {
        val app = context.applicationContext
        val p = player
        val prefs = app.getSharedPreferences("widget", Context.MODE_PRIVATE)
        val meta = p?.currentMediaItem?.mediaMetadata
        if (meta != null) {
            prefs.edit()
                .putString("title", meta.title?.toString())
                .putString("artist", meta.artist?.toString())
                .putString("art", meta.artworkUri?.toString())
                .apply()
        }
        val title = prefs.getString("title", null) ?: "Vibe Play"
        val artist = prefs.getString("artist", null) ?: "Tap to open"
        val art = prefs.getString("art", null)
        val playing = p != null && p.playWhenReady && p.playbackState != Player.STATE_ENDED
        // artwork is read off the main thread
        executor.execute {
            val bitmap = art?.let { load(app, Uri.parse(it)) }
            val manager = AppWidgetManager.getInstance(app)
            listOf(
                Triple(SmallWidget::class.java, R.layout.widget_small, false),
                Triple(MediumWidget::class.java, R.layout.widget_medium, true),
                Triple(LargeWidget::class.java, R.layout.widget_large, true)
            ).forEach { (provider, layout, showArtist) ->
                val component = ComponentName(app, provider)
                if (manager.getAppWidgetIds(component).isEmpty()) return@forEach
                val views = RemoteViews(app.packageName, layout)
                views.setTextViewText(R.id.widget_title, title)
                if (showArtist) views.setTextViewText(R.id.widget_artist, artist)
                if (bitmap != null) views.setImageViewBitmap(R.id.widget_art, bitmap)
                else views.setImageViewResource(R.id.widget_art, R.drawable.ic_widget_note)
                views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
                views.setOnClickPendingIntent(R.id.widget_root, openApp(app))
                listOf(R.id.widget_prev to PREV, R.id.widget_play to PLAY, R.id.widget_next to NEXT).forEach { (id, action) ->
                    // with no running player the buttons open the app instead
                    val tap = if (player == null) openApp(app) else PendingIntent.getBroadcast(
                        app, 0, Intent(app, SmallWidget::class.java).setAction(action),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    views.setOnClickPendingIntent(id, tap)
                }
                manager.updateAppWidget(component, views)
            }
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 1,
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    // small bitmap, because widgets have a size limit for images
    private fun load(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 400) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()
}

open class BaseWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val p = PlayerWidgets.player
        when (intent.action) {
            PREV -> p?.seekToPreviousMediaItem()
            NEXT -> p?.seekToNextMediaItem()
            PLAY -> if (p != null) {
                if (p.isPlaying) p.pause() else {
                    if (p.playbackState == Player.STATE_IDLE) p.prepare()
                    p.play()
                }
            }
            else -> super.onReceive(context, intent)
        }
        if (p == null) PlayerWidgets.update(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        PlayerWidgets.update(context)
    }
}

class SmallWidget : BaseWidget()
class MediumWidget : BaseWidget()
class LargeWidget : BaseWidget()
