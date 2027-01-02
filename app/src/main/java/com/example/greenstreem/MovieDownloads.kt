package com.example.greenstreem

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal object MovieDownloads {
    class Job(val url: String, val name: String, val folder: MovieFolder, val poster: String?) {
        val transfer = MovieTransfer { android.util.Log.i("MovieTransfer", it) }
    }

    data class Status(val message: String, val title: String, val target: String,
                      val bytes: Long = 0, val total: Long = -1, val busy: Boolean = false) {
        val percent get() = if (total > 0) (bytes * 100 / total).coerceIn(0L, 100L).toInt() else -1
    }

    private val active = AtomicReference<Job?>()
    val current get() = active.get()
    @Volatile var status: Status? = null
        private set

    // Reserve the slot before dispatching work. Movie details and Search use this same entry point.
    fun start(context: Context, url: String, title: String, extension: String?,
              folder: MovieFolder = MovieFolder.current(context), poster: String? = null): Boolean {
        val c = context.applicationContext
        val job = Job(url, MovieTransfer.name(title, extension, url), folder, poster)
        if (!active.compareAndSet(null, job)) {
            toast(c, "A movie is already downloading. See Settings → Downloads.")
            return false
        }
        status = Status("Preparing download", job.name, job.folder.label, busy = true)
        try {
            if (BuildConfig.PLAY_STORE_BUILD || (job.folder as? MovieFolder.Local)?.systemDownload == true) {
                // The Play distribution excludes dataSync services. Older Android public storage
                // also needs DownloadManager, which owns its transfer until it reports completion.
                thread(name = "Movie download") { run(c, job) }
            } else {
                ContextCompat.startForegroundService(c, Intent(c, MovieDownloadService::class.java))
            }
        } catch (_: Exception) {
            finish(c, job, "Couldn’t start download. Try again with GreenStreem open.")
            return false
        }
        toast(c, "Downloading to " + job.folder.label)
        return true
    }

    fun run(c: Context, job: Job) {
        var opened = false
        val result = try {
            val folder = job.folder
            if (folder is MovieFolder.Local && folder.systemDownload) {
                systemDownload(c, folder, job)
            } else {
                folder.write(c, job.name) { output ->
                    opened = true
                    job.transfer.copy(job.url, output) { bytes, total ->
                        status = Status("Downloading", job.name, folder.label, bytes, total, busy = true)
                    }
                }
            }
            val address = folder.addressKey(job.name)
            c.getSharedPreferences("saved_movie_library", 0).edit().putBoolean("saved." + address, true).apply()
            DownloadPosters.save(c, address, job.poster)
            "Movie saved"
        } catch (_: MovieExists) {
            "Movie already saved in this folder"
        } catch (e: Exception) {
            // URLs, provider logins and NAS paths must never appear in diagnostics.
            android.util.Log.w("MovieTransfer", "Stopped after " + (status?.bytes ?: 0) +
                " bytes (" + generateSequence<Throwable>(e) { it.cause }.take(4).joinToString("/") { it.javaClass.simpleName } + ")")
            when {
                job.transfer.cancelled -> "Download stopped"
                generateSequence<Throwable>(e) { it.cause }.any { it is jcifs.smb.SmbException } ->
                    NasStep.WRITE.problem(e).first + " · Check Download to NAS"
                e is MovieTransfer.ResponseFailure -> "Couldn’t get the movie. " + e.detail
                !opened -> "Couldn’t save here. Check the drive, folder and free space."
                status?.bytes == 0L -> "Couldn’t get the movie. Check your connection or try later."
                else -> "Download interrupted. Check the stream and available storage."
            }
        }
        finish(c, job, result)
    }

    fun finish(c: Context, job: Job, message: String) {
        if (current !== job) return
        status = Status(message, job.name, job.folder.label)
        active.compareAndSet(job, null)
        toast(c, message)
    }

    private fun toast(c: Context, message: String) {
        android.os.Handler(c.mainLooper).post { Toast.makeText(c, message, Toast.LENGTH_LONG).show() }
    }

    private fun systemDownload(c: Context, folder: MovieFolder.Local, job: Job) {
        val manager = c.getSystemService(DownloadManager::class.java)
        val running = DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PENDING or DownloadManager.STATUS_PAUSED
        manager.query(DownloadManager.Query().setFilterByStatus(running)).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION))
                        .orEmpty().startsWith("GreenStreem movie download")) error("Busy")
            }
        }
        val request = DownloadManager.Request(Uri.parse(job.url))
            .setTitle(job.name).setDescription("GreenStreem movie download to " + folder.label)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(folder.directory, folder.subfolder + "/" + job.name)
        val id = manager.enqueue(request)
        while (!job.transfer.cancelled) {
            manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
                check(cursor.moveToFirst())
                fun number(column: String) = cursor.getLong(cursor.getColumnIndexOrThrow(column))
                when (number(DownloadManager.COLUMN_STATUS).toInt()) {
                    DownloadManager.STATUS_SUCCESSFUL -> return
                    DownloadManager.STATUS_FAILED -> error("Transfer failed")
                }
                status = Status("Downloading", job.name, folder.label, number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                    number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES), busy = true)
            }
            Thread.sleep(1000)
        }
        manager.remove(id)
        error("Stopped")
    }
}
