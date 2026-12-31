package com.example.greenstreem

import android.app.Instrumentation
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Isolated test files only. Exercise the actual local service, extractor and receiver decoder. */
internal class CastFileChecks(private val i: Instrumentation) {
    private val c = i.targetContext
    private fun <T> ui(block: () -> T): T {
        var result: T? = null
        i.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun until(message: String, ok: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!ok()) {
            check(SystemClock.elapsedRealtime() - start < 20000) { message }
            Thread.sleep(100)
        }
    }

    fun run() {
        check(c.packageName.endsWith(".feedbackcheck"))
        val player = ui { ExoPlayer.Builder(c).build().apply { volume = 0f } }
        val folder = RecordingLocalFolders.available(c).first { !it.removable }.folder
        folder.mkdirs()
        try {
            for ((asset, ext, mime, google) in listOf(
                Case("feedback-vod.mp4","mp4","video/mp4",false),
                Case("feedback-cast.ts","ts","video/mpeg",false),
                Case("feedback-cast.ts","ts","video/mp2t",true)
            )) {
                val file = File.createTempFile("fixture-", ".ts", folder)
                try {
                    i.context.assets.open(asset).use { src -> file.outputStream().use { src.copyTo(it) } }
                    val item = SharedRecordingLibrary.Item("demo","Recording",file.length(),0,Uri.fromFile(file).toString())
                    val relay = CastSupport.Relay("unknown.ts",file.length(),item).inspect(c,!google)
                    check(relay.contentType == mime)
                    CastMediaRelayService.begin(c,relay)
                    until("Recording URL unavailable") { CastMediaRelayService.url(null) != null }
                    val url = checkNotNull(CastMediaRelayService.url(null))
                    check(url.endsWith("video.$ext"))
                    for (method in listOf("HEAD","GET")) {
                        val con = URL(url).openConnection() as HttpURLConnection
                        try {
                            con.requestMethod = method
                            con.setRequestProperty("Range","bytes=20-63")
                            check(con.responseCode == 206 && con.contentType == mime)
                            check(con.getHeaderField("Content-Range") == "bytes 20-63/${file.length()}")
                            check(con.getHeaderField("Content-Length") == "44")
                            check(con.getHeaderField("contentFeatures.dlna.org").contains("DLNA.ORG_OP=01"))
                            val data = con.inputStream.use { it.readBytes() }
                            if (method == "HEAD") check(data.isEmpty()) else check(data.contentEquals(file.readBytes().copyOfRange(20,64)))
                        } finally { con.disconnect() }
                    }
                    val media = CastSupport.Media(url,"File",position=12000,proxied=true,mimeHint=mime)
                    ui { CastMediaRelayService.compatible(c,media) }
                    until("Compatibility stream was not ready for $asset") { CastMediaRelayService.liveUrl(google) != null }
                    val target = checkNotNull(CastMediaRelayService.liveUrl(google))
                    ui {
                        player.setMediaItem(MediaItem.fromUri(target))
                        player.prepare()
                        player.play()
                    }
                    until("No playback for $asset via ${if (google) "HLS" else "TS"}") {
                        ui { player.playerError?.let { throw it }
                            player.isPlaying && player.videoFormat != null && player.audioFormat != null && player.currentPosition > 800 }
                    }
                    ui { player.stop(); player.clearMediaItems() }
                } finally { file.delete() }
            }
        } finally {
            ui { player.release() }
            CastMediaRelayService.stop(c)
        }
    }
    private data class Case(val asset: String, val ext: String, val mime: String, val google: Boolean)
}
