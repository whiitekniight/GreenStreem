package com.example.greenstreem

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Opt in to a loopback-only transfer. The user's selection and recording settings stay untouched. */
internal class MovieDownloadChecks(private val test: Instrumentation) {
    private val c = test.targetContext
    private val content = ByteArray(1_048_699) { (it * 7).toByte() }
    private val requests = AtomicInteger()
    private val report = mutableListOf<String>()

    private fun serve(server: ServerSocket) {
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            socket.use {
                val input = it.getInputStream().bufferedReader()
                val line = input.readLine() ?: return@use
                while (!input.readLine().isNullOrEmpty()) Unit
                requests.incrementAndGet()
                if (line.startsWith("GET ")) it.getOutputStream().apply {
                    write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: " + content.size + "\r\nConnection: close\r\n\r\n").toByteArray())
                    write(content, 0, 65536)
                    flush()
                    Thread.sleep(800)
                    write(content, 65536, content.size - 65536)
                }
            }
        }
    }

    fun run(): String {
        val activity = test.startActivitySync(Intent(c, DownloadSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val before = MovieFolder.prefs(c).all
        val rec = RecordingLocalFolders.destination(c, true)
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) { serve(server) }
            val url = "http://127.0.0.1:" + server.localPort + "/movie.mp4"
            val folders = linkedMapOf<String, MovieFolder>("Device" to MovieFolder.device(c))
            RecordingLocalFolders.available(c).firstOrNull { it.removable }?.let {
                folders["USB"] = MovieFolder.Local(DownloadPrefs.LOCATION_MOVIES,"GreenStreem",it.folder.parent,it.label)
            }
            MovieFolder.savedNas(c)?.let { folders["NAS"] = it }
            for ((label, folder) in folders) {
                val title = "GreenStreem-Test-" + UUID.randomUUID()
                val baseline = requests.get()
                try {
                    if (folder is MovieFolder.Local) folder.test(c)
                    var accepted = 0
                    test.runOnMainSync {
                        repeat(4) { if (MovieDownloads.start(activity, url, title, "mp4", folder)) accepted++ }
                    }
                    var progress = false
                    val end = android.os.SystemClock.elapsedRealtime() + 60_000
                    while (MovieDownloads.current != null && android.os.SystemClock.elapsedRealtime() < end) {
                        if ((MovieDownloads.status?.bytes ?: 0L) > 0L) progress = true
                        Thread.sleep(40)
                    }
                    if (MovieDownloads.current != null) {
                        MovieDownloads.current?.transfer?.cancel()
                        report.add("FAIL $label timeout")
                        break
                    }
                    val message = MovieDownloads.status?.message
                    if (message != "Movie saved") {
                        report.add("FAIL $label $message GETs=" + (requests.get() - baseline))
                        continue
                    }
                    verify(folder, "$title.mp4")
                    check(accepted == 1 && requests.get() - baseline == 1 && progress)
                    report.add("PASS $label 4 clicks, 1 GET, progress, " + content.size + " bytes matched and removed")
                } catch (e: Exception) {
                    report.add("FAIL $label " + e.javaClass.simpleName + " at " + e.stackTrace.firstOrNull()?.lineNumber)
                }
            }
        }
        check(before == MovieFolder.prefs(c).all && rec == RecordingLocalFolders.destination(c, true))
        test.runOnMainSync { activity.finish() }
        return report.joinToString("\n")
    }

    private fun verify(folder: MovieFolder, name: String) {
        require(name.matches(Regex("GreenStreem-Test-[0-9a-f-]{36}\\.mp4")))
        when (folder) {
            is MovieFolder.Nas -> {
                val ctx = SmbBrowser.context(folder.user, folder.password, folder.mode)
                jcifs.smb.SmbFile(SmbBrowser.targetUrl(folder.host, folder.share, folder.folder)+"/"+name, ctx).use { file ->
                    check(file.name == name && file.length() == content.size.toLong())
                    check(file.inputStream.use { it.readBytes() }.contentEquals(content))
                    file.delete()
                }
            }
            is MovieFolder.Local -> {
                val volume = folder.usbRoot?.let {
                    c.getSystemService(StorageManager::class.java).getStorageVolume(java.io.File(it))!!.uuid!!.lowercase()
                } ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val collection = if (folder.location == DownloadPrefs.LOCATION_MOVIES)
                    MediaStore.Video.Media.getContentUri(volume) else MediaStore.Downloads.getContentUri(volume)
                val id = c.contentResolver.query(collection, arrayOf("_id"), "_display_name=? AND relative_path=?",
                    arrayOf(name,folder.path),null)!!.use { check(it.moveToFirst()); it.getLong(0) }
                val uri = Uri.withAppendedPath(collection,id.toString())
                check(c.contentResolver.openInputStream(uri)!!.use { it.readBytes() }.contentEquals(content))
                check(c.contentResolver.delete(uri,null,null) == 1)
            }
        }
    }
}
