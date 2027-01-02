package com.example.greenstreem

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlin.concurrent.thread

/** A download belongs to the app, even after the user leaves the movie screen. */
class MovieDownloadService : Service() {
    private var running: MovieDownloads.Job? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val job = MovieDownloads.current
        if (job == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (running === job) return START_NOT_STICKY
        running = job
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
                NotificationChannel("movies", "Movie downloads", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, DownloadSettingsActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startForeground(807, NotificationCompat.Builder(this, "movies")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Downloading " + job.name)
                .setContentText(job.folder.label).setContentIntent(open).setOngoing(true).build())
            thread(name = "Movie download") {
                val wake = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GreenStreem:movie")
                try {
                    wake.acquire(6 * 60 * 60 * 1000L)
                    MovieDownloads.run(applicationContext, job)
                } finally {
                    if (wake.isHeld) wake.release()
                    stopSelf(startId)
                }
            }
        } catch (_: Exception) {
            MovieDownloads.finish(this, job, "Couldn’t start download")
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        running?.transfer?.cancel()
        stopSelf(startId)
    }

    override fun onDestroy() {
        running?.takeIf { it === MovieDownloads.current }?.transfer?.cancel()
        super.onDestroy()
    }
}
