package com.example.musicplayer

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SongRepository {
    private fun loadGenres(context: Context): Map<Long, String> {
        val out = HashMap<Long, String>()
        try {
            context.contentResolver.query(
                MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME),
                null, null, null
            )?.use { g ->
                val idCol = g.getColumnIndexOrThrow(MediaStore.Audio.Genres._ID)
                val nameCol = g.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
                while (g.moveToNext()) {
                    val gid = g.getLong(idCol)
                    val name = g.getString(nameCol)?.trim().orEmpty()
                    if (name.isEmpty() || name.startsWith("(")) continue
                    val uri = MediaStore.Audio.Genres.Members.getContentUri("external", gid)
                    context.contentResolver.query(
                        uri, arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null
                    )?.use { m ->
                        val aCol = m.getColumnIndexOrThrow(MediaStore.Audio.Genres.Members.AUDIO_ID)
                        while (m.moveToNext()) out[m.getLong(aCol)] = name
                    }
                }
            }
        } catch (e: Exception) { }
        return out
    }

    suspend fun loadSongs(context: Context): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        val genres = loadGenres(context)
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATA
        )
        val selection =
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 30000"
        context.contentResolver.query(
            collection, projection, selection, null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        )?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val title = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val album = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val dur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val added = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val size = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val name = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val data = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            while (c.moveToNext()) {
                val sid = c.getLong(id)
                val a = c.getString(artist)
                songs += Song(
                    id = sid,
                    title = c.getString(title) ?: "Unknown title",
                    artist = if (a.isNullOrBlank() || a == "<unknown>") "Unknown artist" else a,
                    album = c.getString(album) ?: "Unknown album",
                    albumId = c.getLong(albumId),
                    durationMs = c.getLong(dur),
                    uri = ContentUris.withAppendedId(collection, sid),
                    dateAdded = c.getLong(added),
                    size = c.getLong(size),
                    fileName = c.getString(name) ?: "",
                    path = c.getString(data) ?: "",
                    genre = genres[sid] ?: ""
                )
            }
        }
        songs
    }
}
