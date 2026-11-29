package com.example.greenstreem

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.util.UUID

/** Captures one selected live channel during a call; the private HTTP endpoint is loopback-only. */
class LivePauseService : Service() {
    companion object {
        @Volatile internal var buffer: LivePauseBuffer?=null; private set
        @Volatile internal var channelUrl: String?=null; private set
        @Volatile internal var pausedAtSeconds: Double?=null
        @Volatile private var endpoint: String?=null
        @Volatile private var bufferUrl: String?=null
        private var pendingHeaders: Map<String,String> = emptyMap()
        private var pendingTitle="Live TV"
        internal fun begin(c: Context,url: String,title: String,headers: Map<String,String>) {
            if(channelUrl==url && buffer!=null)return
            channelUrl=url;pendingTitle=title;pendingHeaders=headers;pausedAtSeconds=null;endpoint=null
            val intent=Intent(c,LivePauseService::class.java).putExtra("url",url)
            if(Build.VERSION.SDK_INT>=26)c.startForegroundService(intent) else c.startService(intent)
        }
        internal fun readyUrl(url: String): String? = if(channelUrl==url && bufferUrl==url && buffer?.ready()==true)endpoint else null
        internal fun problem(url: String): String? = if(bufferUrl==url)buffer?.failure else null
        internal fun stop(c: Context) { channelUrl=null;endpoint=null;pausedAtSeconds=null;c.stopService(Intent(c,LivePauseService::class.java)) }
        internal const val HELP="Pause live TV for up to 30 minutes, then Resume or choose Go Live. Keep this device on and connected. Changing channels or ending your viewing session clears the paused video. Nothing is saved to Recordings or your NAS. Low storage may shorten the pause time. Pause while casting depends on your TV."
        internal fun storageDetails(): String {
            val archive=buffer
            val seconds=archive?.savedSeconds() ?: 0.0
            val bytes=archive?.savedBytes() ?: 0L
            val rate=if(seconds>0)bytes*8.0/seconds/1e6 else 0.0
            return "Temporary storage limit: 2 GB. At least 500 MB is kept free.\n\n"+
                if(archive==null) "No live pause buffer is active." else java.lang.String.format(java.util.Locale.US,"Current channel: %.1f Mbps\nTemporary video: %.0f MB\nRewind stored: %.1f minutes",rate,bytes/1024.0/1024.0,seconds/60)
        }
    }
    private var server: NanoHTTPD?=null
    private var wake: PowerManager.WakeLock?=null
    override fun onBind(intent: Intent?)=null
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(intent?.action=="stop" || channelUrl==null) { stopSelf();return START_NOT_STICKY }
        if(intent?.getStringExtra("url")!=channelUrl)return START_NOT_STICKY
        val manager=getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(NotificationChannel("live_pause","Live pause buffer",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,816,Intent(this,LivePauseService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,817,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n=if(Build.VERSION.SDK_INT>=26)Notification.Builder(this,"live_pause") else Notification.Builder(this)
        startForeground(816,n.setSmallIcon(android.R.drawable.ic_media_pause).setContentTitle("Live pause: $pendingTitle")
            .setContentText("Temporary buffer · up to 30 minutes · tap to return")
            .setContentIntent(open).addAction(android.R.drawable.ic_menu_close_clear_cancel,"Clear buffer",stop).setOngoing(true).build())
        server?.stop();server=null
        buffer?.let { old -> kotlin.concurrent.thread(name="Clear live pause",isDaemon=true) { old.close() } }
        val root=File(cacheDir,"live-pause").apply { mkdirs() }
        // Files left by an Android process kill are temporary, never recordings.
        root.listFiles()?.filter { it.isDirectory && (buffer==null || System.currentTimeMillis()-it.lastModified()>3*60*60*1000L) }
            ?.forEach { it.deleteRecursively() }
        val archive=LivePauseBuffer(channelUrl!!,pendingHeaders,File(root,UUID.randomUUID().toString()))
        buffer=archive
        bufferUrl=channelUrl
        val token=UUID.randomUUID().toString()
        server=object: NanoHTTPD("127.0.0.1",0) {
            override fun serve(s: IHTTPSession): Response {
                if(!s.uri.startsWith("/$token/") || s.method !in listOf(Method.GET,Method.HEAD))return newFixedLengthResponse(Response.Status.NOT_FOUND,"text/plain","")
                val name=s.uri.substringAfterLast('/')
                val response=if(name=="index.m3u8") newFixedLengthResponse(Response.Status.OK,"application/vnd.apple.mpegurl",archive.manifest())
                else archive.openFile(name)?.let { (stream,length) -> newFixedLengthResponse(Response.Status.OK,"application/octet-stream",stream,length) }
                    ?: newFixedLengthResponse(Response.Status.NOT_FOUND,"text/plain","")
                response.addHeader("Cache-Control","no-store");return response
            }
        }.also { CastSupport.limitConnections(it);it.start(NanoHTTPD.SOCKET_READ_TIMEOUT,true);endpoint="http://127.0.0.1:${it.listeningPort}/$token/index.m3u8" }
        if(wake==null)wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"GreenStreem:live-pause").apply { acquire(2*60*60*1000L) }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        server?.stop();server=null;endpoint=null;channelUrl=null;bufferUrl=null;pausedAtSeconds=null
        val old=buffer;buffer=null
        old?.let { kotlin.concurrent.thread(name="Clear live pause",isDaemon=true) { it.close() } }
        wake?.let { if(it.isHeld)it.release() };wake=null
        super.onDestroy()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { stopSelf() }
}
