package com.example.greenstreem

/** A screenful plus a few rows above and below, even at either end of a group. */
internal object GuideLoadOrder {
    const val FIRST_BATCH = 17
    const val BACKGROUND_BATCH = 64

    fun nearby(size: Int, anchor: Int): List<Int> {
        if (size <= 0) return emptyList()
        val count = minOf(size, FIRST_BATCH)
        val center = anchor.coerceIn(0, size - 1)
        val start = (center - count / 2).coerceIn(0, size - count)
        return (start until start + count).sortedBy { kotlin.math.abs(it - center) }
    }
}
