package com.tjg.twidget.analytics

import com.tjg.twidget.main.donutSegments
import com.tjg.twidget.main.originalFraction
import com.tjg.twidget.main.engagementSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionChartLogicTest {
    @Test fun donutUsesProportionalSegmentsWithGaps() {
        val segments = donutSegments(listOf(1, 3, 0, 0), 4f)
        assertEquals(2, segments.size)
        assertEquals(-88f, segments[0].start, 0.001f)
        assertEquals(86f, segments[0].sweep, 0.001f)
        assertEquals(266f, segments[1].sweep, 0.001f)
        assertEquals(360f, donutSegments(listOf(0, 4)).single().sweep, 0.001f)
        assertTrue(donutSegments(listOf(0, 0)).isEmpty())
    }
    @Test fun smallSharesKeepTheirRelativeSizeWithoutChangingTheCounts() {
        val counts = listOf(339L, 2L, 44L, 0L)
        val segments = engagementSegments(counts)
        assertEquals(listOf(0, 1, 2), segments.map { it.index })
        assertEquals(1.12f, segments[1].sweep, .02f)
        assertTrue(segments[2].sweep > segments[1].sweep)
        val uneven = engagementSegments(listOf(997, 2, 1, 0))
        assertEquals(uneven[1].sweep, uneven[2].sweep * 2, .001f)
        assertTrue(engagementSegments(listOf(100000, 1, 1, 1)).all { it.sweep > 0f })
        assertEquals(360f, engagementSegments(listOf(0, 4)).single().sweep, .001f)
        assertTrue(engagementSegments(listOf(0, 0)).isEmpty())
        assertEquals(385L, counts.sum())
    }

    @Test fun splitHandlesEmptyAndAsymmetricCounts() {
        assertNull(originalFraction(0, 0))
        assertNull(originalFraction(-1, 3))
        assertEquals(0.25f, originalFraction(1, 3)!!, 0.001f)
    }
}
