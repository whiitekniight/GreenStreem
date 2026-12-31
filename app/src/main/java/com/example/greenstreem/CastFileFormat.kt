package com.example.greenstreem

import java.io.InputStream

/** Match the advertised name, HTTP response and receiver metadata to the file itself.
 * Recorder jobs may use .ts for every file and provider redirects can be extensionless. */
internal object CastFileFormat {
    const val TS = "video/mp2t"
    const val MKV = "video/x-matroska"
    const val MP4 = "video/mp4"

    fun inspect(input: InputStream, fallback: String): String {
        val bytes = ByteArray(1024)
        var n = 0
        while (n < bytes.size) {
            val count = input.read(bytes, n, bytes.size - n)
            if (count <= 0) break
            n += count
        }
        require(n > 0) { "No video data was received" }
        val header = String(bytes, 0, n, Charsets.ISO_8859_1)
        return when {
            header.startsWith("ftyp", 4) || header.startsWith("moov", 4) || header.startsWith("mdat", 4) -> MP4
            header.startsWith("\u001aE\u00df\u00a3") -> if ("webm" in header) "video/webm" else MKV
            header.startsWith("RIFF") && header.startsWith("AVI ", 8) -> "video/x-msvideo"
            n > 376 && (0..minOf(187, n - 377)).any { bytes[it] == 0x47.toByte() &&
                bytes[it + 188] == 0x47.toByte() && bytes[it + 376] == 0x47.toByte() } -> TS
            header.trimStart().let { it.startsWith("<html", true) || it.startsWith("<!doctype", true) } ->
                error("The source returned a web page instead of video")
            else -> fallback
        }
    }

    fun mime(mime: String, dlna: Boolean) = if (dlna && mime == TS) "video/mpeg" else mime

    fun extension(mime: String) = when (mime) {
        MKV -> "mkv"
        "video/webm" -> "webm"
        "video/x-msvideo" -> "avi"
        TS, "video/mpeg" -> "ts"
        else -> "mp4"
    }

    fun features(seekable: Boolean) =
        "DLNA.ORG_OP=${if (seekable) "01" else "00"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
}
