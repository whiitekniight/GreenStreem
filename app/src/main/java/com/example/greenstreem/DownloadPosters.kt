package com.example.greenstreem

import android.content.Context
import android.graphics.Bitmap
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.io.File

/** Keep cover art on this device, never provider links, usernames or movie URLs. */
internal object DownloadPosters {
    fun cover(c: Context, address: String) = File(c.filesDir, "movie-covers/$address.jpg")

    // Runs on IO. Use the movie grid's existing image cache, even for older downloads.
    fun save(c: Context, address: String, url: String?) {
        if (url.isNullOrBlank()) return
        val destination = cover(c, address)
        if (destination.exists()) return
        runCatching {
            val glide = Glide.with(c.applicationContext)
            val task = glide.asBitmap().load(url).diskCacheStrategy(DiskCacheStrategy.ALL)
                .onlyRetrieveFromCache(true).centerCrop().submit(320, 480)
            try {
                val image = task.get()
                val directory = checkNotNull(destination.parentFile)
                directory.mkdirs()
                val partial = File.createTempFile("cover", ".tmp", directory)
                try {
                    partial.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
                    partial.renameTo(destination)
                } finally {
                    partial.delete()
                }
            } finally { glide.clear(task) }
        }
    }

    fun fill(c: Context, files: List<SavedMovie>, catalog: Map<String, List<XtreamVodStream>>?) {
        if (catalog.isNullOrEmpty()) return
        val missing = files.filterNot { cover(c, it.address).exists() }
        if (missing.isEmpty()) return
        val duplicateSuffix = Regex("-[0-9]+$")
        val titles = missing.flatMap { listOf(it.title, it.title.replace(duplicateSuffix, "")) }.toSet()
        val art = mutableMapOf<String, String>()
        for (movie in catalog.values.asSequence().flatten()) {
            if (movie.name in titles && !movie.streamIcon.isNullOrBlank()) art[movie.name] = movie.streamIcon
            if (art.size == titles.size) break
        }
        missing.forEach { save(c, it.address, art[it.title] ?: art[it.title.replace(duplicateSuffix, "")]) }
    }
}
