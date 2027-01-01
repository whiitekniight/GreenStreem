package com.example.greenstreem

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import fi.iki.elonen.NanoHTTPD
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/** Reproduces 500/716, then runs the real controller/service against a strict HTTP renderer. */
internal class CastVodChecks(private val i: Instrumentation) {
    private fun <T> ui(block:()->T):T { var value:T?=null;i.runOnMainSync { value=block() };@Suppress("UNCHECKED_CAST") return value as T }
    private fun waitFor(message:String,check:()->Boolean) {
        val end=SystemClock.uptimeMillis()+30000
        while(SystemClock.uptimeMillis()<end) { if(check())return;Thread.sleep(100) }
        error(message)
    }
    fun run(checkDisplay: Boolean = true) {
        val c=i.targetContext
        check(c.packageName.endsWith(".feedbackcheck"))
        val bytes=i.context.assets.open("feedback-vod.mp4").use { it.readBytes() }
        val headers=mapOf("User-Agent" to "Fixture player","Referer" to "https://fixture.invalid/")
        val seen=CopyOnWriteArrayList<String>()
        val provider=object:NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession):Response {
                if(s.uri=="/unavailable.mp4")return newFixedLengthResponse(Response.Status.FORBIDDEN,"text/plain","")
                if(s.uri.startsWith("/locked")) {
                    if(s.headers["user-agent"]!=headers["User-Agent"] || s.headers["referer"]!=headers["Referer"])
                        return newFixedLengthResponse(Response.Status.FORBIDDEN,"text/plain","")
                    seen.add(s.method.name)
                    if(s.method==Method.HEAD)return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED,"text/plain","")
                    return newFixedLengthResponse(Response.Status.REDIRECT,"text/plain","").apply { addHeader("Location","http://127.0.0.1:$listeningPort/token.mp4") }
                }
                if(!s.uri.endsWith(".mp4"))return newFixedLengthResponse("[]")
                val range=runCatching { RecordingByteRange.parse(s.headers["range"],bytes.size.toLong()) }.getOrElse {
                    return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE,"text/plain","").apply { addHeader("Content-Range","bytes */${bytes.size}") }
                }
                return newFixedLengthResponse(if(s.headers["range"]!=null)Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                    "video/mp4",bytes.inputStream().apply { skip(range.start) },range.length).apply {
                    addHeader("Accept-Ranges","bytes")
                    if(s.headers["range"]!=null)addHeader("Content-Range","bytes ${range.start}-${range.start+range.length-1}/${bytes.size}")
                }
            }
        }
        provider.start(5000,true)
        val player=ui { ExoPlayer.Builder(c).build() }
        val loads=CopyOnWriteArrayList<String>()
        val requireStream = java.util.concurrent.atomic.AtomicBoolean(false)
        val trace=CopyOnWriteArrayList<String>()
        var main:MainActivity?=null
        val renderer=object:NanoHTTPD(0) {
            override fun serve(s:IHTTPSession):Response {
                val action=s.headers["soapaction"].orEmpty().substringAfter('#').trim('"')
                trace.add(action)
                val body=mutableMapOf<String,String>();s.parseBody(body)
                trace.add("body=${body["postData"]?.length}")
                if(action=="SetAVTransportURI") {
                    val doc=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(body["postData"]!!.byteInputStream())
                    val url=doc.getElementsByTagName("CurrentURI").item(0).textContent
                    val metadata=doc.getElementsByTagName("CurrentURIMetaData").item(0).textContent
                    trace.add("uri=$url")
                    val connection=URL(url).openConnection() as HttpURLConnection
                    try {
                        connection.requestMethod="HEAD";connection.setRequestProperty("Connection","close");connection.readTimeout=5000
                        trace.add("source=${connection.responseCode}/${connection.contentLengthLong}")
                        val acceptable = if (requireStream.get()) {
                            url.endsWith("/stream.ts") && connection.contentType == "video/mpeg" &&
                                "DLNA.ORG_OP=01" !in metadata && " size=" !in metadata
                        } else {
                            "DLNA.ORG_OP=01" in metadata && "size=\"${bytes.size}\"" in metadata &&
                                "duration=\"0:03:00.000\"" in metadata && connection.contentLengthLong == bytes.size.toLong() &&
                                connection.contentType == "video/mp4" && connection.getHeaderField("Accept-Ranges") == "bytes"
                        }
                        if(connection.responseCode!=200 || !acceptable)
                            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR,"text/xml","<Envelope><Body><errorCode>716</errorCode></Body></Envelope>")
                    } finally { connection.disconnect() }
                    main?.let { sender ->
                        check(ui { (MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }.get(sender) as ExoPlayer).playbackState==androidx.media3.common.Player.STATE_IDLE }) { "Sender kept its provider connection during handoff" }
                    }
                    loads.add(url)
                }
                if(action=="Play")ui { player.setMediaItem(MediaItem.fromUri(loads.last()));player.prepare();player.play() }
                if(action=="Pause")ui { player.pause() }
                if(action=="Stop")ui { player.stop() }
                if(action=="Seek") {
                    val doc=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(body["postData"]!!.byteInputStream())
                    val parts=doc.getElementsByTagName("Target").item(0).textContent.split(':').map { it.toLong() }
                    val target=(parts[0]*3600+parts[1]*60+parts[2])*1000
                    check(ui { player.isPlaying }) { "Seek before PLAYING" }
                    ui { player.seekTo(target) }
                }
                val value=when(action) {
                    "GetTransportInfo" -> "<CurrentTransportState>${if(ui { player.isPlaying }) "PLAYING" else "STOPPED"}</CurrentTransportState>"
                    "GetPositionInfo" -> {
                        val pos=ui { player.currentPosition }
                        val time=String.format(java.util.Locale.US,"00:%02d:%02d.%03d",pos/60000,(pos/1000)%60,pos%1000)
                        "<TrackURI>${loads.last()}</TrackURI><RelTime>$time</RelTime>"
                    }
                    else -> ""
                }
                return newFixedLengthResponse(Response.Status.OK,"text/xml","<Envelope><Body>$value</Body></Envelope>")
            }
        }
        renderer.start(5000,true)
        val device=DlnaCasting.Device("Strict OLED fixture","http://${CastSupport.localAddress()}:${renderer.listeningPort}/control","urn:schemas-upnp-org:service:AVTransport:1")
        val media=CastSupport.Media("http://127.0.0.1:${provider.listeningPort}/locked.mp4","Protected movie",position=30000,headers=headers,durationMs=180000)
        var controller:TvCastingController?=null
        try {
            val failure=runCatching { DlnaCasting.load(device,media) }.exceptionOrNull()
            check(failure is DlnaCasting.TransportError && failure.upnpCode=="716") { "Direct movie did not reproduce 716: $failure; renderer=$trace" }
            c.getSharedPreferences("iptv_prefs",0).edit().clear().putBoolean("pro_unlocked",true).putBoolean("updater_auto_check",false)
                .putBoolean("has_playlist",true).putBoolean("playlist_enabled",true).putString("playlist_type","xtream")
                .putString("server_url","http://127.0.0.1:${provider.listeningPort}").putString("username","fixture").putString("password","fixture").commit()
            main=i.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("play_url","http://127.0.0.1:${provider.listeningPort}/local.mp4").putExtra("media_title","Local fixture").putExtra("resume_key","movie_fixture")) as MainActivity
            val activity=main
            if (checkDisplay) verifyDisplayDuringPlayback(activity)
            else waitFor("Initial local playback did not start") {
                ui { activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).player?.isPlaying == true }
            }
            controller=ui { MainActivity::class.java.getDeclaredMethod("getTvCasting").apply { isAccessible=true }.invoke(activity) as TvCastingController }
            val cast=controller
            fun command(action: String, delta: Long=0L) = ui {
                TvCastingController::class.java.getDeclaredMethod("command",String::class.java,Long::class.javaPrimitiveType)
                    .apply { isAccessible=true }.invoke(cast,action,delta)
            }
            ui {
                activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).player=player
                TvCastingController::class.java.getDeclaredMethod("loadDlna",DlnaCasting.Device::class.java,CastSupport.Media::class.java,kotlin.jvm.functions.Function0::class.java)
                    .apply { isAccessible=true }.invoke(cast,device,media,{})
            }
            waitFor("Relayed movie did not reach PLAYING") { ui { cast.isCasting && player.isPlaying && player.currentPosition>=30000 } }
            check("HEAD" !in seen && seen.count { it == "GET" } >= 2) {
                "Receiver HEAD must use metadata from the authorized probe without reopening the provider"
            }
            val first=loads.last();check(first!=media.url && first.contains("/movie.mp4"))
            command("seek",30000)
            waitFor("Relayed movie could not seek") { ui { player.isPlaying && player.currentPosition>=60000 } }
            val next=media.copy(url=media.url.replace("locked.mp4","locked-2.mp4"),title="Second movie",position=1200)
            ui { check(cast.replaceMedia(next)) }
            waitFor("Changing movies did not replace capability URL") { loads.size>=2 && loads.last()!=first && ui { player.isPlaying } }
            waitFor("Second movie stalled at startup") { ui { player.isPlaying && player.currentPosition in 2600L..10000L } }
            check(trace.count { it=="Seek" }==2 && "Pause" !in trace) { "Unexpected transport command for a fresh start" }
            val stale=URL(first).openConnection() as HttpURLConnection
            try { check(stale.responseCode==404) { "Old movie URL was not revoked" } } finally { stale.disconnect() }
            requireStream.set(true)
            ui { check(cast.replaceMedia(media.copy(position=0))) }
            waitFor("No automatic retry after TV rejected the original container") {
                loads.last().endsWith("/stream.ts") && ui { cast.isCasting && player.isPlaying && player.currentPosition >= 1200 }
            }
            check(trace.count { it=="Seek" }==2) { "A compatibility stream received an invalid seek" }
            // The GreenStreem recorder serves authenticated, extensionless URLs.
            // Exercise a second protected handoff with a misleading recording name.
            val movieStream = loads.last()
            val remote = CastSupport.Relay("recording.ts", bytes.size.toLong(),
                remoteUrl=media.url.replace("locked.mp4","locked/recording/content"), headers=headers)
            val started=java.util.concurrent.atomic.AtomicBoolean()
            ui { check(cast.replaceMedia(CastSupport.Media("", "Server recording", relay=remote)) { started.set(true) }) }
            waitFor("No retry after rejected server recording") {
                started.get() && loads.last() != movieStream && loads.last().endsWith("/stream.ts") &&
                    ui { cast.isCasting && player.isPlaying && player.currentPosition > 500 }
            }
            check(trace.any { it.endsWith("/video.mp4") }) { "Incorrect container advertised for the recording" }
            command("pause")
            waitFor("Pause command did not reach TV") { "Pause" in trace && ui { !player.playWhenReady } }
            Thread.sleep(900)
            check(ui { !player.playWhenReady }) { "Remote playback resumed without a command" }
            requireStream.set(false)
            command("stop")
            waitFor("Stop did not clear casting") { ui { !cast.isCasting } }
            ui {
                TvCastingController::class.java.getDeclaredMethod("loadDlna",DlnaCasting.Device::class.java,CastSupport.Media::class.java,kotlin.jvm.functions.Function0::class.java)
                    .apply { isAccessible=true }.invoke(cast,device,media.copy(url="http://127.0.0.1:${provider.listeningPort}/unavailable.mp4"),{})
            }
            waitFor("Failed cast did not restore local playback") {
                ui {
                    val job=TvCastingController::class.java.getDeclaredField("mediaLoadJob").apply { isAccessible=true }.get(cast) as? kotlinx.coroutines.Job
                    val local=MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }.get(activity) as ExoPlayer
                    job?.isCompleted==true && !cast.isCasting && local.isPlaying
                }
            }
            android.util.Log.i("CastVodChecks","PASS protected movie, compatibility retry, fresh start, pause, seek, switch, revocation, stop")
        } finally {
            ui { controller?.close();main?.finish();player.release() }
            CastMediaRelayService.stop(c);renderer.stop();provider.stop()
        }
    }

    private fun verifyDisplayDuringPlayback(activity: MainActivity) {
        val prefs = activity.getSharedPreferences("iptv_prefs", 0)
        val view = activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView)
        val aspect = activity.findViewById<android.view.View>(R.id.btnMovieAspect)
        waitFor("No local movie playback") { ui { activity.hasWindowFocus() && view.player?.isPlaying == true } }
        val previous = ui { view.resizeMode }
        val bar = activity.findViewById<android.view.View>(R.id.movieControlsBar)
        val buttons = activity.findViewById<PlaybackControlsLayout>(R.id.movieControlsButtons)
        for (confirm in listOf(false, true)) {
            ui {
                MainActivity::class.java.getDeclaredMethod("showPlaybackExtras").apply { isAccessible=true }.invoke(activity)
            }
            i.waitForIdleSync()
            if (!confirm) {
                i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
                waitFor("Pause did not work") { ui { view.player?.playWhenReady == false && bar.isShown } }
                Thread.sleep(300)
                val shot = i.uiAutomation.takeScreenshot()
                if (shot != null) {
                    java.io.File(activity.cacheDir,"paused.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    shot.recycle()
                }
                if (ui { buttons.tvStrip }) {
                    check(ui { bar.height <= activity.window.decorView.height / 5 }) { "Large pause panel" }
                    val actions = ui { (0 until buttons.childCount).map { buttons.getChildAt(it) }.filter { it.isShown } }
                    check(ui { actions.size == 8 && actions.all { it.top == actions.first().top } }) { "Expected eight buttons on one row" }
                }
                i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
                waitFor("Could not resume") { ui { view.player?.isPlaying == true } }
                check(ui { !bar.isShown }) { "Resume should return to the picture" }
                i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MENU)
                waitFor("Menu did not return to Pause") { ui { activity.findViewById<android.view.View>(R.id.btnMoviePlayPause).hasFocus() } }
            }
            if (ui { buttons.tvStrip }) repeat(4) { i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT) }
            else ui { aspect.requestFocus() }
            check(ui { aspect.isShown && aspect.hasFocus() }) { "Cannot reach Display from Pause" }
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor("Display did not open") { ui { !activity.hasWindowFocus() } }
            check(ui { !buttons.tvStrip || !bar.isShown }) { "Controls must be hidden during preview" }
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            waitFor("Zoom did not preview") { ui { view.resizeMode == androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM } }
            check(prefs.getString("player_display_mode_id", "full") == "full")
            if (!confirm) {
                Thread.sleep(350)
                val shot = i.uiAutomation.takeScreenshot()
                if (shot != null) {
                    java.io.File(activity.cacheDir,"movie-display.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    shot.recycle()
                }
            }
            i.sendKeyDownUpSync(if (confirm) android.view.KeyEvent.KEYCODE_DPAD_CENTER else android.view.KeyEvent.KEYCODE_BACK)
            waitFor("Could not close Display") { ui { activity.hasWindowFocus() } }
            if (confirm) check(prefs.getString("player_display_mode_id", "") == "zoom")
            else check(ui { view.resizeMode == previous })
        }
    }
}
