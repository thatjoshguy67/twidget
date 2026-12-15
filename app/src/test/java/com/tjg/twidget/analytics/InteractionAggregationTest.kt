package com.tjg.twidget.analytics

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InteractionAggregationTest {
    private val today = LocalDate.of(2026, 6, 10)
    private fun post(id: String, date: LocalDate, likes: Long?, reply: Boolean = false) = InteractionPost(
        id, date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), 100, reply,
        InteractionCounts(likes = likes, reposts = 1, replies = 1, quotes = 1),
    )
    @Test fun csvWinsAndMissingDaysRemainGaps() {
        val data = InteractionData(listOf(InteractionDay(today, InteractionCounts(likes = 0))),
            listOf(post("1", today, 50), post("2", today.minusDays(1), 8)))
        val points = InteractionAggregation.series(data, InteractionMetric.LIKES, 3, today)
        assertEquals(listOf(null, 8L, 0L), points.map { it.value })
        assertEquals(8L, InteractionAggregation.total(points))
        assertEquals(8L, InteractionAggregation.totals(data, 3, today)[InteractionMetric.LIKES])
        assertNull(InteractionAggregation.series(data, InteractionMetric.SHARES, 1, today).single().value)
    }
    @Test fun missingPostCounterDoesNotBecomeZero() {
        val data = InteractionData(posts = listOf(post("1", today, 10), post("2", today, null)))
        assertNull(InteractionAggregation.series(data, InteractionMetric.LIKES, 1, today).single().value)
    }
    @Test fun mergeUsesNewestKnownCountersEvenWhenTheyDecrease() {
        val original = post("1", today, 10)
        val later = original.copy(capturedAt = 200, counts = InteractionCounts(likes = 3, views = 0))
        val merged = mergeInteractions(InteractionData(posts = listOf(original)), InteractionData(posts = listOf(later))).posts.single()
        assertEquals(3L, merged.counts.likes)
        assertEquals(1L, merged.counts.replies)
        assertEquals(merged, mergeInteractions(InteractionData(posts = listOf(later)),
            InteractionData(posts = listOf(original))).posts.single())
        assertEquals(0L, merged.counts.views)
        assertEquals(200L, merged.capturedAt)
    }
    @Test fun mixAndSplitRoundToOneHundred() {
        val data = InteractionData(posts = listOf(post("1", today, 1), post("2", today, 1, true), post("3", today, 1, true)))
        val mix = InteractionAggregation.mix(data, 7, today)
        assertEquals(100, mix.sumOf { it.percent ?: 0 })
        val split = InteractionAggregation.split(data, 7, today)
        assertEquals(1, split.originals)
        assertEquals(2, split.replies)
        assertEquals(100, split.originalPercent + split.replyPercent)
        assertEquals(33, split.originalPercent)
    }
    @Test fun mixRequiresMatchingDayCoverage() {
        val data = InteractionData(daily = listOf(
            InteractionDay(today, InteractionCounts(likes = 1, reposts = 1, replies = 1, quotes = 1)),
            InteractionDay(today.minusDays(1), InteractionCounts(likes = 5)),
        ))
        assertNull(InteractionAggregation.mix(data, 7, today).first().percent)
    }
    @Test fun unknownMixDoesNotPretendMissingQuotesAreZero() {
        val data = InteractionData(daily = listOf(InteractionDay(today, InteractionCounts(likes = 2))))
        assertNull(InteractionAggregation.mix(data, 1, today).first().percent)
    }
    @Test fun csvWithoutQuotesFallsBackToOneCompletePostSample() {
        val complete = post("1", today, 20).copy(counts = InteractionCounts(likes = 20, reposts = 2, replies = 3, quotes = 1))
        val incomplete = post("2", today, 100).copy(counts = InteractionCounts(likes = 100, reposts = 5, replies = 9))
        val data = InteractionData(
            daily = listOf(InteractionDay(today, InteractionCounts(likes = 374, reposts = 5, replies = 63))),
            posts = listOf(complete, incomplete, post("old", today.minusDays(8), 1000)),
        )
        val mix = InteractionAggregation.mixSummary(data, 7, today)
        assertEquals(1, mix.sampledPosts)
        assertEquals(listOf(20L, 2L, 3L, 1L), mix.slices.map { it.count })
        assertEquals(100, mix.slices.sumOf { it.percent ?: 0 })
        assertEquals(374L, InteractionAggregation.series(data, InteractionMetric.LIKES, 1, today).single().value)
    }
    @Test fun mixDistinguishesDaysFromCountersOnPosts() {
        val day = InteractionDay(today, InteractionCounts(likes = 339, reposts = 2, replies = 44, quotes = 0))
        val older = post("1", today.minusDays(1), 5)
        fun source(data: InteractionData) = InteractionAggregation.mixSummary(data, 7, today).source
        assertEquals(MixSource.DAILY, source(InteractionData(daily = listOf(day))))
        assertEquals(MixSource.POSTS, source(InteractionData(posts = listOf(older))))
        assertEquals(MixSource.MIXED, source(InteractionData(listOf(day), listOf(older))))
    }

    @Test fun completeDailyMixKeepsItsCsvCounts() {
        val data = InteractionData(
            daily = listOf(InteractionDay(today, InteractionCounts(likes = 374, reposts = 5, replies = 63, quotes = 2))),
            posts = listOf(post("1", today, 20)),
        )
        val mix = InteractionAggregation.mixSummary(data, 7, today)
        assertNull(mix.sampledPosts)
        assertEquals(listOf(374L, 5L, 63L, 2L), mix.slices.map { it.count })
    }
}
