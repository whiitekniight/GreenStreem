package com.example.greenstreem

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import fi.iki.elonen.NanoHTTPD
import java.util.UUID

/** A temporary capability URL for one user-selected recording, never a public folder listing. */
class CastMediaRelayService: Service() {
    companion object {
        @Volatile internal var source: CastSupport.Relay?=null
        @Volatile private var vodSource: CastVodRelay?=null
        @Volatile private var vodKey=""
        @Volatile private var recordingKey=""
        @Volatile private var liveSource: CastSupport.Media?=null
        @Volatile private var live: CastLiveStream?=null
        @Volatile private var liveKey=""
        @Volatile private var port=0
        @Volatile private var key=""
        internal fun begin(c: Context,relay: CastSupport.Relay) {
            require(relay.size>0) { "This recording is empty" }
            vodSource=null; liveSource=null; source=relay; key=UUID.randomUUID().toString()+UUID.randomUUID().toString()
            val intent=Intent(c,CastMediaRelayService::class.java)
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(intent) else c.startService(intent)
        }
        internal fun beginLive(c: Context,media: CastSupport.Media) {
            vodSource=null; source=null;liveSource=media;key=UUID.randomUUID().toString()+UUID.randomUUID().toString()
            val intent=Intent(c,CastMediaRelayService::class.java)
            if(Build.VERSION.SDK_INT>=26)c.startForegroundService(intent) else c.startService(intent)
        }
        internal suspend fun releaseMovieConnection() { vodSource?.closeAndAwait() }
        internal fun beginVod(c: Context,relay: CastVodRelay) {
            source=null;liveSource=null;vodSource=relay;key=UUID.randomUUID().toString()+UUID.randomUUID().toString()
            val intent=Intent(c,CastMediaRelayService::class.java)
            if(Build.VERSION.SDK_INT>=26)c.startForegroundService(intent) else c.startService(intent)
        }
        private fun address(renderer: String?) = renderer?.let(CastSupport::addressForRenderer) ?: CastSupport.localAddress()
        internal fun vodUrl(renderer: String?): String? {
            if(port==0 || vodKey!=key || vodSource==null)return null
            val extension=CastFileFormat.extension(vodSource?.info?.mime ?: return null)
            return "http://${address(renderer)}:$port/$key/movie.$extension"
        }
        /** Only a file this service is already serving may feed the conversion path. */
        internal fun compatible(c: Context, file: CastSupport.Media) {
            val path = java.net.URI(file.url).path
            check(!file.live && file.proxied && key.isNotBlank() && path.startsWith("/$key/") &&
                (path.endsWith(".ts") || path.endsWith(".mkv") || path.endsWith(".mp4")))
            val local = file.copy(url = "http://127.0.0.1:$port$path", headers = emptyMap(), relay = null)
            val previous = live
            liveSource = local
            live = CastLiveStream(local, java.io.File(c.cacheDir, "cast-file-${UUID.randomUUID()}"))
            liveKey = key
            previous?.let { kotlin.concurrent.thread(name="Cast cleanup",isDaemon=true) { it.close() } }
        }
        internal fun liveUrl(hls: Boolean, renderer: String? = null): String? {
            if(port==0 || liveKey!=key)return null
            live?.failure?.let { error(it) }
            if(live?.ready()!=true)return null
            return "http://${address(renderer)}:$port/$key/"+if(hls) "index.m3u8" else "stream.ts"
        }
        internal fun url(renderer: String?): String? {
            val media = source ?: return null
            if (port == 0 || key.isBlank() || recordingKey != key) return null
            return "http://${address(renderer)}:$port/$key/video.${CastFileFormat.extension(media.contentType)}"
        }
        internal fun liveProblem(): String? {
            val engine=live ?: return if(liveSource==null) "Casting stopped. Tap Cast to reconnect." else null
            return engine.failure ?: if(android.os.SystemClock.elapsedRealtime()-engine.lastProgressMs>60_000)
                "The TV stream is unavailable. Tap Cast to reconnect, or keep watching on this device." else null
        }
        fun stop(c: Context) { c.stopService(Intent(c,CastMediaRelayService::class.java)) }
    }
    private var server: NanoHTTPD?=null
    private var wake: PowerManager.WakeLock?=null
    @Volatile private var activeVod: CastVodRelay?=null
    override fun onBind(intent: Intent?)=null
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(intent?.action=="stop" || (source==null && liveSource==null && vodSource==null)) { stopSelf(); return START_NOT_STICKY }
        val manager=getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(NotificationChannel("cast_relay","Casting video",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,9,Intent(this,CastMediaRelayService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n=if(Build.VERSION.SDK_INT>=26) Notification.Builder(this,"cast_relay") else Notification.Builder(this)
        startForeground(805,n.setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("Casting ${liveSource?.title ?: source?.name ?: "movie"}")
            .setContentText("Keep this device connected to Wi-Fi")
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,"Stop casting",stop).setOngoing(true).build())
        val oldVod=activeVod;activeVod=vodSource
        if(oldVod!==activeVod)oldVod?.close()
        vodKey=if(activeVod!=null)key else ""
        val previous=live;live=null
        previous?.let { kotlin.concurrent.thread(name="Cast relay cleanup",isDaemon=true) { it.close() } }
        liveSource?.let { live=CastLiveStream(it,java.io.File(cacheDir,"cast-live-${UUID.randomUUID()}"));liveKey=key }
        recordingKey = if (source != null) key else ""
        if(server!=null) return START_NOT_STICKY
        try {
            server=object: NanoHTTPD(0) {
                override fun serve(s: IHTTPSession): Response {
                    fun reply(status: Response.Status,text: String)=newFixedLengthResponse(status,"text/plain",text)
                    if(!runCatching { CastSupport.isLan(java.net.InetAddress.getByName(s.remoteIpAddress)) }.getOrDefault(false)) return reply(Response.Status.FORBIDDEN,"")
                    val movie=activeVod
                    if(movie!=null && key.isNotBlank() && vodKey==key && s.uri=="/$key/movie.${CastFileFormat.extension(movie.info.mime)}") {
                        if(s.method==Method.OPTIONS)return reply(Response.Status.OK,"").apply {
                            addHeader("Access-Control-Allow-Origin","*");addHeader("Access-Control-Allow-Methods","GET, HEAD, OPTIONS")
                            addHeader("Access-Control-Allow-Headers","Range");addHeader("Access-Control-Allow-Private-Network","true")
                        }
                        if(s.method !in listOf(Method.GET,Method.HEAD))return reply(Response.Status.METHOD_NOT_ALLOWED,"")
                        return runCatching { movie.serve(s.method==Method.HEAD,s.headers["range"]) }.getOrElse {
                            reply(Response.Status.SERVICE_UNAVAILABLE,"Movie source unavailable")
                        }.apply {
                            addHeader("Access-Control-Allow-Origin","*");addHeader("Access-Control-Allow-Private-Network","true")
                            addHeader("Access-Control-Expose-Headers","Content-Range, Accept-Ranges, Content-Length")
                            addHeader("Cache-Control","no-store")
                        }
                    }
                    if(liveSource!=null && liveKey==key && key.isNotBlank() && s.uri.startsWith("/$key/") && !s.uri.startsWith("/$key/video.")) {
                        val engine=live ?: return reply(Response.Status.SERVICE_UNAVAILABLE,"")
                        if(s.method==Method.OPTIONS)return reply(Response.Status.OK,"").apply {
                            addHeader("Access-Control-Allow-Origin","*");addHeader("Access-Control-Allow-Methods","GET, HEAD, OPTIONS")
                            addHeader("Access-Control-Allow-Headers","Range");addHeader("Access-Control-Allow-Private-Network","true")
                        }
                        if(s.method !in listOf(Method.GET,Method.HEAD))return reply(Response.Status.METHOD_NOT_ALLOWED,"")
                        val name=s.uri.substringAfterLast('/')
                        val response=when {
                            name=="index.m3u8" -> newFixedLengthResponse(Response.Status.OK,"application/vnd.apple.mpegurl",engine.playlist())
                            name=="stream.ts" -> CastHttpResponse.live(engine.continuous())
                            name.matches(Regex("[0-9]+\\.ts")) -> engine.segment(name.removeSuffix(".ts").toIntOrNull() ?: -1,s.method==Method.GET)?.let { newFixedLengthResponse(Response.Status.OK,"video/mp2t",it.inputStream(),it.size.toLong()) } ?: reply(Response.Status.NOT_FOUND,"")
                            else -> reply(Response.Status.NOT_FOUND,"")
                        }
                        response.addHeader("Access-Control-Allow-Origin","*");response.addHeader("Access-Control-Allow-Private-Network","true")
                        response.addHeader("Cache-Control","no-store");response.addHeader("transferMode.dlna.org","Streaming")
                        response.addHeader("contentFeatures.dlna.org","DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000")
                        return response
                    }
                    val media=source ?: return reply(Response.Status.NOT_FOUND,"")
                    if(key.isBlank() || recordingKey != key || s.uri!="/$key/video.${CastFileFormat.extension(media.contentType)}") return reply(Response.Status.NOT_FOUND,"")
                    if(s.method==Method.OPTIONS) return reply(Response.Status.OK,"").apply {
                        addHeader("Access-Control-Allow-Origin","*"); addHeader("Access-Control-Allow-Methods","GET, HEAD, OPTIONS"); addHeader("Access-Control-Allow-Headers","Range")
                        addHeader("Access-Control-Allow-Private-Network","true")
                    }
                    if(s.method !in listOf(Method.GET,Method.HEAD)) return reply(Response.Status.METHOD_NOT_ALLOWED,"")
                    val range=runCatching { RecordingByteRange.parse(s.headers["range"],media.size) }.getOrElse {
                        return reply(Response.Status.RANGE_NOT_SATISFIABLE,"").apply { addHeader("Content-Range","bytes */${media.size}") }
                    }
                    return try {
                        newFixedLengthResponse(if(s.headers.containsKey("range")) Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                            media.contentType, if(s.method==Method.HEAD) byteArrayOf().inputStream()
                            else media.open(this@CastMediaRelayService,range.start),range.length).apply {
                            addHeader("transferMode.dlna.org","Streaming")
                            addHeader("contentFeatures.dlna.org",CastFileFormat.features(true))
                            addHeader("Access-Control-Allow-Private-Network","true")
                            addHeader("Accept-Ranges","bytes"); addHeader("Access-Control-Allow-Origin","*")
                            addHeader("Access-Control-Expose-Headers","Content-Range, Accept-Ranges, Content-Length")
                            addHeader("Cache-Control","no-store")
                            if(s.headers.containsKey("range")) addHeader("Content-Range","bytes ${range.start}-${range.start+range.length-1}/${media.size}")
                        }
                    } catch(e: Exception) { reply(Response.Status.SERVICE_UNAVAILABLE,"Recording storage unavailable") }
                }
            }.also { CastSupport.limitConnections(it); it.start(NanoHTTPD.SOCKET_READ_TIMEOUT,false); port=it.listeningPort }
            wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"GreenStreem:cast-recording").apply { acquire() }
        } catch(e: Exception) { stopSelf() }
        return START_NOT_STICKY
    }
    override fun onDestroy() { activeVod?.close();activeVod=null;vodSource=null;vodKey="";server?.stop(); server=null;val previous=live;live=null;previous?.let { kotlin.concurrent.thread(name="Cast relay cleanup",isDaemon=true) { it.close() } };liveSource=null; port=0; key=""; source=null; wake?.let { if(it.isHeld) it.release() }; wake=null; super.onDestroy() }
}
