package com.example.greenstreem

import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

class CastVodRelayTest {
    @Test fun shutdownRevokesImmediatelyAndCancelsNetworkWorkOffTheCallerThread() = kotlinx.coroutines.runBlocking {
        val relay = CastVodRelay(CastSupport.Media("https://fixture.invalid/file.mkv", "Test"))
        val caller = Thread.currentThread()
        val cancelled = java.util.concurrent.CopyOnWriteArrayList<Thread>()
        // A TLS close may write bytes. Observe exactly which thread would cancel the socket.
        val call = java.lang.reflect.Proxy.newProxyInstance(okhttp3.Call::class.java.classLoader,
            arrayOf(okhttp3.Call::class.java)) { instance, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.firstOrNull()
                "cancel" -> { cancelled.add(Thread.currentThread()); null }
                else -> error(method.name)
            }
        } as okhttp3.Call
        @Suppress("UNCHECKED_CAST")
        val pending = CastVodRelay::class.java.getDeclaredField("calls")
            .apply { isAccessible = true }.get(relay) as MutableSet<okhttp3.Call>
        pending.add(call)
        relay.close()
        assertTrue(runCatching { relay.serve(true, null) }.exceptionOrNull() is java.io.IOException)
        relay.closeAndAwait()
        assertTrue(pending.isEmpty())
        assertNotSame(caller, cancelled.single())
    }

    @Test fun interruptedTvRequestsContinueAtExactOffsetOrFailClosed() {
        val data=ByteArray(8192) { (it%251).toByte() }
        val requests=java.util.concurrent.CopyOnWriteArrayList<String>()
        val mode=java.util.concurrent.atomic.AtomicReference("valid")
        val origin=object : NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession):Response {
                val range=s.headers["range"]
                val part=RecordingByteRange.parse(range,data.size.toLong())
                requests.add(range ?: "full")
                val retry=requests.size>1
                val ignore=retry && mode.get()=="ignore"
                val start=if(ignore) 0L else part.start
                val size=if(ignore) data.size.toLong() else part.length
                val cut=if((!retry || mode.get()=="twice") && size>1024) 1193 else size.toInt()
                return newFixedLengthResponse(if(range==null || ignore) Response.Status.OK else Response.Status.PARTIAL_CONTENT,
                    "video/mp4",data.inputStream(start.toInt(),cut),size).apply {
                    addHeader("Connection","close")
                    addHeader("ETag",if(retry && mode.get()=="changed") "\"two\"" else "\"one\"")
                    if(range!=null && !ignore) addHeader("Content-Range","bytes $start-${start+size-1}/${data.size}")
                }
            }
        }
        origin.start(5000,true)
        val relay=CastVodRelay(CastSupport.Media("http://127.0.0.1:${origin.listeningPort}/movie.mp4","Test"))
        try {
            relay.probe()
            fun fetch(range:String?)=relay.serve(false,range).data.use { it.readBytes() }
            requests.clear()
            assertArrayEquals(data,fetch(null))
            assertEquals(listOf("full","bytes=1193-8191"),requests.toList())
            requests.clear()
            assertArrayEquals(data.copyOfRange(400,4501),fetch("bytes=400-4500"))
            assertEquals(listOf("bytes=400-4500","bytes=1593-4500"),requests.toList())
            for (failure in listOf("ignore","changed","twice")) {
                mode.set(failure)
                requests.clear()
                assertTrue(runCatching { fetch(null) }.exceptionOrNull() is java.io.IOException)
                assertEquals(2,requests.size)
            }
        } finally { relay.close();origin.stop() }
    }

    @Test fun protectedRedirectedMovieSupportsHeadSeekSuffixAndErrors() {
        val bytes=ByteArray(4096) { it.toByte() }
        val redirects=AtomicInteger()
        val origin=object:NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession):Response {
                if(s.headers["user-agent"]!="fixture-player" || s.headers["referer"]!="https://provider.example/")
                    return newFixedLengthResponse(Response.Status.FORBIDDEN,"text/plain","")
                if(s.method==Method.HEAD)return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED,"text/plain","")
                if(s.uri=="/movie")return newFixedLengthResponse(Response.Status.REDIRECT,"text/plain","").apply {
                    addHeader("Location","http://127.0.0.1:$listeningPort/token-${redirects.incrementAndGet()}.mp4")
                }
                val r=runCatching { RecordingByteRange.parse(s.headers["range"],bytes.size.toLong()) }.getOrElse {
                    return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE,"text/plain","").apply { addHeader("Content-Range","bytes */${bytes.size}") }
                }
                return newFixedLengthResponse(if(s.headers["range"]!=null)Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                    "video/mp4",bytes.copyOfRange(r.start.toInt(),(r.start+r.length).toInt()).inputStream(),r.length).apply {
                    addHeader("Accept-Ranges","bytes")
                    if(s.headers["range"]!=null)addHeader("Content-Range","bytes ${r.start}-${r.start+r.length-1}/${bytes.size}")
                }
            }
        }
        origin.start(5000,true)
        val relay=CastVodRelay(CastSupport.Media("http://127.0.0.1:${origin.listeningPort}/movie","Test movie",
            headers=mapOf("User-Agent" to "fixture-player","Referer" to "https://provider.example/")))
        val proxy=object:NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession)=relay.serve(s.method==Method.HEAD,s.headers["range"])
        }
        try {
            assertEquals(CastVodRelay.Info("video/mp4",4096,true),relay.probe())
            proxy.start(5000,true)
            fun fetch(method:String,range:String?=null,check:(HttpURLConnection)->Unit) {
                val c=URL("http://127.0.0.1:${proxy.listeningPort}/movie.mp4").openConnection() as HttpURLConnection
                try { c.requestMethod=method;c.readTimeout=3000;range?.let { c.setRequestProperty("Range",it) };check(c) } finally { c.disconnect() }
            }
            fetch("HEAD") { assertEquals(200,it.responseCode);assertEquals("4096",it.getHeaderField("Content-Length"));assertEquals(-1,it.inputStream.read()) }
            fetch("GET","bytes=123-456") {
                assertEquals(206,it.responseCode);assertEquals("bytes 123-456/4096",it.getHeaderField("Content-Range"))
                assertEquals("334",it.getHeaderField("Content-Length"));assertArrayEquals(bytes.copyOfRange(123,457),it.inputStream.readBytes())
            }
            fetch("GET","bytes=-20") { assertEquals(206,it.responseCode);assertArrayEquals(bytes.takeLast(20).toByteArray(),it.inputStream.readBytes()) }
            fetch("GET","bytes=9000-") { assertEquals(416,it.responseCode);assertEquals("bytes */4096",it.getHeaderField("Content-Range")) }
            fetch("GET") { assertEquals(200,it.responseCode);assertArrayEquals(bytes,it.inputStream.readBytes()) }
            assertTrue("Every request must renew the original redirect",redirects.get()>=5)
            relay.close()
            assertTrue(runCatching { relay.probe() }.isFailure)
        } finally { proxy.stop();relay.close();origin.stop() }
    }
}
