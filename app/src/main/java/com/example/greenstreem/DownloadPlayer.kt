package com.example.greenstreem

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.IOException

/** An explicit file source for each storage type. There is no HTTP fallback. */
internal fun SavedMovie.mediaSource(c: Context): ProgressiveMediaSource {
    val selected = this
    val local = uri
    val factory = when {
        folder is MovieFolder.Nas -> DataSource.Factory { DownloadSmbSource(selected) }
        local?.scheme == "content" -> DataSource.Factory { ContentDataSource(c) }
        local?.scheme == "file" -> DataSource.Factory { FileDataSource() }
        else -> error("Unknown storage")
    }
    val playbackUri = local ?: Uri.parse("smb://saved/$key." + name.substringAfterLast('.'))
    return ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(playbackUri))
}

private class DownloadSmbSource(private val movie: SavedMovie) : BaseDataSource(false) {
    private var remote: SmbFile? = null
    private var file: SmbRandomAccessFile? = null
    private var current: Uri? = null
    private var reader: MovieReadBuffer? = null

    override fun getUri() = current

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        try {
            val target = SmbBrowser.movieFile(movie)
            remote = target
            val handle = SmbRandomAccessFile(target, "r")
            file = handle
            val size = handle.length()
            if (size != movie.size || dataSpec.position > size) throw IOException("Saved file changed")
            handle.seek(dataSpec.position)
            var remaining = size - dataSpec.position
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
            reader = MovieReadBuffer(remaining) { block, length -> handle.read(block, 0, length) }
            current = dataSpec.uri
            transferStarted(dataSpec)
            return remaining
        } catch (e: Exception) {
            close()
            throw IOException("Cannot open saved movie", e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = checkNotNull(reader).read(buffer, offset, length)
        if (count > 0) bytesTransferred(count)
        return count
    }

    override fun close() {
        try {
            file?.close()
        } finally {
            reader = null
            file = null
            remote?.close()
            remote = null
            if (current != null) {
                current = null
                transferEnded()
            }
        }
    }
}
