package com.tjg.twidget.analytics

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.core.NetworkResponseParsers
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.providers.VxTwitterClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VxFallbackInstrumentedTest {
    @Test fun sharedFeedUpdatesInteractionsWithoutErasingOtherCounters() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "vx_sample_test_${System.nanoTime()}"
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(if (name == "twidget_interactions") file else name, mode)
        }
        val handle = "vx_test_fixture"
        val now = System.currentTimeMillis() / 1000
        val owner = "1900000000000000001"
        val post = JSONObject().put("user_screen_name", handle).put("tweetID", "123").put("conversationID", "123")
            .put("retweetURL", JSONObject.NULL).put("date_epoch", now - 3600).put("fetched_on", now)
            .put("likes", 11).put("replies", 4).put("retweets", 5)
        val raw = JSONObject().put("screen_name", handle).put("id", owner.toLong()).put("fetched_on", now - 1)
            .put("followers_count", 123).put("following_count", 7).put("tweet_count", 42)
            .put("latest_tweets", JSONArray().put(post)).toString()
        try {
            VxTwitterClient.invalidateCompleted(handle)
            val data = VxTwitterClient.feed(handle, owner) { raw }
            val profile = VxTwitterClient.profile(data, ProfileStats(handle, handle, 1, 2, 3, 4,
                syncedAt = 0, userId = owner), now * 1000)
            assertEquals(123L, profile.followersCount)
            val sample = VxActivity.weekly(VxTwitterClient.feed(handle, owner) { error("duplicate fetch") },
                handle, owner, null, now * 1000)
            val stored = NetworkResponseParsers.parseBridgeAnalytics(JSONObject(AnalyticsClient.serialize(sample).toString()))
            assertEquals(11L, stored.sampleLeader?.likes)
            assertFalse(stored.totalViewsKnown)
            assertFalse(stored.totalEngagementsKnown)
            InteractionStore.merge(context, handle, InteractionData(posts = listOf(
                InteractionPost("123", (now - 3600) * 1000, (now - 10) * 1000, false,
                    InteractionCounts(likes = 3, views = 100, quotes = 2, bookmarks = 1)))))
            InteractionStore.recordAnalytics(context, handle, stored)
            val counts = InteractionStore.all(context, handle).posts.single().counts
            assertEquals(InteractionCounts(likes = 11, replies = 4, reposts = 5, views = 100, quotes = 2, bookmarks = 1), counts)
        } finally {
            VxTwitterClient.invalidateCompleted(handle)
            base.deleteSharedPreferences(file)
        }
    }
}
