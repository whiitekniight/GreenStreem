package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test

class DownloadRulesTest {
    @Test fun onlyFinishedMovies() {
        for (name in listOf("a.mkv", "Film 1.MP4", "A.B.C.mov"))
            assertTrue(DownloadRules.video(name, 2332894398L))
        for (name in listOf("a.mkv.part", "a.ts", ".hidden.mkv", "a.srt", "gs-write-test-new.mp4",
                "../unsafe.mkv", "file\\unsafe.mp4", "movie.mkv?x.mkv"))
            assertFalse(DownloadRules.video(name, 1L))
        assertFalse(DownloadRules.video("empty.mp4", 0))
        assertTrue(DownloadRules.video("download.ts", 2, true))
    }

    @Test fun bookmarksAreSeparatePerFileAndVolume() {
        val k = DownloadRules.key("NAS","video","name.mkv",125L)
        assertEquals(k, DownloadRules.key("NAS","video","name.mkv",125L))
        assertNotEquals(k, DownloadRules.key("USB","video","name.mkv",125L))
        assertNotEquals(k, DownloadRules.key("NAS","video","name.mkv",126L))
        assertNotEquals(DownloadRules.key("ab","c"), DownloadRules.key("a","bc"))
    }

    @Test fun blockReadsHandleShortRepliesAndSeeks() {
        val source = ByteArray(350_000) { (it % 251).toByte() }
        var calls = 0
        var offset = 0
        fun reader(length: Int) = MovieReadBuffer(length.toLong()) { out, wanted ->
            val count = minOf(wanted, 32_000)
            source.copyInto(out, 0, offset, offset + count)
            calls++
            offset += count
            count
        }
        val buffer = reader(source.size)
        val copy = ByteArray(source.size)
        for (i in copy.indices) assertEquals(1, buffer.read(copy, i, 1))
        assertEquals(-1, buffer.read(copy, 0, 1))
        assertEquals(0, buffer.read(copy, 0, 0))
        assertArrayEquals(source, copy)
        assertEquals(11, calls)
        offset = 194_321
        val seek = reader(120)
        assertEquals(120, seek.read(copy, 0, 500))
        assertArrayEquals(source.copyOfRange(194_321, 194_441), copy.copyOf(120))
        assertEquals(-1, seek.read(copy, 0, 1))
    }

    @Test fun resumeAndCompletion() {
        assertEquals(42_500L, DownloadRules.bookmark(42_500, 6_329_365))
        assertEquals(0L, DownloadRules.bookmark(200, 6_329_365))
        assertEquals(0L, DownloadRules.bookmark(6_325_000, 6_329_365))
        assertEquals(0L, DownloadRules.bookmark(6000, 0, true))
        assertEquals(6500L, DownloadRules.bookmark(6500, 10_000))
        assertEquals("1:45:29", DownloadRules.clock(6_329_365))
    }
}
