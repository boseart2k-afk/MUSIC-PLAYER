package com.example.musicplayer

import android.content.ContentUris
import android.net.Uri

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val uri: Uri,
    val dateAdded: Long = 0,
    val size: Long = 0,
    val fileName: String = "",
    val path: String = "",
    val genre: String = ""
) {
    val dir: String get() = path.substringBeforeLast('/', "")
    val ext: String get() = fileName.substringAfterLast('.', "").lowercase()
    val folder: String get() = path.substringBeforeLast('/', "").removePrefix("/storage/emulated/0/")

    val artworkUri: Uri
        get() = ContentUris.withAppendedId(
            Uri.parse("content://media/external/audio/albumart"), albumId
        )
}
