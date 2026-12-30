package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test

class EpgGuideRangeTest {
    private val now = 1_790_000_000_000L

    @Test fun leftFromLiveSkipsPreviousShowAtAndAfterRollover() {
        assertFalse(EpgGuideRange.canStepLeft(1800, 1800, 1800))
        assertFalse(EpgGuideRange.canStepLeft(1800, 1800, 2040))
        assertFalse(EpgGuideRange.canStepLeft(1800, null, 2040))
        assertFalse(EpgGuideRange.canStepLeft(null, 1800, 2040))
    }

    @Test fun leftFromFutureStepsBackToLiveButNotAcrossAnExpiredGap() {
        assertTrue(EpgGuideRange.canStepLeft(3600, 3600, 2040))
        assertTrue(EpgGuideRange.canStepLeft(5400, 5400, 2040))
        assertFalse(EpgGuideRange.canStepLeft(3600, 1800, 2040))
    }

    @Test fun verticalMovesFollowLiveMarkerAfterSmallHorizontalScroll() {
        // 5:50 origin, viewport starts at 6:00, show changed at 6:07, now 6:15.
        val live = 25 * 14
        assertEquals(live, EpgGuideRange.verticalFocusX(10 * 14, live, 4))
        assertEquals(live, EpgGuideRange.verticalFocusX(live, live, 4))
        assertEquals(live, EpgGuideRange.verticalFocusX(0, live, 4))
    }

    @Test fun verticalMovesKeepFutureWindowWhenLiveMarkerIsOffscreen() {
        assertEquals(704, EpgGuideRange.verticalFocusX(700, 350, 4))
        assertEquals(704, EpgGuideRange.verticalFocusX(700, null, 4))
    }

    @Test fun markerTracksTimeAndHorizontalScrolling() {
        assertEquals(210, EpgGuideRange.nowOffsetPx(now, now + 15 * 60_000, 14, 0))
        assertEquals(212, EpgGuideRange.nowOffsetPx(now, now + 15 * 60_000 + 10_000, 14, 0))
        assertEquals(70, EpgGuideRange.nowOffsetPx(now, now + 15 * 60_000, 14, 140))
        assertTrue(EpgGuideRange.nowOffsetPx(now, now + 15 * 60_000, 14, 220) < 0)
    }

    @Test fun markerUsesTheRenderedWindowAcrossHalfHourRollover() {
        val next = now + 30 * 60_000
        assertEquals(420, EpgGuideRange.nowOffsetPx(now, next, 14, 0))
        assertEquals(0, EpgGuideRange.nowOffsetPx(next, next, 14, 0))
        assertTrue(EpgGuideRange.nowOffsetPx(next, now, 14, 0) < 0)
    }

    @Test fun browsingCanReachTheEndOfEachConfiguredRange() {
        for (days in listOf(1, 2, 3, 7)) {
            var position = now
            repeat(80) { position = EpgGuideRange.pageStart(position, true, now, days) }
            assertEquals(now + days * EpgGuideRange.DAY_MS,
                position + EpgGuideRange.WINDOW_MINUTES * 60_000L)
            assertEquals(position, EpgGuideRange.pageStart(position, true, now, days))
        }
    }

    @Test fun adjacentPagesOverlapWithoutLosingScheduleTime() {
        val next = EpgGuideRange.pageStart(now, true, now, 7)
        assertEquals(3 * 3_600_000L, next - now)
        assertTrue(next < now + EpgGuideRange.WINDOW_MINUTES * 60_000L)
        assertEquals(now, EpgGuideRange.pageStart(next, false, now, 7))
    }

    @Test fun dayPickerTargetsAreBoundedWithoutTurningOldTimesIntoFutureDates() {
        assertEquals(now, EpgGuideRange.clampStart(now - EpgGuideRange.DAY_MS, now, 3))
        assertEquals(now + 2 * EpgGuideRange.DAY_MS,
            EpgGuideRange.clampStart(now + 2 * EpgGuideRange.DAY_MS, now, 3))
        assertEquals(now + 3 * EpgGuideRange.DAY_MS - 4 * 3_600_000L,
            EpgGuideRange.clampStart(now + 30 * EpgGuideRange.DAY_MS, now, 3))
    }

    @Test fun savedChoicesMapToDaysAndInvalidValuesStayBounded() {
        assertEquals(listOf(1, 2, 3, 7), (0..3).map(EpgGuideRange::daysForIndex))
        assertEquals(1, EpgGuideRange.daysForIndex(-1))
        assertEquals(7, EpgGuideRange.daysForIndex(99))
    }
}
