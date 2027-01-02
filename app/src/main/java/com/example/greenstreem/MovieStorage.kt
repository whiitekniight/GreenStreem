package com.example.greenstreem

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.File
import java.io.OutputStream
import java.util.UUID

internal class MovieExists : Exception()

/** Snapshot a single destination before opening a provider stream. Never fall back to another drive. */
internal sealed class MovieFolder(val label: String) {
    abstract fun write(c: Context, name: String, copy: (OutputStream) -> Unit)
    abstract fun select(c: Context)

    class Nas(
        val host: String, val share: String, val folder: String,
        val user: String, val password: String, val mode: SmbBrowser.Mode
    ) : MovieFolder(RecordingLocalPaths.nasLabel(host, share, folder)) {
        override fun select(c: Context) {
            prefs(c).edit().putString("kind", "nas")
                .putString(DownloadPrefs.KEY_SMB_SERVER, host).putString(DownloadPrefs.KEY_SMB_SHARE, share)
                .putString(DownloadPrefs.KEY_SMB_FOLDER, folder).putString(DownloadPrefs.KEY_SMB_USERNAME, user)
                .putString(DownloadPrefs.KEY_SMB_PASSWORD, password).putString("mode", mode.prefix).apply()
        }
        override fun write(c: Context, name: String, copy: (OutputStream) -> Unit) =
            SmbBrowser.writeMovie(this, name, copy)
    }

    class Local(
        val location: String, val subfolder: String,
        val usbRoot: String? = null, val drive: String = "Device storage"
    ) : MovieFolder("$drive  ·  " + DownloadPrefs.publicDirectory(location) + "/" + subfolder) {
        val directory get() = DownloadPrefs.publicDirectory(location)
        val path get() = "$directory/$subfolder/"
        val systemDownload get() = usbRoot == null && (Build.VERSION.SDK_INT < 29 || BuildConfig.PLAY_STORE_BUILD)

        override fun select(c: Context) {
            prefs(c).edit().putString("kind", if (usbRoot == null) "device" else "usb")
                .apply {
                    if (usbRoot == null) {
                        putString(DownloadPrefs.KEY_LOCATION, location)
                        putString(DownloadPrefs.KEY_SUBFOLDER, subfolder)
                    } else putString("usbFolder", subfolder).putString("usb", usbRoot).putString("drive", drive)
                }.apply()
        }

        internal fun mounted(c: Context): File? {
            if (usbRoot == null) return null
            return RecordingLocalFolders.available(c).firstOrNull {
                it.removable && it.folder.parent == usbRoot
            }?.folder?.parentFile ?: error("Reconnect the selected USB drive")
        }

        fun test(c: Context) {
            val name = "gs-write-test-" + UUID.randomUUID() + ".mp4"
            if (Build.VERSION.SDK_INT >= 29) {
                mediaStore(c, mounted(c), name, probe = true) { it.write(0) }
            } else if (usbRoot != null) {
                privateUsb(requireNotNull(mounted(c)), name, probe = true) { it.write(0) }
            }
        }

        override fun write(c: Context, name: String, copy: (OutputStream) -> Unit) {
            val root = mounted(c)
            if (Build.VERSION.SDK_INT >= 29) mediaStore(c, root, name, false, copy)
            else privateUsb(requireNotNull(root), name, false, copy)
        }

        // Downloads and Movies are public media folders, including on a removable volume.
        @RequiresApi(29)
        private fun mediaStore(c: Context, root: File?, name: String, probe: Boolean, copy: (OutputStream) -> Unit) {
            val collection = collection(c, root)
            val resolver = c.contentResolver
            publish(collection, resolver, name, probe, copy)
        }

        @RequiresApi(29)
        internal fun collection(c: Context, root: File? = mounted(c)): android.net.Uri {
            val volume = if (root == null) MediaStore.VOLUME_EXTERNAL_PRIMARY else {
                val storage = c.getSystemService(android.os.storage.StorageManager::class.java)
                val id = storage.getStorageVolume(root)?.uuid ?: error("USB unavailable")
                MediaStore.getExternalVolumeNames(c).first { it.equals(id, ignoreCase = true) }
            }
            return if (directory == Environment.DIRECTORY_MOVIES)
                MediaStore.Video.Media.getContentUri(volume) else MediaStore.Downloads.getContentUri(volume)
        }

        @RequiresApi(29)
        private fun publish(collection: android.net.Uri, resolver: android.content.ContentResolver,
                            name: String, probe: Boolean, copy: (OutputStream) -> Unit) {
            val display = MediaStore.MediaColumns.DISPLAY_NAME
            val relative = MediaStore.MediaColumns.RELATIVE_PATH
            val pending = MediaStore.MediaColumns.IS_PENDING
            if (resolver.query(collection, arrayOf(display), "$display=? AND $relative=?", arrayOf(name, path), null)
                    ?.use { it.moveToFirst() } == true) throw MovieExists()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase())
            val uri = checkNotNull(resolver.insert(collection, ContentValues().apply {
                put(display, name)
                put(relative, path)
                put(MediaStore.MediaColumns.MIME_TYPE, mime?.takeIf { it.startsWith("video/") } ?: "video/mp4")
                put(pending, 1)
            }))
            var published = false
            try {
                // A name collision with a file owned by another app can cause Android to add "(1)".
                resolver.query(uri, arrayOf(display), null, null, null)?.use {
                    if (it.moveToFirst() && it.getString(0) != name) throw MovieExists()
                }
                checkNotNull(resolver.openOutputStream(uri)).use(copy)
                if (!probe) {
                    check(resolver.update(uri, ContentValues().apply { put(pending, 0) }, null, null) == 1)
                    published = true
                }
            } finally {
                if (!published) check(resolver.delete(uri, null, null) == 1)
            }
        }

        private fun privateUsb(root: File, name: String, probe: Boolean, copy: (OutputStream) -> Unit) {
            val folder = File(root, path)
            check(folder.isDirectory || folder.mkdirs())
            val file = RecordingLocalPaths.child(folder, name)
            if (!file.createNewFile()) throw MovieExists()
            var keep = false
            try {
                file.outputStream().use(copy)
                keep = !probe
            } finally {
                if (!keep) check(file.delete())
            }
        }
    }

    companion object {
        // Older installations share download_smb_* with scheduled recordings. Only read those keys.
        fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("movie_downloads", 0)
        private fun legacy(c: Context) = c.getSharedPreferences(DownloadPrefs.PREFS_NAME, 0)
        private fun SharedPreferences.value(key: String) = getString(key, "").orEmpty()
        private fun SharedPreferences.subfolder() = DownloadPrefs.cleanPathSegment(value(DownloadPrefs.KEY_SUBFOLDER))
            .takeUnless { it.isBlank() || it == "." || it == ".." } ?: DownloadPrefs.DEFAULT_SUBFOLDER

        fun savedNas(c: Context): Nas? {
            val movies = prefs(c)
            val old = !movies.contains(DownloadPrefs.KEY_SMB_SERVER)
            val p = if (old) legacy(c) else movies
            val host = p.value(DownloadPrefs.KEY_SMB_SERVER)
            val share = p.value(DownloadPrefs.KEY_SMB_SHARE)
            if (host.isBlank() || share.isBlank()) return null
            val folder = p.value(DownloadPrefs.KEY_SMB_FOLDER)
            return Nas(host, share, if (old) DownloadPrefs.joinPath(folder, p.subfolder()) else folder,
                p.value(DownloadPrefs.KEY_SMB_USERNAME), p.value(DownloadPrefs.KEY_SMB_PASSWORD),
                SmbBrowser.Mode.forProfile(if (old) "" else p.value("mode")))
        }

        fun device(c: Context): Local {
            val p = prefs(c).takeIf { it.contains(DownloadPrefs.KEY_LOCATION) } ?: legacy(c)
            return Local(p.value(DownloadPrefs.KEY_LOCATION).ifBlank { DownloadPrefs.LOCATION_DOWNLOADS }, p.subfolder())
        }

        fun savedUsb(c: Context): Local? {
            val p = prefs(c)
            val root = p.value("usb").takeIf { it.isNotBlank() } ?: return null
            return Local(DownloadPrefs.LOCATION_MOVIES, p.value("usbFolder"), root, p.value("drive"))
        }

        fun current(c: Context): MovieFolder {
            val p = prefs(c)
            return when (p.value("kind")) {
                "device" -> device(c)
                "usb" -> Local(DownloadPrefs.LOCATION_MOVIES, p.value("usbFolder"), p.value("usb"), p.value("drive"))
                else -> savedNas(c) ?: device(c)
            }
        }
    }
}
