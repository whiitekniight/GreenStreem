package com.example.greenstreem

import fi.iki.elonen.NanoHTTPD
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FilterInputStream
import java.io.PrintWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Streams one movie to a LAN renderer; provider credentials/redirects stay on the sender. */
internal class CastVodRelay(private val media: CastSupport.Media, private val dlna: Boolean = true) : AutoCloseable {
    data class Info(val mime: String, val size: Long, val seekable: Boolean = false)
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()
    private val calls = ConcurrentHashMap.newKeySet<okhttp3.Call>()
    @Volatile private var closed = false
    @Volatile var info = Info(CastSupport.mime(media.url), -1)
        private set

    private fun request(range: String?): okhttp3.Call {
        check(!closed) { "Casting stopped" }
        val builder = Request.Builder().url(media.url)
        media.headers.filterKeys { it.lowercase() !in setOf("host", "connection", "content-length", "range", "accept-encoding") }
            .forEach { (name, value) -> builder.header(name, value) }
        builder.header("Accept-Encoding", "identity")
        if (range != null) builder.header("Range", range)
        return http.newCall(builder.build()).also { calls.add(it); if (closed) it.cancel() }
    }

    /** HEAD commonly returns the login page or empty metadata. Sample one bounded GET. */
    fun probe(): Info {
        val call = request("bytes=0-1023")
        try {
            call.execute().use { response ->
                check(response.code == 200 || response.code == 206) { "Movie source unavailable (HTTP ${response.code})" }
                val details = describe(response)
                val actual = CastFileFormat.inspect(response.body!!.byteStream(), details.mime)
                info = details.copy(mime = CastFileFormat.mime(actual, dlna))
                return info
            }
        } finally { calls.remove(call) }
    }

    private fun describe(response: okhttp3.Response): Info {
        val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
            ?.takeIf { it.matches(Regex("(video|audio)/[a-zA-Z0-9.+_-]+", RegexOption.IGNORE_CASE)) }?.lowercase()
            ?: CastSupport.mime(media.url)
        val size = if (response.code == 206) response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1
            else response.header("Content-Length")?.toLongOrNull() ?: -1
        return Info(mime, size, response.code == 206)
    }

    fun serve(head: Boolean, range: String?): NanoHTTPD.Response {
        if (head) return headFallback(range).apply {
            addHeader("transferMode.dlna.org", "Streaming")
            addHeader("contentFeatures.dlna.org", CastFileFormat.features(info.seekable))
        }
        val call = request(range)
        try {
            val upstream = call.execute()
            val status = NanoHTTPD.Response.Status.lookup(upstream.code) ?: NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE
            if (upstream.code !in listOf(200, 206, 416)) {
                upstream.close(); calls.remove(call)
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE, "text/plain", "Movie source unavailable")
            }
            val length = upstream.header("Content-Length")?.toLongOrNull() ?: -1
            val contentRange = upstream.header("Content-Range")
            val input = object : FilterInputStream(upstream.body!!.byteStream()) {
                override fun close() { try { super.close() } finally { upstream.close(); calls.remove(call) } }
            }
            return response(status, info.mime, input, length).apply {
                contentRange?.let { addHeader("Content-Range", it) }
                upstream.header("Content-Encoding")?.let { addHeader("Content-Encoding", it) }
                if (info.seekable) addHeader("Accept-Ranges", "bytes")
                addHeader("transferMode.dlna.org", "Streaming")
                addHeader("contentFeatures.dlna.org", CastFileFormat.features(info.seekable))
            }
        } catch (e: Exception) { call.cancel(); calls.remove(call); throw e }
    }

    private fun headFallback(range: String?): NanoHTTPD.Response {
        if (range != null && info.size > 0 && info.seekable) {
            val bytes = runCatching { RecordingByteRange.parse(range, info.size) }.getOrElse {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                    .apply { addHeader("Content-Range", "bytes */${info.size}") }
            }
            return response(NanoHTTPD.Response.Status.PARTIAL_CONTENT, info.mime, byteArrayOf().inputStream(), bytes.length)
                .apply { addHeader("Content-Range", "bytes ${bytes.start}-${bytes.start+bytes.length-1}/${info.size}"); addHeader("Accept-Ranges", "bytes") }
        }
        return response(NanoHTTPD.Response.Status.OK, info.mime, byteArrayOf().inputStream(), info.size)
            .apply { if (info.seekable) addHeader("Accept-Ranges", "bytes") }
    }

    private fun response(status: NanoHTTPD.Response.Status, mime: String, input: java.io.InputStream, length: Long) =
        object : NanoHTTPD.Response(status, mime, input, length) {
            override fun sendContentLengthHeaderIfNotAlreadyPresent(writer: PrintWriter, size: Long): Long {
                if (size < 0) { printHeader(writer, "Transfer-Encoding", "chunked"); return 0 }
                return super.sendContentLengthHeaderIfNotAlreadyPresent(writer, size)
            }
        }

    override fun close() { closed = true; calls.forEach { it.cancel() }; calls.clear(); http.connectionPool.evictAll() }
}
