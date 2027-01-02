package com.example.greenstreem

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** One stream, no metadata probe, parallel ranges or automatic resume. */
internal class MovieTransfer(private val report: (String) -> Unit = {}) {
    class ResponseFailure(val detail: String) : IOException(detail)

    @Volatile private var call: Call? = null
    @Volatile var cancelled = false
        private set

    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    fun copy(url: String, output: OutputStream, progress: (Long, Long) -> Unit) {
        val request = Request.Builder().url(url)
            .header("Accept-Encoding", "identity")
            .header("Accept", "*/*").build()
        val visited = mutableSetOf<String>()
        // Follow the provider's redirects, but never resend the same GET (including Retry-After).
        val client = http.newBuilder().addNetworkInterceptor { chain ->
            if (!visited.add(chain.request().url.toString())) throw IOException("Repeated request")
            val response = chain.proceed(chain.request())
            val mime = response.body.contentType()
            val media = when {
                mime == null -> "unknown"
                mime.type == "video" -> "video"
                mime.subtype in listOf("plain","html","json","xml","octet-stream","vnd.apple.mpegurl","x-mpegurl") -> mime.subtype
                else -> "other"
            }
            report("HTTP " + response.code + " type=" + media + " length=" + response.body.contentLength())
            if (response.code >= 400 || (response.isRedirect &&
                    response.header("Location")?.let { chain.request().url.resolve(it) }?.toString() in visited)) {
                response.close()
                throw ResponseFailure("The movie server returned HTTP " + response.code + ".")
            }
            response
        }.build()
        val transfer = client.newCall(request)
        call = transfer
        if (cancelled) throw IOException("Cancelled")
        transfer.execute().use { response ->
            val body = response.body
            val total = body.contentLength()
            val wholeFile = response.code == 200 || (response.code == 206 && total > 0 &&
                response.header("Content-Range") == "bytes 0-" + (total - 1) + "/" + total)
            val type = body.contentType()
            if (!wholeFile || total == 0L) throw ResponseFailure("The movie server didn’t send the complete file.")
            // Some VOD servers return MKV as text/plain. Inspect the same stream without
            // consuming the header or opening a second connection.
            if (type?.subtype in listOf("html", "json", "xml", "plain", "vnd.apple.mpegurl", "x-mpegurl")) {
                val prefix = response.peekBody(12).bytes()
                val container = when {
                    prefix.size >= 4 && prefix[0] == 0x1a.toByte() && prefix[1] == 0x45.toByte() &&
                        prefix[2] == 0xdf.toByte() && prefix[3] == 0xa3.toByte() -> "Matroska"
                    prefix.size >= 8 && String(prefix, 4, 4, Charsets.US_ASCII) == "ftyp" -> "MP4"
                    prefix.size >= 12 && String(prefix, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                        String(prefix, 8, 4, Charsets.US_ASCII) == "AVI " -> "AVI"
                    else -> throw ResponseFailure("The movie server sent a message instead of a video.")
                }
                report("Confirmed $container video despite incorrect media type")
            }
            val input = body.byteStream()
            val buffer = ByteArray(128 * 1024)
            var copied = 0L
            var nextUpdate = 0L
            while (!cancelled) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                copied += count
                val now = System.nanoTime()
                if (nextUpdate == 0L || now >= nextUpdate) {
                    progress(copied, total)
                    nextUpdate = now + 500_000_000L
                }
            }
            if (cancelled || copied == 0L || (total > 0 && copied != total)) throw IOException("Incomplete movie")
        }
    }

    companion object {
        private val http = OkHttpClient.Builder().retryOnConnectionFailure(false)
            .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
            .readTimeout(60, TimeUnit.SECONDS).build()

        fun name(title: String, extension: String?, url: String): String {
            val safe = title.replace(Regex("""[\\/:*?"<>|#%\p{Cntrl}]"""), "_").take(80)
                .trim { it == '.' || it == ' ' || it.isHighSurrogate() }.ifBlank { "movie" }
            val ext = (extension?.takeIf { it.isNotBlank() } ?: url.substringBefore('?').substringAfterLast('.', "mp4"))
                .removePrefix(".").takeIf { it.matches(Regex("[a-zA-Z0-9]{1,8}")) } ?: "mp4"
            return "$safe.$ext"
        }
    }
}
