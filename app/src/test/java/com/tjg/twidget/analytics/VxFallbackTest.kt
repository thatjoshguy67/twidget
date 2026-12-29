package com.tjg.twidget.analytics

import com.tjg.twidget.core.NetworkResponseParsers
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.SharedProfileDetails
import com.tjg.twidget.providers.VxTwitterClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VxFallbackTest {
    private val now = 1_800_000_000_000L
    private val at = now - 60000
    private val previous = ProfileStats("Name", "Example", 10, 20, 30, 42, isVerified = true,
        userId = "123", syncedAt = at - 1000, profileDetails = SharedProfileDetails(bannerImage = "banner"))

    private fun post(id: Int) = JSONObject().put("tweetID", id.toString()).put("conversationID", id.toString())
        .put("user_screen_name", "example").put("retweetURL", JSONObject.NULL)
        .put("date_epoch", at / 1000 - 3600).put("fetched_on", at / 1000)
        .put("likes", id).put("replies", 0).put("retweets", 3).put("text", "sample")

    private fun feed() = JSONObject().put("id", 123).put("screen_name", "Example")
        .put("fetched_on", at / 1000).put("followers_count", 12).put("following_count", 23)
        .put("tweet_count", 35).put("description", "updated").put("protected", false)
        .put("latest_tweets", JSONArray().put(post(1)).put(post(2).put("conversationID", "1"))
            .put(post(3).put("retweetURL", "repost")).put(post(4).put("user_screen_name", "other"))
            .put(post(5).put("likes", JSONObject.NULL)).put(post(6).put("date_epoch", at / 1000 - 800000)))

    @Test fun shareOneResponseButVerifyEveryReaderAndInvalidateOnPull() {
        var reads = 0
        fun read() = VxTwitterClient.feed("example", "123") { reads++; feed().toString() }
        VxTwitterClient.invalidateCompleted("example")
        try {
            val profile = VxTwitterClient.profile(read(), previous, now)
            assertEquals(12L, profile.followersCount)
            assertEquals(23L, profile.followingsCount)
            assertEquals(35L, profile.statusesCount)
            assertEquals(42L, profile.likeCount)
            assertEquals(true, profile.isVerified)
            assertEquals("updated", profile.profileDetails.bio)
            assertEquals("banner", profile.profileDetails.bannerImage)
            assertEquals(at, profile.syncedAt)
            assertTrue(VxActivity.parse(read(), "example", "123", now - 86400000, now).isNotEmpty())
            assertTrue(VxActivity.weekly(read(), "example", "123", null, now).isSampled)
            assertThrows(IllegalArgumentException::class.java) {
                VxTwitterClient.feed("Example", "999") { error("cache miss") }
            }
            assertEquals(1, reads)
            WeeklyTimelineRepository.invalidateCompleted("@EXAMPLE")
            read()
            assertEquals(2, reads)
        } finally {
            VxTwitterClient.invalidateCompleted("example")
        }
    }

    @Test fun staleOrIncompleteCountsCannotReplaceProfile() {
        for (bad in listOf(feed().put("tweet_count", -1), feed().put("following_count", JSONObject.NULL),
            feed().put("fetched_on", now / 1000 + 10), feed().put("fetched_on", at / 1000 - 5),
            feed().put("screen_name", "other"), feed().put("id", 456))) {
            assertThrows(IllegalArgumentException::class.java) { VxTwitterClient.profile(bad, previous, now) }
        }
    }

    @Test fun partialCountersAndReplyClassificationSurviveStorage() {
        val sample = VxActivity.weekly(feed(), "Example", "123", null, now)
        val result = NetworkResponseParsers.parseBridgeAnalytics(AnalyticsClient.serialize(sample))
        assertEquals(at, result.cachedAt)
        assertEquals(2, result.recentPosts.size)
        assertEquals(1, result.recentReplies.size)
        assertEquals(3, result.sampledPosts.size)
        assertEquals("https://x.com/Example/status/2", result.sampleLeader?.url)
        assertNull(result.best)
        assertNull(result.worst)
        assertTrue(result.isSampled)
        assertFalse(result.totalViewsKnown)
        assertFalse(result.totalEngagementsKnown)
        assertTrue(result.sampledPosts.all { !it.viewsKnown && !it.quotesKnown && it.bookmarks == null })
        assertEquals(1, result.sampledPosts.count { !it.likesKnown })
        assertSame(result, VxActivity.weekly(feed(), "Example", "123", result, now))
        assertThrows(IllegalArgumentException::class.java) {
            VxActivity.weekly(feed(), "Example", "123", result.copy(cachedAt = at + 1000), now)
        }
    }

    @Test fun postMeasurementsCanFollowTheProfileByASecond() {
        val data = feed().put("fetched_on", at / 1000 - 1)
        val result = VxActivity.weekly(data, "Example", "123", null, now)
        assertEquals(at, result.cachedAt)
        assertEquals(3, result.sampledPosts.size)
    }

    @Test fun completeObservationCannotBeReplacedByPartialCounters() {
        val sample = VxActivity.weekly(feed(), "Example", "123", null, now)
        val old = sample.recentPosts.first().copy(views = 100, viewsKnown = true, quotesKnown = true,
            likes = 0, bookmarks = 4, observedAt = at - 1000)
        val prior = AnalyticsClient.analyticsFromPosts("Example", 10, 1, false, listOf(old), cachedAt = at - 1000)
        val result = VxActivity.weekly(feed(), "Example", "123", prior, now)
        assertEquals(old, result.recentPosts.first { it.identity == old.identity })
        assertEquals(1L, result.sampledPosts.first { it.identity == old.identity }.likes)
        assertEquals(100L, AnalyticsBlendPolicy.blend(result, emptyList()).totalViews)
    }
}
