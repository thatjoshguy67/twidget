package com.tjg.twidget.analytics

import org.junit.Assert.*
import org.junit.Test

class ReviewPostRetentionTest {
    private fun post(id: Int) = PostSummary("https://x.com/test/status/$id", "post", id.toLong(),0,0,0,0,0,id.toLong(),"","Test","test","")
    private fun analytics(posts: List<PostSummary>, now: Long = 1000) = AnalyticsClient.analyticsFromPosts("test",100,posts.size,false,posts,cachedAt=now)
    @Test fun retainsMissingPostsUntilAnEleventhEvictsOldest() {
        val first = analytics((1..10).map(::post))
        val retained = first.copy(reviewPosts = ReviewPostRetention.merge(first,null))
        val empty = analytics(emptyList(), 2000)
        assertEquals((10 downTo 1).map { post(it).url }, ReviewPostRetention.merge(empty,retained).map { it.url })
        assertTrue(ReviewPostRetention.merge(empty,retained).all { it.observedAt == 1000L })
        val next = ReviewPostRetention.merge(analytics(listOf(post(11)),3000),retained)
        assertEquals((11 downTo 2).map { post(it).url },next.map { it.url })
        assertEquals(3000L,next.first().observedAt)
        assertEquals(1000L,next.last().observedAt)
    }
    @Test fun retainedCountsAndObservationTimesSurviveCacheRoundTrip() {
        val base = analytics(listOf(post(1)))
        val retained = base.copy(reviewPosts = ReviewPostRetention.merge(base,null))
        val restored = com.tjg.twidget.core.NetworkResponseParsers.parseBridgeAnalytics(AnalyticsClient.serialize(retained))
        assertEquals(retained.reviewPosts,restored.reviewPosts)
    }
    @Test fun updatesExistingPostWithoutDuplicatingOrMixingAccounts() {
        val old = analytics(listOf(post(1)))
        val current = analytics(listOf(post(1).copy(views=99)),2000)
        val result=ReviewPostRetention.merge(current,old)
        assertEquals(1,result.size); assertEquals(99L,result.single().views)
        assertEquals(2000L,result.single().observedAt)
        assertTrue(ReviewPostRetention.merge(analytics(emptyList()).copy(userName="other"),old).isEmpty())
    }

    @Test fun statusAliasesKeepTheNewestObservationAndDoNotAdvanceOnReplay() {
        val day = 86_400_000L
        val first = post(12345).copy(views = 200, observedAt = day)
        val next = first.copy(url = "https://twitter.com/test/status/12345?s=20", views = 180, observedAt = 2 * day)
        val data = analytics(listOf(first, next), 3 * day)
        assertEquals(1, data.postsAnalyzed)
        assertEquals(next, data.recentPosts.single())
        val archived = data.copy(historicalPosts = listOf(first))
        assertEquals(180L, AnalyticsBlendPolicy.blend(archived, emptyList()).totalViews)
        assertEquals(next, ReviewPostRetention.merge(archived, null).single())
        val old = PostObservationHistory.record(null, analytics(listOf(first), day), day)
        val recorded = PostObservationHistory.record(old, archived, 3 * day)
        val replay = PostObservationHistory.record(recorded, archived.copy(cachedAt = 4 * day), 4 * day)
        assertEquals(listOf(day, 2 * day), PostObservationHistory.read(replay, next.url, 4 * day).map { it.at })
        assertEquals(1, replay.length())
    }

    @Test fun missingCountersDoNotRankOrEnterNegativeAdvice() {
        val day = 86_400_000L
        val now = 4 * day
        val quiet = post(1).copy(views = 5, likes = 0, engagements = 0)
        val peers = listOf(2,3).map { post(it).copy(views = 100, likes = 10, engagements = 10) }
        fun eligible(row: PostSummary, at: Long = now) =
            TweetPerformanceExplainer.quietTweetEligible(row, analytics(peers + row, now), at)
        assertTrue(eligible(quiet))
        assertFalse(eligible(quiet, now + 10 * day))
        assertFalse(eligible(quiet.copy(viewsKnown = false)))
        val missing = quiet.copy(quotesKnown = false)
        assertFalse(eligible(missing))
        assertNotEquals(missing, analytics(peers + missing, now).worst)
        assertNull(analytics(listOf(peers.first(), missing), now).worst)
        assertNull(analytics(listOf(missing), now).best)
    }
}
