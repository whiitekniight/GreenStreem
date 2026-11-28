package com.example.greenstreem

import android.app.Instrumentation
import android.os.SystemClock
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Real TS extraction/codec test across expired redirect URLs and EOF. */
internal class CastRecoveryChecks(private val i: Instrumentation) {
    fun run() {
        check(i.targetContext.packageName.endsWith(".feedbackcheck"))
        val data=i.context.assets.open("feedback-cast.ts").use { it.readBytes() }.let { it.copyOf(minOf(it.size,188*1000)) }
        val opens=AtomicInteger()
        val server=object: NanoHTTPD("127.0.0.1",0) {
            override fun serve(s: IHTTPSession): Response {
                if(s.uri=="/original.ts") {
                    val token=opens.incrementAndGet()
                    return newFixedLengthResponse(Response.Status.REDIRECT,"text/plain","").apply { addHeader("Location","http://127.0.0.1:$listeningPort/token-$token.ts") }
                }
                return newFixedLengthResponse(Response.Status.OK,"video/mp2t",data.inputStream(),data.size.toLong())
            }
        }
        server.start(5000,true)
        val folder=File(i.targetContext.cacheDir,"cast-recovery-fixture")
        val stream=CastLiveStream(CastSupport.Media("http://127.0.0.1:${server.listeningPort}/original.ts","Recovery fixture",live=true),folder)
        try {
            val until=SystemClock.elapsedRealtime()+45000
            fun recovered(playlist: String)=playlist.contains("#EXT-X-DISCONTINUITY\n") || (playlist.lineSequence().firstOrNull { it.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:") }?.substringAfter(':')?.toIntOrNull() ?: 0)>0
            while(SystemClock.elapsedRealtime()<until && !(opens.get()>=3 && recovered(stream.playlist()))) {
                check(stream.failure==null) { stream.failure.orEmpty() };Thread.sleep(100)
            }
            check(opens.get()>=3) { "Original URL was not reopened to renew redirect tokens: "+(CastLiveStream::class.java.getDeclaredField("worker").apply { isAccessible=true }.get(stream) as Thread).stackTrace.joinToString("\n") }
            val playlist=stream.playlist()
            check(recovered(playlist)) { "Reconnect did not publish playable segments: $playlist" }
            val sequence=playlist.lineSequence().first { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") }.substringAfter(':').toInt()
            check(playlist.lineSequence().filter { it.endsWith(".ts") }.map { it.removeSuffix(".ts").toInt() }.maxOrNull()!!>=3) { "Relay sequence reset across reconnects" }
            check(stream.segment(sequence)?.isNotEmpty()==true)
            check(stream.failure==null)
            android.util.Log.i("CastRecoveryChecks","PASS renewed redirect URLs, preserved segments and forward sequence after repeated source disconnects")
        } finally { stream.close();server.stop() }
    }
}
