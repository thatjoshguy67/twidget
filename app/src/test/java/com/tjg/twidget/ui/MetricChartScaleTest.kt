package com.tjg.twidget.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MetricChartScaleTest {
    @Test fun followerTrendKeepsSmallChangesInContext() {
        assertEquals(.5f, MetricChartScale.followerFraction(8084, 8084, 8084), .001f)
        assertEquals(0f, MetricChartScale.followerFraction(8093, 8084, 8093), .001f)
        assertEquals(1f, MetricChartScale.followerFraction(8084, 8084, 8093), .001f)
        assertEquals(.5f + 1f / 12, MetricChartScale.followerFraction(0, 0, 1), .001f)
    }

    @Test fun expandedDailyChartsUseAZeroBaselineAndRetainNegativeNetDays() {
        assertEquals(0L to 60L, MetricChartScale.zeroBasedBounds(listOf(8, 32, 14)))
        assertEquals(-20L to 40L, MetricChartScale.zeroBasedBounds(listOf(-8, 32, 14)))
        assertEquals(listOf("-1k", "-2k", "-3k"), MetricChartScale.axisLabels(-3000, -1000, 3))
        assertEquals(listOf("4", "2.7", "1.3", "0"), MetricChartScale.axisLabels(0, 4))
    }

    @Test
    fun zeroBasedTicksUseEvenStepsAndCoverTheObservedRange() {
        val bounds = MetricChartScale.zeroBasedBounds(listOf(0L, 400L))
        assertEquals(0L to 600L, bounds)
        assertEquals(listOf("600", "400", "200", "0"), MetricChartScale.axisLabels(bounds.first, bounds.second))
        assertEquals(0L to 3L, MetricChartScale.zeroBasedBounds(emptyList()))
    }

    @Test
    fun largeAxisLabelsRetainEnoughPrecisionForDistinctTicks() {
        assertEquals(listOf("8.1k", "8k", "7.9k"), MetricChartScale.axisLabels(7_903, 8_053, 3))
        assertEquals(listOf("1.26m", "1.25m", "1.23m"), MetricChartScale.axisLabels(1_234_000, 1_256_000, 3))
    }

    @Test fun nearFlatTotalsNeverCollapseToOneAxisLabel() {
        val labels = MetricChartScale.axisLabels(8070,8090)
        assertEquals(4,labels.distinct().size)
    }

    @Test
    fun narrowChartsKeepEndpointsAndTheCorrectMiddleTick() {
        assertEquals(listOf("232", "229", "226"), MetricChartScale.axisLabels(226, 232, 3))
    }

    @Test
    fun screenshotRangeUsesRealMaximumAsTopGridline() {
        val bounds = MetricChartScale.axisBounds(listOf(229, 232, 232, 232, 231, 231))

        assertEquals(226L to 232L, bounds)
        assertEquals(listOf("232", "230", "228", "226"), MetricChartScale.axisLabels(bounds.first, bounds.second))
    }

    @Test
    fun zeroBasedRangeDoesNotAddUnusedHeadroom() {
        assertEquals(0L to 231L, MetricChartScale.axisBounds(listOf(231, 231, 231)))
        assertEquals(0L to 73L, MetricChartScale.axisBounds(listOf(0, 35, 73)))
    }

    @Test
    fun linePointsUseTheirExactPositionWithinTheAxis() {
        assertEquals(0f, MetricChartScale.yFraction(232, 226, 232))
        assertEquals(0.5f, MetricChartScale.yFraction(229, 226, 232))
        assertEquals(1f, MetricChartScale.yFraction(226, 226, 232))
    }

    @Test
    fun olderAccountAverageDoesNotFlattenTheWeeklyTotals() {
        val bounds = MetricChartScale.primaryAxisBounds(
            primary = listOf(7_651L, 7_655L, 7_652L, 7_654L, 7_656L, 7_658L, 7_665L),
            background = listOf(6_650L, 6_660L, 6_665L, 6_670L, 6_675L, 6_680L, 6_685L),
        )

        assertEquals(7_635L to 7_665L, bounds)
        assertEquals(14f/30f, MetricChartScale.yFraction(7_651L, bounds.first, bounds.second), 0.001f)
        assertEquals(0f, MetricChartScale.yFraction(7_665L, bounds.first, bounds.second))
    }

    @Test
    fun distinctDailyTotalsKeepDistinctPositions() {
        val bounds = MetricChartScale.axisBounds(listOf(7_649L, 4_651L))

        assertEquals(0L to 7_649L, bounds)
        assertEquals(0f, MetricChartScale.yFraction(7_649L, bounds.first, bounds.second))
        assertEquals(0.392f, MetricChartScale.yFraction(4_651L, bounds.first, bounds.second), 0.001f)
    }
}
