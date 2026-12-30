package com.tjg.twidget.analytics

import android.content.Context
import com.tjg.twidget.core.ActivityPostPolicy
import com.tjg.twidget.core.FxStatusCandidate
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.core.ProviderFallback
import com.tjg.twidget.data.BridgeEndpoint
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.StreakSnapshot
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.providers.FxTwitterClient
import com.tjg.twidget.providers.TwitterApisClient
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.json.JSONObject

/** Detects original-tweet activity days for streak tracking. */
object ActivityClient {
    private const val PREFS = "twidget_activity_refresh"
    private const val STALE_MS = 60 * 60 * 1000L
    private const val TWITTERAPIS_STALE_MS = 6 * 60 * 60 * 1000L
    private const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L

    fun refresh(context: Context, username: String, reportFailure: Boolean = false): StreakSnapshot {
        val clean = TwidgetStore.canonicalAccount(context, username)
        val generation = TwidgetStore.accountGeneration(context, clean)
        val now = System.currentTimeMillis()
        val activity = runCatching { fetchActivity(context, clean, now) }.getOrElse {
            if (Thread.currentThread().isInterrupted || it is java.util.concurrent.CancellationException) throw it
            if (isTemporaryFailure(it)) {
                val saved = TwidgetStore.withAccountGeneration(context, clean, generation) {
                    DailyStreakStore.snapshot(context, clean)
                }
                // Never advance coverage or overwrite the last observation on an outage.
                val failedAt = System.currentTimeMillis()
                recentFallback(saved, failedAt)?.let { snapshot -> return snapshot }
                // The first streak check can fail even after weekly analytics succeeded.
                // Reuse positive evidence only, retaining its original observation time.
                if (TwidgetStore.settings(context).dataSource == TwidgetStore.DATA_SOURCE_FXTWITTER) {
                    cachedOriginals(AnalyticsClient.cached(context, clean), clean, failedAt)?.let { partial ->
                        return@getOrElse partial
                    }
                    if (reportFailure) {
                        val id = TwidgetStore.currentStats(context, clean).userId
                        return@getOrElse retryFxTimeout(it, clean, id, failedAt) { url ->
                            HttpTransport.requireSuccess(HttpTransport.get(
                                ReportOperation.FX_TIMELINE, url, connectTimeoutMs = 1_500, readTimeoutMs = 3_000,
                            ), "FxTwitter timeline")
                        }
                    }
                }
            }
            if (reportFailure) throw it
            OriginalActivity(emptySet(), now - WEEK_MS, now, complete = false)
        }
        return TwidgetStore.withAccountGeneration(context, clean, generation) {
            DailyStreakStore.mergeOriginalActivity(
                context = context,
                username = clean,
                timestamps = activity.timestamps,
                windowStartAt = activity.windowStartAt,
                checkedAt = activity.checkedAt,
                complete = activity.complete,
            )
            val key = refreshKey(context, clean)
            prefs(context).edit().putLong("attempt_$key", now).apply {
                if (activity.complete) putLong(key, now)
            }.apply()
            val snapshot = DailyStreakStore.snapshot(context, clean)
            if (activity.complete) snapshot else snapshot.copy(activityComplete = false)
        }
    }

    // A small first page can still arrive when the full timeline times out.
    // Never paginate this retry or infer inactivity from a sample.
    internal fun retryFxTimeout(
        failure: Throwable, username: String, userId: String, now: Long, read: (String) -> String,
    ): OriginalActivity {
        val timedOut = failure is java.net.SocketTimeoutException ||
            (failure is HttpTransport.HttpException && (failure.code == 408 || failure.code == 504) &&
                failure.retryAfterSeconds == null)
        if (!timedOut || Thread.currentThread().isInterrupted) throw failure
        return try {
            val root = JSONObject(read(FxTwitterClient.timelineUrl(username, userId, count = 20)))
            check(root.optInt("code", 200) == 200)
            val results = root.getJSONArray("results")
            val start = now - WEEK_MS
            val requested = username.lowercase(Locale.US)
            val originals = buildSet {
                for (index in 0 until results.length()) {
                    val post = results.optJSONObject(index) ?: continue
                    fxActivityTimestamp(post, requested, start, now)?.let(::add)
                }
            }
            check(originals.isNotEmpty())
            OriginalActivity(originals, start, now, complete = false)
        } catch (error: Exception) {
            if (error is java.util.concurrent.CancellationException || error is InterruptedException ||
                Thread.currentThread().isInterrupted) throw error
            throw failure
        }
    }

    internal fun cachedOriginals(data: PostAnalytics?, username: String, now: Long): OriginalActivity? {
        if (data == null || !data.userName.equals(username, ignoreCase = true)) return null
        val start = now - WEEK_MS
        val originals = data.recentPosts.filter { post ->
            val id = post.url.substringBefore('?').substringAfterLast('/')
            post.authorUserName.equals(username, ignoreCase = true) &&
                post.url.contains("/$username/status/", ignoreCase = true) &&
                id.isNotEmpty() && id.all { it in '0'..'9' } &&
                !post.isReply && post.replyToId.isBlank() &&
                (post.conversationId.isBlank() || post.conversationId == id) &&
                post.timestamp in start..now && post.observedAt in post.timestamp..now
        }
        if (originals.isEmpty()) return null
        return OriginalActivity(originals.mapTo(mutableSetOf()) { it.timestamp }, start,
            originals.maxOf { it.observedAt }, complete = false)
    }

    internal fun recentFallback(saved: StreakSnapshot, now: Long): StreakSnapshot? =
        saved.takeIf {
            it.activityCheckedAt > 0 && now - it.activityCheckedAt in 0..STALE_MS &&
                (it.streak > 0 || it.activityComplete)
        }?.copy(activityComplete = false)

    internal fun isTemporaryFailure(error: Throwable): Boolean = when (error) {
        is HttpTransport.HttpException -> error.code == 408 || error.code in 500..599
        is java.net.SocketTimeoutException -> true
        else -> false
    }

    fun isStale(context: Context, username: String): Boolean {
        val clean = username.trim().trimStart('@').lowercase(Locale.US)
        val staleAfter = if (TwidgetStore.settings(context).dataSource == TwidgetStore.DATA_SOURCE_TWITTERAPIS) {
            TWITTERAPIS_STALE_MS
        } else {
            STALE_MS
        }
        val key = refreshKey(context, clean)
        val store = prefs(context)
        val now = System.currentTimeMillis()
        if (now - store.getLong("attempt_$key", 0L) < 60_000L) return false
        val last = store.getLong(key, 0L)
        return last == 0L || now - last > staleAfter
    }

    fun snapshot(context: Context, username: String): StreakSnapshot =
        DailyStreakStore.snapshot(context, username.trim().trimStart('@'))

    internal data class OriginalActivity(
        val timestamps: Set<Long>,
        val windowStartAt: Long,
        val checkedAt: Long,
        val complete: Boolean,
    )

    private fun fetchActivity(context: Context, username: String, now: Long): OriginalActivity {
        val settings = TwidgetStore.settings(context)
        val endpoint = TwidgetStore.bridgeEndpoint(settings)
        return when (settings.dataSource) {
            TwidgetStore.DATA_SOURCE_FXTWITTER -> ProviderFallback.directThenOptionalFallback(
                direct = {
                    val id = TwidgetStore.currentStats(context, username).userId
                    fxWithSample(now, { fetchFxTwitterActivity(username, id) }) {
                        // Analytics may already have fetched the other feed. Only original
                        // posts are evidence here, never the absence of posts among replies.
                        val weekly = WeeklyTimelineRepository.existingFxAnalytics(username, id)
                        val originals = weekly?.let { fxOriginals(username, it) }.orEmpty()
                        originals.ifEmpty { VxActivity.fetch(username, id, now - WEEK_MS, now) }
                    }
                },
                fallback = if (settings.shareHistory) ({ fetchBridgeActivity(context, username, endpoint, now) }) else null,
            )
            TwidgetStore.DATA_SOURCE_TWITTERAPIS -> ProviderFallback.directThenOptionalFallback(
                direct = { fetchTwitterApisActivity(context, username, now) },
                fallback = { fetchBridgeActivity(context, username, endpoint, now) },
            )
            else -> fetchBridgeActivity(context, username, endpoint, now)
        }
    }

    private fun fetchBridgeActivity(
        context: Context,
        username: String,
        endpoint: BridgeEndpoint,
        now: Long,
    ): OriginalActivity {
        val encoded = URLEncoder.encode(username, StandardCharsets.UTF_8.name())
        val body = read("${endpoint.url}/analytics/$encoded", endpoint.token)
        val analytics = JSONObject(body)
        val weekAgo = now - WEEK_MS
        val timestamps = buildSet {
            val activity = analytics.optJSONArray("activityTimestamps") ?:
                analytics.optJSONObject("dashboardStats")?.optJSONArray("originalPostTimestamps")
            if (activity != null) {
                for (index in 0 until activity.length()) {
                    activity.optLong(index).takeIf { it in weekAgo..now }?.let(::add)
                }
            } else {
                analytics.optJSONObject("best")?.optLong("ts")?.takeIf { it in weekAgo..now }?.let(::add)
                analytics.optJSONObject("worst")?.optLong("ts")?.takeIf { it in weekAgo..now }?.let(::add)
            }
        }
        return OriginalActivity(
            timestamps,
            weekAgo,
            analytics.optLong("cachedAt", now),
            complete = if (analytics.has("activityTimestamps")) analytics.optBoolean("activityComplete", false)
                else analytics.optJSONObject("dashboardStats")?.optBoolean("complete", false) == true,
        )
    }

    private fun fetchTwitterApisActivity(context: Context, username: String, now: Long): OriginalActivity {
        val timeline = WeeklyTimelineRepository.twitterApis(context, username)
        val timestamps = timeline.statuses.mapNotNull { tweet ->
            AnalyticsClient.parseTwitterApisPost(tweet, username, timeline.windowStartAt, timeline.checkedAt)?.timestamp
        }.toSet()
        return OriginalActivity(timestamps, timeline.windowStartAt, timeline.checkedAt, complete = !timeline.incomplete)
    }

    internal fun fxWithSample(
        now: Long,
        primary: () -> OriginalActivity,
        sample: () -> Set<Long>,
    ): OriginalActivity = ProviderFallback.directThenOptionalFallback(primary) {
        val posts = sample()
        check(posts.isNotEmpty())
        OriginalActivity(posts, now - WEEK_MS, now, complete = false)
    }

    private fun fetchFxTwitterActivity(username: String, userId: String): OriginalActivity {
        val timeline = WeeklyTimelineRepository.fxTwitter(
            username, userId, withReplies = false,
        )
        return OriginalActivity(fxOriginals(username, timeline), timeline.windowStartAt, timeline.checkedAt, complete = !timeline.incomplete)
    }

    internal fun fxOriginals(username: String, timeline: WeeklyTimelineRepository.Timeline): Set<Long> {
        val requested = username.lowercase(Locale.US)
        return timeline.statuses.mapNotNull {
            fxActivityTimestamp(it, requested, timeline.windowStartAt, timeline.checkedAt)
        }.toSet()
    }

    internal fun fxActivityTimestamp(
        status: JSONObject,
        username: String,
        weekAgo: Long,
        now: Long,
    ): Long? {
        val candidate = FxStatusCandidate(
            type = status.optString("type"),
            authorUsername = status.optJSONObject("author")?.optString("screen_name").orEmpty(),
            url = status.optString("url"),
            timestamp = AnalyticsClient.fxTimestamp(status),
            id = status.optString("id"),
            conversationId = status.optString("conversation_id"),
            isRepost = AnalyticsClient.hasValue(status, "reposted_by"),
            isReply = AnalyticsClient.hasValue(status, "replying_to") ||
                AnalyticsClient.hasValue(status, "in_reply_to_status_id") ||
                AnalyticsClient.hasValue(status, "in_reply_to_status_id_str"),
        )
        return if (ActivityPostPolicy.isOwnOriginalInWindow(candidate, username, weekAgo, now)) {
            candidate.timestamp
        } else {
            null
        }
    }

    internal fun parseTwitterApisActivityTimestamp(
        tweet: JSONObject,
        requestedUsername: String,
        weekAgo: Long,
        now: Long,
    ): Long? = AnalyticsClient.parseTwitterApisPost(tweet, requestedUsername, weekAgo, now)?.timestamp

    private fun read(url: String, token: String): String {
        val headers = if (token.isBlank()) emptyMap() else mapOf(
            "Authorization" to "Bearer $token",
            "X-Rettiwt-Api-Key" to token,
        )
        return HttpTransport.requireSuccess(HttpTransport.get(ReportOperation.BRIDGE_ACTIVITY, url, headers), "Activity")
    }

    internal fun clearRefreshTimestamps(context: Context, username: String) {
        val account = username.lowercase(Locale.US)
        val edit = prefs(context).edit()
        for (source in listOf(TwidgetStore.DATA_SOURCE_DEFAULT, TwidgetStore.DATA_SOURCE_SELF_HOSTED,
            TwidgetStore.DATA_SOURCE_X_API, TwidgetStore.DATA_SOURCE_TWITTERAPIS, TwidgetStore.DATA_SOURCE_FXTWITTER)) {
            val key = "refresh_${source}_$account"
            edit.remove(key).remove("attempt_$key")
        }
        edit.apply()
    }

    private fun refreshKey(context: Context, username: String) =
        "refresh_${TwidgetStore.settings(context).dataSource}_${username.lowercase(Locale.US)}"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
