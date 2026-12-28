package com.example.greenstreem

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File

/** App-owned recording folders for TVs which have no Storage Access Framework picker. */
internal object RecordingLocalFolders {
    // A job keeps the NAS profile it was created with. Blank means the original downloads settings.
    fun profile(c: Context) = c.getSharedPreferences(DownloadPrefs.PREFS_NAME,0).getString("recording_nas","").orEmpty()
    fun network(c: Context, id: String = profile(c)) =
        c.getSharedPreferences(if(id.isBlank()) DownloadPrefs.PREFS_NAME else "recordingNas_$id",0)

    fun destination(c: Context, detailed: Boolean = false): String? {
        if (PcRecorder.enabled(c)) return "GreenStreem Server"
        val prefs = c.getSharedPreferences(DownloadPrefs.PREFS_NAME, 0)
        val tree = prefs.getString("recording_tree_uri", "").orEmpty()
        if (tree.isNotBlank()) {
            if (!detailed) return if (direct(tree)) label(c, tree) else "Local / USB folder"
            return treeLabel(c, tree)
        }
        val nas = network(c)
        val server = nas.getString(DownloadPrefs.KEY_SMB_SERVER, "").orEmpty()
        val share = nas.getString(DownloadPrefs.KEY_SMB_SHARE, "").orEmpty()
        if (server.isBlank() || share.isBlank()) return null
        val folder = nas.getString(DownloadPrefs.KEY_SMB_FOLDER, "").orEmpty()
        if (detailed) return RecordingLocalPaths.nasLabel(server, share, folder)
        return "Network folder · " + listOf(share, folder).filter { it.isNotBlank() }.joinToString("/")
    }

    fun treeLabel(c: Context, tree: String): String {
        if (direct(tree)) return label(c, tree) + "  /  Recordings"
        val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(tree)) }.getOrNull()
        val path = id?.substringAfter(':', "")?.trim('/')
        return if (path.isNullOrBlank()) "Selected storage folder" else "Selected folder  ·  $path"
    }

    data class Target(val label: String,val folder: File,val removable: Boolean)
    fun available(c: Context): List<Target> {
        val external=runCatching { c.getExternalFilesDirs(null).toList() }.getOrDefault(emptyList()).filterNotNull().filter {
            Environment.getExternalStorageState(it)==Environment.MEDIA_MOUNTED && it.canWrite()
        }.map { root ->
            val removable=Environment.isExternalStorageRemovable(root)
            val description=if(android.os.Build.VERSION.SDK_INT>=24) runCatching {
                c.getSystemService(android.os.storage.StorageManager::class.java).getStorageVolume(root)?.getDescription(c)
            }.getOrNull() else null
            Target(if(removable) "USB storage${description?.let { " · $it" }.orEmpty()}" else "Device storage",File(root,"Recordings"),removable)
        }
        return (external+if(external.none { !it.removable }) listOf(Target("Device storage",File(c.filesDir,"Recordings"),false)) else emptyList())
            .distinctBy { it.folder.absolutePath }
    }
    fun direct(uri: String)=Uri.parse(uri).scheme=="file"
    fun directory(c: Context,uri: String): File {
        require(direct(uri)) { "Not a local recording folder" }
        val file=File(requireNotNull(Uri.parse(uri).path)).canonicalFile
        require(available(c).any { it.folder.canonicalFile==file }) { "Reconnect your recording drive and choose its storage again" }
        return file
    }
    fun file(c: Context,uri: String): File {
        require(direct(uri)) { "Not a local recording file" }
        val file=File(requireNotNull(Uri.parse(uri).path)).canonicalFile
        require(available(c).any { target ->
            val root=target.folder.canonicalFile
            root==file.parentFile || (file.parentFile?.parentFile==root && file.extension=="ts")
        }) { "Recording storage is unavailable" }
        return file
    }
    fun prepare(c: Context,target: Target, testEpisode:Boolean=false): String {
        val uri=Uri.fromFile(target.folder).toString()
        val folder=directory(c,uri)
        check(folder.isDirectory || folder.mkdirs()) { "Cannot open this storage" }
        val probe=File.createTempFile(".greenstreem-write-",".tmp",folder)
        try { java.io.FileOutputStream(probe).use { it.write(0);it.fd.sync() } }
        finally { check(probe.delete()) { "Could not verify write access" } }
        if(testEpisode) {
            val show=RecordingNames.episode("GreenStreem test "+java.util.UUID.randomUUID(),"S01E05 - Test episode",0)
            val subdir=RecordingLocalPaths.child(folder,show.folder)
            check(subdir.mkdir()) { "Cannot create show folders" }
            try {
                val sample=RecordingLocalPaths.child(subdir,show.file)
                check(sample.createNewFile())
                try { java.io.FileOutputStream(sample).use { it.write(0);it.fd.sync() } }
                finally { check(sample.delete()) }
            } finally { check(subdir.delete()) }
        }
        return uri
    }
    fun label(c: Context,uri: String)=runCatching {
        val folder=directory(c,uri)
        available(c).first { it.folder.canonicalFile==folder }.label
    }.getOrDefault("Local / USB folder (reconnect drive)")
}

internal object RecordingLocalPaths {
    fun nasLabel(server: String, share: String, folder: String): String {
        // Old profiles may contain a full SMB URL. Display only its host and chosen path.
        val host = server.trim().substringAfter("://").substringBefore('/').substringAfterLast('@')
            .substringBefore('?').substringBefore('#')
        val path = listOf(host, share, folder).map { it.trim('/') }.filter { it.isNotBlank() }.joinToString("/")
        return "NAS  ·  $path"
    }

    fun child(folder: File,name: String): File {
        require(name.isNotBlank() && name!="." && name!=".." && '/' !in name && '\\' !in name) { "Invalid recording filename" }
        return File(folder,name).canonicalFile.also { require(it.parentFile==folder.canonicalFile) { "Recording must stay in its selected folder" } }
    }
}
