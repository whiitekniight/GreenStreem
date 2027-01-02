package com.example.greenstreem

import java.io.EOFException

/** Matroska indexes use many tiny reads. Refill by block, including after an arbitrary seek. */
internal class MovieReadBuffer(
    private var left: Long,
    private val fetch: (ByteArray, Int) -> Int
) {
    private val block = ByteArray(128 * 1024)
    private var offset = 0
    private var limit = 0

    fun read(out: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return -1
        if (offset == limit) {
            val wanted = minOf(left, block.size.toLong()).toInt()
            limit = fetch(block, wanted)
            if (limit !in 1..wanted) throw EOFException()
            offset = 0
        }
        val count = minOf(limit - offset, length)
        block.copyInto(out, start, offset, offset + count)
        offset += count
        left -= count
        return count
    }
}
