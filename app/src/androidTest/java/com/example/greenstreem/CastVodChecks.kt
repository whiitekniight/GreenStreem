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
    fun run() {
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
                    trace.add("uri=$url")
                    val connection=URL(url).openConnection() as HttpURLConnection
                    try {
                        connection.requestMethod="HEAD";connection.setRequestProperty("Connection","close");connection.readTimeout=5000
                        trace.add("source=${connection.responseCode}/${connection.contentLengthLong}")
                        if(connection.responseCode!=200 || connection.contentLengthLong!=bytes.size.toLong())
                            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR,"text/xml","<Envelope><Body><errorCode>716</errorCode></Body></Envelope>")
                    } finally { connection.disconnect() }
                    main?.let { sender ->
                        check(ui { (MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }.get(sender) as ExoPlayer).playbackState==androidx.media3.common.Player.STATE_IDLE }) { "Sender kept its provider connection during handoff" }
                    }
                    loads.add(url)
                }
                if(action=="Play")ui { player.setMediaItem(MediaItem.fromUri(loads.last()));player.prepare();player.play() }
                if(action=="Stop")ui { player.stop() }
                if(action=="Seek") {
                    val doc=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(body["postData"]!!.byteInputStream())
                    val parts=doc.getElementsByTagName("Target").item(0).textContent.split(':').map { it.toLong() }
                    ui { player.seekTo((parts[0]*3600+parts[1]*60+parts[2])*1000) }
                }
                val value=if(action=="GetTransportInfo") "<CurrentTransportState>${if(ui { player.isPlaying }) "PLAYING" else "STOPPED"}</CurrentTransportState>" else ""
                return newFixedLengthResponse(Response.Status.OK,"text/xml","<Envelope><Body>$value</Body></Envelope>")
            }
        }
        renderer.start(5000,true)
        val device=DlnaCasting.Device("Strict OLED fixture","http://${CastSupport.localAddress()}:${renderer.listeningPort}/control","urn:schemas-upnp-org:service:AVTransport:1")
        val media=CastSupport.Media("http://127.0.0.1:${provider.listeningPort}/locked.mp4","Protected movie",position=30000,headers=headers)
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
            controller=ui { MainActivity::class.java.getDeclaredMethod("getTvCasting").apply { isAccessible=true }.invoke(activity) as TvCastingController }
            val cast=controller
            ui {
                activity.findViewById<androidx.media3.ui.PlayerView>(R.id.playerView).player=player
                TvCastingController::class.java.getDeclaredMethod("loadDlna",DlnaCasting.Device::class.java,CastSupport.Media::class.java,kotlin.jvm.functions.Function0::class.java)
                    .apply { isAccessible=true }.invoke(cast,device,media,{})
            }
            waitFor("Relayed movie did not reach PLAYING") { ui { cast.isCasting && player.isPlaying && player.currentPosition>=30000 } }
            check(seen.contains("HEAD") && seen.contains("GET")) { "Provider headers/HEAD fallback were not exercised" }
            val first=loads.last();check(first!=media.url && first.contains("/movie.mp4"))
            ui { player.seekTo(60000) }
            waitFor("Relayed movie could not seek") { ui { player.isPlaying && player.currentPosition>=60000 } }
            val next=media.copy(url=media.url.replace("locked.mp4","locked-2.mp4"),title="Second movie")
            ui { check(cast.replaceMedia(next)) }
            waitFor("Changing movies did not replace capability URL") { loads.size>=2 && loads.last()!=first && ui { player.isPlaying } }
            val stale=URL(first).openConnection() as HttpURLConnection
            try { check(stale.responseCode==404) { "Old movie URL was not revoked" } } finally { stale.disconnect() }
            ui { TvCastingController::class.java.getDeclaredMethod("command",String::class.java,Long::class.javaPrimitiveType).apply { isAccessible=true }.invoke(cast,"stop",0L) }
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
            android.util.Log.i("CastVodChecks","PASS direct 500/716 reproduced; protected redirect movie relayed, decoded, sought and replaced; stale URL revoked and stop cleared session")
        } finally {
            ui { controller?.close();main?.finish();player.release() }
            CastMediaRelayService.stop(c);renderer.stop();provider.stop()
        }
    }
}
