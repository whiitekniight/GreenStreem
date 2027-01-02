package com.example.greenstreem

import java.util.Locale
import java.util.UUID

internal object DownloadRules {
    private val formats = setOf("mkv","mp4","m4v","avi","webm","mov","mpg","mpeg","3gp","m2ts","flv","wmv")

    fun video(name: String, bytes: Long, downloaded: Boolean = false): Boolean {
        if (bytes <= 0 || name.startsWith('.') || name.startsWith("gs-write-test-") ||
            name.any { it in "\\/:*?\"<>|#%" || it.isISOControl() }) return false
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in formats || (downloaded && ext == "ts")
    }

    fun key(vararg values: Any): String =
        UUID.nameUUIDFromBytes(values.joinToString("\u0000").toByteArray()).toString()

    // Ignore startup noise. Keep short pauses and clear completed movies, including short clips.
    fun bookmark(position: Long, duration: Long, ended: Boolean = false): Long {
        if (ended || position < 1000L) return 0
        if (duration > 0 && duration - position <= minOf(15_000L, duration / 20L)) return 0
        return position
    }

    fun clock(ms: Long): String {
        val seconds = ms.coerceAtLeast(0) / 1000
        return String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    }
}
