package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class MovieTransferTest {
    private fun sample(response: (Int) -> String, action: (String, List<String>) -> Unit) {
        val gets = CopyOnWriteArrayList<String>()
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    socket.use {
                        val headers = it.getInputStream().bufferedReader().lineSequence().takeWhile { line -> line.isNotEmpty() }.toList()
                        gets.add(headers.joinToString("\n"))
                        it.getOutputStream().write(("HTTP/1.1 " + response(gets.size).replaceFirst("\r\n", "\r\nConnection: close\r\n")).toByteArray(Charsets.ISO_8859_1))
                    }
                }
            }
            action("http://127.0.0.1:" + server.localPort + "/video", gets)
        }
    }

    @Test fun redirectsWithoutProbesOrParallelRanges() {
        sample({ if (it == 1) "302 Found\r\nLocation: /cdn\r\nContent-Length: 0\r\n\r\n"
            else "200 OK\r\nContent-Length: 5\r\n\r\nhello" }) { url, gets ->
            val output = ByteArrayOutputStream()
            MovieTransfer().copy(url, output) { _, _ -> }
            assertEquals("hello", output.toString())
            assertEquals(listOf("GET /video HTTP/1.1","GET /cdn HTTP/1.1"), gets.map { it.substringBefore('\n') })
            assertFalse(gets.any { it.contains("Range:", true) })
        }
    }

    @Test fun brokenAndRejectedStreamsNeverStartAnotherGet() {
        for (response in listOf(
            "200 OK\r\nContent-Length: 50\r\n\r\ntruncated",
            "200 OK\r\nContent-Length: 0\r\n\r\n",
            "200 OK\r\nContent-Type: text/html\r\n\r\nerror",
            "503 Busy\r\nRetry-After: 0\r\nContent-Length: 0\r\n\r\n",
            "403 Denied\r\n\r\n",
            "302 Found\r\nLocation: /video\r\nContent-Length: 0\r\n\r\n"
        )) sample({ response }) { url, gets ->
            val result = runCatching { MovieTransfer().copy(url, ByteArrayOutputStream()) { _, _ -> } }
            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(response.substringBefore('\r') + " " + gets.map { it.substringBefore('\n') }, 1, gets.size)
        }
    }

    @Test fun mislabelledMovieKeepsItsHeaderButTextErrorsFail() {
        for (file in listOf("ftyp", "text")) {
            sample({ "200 OK\r\nContent-Type: text/plain\r\nContent-Length: 12\r\n\r\n0000" + file + "mp42" }) { url, gets ->
                val output = ByteArrayOutputStream()
                val result = runCatching { MovieTransfer().copy(url, output) { _, _ -> } }
                assertEquals(file == "ftyp", result.isSuccess)
                assertEquals(if (file == "ftyp") "0000ftypmp42" else "", output.toString())
                assertEquals(1, gets.size)
            }
        }
    }

    @Test fun htmlLabelledMkvAfterRedirectUsesJustOneMovieStream() {
        // A real provider labelled both its redirect and its 2+ GB MKV as text/html.
        val header = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte())
        val movie = header + ByteArray(64 * 1024) { it.toByte() }
        sample({ if (it == 1) "302 Found\r\nLocation: /movie\r\nContent-Type: text/html\r\nContent-Length: 0\r\n\r\n"
            else "200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${movie.size}\r\n\r\n" +
                movie.toString(Charsets.ISO_8859_1) }) { url, gets ->
            val result = ByteArrayOutputStream()
            MovieTransfer().copy(url, result) { _, _ -> }
            assertArrayEquals(movie, result.toByteArray())
            assertEquals(listOf("GET /video HTTP/1.1", "GET /movie HTTP/1.1"), gets.map { it.substringBefore('\n') })
            assertFalse(gets.any { it.contains("Range:", true) })
        }
    }

    @Test fun onlyCompleteRangesCanBeSaved() {
        for (total in listOf(4, 9)) {
            sample({ "206 Partial Content\r\nContent-Range: bytes 0-3/$total\r\nContent-Length: 4\r\n\r\ntest" }) { url, gets ->
                val result = runCatching { MovieTransfer().copy(url, ByteArrayOutputStream()) { _, _ -> } }
                assertEquals(total == 4, result.isSuccess)
                assertEquals(1, gets.size)
            }
        }
    }

    @Test fun cancelledStartAndUnsafeNames() {
        sample({ error("Should not connect") }) { url, gets ->
            val request = MovieTransfer()
            request.cancel()
            assertTrue(runCatching { request.copy(url, ByteArrayOutputStream()) { _, _ -> } }.isFailure)
            assertTrue(gets.isEmpty())
        }
        assertEquals("movie.mp4", MovieTransfer.name("..", "../unsafe", "http://example.test/x"))
        assertEquals("Feature.mkv", MovieTransfer.name("Feature", null, "http://example.test/a.mkv?secret=x"))
    }
}
