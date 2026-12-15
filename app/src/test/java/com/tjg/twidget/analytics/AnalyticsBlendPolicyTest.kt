package com.tjg.twidget.analytics

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsBlendPolicyTest {
    private val today = LocalDate.of(2026, 7, 11)

    @Test
    fun `recent imported snapshots contribute sample weighted averages`() {
        val result = AnalyticsBlendPolicy.blend(
            server = server(views = 493, engagements = 29, posts = 1),
            imported = listOf(imported(today, impressions = 2_761, engagements = 97, posts = 1)),
            today = today,
        )

        assertEquals(1_627.0, result.avgViews ?: 0.0, 0.001)
        assertEquals(63.0, result.avgEngagements ?: 0.0, 0.001)
        assertEquals(126.0 / 3_254.0, result.engagementRate ?: 0.0, 0.000001)
        assertEquals(1, result.livePosts)
        assertEquals(1L, result.importedPosts)
        assertTrue(result.usesImportedViews)
    }

    @Test
    fun `stale imports age out and live averages remain`() {
        val result = AnalyticsBlendPolicy.blend(
            server = server(views = 493, engagements = 29, posts = 1),
            imported = listOf(imported(today.minusDays(7), impressions = 10_000, engagements = 500, posts = 2)),
            today = today,
        )

        assertEquals(493.0, result.avgViews ?: 0.0, 0.001)
        assertEquals(29.0, result.avgEngagements ?: 0.0, 0.001)
        assertFalse(result.usesImportedViews)
    }

    @Test
    fun `snapshot totals without created posts do not distort per post averages`() {
        val result = AnalyticsBlendPolicy.blend(
            server = server(views = 400, engagements = 20, posts = 2),
            imported = listOf(imported(today, impressions = 1_000, engagements = 50, posts = 0)),
            today = today,
        )

        assertEquals(200.0, result.avgViews ?: 0.0, 0.001)
        assertEquals(10.0, result.avgEngagements ?: 0.0, 0.001)
        assertFalse(result.usesImportedViews)
        assertTrue((result.engagementRate ?: 0.0) > 0.0)
    }

    @Test fun `reply only sample still supplies averages`() {
        val reply = PostSummary("https://x.com/test/status/1", "reply", 120, 3, 1, 0, 0, 4,
            0, "", "Test", "test", "", isReply = true)
        val input = server(0, 0, 1).copy(postsAnalyzed = 0, recentReplies = listOf(reply, reply))
        val result = AnalyticsBlendPolicy.blend(input, emptyList(), today)
        assertEquals(120.0, result.avgViews!!, .001)
        assertEquals(4.0, result.avgEngagements!!, .001)
        assertEquals(1, result.livePosts)
    }

    private fun post(id: Int) = PostSummary("https://x.com/test/status/$id", "post", 100, 10, 0, 0, 0, 10,
        id.toLong(), "", "Test", "test", "")

    @Test fun cappedTimelineNeverDividesUncappedEngagementsByFiftyPosts() {
        val all = (1..60).map(::post)
        val input = server(6000, 600, 60).copy(recentPosts = all.take(50))
        for (archive in listOf(emptyList(), all)) {
            val result = AnalyticsBlendPolicy.blend(input.copy(historicalPosts = archive), emptyList())
            assertEquals(.1, result.engagementRate!!, .00001)
            assertEquals(if (archive.isEmpty()) 50 else 60, result.rate.publicCount)
        }
    }

    @Test fun latestObservationWinsWhenTheArchiveAndWeeklyPostOverlap() {
        val current = server(100, 10, 1).copy(recentPosts = listOf(post(1)), cachedAt = 200)
        val corrected = post(1).copy(engagements = 9, likes = 9, observedAt = 201)
        val result = AnalyticsBlendPolicy.blend(current.copy(historicalPosts = listOf(corrected)), emptyList())
        assertEquals(.09, result.engagementRate!!, .00001)
        assertEquals(1, result.posts.size)
    }

    @Test fun missingCountersAreNeitherZeroNorExtraEngagements() {
        val unknown = post(2).copy(viewsKnown = false, engagements = 5, likes = 5)
        val input = server(100, 15, 2).copy(recentPosts = listOf(post(1), unknown))
        val result = AnalyticsBlendPolicy.blend(input, emptyList())
        assertEquals(.1, result.engagementRate!!, .00001)
        assertEquals(1, result.rate.publicCount)
        assertEquals(100.0, result.avgViews!!, .001)
        val missing = AnalyticsBlendPolicy.blend(input.copy(recentPosts = listOf(unknown)), emptyList())
        assertEquals(null, missing.totalViews)
        assertEquals(null, missing.engagementRate)
        val zero = AnalyticsBlendPolicy.blend(input.copy(recentPosts = listOf(post(1).copy(views = 0))), emptyList())
        assertEquals(0L, zero.totalViews)
        assertEquals(null, zero.engagementRate)
    }

    @Test fun absentBridgeTotalsStayUnknownAfterCacheRoundTrip() {
        val input = server(100, 15, 2).copy(totalViewsKnown = false, totalEngagementsKnown = false)
        val decoded = com.tjg.twidget.core.NetworkResponseParsers.parseBridgeAnalytics(AnalyticsClient.serialize(input))
        val result = AnalyticsBlendPolicy.blend(decoded, emptyList())
        assertEquals(null, result.totalViews)
        assertEquals(null, result.avgEngagements)
        assertEquals(null, result.engagementRate)
    }

    @Test fun repliesContributeOnceToAllPublicMetrics() {
        val reply = post(2).copy(isReply = true, views = 200, likes = 5, engagements = 5)
        val input = server(100, 10, 1).copy(recentPosts = listOf(post(1)), recentReplies = listOf(reply),
            historicalPosts = listOf(reply, post(1)))
        val result = AnalyticsBlendPolicy.blend(input, emptyList())
        assertEquals(300L, result.totalViews)
        assertEquals(150.0, result.avgViews!!, .001)
        assertEquals(.05, result.engagementRate!!, .00001)
    }

    @Test fun disjointAndOutOfWindowCsvDaysCannotMakeARate() {
        val impressions = imported(today, 100, 0, 0).copy(engagements = null, postsCreated = null)
        val engagements = imported(today.minusDays(6), 0, 20, 2).copy(impressions = null)
        val rows = listOf(impressions, engagements, imported(today.minusDays(7), 100, 20, 2),
            imported(today.plusDays(1), 100, 20, 2))
        val result = AnalyticsBlendPolicy.blend(null, rows, today)
        assertEquals(listOf(impressions, engagements), rows.inWindow(today))
        assertEquals(null, result.engagementRate)
        assertEquals(null, result.avgViews)
        assertEquals(10.0, result.avgEngagements!!, .001)
    }

    private fun imported(
        date: LocalDate,
        impressions: Long,
        engagements: Long,
        posts: Long,
    ) = XAnalyticsMovement(
        date = date,
        newFollows = 0,
        unfollows = 0,
        impressions = impressions,
        engagements = engagements,
        postsCreated = posts,
    )

    private fun server(views: Long, engagements: Long, posts: Int) = PostAnalytics(
        userName = "test",
        followers = 100,
        postsAnalyzed = posts,
        windowDays = 7,
        totalViews = views,
        avgViews = views.toDouble() / posts,
        medianViews = views.toDouble() / posts,
        avgViewsPerFollower = 0.0,
        totalEngagements = engagements,
        avgEngagements = engagements.toDouble() / posts,
        medianEngagements = engagements.toDouble() / posts,
        avgEngagementsPerFollower = 0.0,
        engagementRate = engagements.toDouble() / views,
        best = null,
        worst = null,
        cachedAt = 0,
    )
}
