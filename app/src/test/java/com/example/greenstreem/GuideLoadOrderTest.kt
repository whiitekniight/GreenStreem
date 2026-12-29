package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test

class GuideLoadOrderTest {
    @Test fun groupEdgesStillFillAScreen() {
        assertEquals((0..16).toList(), GuideLoadOrder.nearby(400, 0))
        assertEquals((399 downTo 383).toList(), GuideLoadOrder.nearby(400, 399))
    }
    @Test fun startsAtPlayingRowAndCoversBothSides() {
        val rows = GuideLoadOrder.nearby(25000, 1234)
        assertEquals(listOf(1234,1233,1235,1232,1236), rows.take(5))
        assertEquals((1226..1242).toList(), rows.sorted())
    }
    @Test fun emptyAndShortGroups() {
        assertTrue(GuideLoadOrder.nearby(0, 0).isEmpty())
        assertEquals(listOf(0,1,2), GuideLoadOrder.nearby(3,-1))
        assertEquals(listOf(1,0), GuideLoadOrder.nearby(2,20))
    }
}
