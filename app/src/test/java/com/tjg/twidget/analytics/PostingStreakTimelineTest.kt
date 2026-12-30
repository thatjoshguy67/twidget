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

    @Test fun interruptedStreakRetainsOnlyConfirmedOriginalsAndDoesNotProveAbsence() {
        for (failure in listOf(HttpTransport.HttpException(500, "unavailable"), java.net.SocketTimeoutException())) {
            val timeline = WeeklyTimelineRepository.readFxTimeline("example", "12", false) { url ->
                if ("cursor=next" in url) throw failure
                page(listOf(post(1, 1), post(2, 2).put("replying_to", "other")), "next")
            }
            assertTrue(timeline.incomplete)
            val recovered = ActivityClient.fxWithSample(timeline.checkedAt, { throw failure }) {
                ActivityClient.fxOriginals("example", timeline)
            }
            assertFalse(recovered.complete)
            assertEquals(setOf(AnalyticsClient.fxTimestamp(post(1, 1))), recovered.timestamps)
            assertSame(failure, assertThrows(Exception::class.java) {
                WeeklyTimelineRepository.readFxTimeline("example", "12", false) { throw failure }
            })
        }
    }

    @Test fun timeoutRetriesOneSmallPageAndOnlyConfirmsOwnOriginals() {
        var calls = 0
        val now = System.currentTimeMillis()
        val failure = assertThrows(java.net.SocketTimeoutException::class.java) {
            ActivityClient.fxWithSample(now, { throw java.net.SocketTimeoutException() }) {
                throw HttpTransport.HttpException(500, "unavailable")
            }
        }
        val partial = ActivityClient.retryFxTimeout(failure, "example", "12", now) { url ->
            calls++
            assertTrue(url.endsWith("id%3A12/statuses?count=20"))
            page(listOf(post(1, 1), post(2, 2).put("replying_to", "someone"),
                post(3, 3).put("reposted_by", "example"), post(4, 8),
                post(5, 2).put("author", JSONObject().put("screen_name", "other"))), "more")
        }
        assertEquals(1, calls)
        assertFalse(partial.complete)
        assertEquals(setOf(AnalyticsClient.fxTimestamp(post(1, 1))), partial.timestamps)
    }

    @Test fun emptyOrFailedRetryPreservesTimeoutAndRespectsCancellationAndBackoff() {
        val timeout = java.net.SocketTimeoutException()
        for (response in listOf(page(emptyList()), "{}", "bad json", page(listOf(post(1, 1).put("replying_to", "someone"))))) {
            assertSame(timeout, assertThrows(Exception::class.java) {
                ActivityClient.retryFxTimeout(timeout, "example", "", System.currentTimeMillis()) { response }
            })
        }
        for (failure in listOf(HttpTransport.HttpException(429, "limited"), HttpTransport.HttpException(504, "wait", 30),
                HttpTransport.HttpException(500, "unavailable"))) {
            assertSame(failure, assertThrows(Exception::class.java) {
                ActivityClient.retryFxTimeout(failure, "example", "", 1) { throw AssertionError("unexpected request") }
            })
        }
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            ActivityClient.retryFxTimeout(timeout, "example", "", 1) { throw java.util.concurrent.CancellationException() }
        }
    }

    @Test fun temporaryOutageCanReuseRecentEvidenceWithoutRefreshingCoverage() {
        val saved = StreakSnapshot(3, true, today.toString(), activityCheckedAt = 100, activityComplete = true)
        assertEquals(saved.copy(activityComplete = false), ActivityClient.recentFallback(saved, 200))
        assertNull(ActivityClient.recentFallback(saved, 3_600_101))
        assertNull(ActivityClient.recentFallback(saved.copy(streak = 0, activityComplete = false), 200))
        assertFalse(ActivityClient.isTemporaryFailure(HttpTransport.HttpException(403, "private")))
        assertFalse(ActivityClient.isTemporaryFailure(HttpTransport.HttpException(429, "limited")))
    }

    @Test fun completedReadsNeverStartOrReviveInvalidatedRequests() {
        val cache = com.tjg.twidget.core.SharedRequestCache<Int>(60_000)
        assertNull(cache.existing("example", 0))
        cache.get("example") {
            assertNull(cache.existing("example", 0))
            42
        }
        assertEquals(42, cache.existing("example", 0))
        assertNull(cache.existing("other", 0))
        cache.invalidateCompleted { true }
        assertNull(cache.existing("example", 0))
    }

    @Test fun streakCanJoinASlowerAnalyticsRequestWithoutFetchingAgain() {
        val cache = com.tjg.twidget.core.SharedRequestCache<Int>(60_000)
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val worker = kotlin.concurrent.thread {
            cache.get("example") {
                started.countDown()
                release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                42
            }
        }
        try {
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertNull(cache.existing("example", 1))
            release.countDown()
            assertEquals(42, cache.existing("example", 4_000))
        } finally {
            release.countDown()
            worker.join()
        }
    }

    @Test fun firstStreakOutageCanRecoverFromWeeklyPostsWithoutInventingCoverage() {
        val now = System.currentTimeMillis()
        val original = AnalyticsClient.parseFxPost(post(123, 1)).copy(observedAt = now - 1000)
        val weekly = AnalyticsClient.analyticsFromPosts("Example", 10, 1, true, listOf(original), cachedAt = now)
        val invalid = listOf(original.copy(isReply = true), original.copy(replyToId = "42"),
            original.copy(conversationId = "42"), original.copy(authorUserName = "other"),
            original.copy(url = "https://x.com/other/status/123"), original.copy(observedAt = now + 1),
            original.copy(timestamp = now - 8 * 86_400_000L), original.copy(observedAt = 0))
        val recovered = ActivityClient.cachedOriginals(weekly, "example", now)!!
        assertEquals(setOf(original.timestamp), recovered.timestamps)
        assertEquals(now - 1000, recovered.checkedAt)
        assertFalse(recovered.complete)
        assertNull(ActivityClient.cachedOriginals(weekly.copy(recentPosts = invalid), "example", now))
        assertNull(ActivityClient.cachedOriginals(weekly.copy(userName = "other"), "example", now))
        assertNull(ActivityClient.cachedOriginals(null, "example", now))
    }

    @Test fun missingResultsAreNotAnEmptyWeek() {
        assertThrows(org.json.JSONException::class.java) {
            WeeklyTimelineRepository.readFxTimeline("example", "12", false) { "{}" }
        }
        assertFalse(WeeklyTimelineRepository.readFxTimeline("example", "12", false) { page(emptyList()) }.incomplete)
    }
}
