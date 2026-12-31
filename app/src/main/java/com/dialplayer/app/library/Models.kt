package com.dialplayer.app.library

import java.io.File

data class Song(
    val path: String, val title: String, val artist: String, val album: String,
    val genre: String, val track: Int, val duration: Long, val art: String?
)
data class Album(val name: String, val artist: String, val songs: List<Song>)
data class Artist(val name: String, val songs: List<Song>)
data class Playlist(val name: String, val songs: List<Song>)

class Library(val songs: List<Song> = emptyList(), val playlists: List<Playlist> = emptyList()) {
    val albums by lazy { albumsOf(songs) }
    val artists by lazy {
        songs.groupBy { it.artist }.map { Artist(it.key, it.value) }.sortedBy { it.name.lowercase() }
    }
    val genres by lazy { songs.groupBy { it.genre }.toList().sortedBy { it.first.lowercase() } }

    // Álbum + carpeta: no mezcla dos "Greatest Hits" ni parte un recopilatorio
    fun albumsOf(list: List<Song>): List<Album> =
        list.groupBy { it.album to File(it.path).parent }
            .map { (key, s) -> Album(key.first, s.first().artist, s.sortedBy { it.track }) }
            .sortedBy { it.name.lowercase() }
}
