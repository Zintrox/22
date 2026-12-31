package com.dialplayer.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Environment
import java.io.File
import java.security.MessageDigest

private typealias Meta = MediaMetadataRetriever

/** Lee Music/ sin MediaStore. Llamar fuera del hilo principal. */
object MusicScanner {
    private val AUDIO = setOf("mp3", "flac", "m4a", "ogg")

    fun scan(context: Context, progress: (Int, Int) -> Unit): Library {
        val root = File(Environment.getExternalStorageDirectory(), "Music")
        val all = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
        val files = all.filter { it.extension.lowercase() in AUDIO }
        val artDir = File(context.cacheDir, "art").apply { mkdirs() }
        // Índice propio: los siguientes arranques solo leen archivos nuevos o cambiados
        val index = File(context.cacheDir, "index.tsv")
        val cached = if (index.exists()) index.readLines().map { it.split('\t') }
            .filter { it.size == 9 }.associateBy { it[0] } else emptyMap()
        val rows = ArrayList<String>()
        val songs = files.mapIndexed { i, file ->
            if (i % 10 == 0) progress(i, files.size)
            val stamp = "${file.lastModified()}:${file.length()}"
            val f = cached[file.path]
                ?.takeIf { it[1] == stamp && (it[8].isEmpty() || File(it[8]).exists()) }
                ?: read(file, stamp, artDir)
            rows.add(f.joinToString("\t"))
            Song(f[0], f[2], f[3], f[4], f[5], f[6].toInt(), f[7].toLong(), f[8].ifEmpty { null })
        }
        index.writeText(rows.joinToString("\n"))

        val byPath = songs.associateBy { it.path }
        val playlists = all.filter { it.extension.lowercase() in setOf("m3u", "m3u8") }.map { m3u ->
            val entries = m3u.readLines().map { it.removePrefix("\uFEFF").trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val path = line.replace('\\', '/')
                    val target = if (path.startsWith("/")) File(path) else File(m3u.parentFile, path)
                    byPath[target.normalize().path]
                }
            Playlist(m3u.nameWithoutExtension, entries)
        }
        return Library(songs.sortedBy { it.title.lowercase() }, playlists)
    }

    private fun read(file: File, stamp: String, artDir: File): List<String> {
        val meta = MediaMetadataRetriever()
        var art = ""
        var values = listOf<String?>(null, null, null, null, null, null)
        try {
            meta.setDataSource(file.path)
            values = listOf(
                Meta.METADATA_KEY_TITLE, Meta.METADATA_KEY_ARTIST, Meta.METADATA_KEY_ALBUM,
                Meta.METADATA_KEY_GENRE, Meta.METADATA_KEY_CD_TRACK_NUMBER,
                Meta.METADATA_KEY_DURATION
            ).map { meta.extractMetadata(it) }
            meta.embeddedPicture?.let { art = saveArt(it, File(artDir, md5(file.path) + ".jpg")) }
        } catch (e: Exception) {
            // Archivo dañado: quedan los valores por defecto
        } finally {
            meta.release()
        }
        fun text(i: Int, fallback: String) =
            values[i]?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null } ?: fallback
        return listOf(
            file.path, stamp, text(0, file.nameWithoutExtension), text(1, "Artista desconocido"),
            text(2, "Álbum desconocido"), text(3, "Sin género"),
            (values[4]?.substringBefore('/')?.trim()?.toIntOrNull() ?: 0).toString(),
            (values[5]?.toLongOrNull() ?: 0L).toString(), art
        )
    }

    private fun saveArt(bytes: ByteArray, out: File): String {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / 320)
        o.inJustDecodeBounds = false
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return ""
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bitmap.recycle()
        return out.path
    }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
