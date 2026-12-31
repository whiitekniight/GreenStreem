package com.example.greenstreem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CastFileFormatTest {
    private fun identify(header: String) = CastFileFormat.inspect(
        header.toByteArray(Charsets.ISO_8859_1).inputStream(), CastFileFormat.TS
    )

    @Test fun containerTakesPriorityOverRecordingSuffix() {
        assertEquals("video/mp4", identify("\u0000\u0000\u0000 ftypisom"))
        assertEquals("video/x-matroska", identify("\u001aE\u00df\u00a3matroska"))
        assertEquals("video/webm", identify("\u001aE\u00df\u00a3webm"))
        assertEquals("video/x-msvideo", identify("RIFF1234AVI "))
        assertEquals(CastFileFormat.TS, identify("unknown format"))
    }

    @Test fun recognizesTransportStreamEvenWithOffsetAndShortReads() {
        val sample = ByteArray(600).also { for (offset in 12..388 step 188) it[offset] = 0x47 }
        val data = object : java.io.ByteArrayInputStream(sample) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 5))
        }
        val type = CastFileFormat.inspect(data, "video/mp4")
        assertEquals("video/mp2t", CastFileFormat.mime(type, false))
        assertEquals("video/mpeg", CastFileFormat.mime(type, true))
        assertEquals("ts", CastFileFormat.extension(CastFileFormat.mime(type, true)))
    }

    @Test fun rejectsEmptyAndHtmlResponses() {
        for (sample in listOf("", "  <!DOCTYPE html>", "\n<HTML>Sign in</html>")) {
            assertTrue(runCatching { identify(sample) }.isFailure)
        }
    }
}
