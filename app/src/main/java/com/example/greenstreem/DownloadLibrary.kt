package com.example.greenstreem

import android.app.DownloadManager
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File

internal val MovieFolder.typeLabel get() = when (this) {
    is MovieFolder.Nas -> "NAS"
    is MovieFolder.Local -> if (usbRoot == null) "Device" else "USB"
}

internal fun MovieFolder.addressKey(name: String) = when (this) {
    is MovieFolder.Nas -> DownloadRules.key("nas", host, share, folder, name)
    is MovieFolder.Local -> DownloadRules.key("local", usbRoot.orEmpty(), path, name)
}

internal data class SavedMovie(
    val folder: MovieFolder,
    val name: String,
    val size: Long,
    val modified: Long,
    val uri: Uri? = null,
    val downloadId: Long? = null
) {
    val address = folder.addressKey(name)
    val key = DownloadRules.key(address, size, modified)
    val title = name.substringBeforeLast('.')
}

internal class DownloadLibrary(private val c: Context) {
    private val prefs = c.getSharedPreferences("saved_movie_library", 0)
    private fun allowed(folder: MovieFolder, name: String, size: Long): Boolean {
        val active = MovieDownloads.current
        if (active != null && active.name == name && active.folder.addressKey(name) == folder.addressKey(name)) return false
        return DownloadRules.video(name, size, name.endsWith(".ts", true) && prefs.getBoolean("saved." + folder.addressKey(name), false))
    }

    fun scan(folder: MovieFolder): List<SavedMovie> {
        val movies = when (folder) {
            is MovieFolder.Nas -> SmbBrowser.savedMovies(folder).filter { allowed(folder, it.name, it.size) }
            is MovieFolder.Local -> when {
                Build.VERSION.SDK_INT >= 29 -> media(folder)
                folder.usbRoot == null -> legacyDownloads(folder)
                else -> {
                    val root = File(checkNotNull(folder.mounted(c)), folder.path)
                    if (!root.exists()) emptyList() else checkNotNull(root.listFiles()).mapNotNull { file ->
                        if (!file.isFile || file.canonicalFile != file.absoluteFile || !allowed(folder, file.name, file.length())) null
                        else SavedMovie(folder, file.name, file.length(), file.lastModified(), Uri.fromFile(file))
                    }
                }
            }
        }
        return movies.sortedByDescending { it.modified }
    }

    @RequiresApi(29)
    private fun media(folder: MovieFolder.Local): List<SavedMovie> {
        val collection = folder.collection(c)
        val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val where = "relative_path=? AND is_pending=0" + if (Build.VERSION.SDK_INT >= 30) " AND is_trashed=0" else ""
        return checkNotNull(c.contentResolver.query(collection, cols, where, arrayOf(folder.path), null)).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val name = rows.getString(1) ?: continue
                    val size = rows.getLong(2)
                    if (allowed(folder, name, size)) add(SavedMovie(folder, name, size, rows.getLong(3) * 1000L,
                        ContentUris.withAppendedId(collection, rows.getLong(0))))
                }
            }
        }
    }

    private fun legacyDownloads(folder: MovieFolder.Local): List<SavedMovie> {
        val manager = c.getSystemService(DownloadManager::class.java)
        val query = DownloadManager.Query().setFilterByStatus(DownloadManager.STATUS_SUCCESSFUL)
        return manager.query(query).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    fun number(col: String) = rows.getLong(rows.getColumnIndexOrThrow(col))
                    val path = rows.getString(rows.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) ?: continue
                    val file = File(Uri.parse(path).path ?: continue)
                    if (!file.parent.orEmpty().endsWith("/" + folder.path.trimEnd('/'))) continue
                    val size = number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    if (!allowed(folder, file.name, size)) continue
                    val id = number(DownloadManager.COLUMN_ID)
                    val uri = manager.getUriForDownloadedFile(id) ?: continue
                    add(SavedMovie(folder, file.name, size, number(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP), uri, id))
                }
            }
        }
    }

    fun remove(movie: SavedMovie) {
        // Recheck the selected file on the original volume after confirmation.
        val current = scan(movie.folder).singleOrNull { it.key == movie.key }
        check(current == movie)
        when (val folder = movie.folder) {
            is MovieFolder.Nas -> SmbBrowser.removeMovie(folder, movie)
            is MovieFolder.Local -> when {
                movie.downloadId != null -> check(c.getSystemService(DownloadManager::class.java).remove(movie.downloadId) == 1)
                Build.VERSION.SDK_INT >= 29 -> {
                    val where = "relative_path=? AND _display_name=? AND _size=? AND date_modified=? AND is_pending=0"
                    check(c.contentResolver.delete(checkNotNull(movie.uri), where, arrayOf(folder.path, movie.name,
                        movie.size.toString(), (movie.modified/1000).toString())) == 1)
                }
                else -> {
                    val root = File(checkNotNull(folder.mounted(c)), folder.path)
                    val file = RecordingLocalPaths.child(root, movie.name)
                    check(file.isFile && file.length()==movie.size && file.lastModified()==movie.modified && file.delete())
                }
            }
        }
        prefs.edit().remove(movie.key).remove("duration." + movie.key).remove("saved." + movie.address).apply()
        DownloadPosters.cover(c, movie.address).delete()
    }

    fun position(movie: SavedMovie) = prefs.getLong(movie.key, 0)
    fun duration(movie: SavedMovie) = prefs.getLong("duration." + movie.key, 0)
    fun remember(movie: SavedMovie, position: Long, duration: Long, ended: Boolean) {
        prefs.edit().putLong(movie.key, DownloadRules.bookmark(position, duration, ended)).apply {
            if (duration > 0) putLong("duration." + movie.key, duration)
        }.apply()
    }
}
