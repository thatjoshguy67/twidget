package com.tjg.twidget.analytics

import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.StreakSnapshot
import com.tjg.twidget.main.StreakCardPolicy
import com.tjg.twidget.main.StreakCardState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

class VxActivityTest {
    private fun post(id: Int) = JSONObject().put("user_screen_name", "Example")
        .put("tweetID", id.toString()).put("conversationID", id.toString())
        .put("retweetURL", JSONObject.NULL).put("date_epoch", 100 + id)

    private fun profile(vararg posts: JSONObject) = JSONObject().put("screen_name", "example")
        .put("id", 123).put("latest_tweets", JSONArray(posts.toList()))

    @Test fun sampleOnlyConfirmsOwnOriginalsInWindow() {
        val data = profile(post(1), post(1), post(2).put("retweetURL", "repost"),
            post(3).put("replyingToID", "42"), post(4).put("conversationID", "1"),
            post(5).put("user_screen_name", "other"), post(6).put("date_epoch", 99),
            post(7).put("date_epoch", 201), post(8).apply { remove("retweetURL") })
        assertEquals(setOf(101000L), VxActivity.parse(data, "EXAMPLE", "123", 100000, 200000))
        assertThrows(IllegalArgumentException::class.java) { VxActivity.parse(data, "example", "456", 0, 200000) }
        assertThrows(IllegalArgumentException::class.java) { VxActivity.parse(data, "other", "123", 0, 200000) }
    }

    @Test fun sampleIsOnlyUsedAfterFailureAndNeverProvesAbsence() {
        val live = ActivityClient.OriginalActivity(emptySet(), 1, 100, true)
        assertSame(live, ActivityClient.fxWithSample(100, { live }) { error("unexpected fallback") })
        val failed = IOException()
        val partial = ActivityClient.fxWithSample(100, { throw failed }) { setOf(10L) }
        assertFalse(partial.complete)
        assertEquals(setOf(10L), partial.timestamps)
        assertSame(failed, assertThrows(IOException::class.java) {
            ActivityClient.fxWithSample(100, { throw failed }) { emptySet() }
        })
    }

    @Test fun oldInstallRetainsCountUntilYesterdayIsCovered() {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val checked = today.minusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val days = (2L..6L).map { today.minusDays(it).toString() }.toSet()
        val previous = DailyStreakStore.previousCount(days, checked, true)
        assertEquals(5, previous)
        assertNull(DailyStreakStore.previousCount(emptySet(), checked, false))
        val stale = StreakSnapshot(0, false, days.maxOrNull(), activityComplete = true,
            activityWindowStartAt = 1, activityCheckedAt = checked, lastKnownStreak = previous)
        assertEquals(StreakCardState.UNKNOWN, StreakCardPolicy.state(stale))
        assertEquals(5, StreakCardPolicy.displayCount(stale, StreakCardPolicy.state(stale)))
        val current = stale.copy(activityCheckedAt = today.atStartOfDay(zone).toInstant().toEpochMilli())
        assertEquals(0, StreakCardPolicy.displayCount(current, StreakCardPolicy.state(current)))
        assertEquals(7, DailyStreakStore.computeStreak(days + today.minusDays(1).toString() + today.toString(), today))
    }
}
