package com.tjg.twidget.analytics

import com.tjg.twidget.core.optStringOrEmpty
import android.content.Context
import com.tjg.twidget.core.AnalyticsPaging
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.core.SharedRequestCache
import com.tjg.twidget.data.SecureCredentialStore
import com.tjg.twidget.providers.TwitterApisClient
import com.tjg.twidget.providers.FxTwitterClient
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.security.MessageDigest

/** Read-only weekly provider data shared by analytics and streak detection. No credentials are cached. */
internal object WeeklyTimelineRepository {
    private const val ANALYTICS_PAGE_SIZE = 100
    private const val MAX_ANALYTICS_PAGES = 10
    private const val MAX_ANALYTICS_STATUSES = 200
    private const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
    private val cache = SharedRequestCache<Timeline>(60_000L)
    data class Timeline(val statuses: List<JSONObject>, val windowStartAt: Long, val checkedAt: Long, val incomplete: Boolean)

    fun invalidateCompleted(username: String) {
        val suffix = ":${username.trim().trimStart('@').lowercase(Locale.US)}"
        com.tjg.twidget.providers.VxTwitterClient.invalidateCompleted(username)
        cache.invalidateCompleted { it.endsWith(suffix) }
    }

    // Keep the handle last so a manual refresh invalidates both feeds. Replies
    // count toward the analytics sample but must not crowd out posting days.
    private fun fxKey(username: String, userId: String, withReplies: Boolean) =
        "fx:$withReplies:${FxTwitterClient.identity(username, userId)}:${username.lowercase(Locale.US)}"

    fun existingFxAnalytics(username: String, userId: String): Timeline? =
        cache.existing(fxKey(username, userId, withReplies = true), waitMillis = 4_000)

    fun fxTwitter(username: String, userId: String = "", withReplies: Boolean = true): Timeline =
        cache.get(fxKey(username, userId, withReplies)) {
            readFxTimeline(username, userId, withReplies) { url ->
                HttpTransport.requireSuccess(HttpTransport.get(ReportOperation.FX_TIMELINE, url), "FxTwitter timeline")
            }
        }

    internal fun readFxTimeline(username: String, userId: String, withReplies: Boolean, read: (String) -> String): Timeline {
        val now = System.currentTimeMillis()
        val weekAgo = now - WEEK_MS
        val statuses = mutableListOf<JSONObject>()
        val seenIds = mutableSetOf<String>()
        val seenCursors = mutableSetOf<String>()
        var cursor = ""
        var pages = 0
        while (pages < MAX_ANALYTICS_PAGES && statuses.size < MAX_ANALYTICS_STATUSES) {
            // The provider's `since` filter can return 404. Bound and filter
            // the retrieved pages locally, just like the bridge.
            val url = FxTwitterClient.timelineUrl(username, userId, ANALYTICS_PAGE_SIZE, cursor, withReplies)
            val body = try {
                read(url)
            } catch (error: Exception) {
                // Retain verified earlier pages without treating the gap as inactivity.
                val missingCursor = error is HttpTransport.HttpException && error.code == 404
                if (!Thread.currentThread().isInterrupted && cursor.isNotBlank() && statuses.isNotEmpty() &&
                    (missingCursor || (!withReplies && ActivityClient.isTemporaryFailure(error)))) break
                throw error
            }
            // A blank response or a missing results array cannot prove inactivity.
            val root = JSONObject(body)
            if (root.optInt("code", 200) >= 400) {
                throw HttpTransport.HttpException(root.getInt("code"), "FxTwitter timeline failed")
            }
            pages++
            val results = root.getJSONArray("results")
            val page = List(results.length()) { index -> results.getJSONObject(index) }
            for (status in page) {
                val id = status.optStringOrEmpty("id")
                if (id.isNotBlank() && !seenIds.add(id)) continue
                // Do not claim coverage from the tail of a page we discarded.
                if (statuses.size == MAX_ANALYTICS_STATUSES) return Timeline(statuses, weekAgo, now, incomplete = true)
                statuses += status
            }
            // The first row may be an old pinned post, so use the final dated
            // row as the page boundary instead of stopping on any old item.
            val nextCursor = root.optJSONObject("cursor")?.optStringOrEmpty("bottom").orEmpty()
            if (nextCursor.isBlank() || (page.isNotEmpty() && statuses.size > 1 &&
                    AnalyticsPaging.reachedWindowBoundary(page.map(AnalyticsClient::fxTimestamp), weekAgo))) {
                return Timeline(statuses, weekAgo, now, incomplete = false)
            }
            if (page.isEmpty() || !seenCursors.add(nextCursor)) break
            cursor = nextCursor
        }
        return Timeline(statuses, weekAgo, now, incomplete = true)
    }

    fun twitterApis(context: Context, username: String): Timeline {
        val credential = SecureCredentialStore.read(context, SecureCredentialStore.TWITTERAPIS_API_KEY)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(credential.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return cache.get("twitterapis:$fingerprint:${username.lowercase(Locale.US)}") {
            val now = System.currentTimeMillis()
            val start = now - WEEK_MS
            val result = AnalyticsClient.collectTwitterApisTimeline(start) { TwitterApisClient.fetchTimelinePage(context, username, it) }
            Timeline(result.tweets, start, now, result.incomplete)
        }
    }
}
