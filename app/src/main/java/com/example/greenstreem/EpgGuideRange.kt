package com.example.greenstreem

/** Browse days of data with a bounded four-hour rendering window. */
object EpgGuideRange {
    const val WINDOW_MINUTES = 240
    const val PAGE_MINUTES = 180
    const val DAY_MS = 86_400_000L

    /** Keep navigation through future shows, but exit the row at live TV. */
    fun canStepLeft(startSeconds: Long?, previousEndSeconds: Long?, nowSeconds: Long): Boolean =
        (startSeconds == null || startSeconds > nowSeconds) &&
            (previousEndSeconds == null || previousEndSeconds > nowSeconds)

    // The marker and scroll offset are both in guide content coordinates.
    fun verticalFocusX(scrollX: Int, liveX: Int?, inset: Int): Int =
        if (liveX != null && liveX >= scrollX) liveX else scrollX + inset

    /** Offset from the channel column. A negative result is outside the visible grid. */
    fun nowOffsetPx(startMs: Long, nowMs: Long, pxPerMinute: Int, scrollX: Int): Int {
        val elapsed = nowMs - startMs
        if (elapsed !in 0L until WINDOW_MINUTES * 60_000L) return -1
        return (elapsed * pxPerMinute / 60_000L).toInt() - scrollX
    }

    fun daysForIndex(index: Int): Int = intArrayOf(1, 2, 3, 7)[index.coerceIn(0, 3)]

    fun clampStart(requestedMs: Long, nowStartMs: Long, days: Int): Long =
        requestedMs.coerceIn(nowStartMs, nowStartMs + days.coerceIn(1, 7) * DAY_MS - WINDOW_MINUTES * 60_000L)

    fun pageStart(currentMs: Long, forward: Boolean, nowStartMs: Long, days: Int): Long =
        clampStart(currentMs + (if (forward) 1 else -1) * PAGE_MINUTES * 60_000L, nowStartMs, days)
}
