package com.tjg.twidget.analytics

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.StreakSnapshot
import com.tjg.twidget.main.StreakCardPolicy
import com.tjg.twidget.main.StreakCardState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PostingStreakTimelineTest {
    private val today = LocalDate.now()
    private fun post(id: Int, daysAgo: Long) = JSONObject()
        .put("type", "status").put("id", id.toString()).put("conversation_id", id.toString())
        .put("author", JSONObject().put("screen_name", "example"))
        .put("url", "https://x.com/example/status/$id")
        .put("created_timestamp", today.minusDays(daysAgo).atStartOfDay(ZoneId.systemDefault()).toEpochSecond())

    private fun page(posts: List<JSONObject>, cursor: String = "") = JSONObject()
        .put("results", JSONArray(posts)).put("cursor", JSONObject().put("bottom", cursor)).toString()

    @Test fun busyReplyFeedDoesNotHideAnEmptyYesterdayAndToday() {
        var count = 0
        val analytics = WeeklyTimelineRepository.readFxTimeline("example", "12", withReplies = true) { url ->
            assertTrue(url.contains("with_replies=true"))
            page(List(100) { post(++count, 1).put("replying_to", "other") }, count.toString())
        }
        assertTrue(analytics.incomplete)
        assertEquals(200, analytics.statuses.size)
        val streak = WeeklyTimelineRepository.readFxTimeline("example", "12", withReplies = false) { url ->
            assertFalse(url.contains("with_replies"))
            assertTrue(url.contains("id%3A12/statuses"))
            page(listOf(post(1, 1).put("reposted_by", "example"), post(2, 1).put("replying_to", "other"),
                post(3, 2), post(4, 8)), "more")
        }
        assertFalse(streak.incomplete)
        val days = streak.statuses.mapNotNull {
            ActivityClient.fxActivityTimestamp(it, "example", streak.windowStartAt, streak.checkedAt)
        }.map { DailyStreakStore.localDayKey(it) }.toSet()
        assertEquals(setOf(today.minusDays(2).toString()), days)
        val snapshot = StreakSnapshot(DailyStreakStore.computeStreak(days, today), false, days.maxOrNull(),
            activityWindowStartAt = streak.windowStartAt, activityCheckedAt = streak.checkedAt,
            activityComplete = !streak.incomplete)
        assertEquals(0, snapshot.streak)
        assertEquals(StreakCardState.REVIVE, StreakCardPolicy.state(snapshot))
    }

    @Test fun anOldPinAndInterruptedContinuationDoNotProveInactivity() {
        val timeline = WeeklyTimelineRepository.readFxTimeline("example", "12", false) { url ->
            if ("cursor=next" in url) throw HttpTransport.HttpException(404, "missing continuation")
            page(listOf(post(1, 40), post(2, 1)), "next")
        }
        assertTrue(timeline.incomplete)
        assertEquals(2, timeline.statuses.size)
    }

    @Test fun aTruncatedFinalPageCannotMarkTheWeekComplete() {
        var n = 0
        val timeline = WeeklyTimelineRepository.readFxTimeline("example", "12", false) {
            page(List(80) { post(++n, if (n > 200) 9 else 1) }, if (n > 200) "" else "next$n")
        }
        assertTrue(timeline.incomplete)
        assertEquals(200, timeline.statuses.size)
    }

    @Test fun missingResultsAreNotAnEmptyWeek() {
        assertThrows(org.json.JSONException::class.java) {
            WeeklyTimelineRepository.readFxTimeline("example", "12", false) { "{}" }
        }
        assertFalse(WeeklyTimelineRepository.readFxTimeline("example", "12", false) { page(emptyList()) }.incomplete)
    }
}
