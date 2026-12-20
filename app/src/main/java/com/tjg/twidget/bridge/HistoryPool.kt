package com.tjg.twidget.bridge

import android.content.Context
import com.tjg.twidget.analytics.InteractionData
import com.tjg.twidget.analytics.InteractionStore
import com.tjg.twidget.analytics.XAnalyticsMovement
import com.tjg.twidget.analytics.mergeInteractions
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.core.NetworkResponseParsers
import com.tjg.twidget.data.BridgeEndpoint
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.data.TwidgetSettings
import com.tjg.twidget.core.json
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Opt-in shared history pool. When enabled, each tracked account is registered
 * with the Twidget bridge (which sources the ongoing numbers itself) and the
 * pooled per-day history is merged back into local charts. Ordinary local
 * samples are never uploaded. An explicit X Analytics import sends only the
 * CSV movements, which the bridge independently validates against live and
 * stored follower snapshots before admitting any gap days.
 */
object HistoryPool {
    private const val POOL_PREFS = "twidget_pool"
    private const val RETRY_DELAY_MS = 15 * 60 * 1000L
    private const val SYNC_INTERVAL_MS = 60 * 60 * 1000L

    fun enrich(context: Context, stats: ProfileStats, settings: TwidgetSettings, endpoint: BridgeEndpoint, force: Boolean = false): ProfileStats {
        if (!settings.shareHistory) return stats
        if (stats.isPrivate == true) return stats
        val username = stats.userName.trim().trimStart('@')
        if (username.isBlank()) return stats
        // saveStats must publish the rename before the new handle owns companion data.
        if (stats.requestedUsername?.trim()?.trimStart('@')?.equals(username, true) == false) return stats
        val generation = stats.accountGeneration ?: TwidgetStore.accountGeneration(context, username)
        // A follower reconciliation can finish after today's first profile sync.
        if (!force && !needsSync(context, username)) return stats
        return runCatching {
            TwidgetStore.withAccountGeneration(context, username, generation) { markAttempted(context, username) }
            val (pooled, followerContext) = fetchPooledHistory(context, username, stats.userId, endpoint, generation)
            runCatching { syncInteractions(context, username, stats.userId, endpoint, generation) }
            TwidgetStore.withAccountGeneration(context, username, generation) { markSynced(context, username) }
            stats.copy(history = stats.history + pooled, historyUserId = stats.userId,
                followerContext = followerContext ?: stats.followerContext)
        }.getOrDefault(stats)
    }

    fun importAnalytics(
        context: Context,
        username: String,
        movements: List<XAnalyticsMovement>,
        endpoint: BridgeEndpoint,
    ): BridgeAnalyticsImport {
        val payload = JSONObject().put("movements", JSONArray().apply {
            movements.forEach { movement ->
                put(JSONObject()
                    .put("date", movement.date.toString())
                    .put("newFollows", movement.newFollows)
                    .put("unfollows", movement.unfollows)
                    .apply {
                        movement.likes?.let { put("likes", it) }
                        movement.reposts?.let { put("reposts", it) }
                        movement.quotes?.let { put("quotes", it) }
                        movement.replies?.let { put("replies", it) }
                        movement.shares?.let { put("shares", it) }
                        movement.bookmarks?.let { put("bookmarks", it) }
                        movement.impressions?.let { put("impressions", it) }
                    })
            }
        })
        val body = request(
            context,
            "POST",
            "${endpoint.url}/history/${encode(username)}/analytics-import",
            payload.toString(),
            endpoint.token,
        )
        val root = JSONObject(body)
        return NetworkResponseParsers.parseBridgeAnalyticsImport(root)
    }

    /** Exchange only for an ID-bound pooled account; never upload to a recycled handle. */
    internal fun syncInteractions(context: Context, username: String, userId: String, endpoint: BridgeEndpoint, generation: Long) {
        if (userId.isBlank()) return
        val url = "${endpoint.url}/history/${encode(username)}/interactions"
        val remote = JSONObject(request(context, "GET", url, null, endpoint.token))
        if (remote.optString("userId") != userId) return
        val remoteData = InteractionStore.decode(remote)
        val merged = TwidgetStore.withAccountGeneration(context, username, generation) {
            InteractionStore.seedCsv(context, username)
            InteractionStore.merge(context, username, mergeInteractions(remoteData, InteractionStore.all(context, username)))
        }
        val remoteDays = remoteData.daily.associateBy { it.date }
        val remotePosts = remoteData.posts.associateBy { it.id }
        val dailyChunks = merged.daily.filter { it != remoteDays[it.date] }.chunked(50)
        val postChunks = merged.posts.filter { it != remotePosts[it.id] }.chunked(50)
        val chunks = maxOf(dailyChunks.size, postChunks.size)
        repeat(chunks) { index ->
            val sharing = TwidgetStore.withAccountGeneration(context, username, generation) {
                val current = TwidgetStore.settings(context)
                current.shareHistory && TwidgetStore.bridgeEndpoint(current) == endpoint
            }
            if (!sharing) return
            val payload = InteractionStore.encode(InteractionData(
                dailyChunks.getOrElse(index) { emptyList() }, postChunks.getOrElse(index) { emptyList() },
            )).put("userId", userId)
            request(context, "POST", url, payload.toString(), endpoint.token)
        }
    }

    // Registers the account when unknown and returns the pooled history.
    private fun fetchPooledHistory(context: Context, username: String, userId: String, endpoint: BridgeEndpoint, generation: Long): Pair<List<HistorySample>, com.tjg.twidget.data.FollowerContext?> {
        val body = request(context, "GET", "${endpoint.url}/history/${encode(username)}?userId=${encode(userId)}", null, endpoint.token)
        val history = availableHistory(body, userId, username) ?: throw IllegalStateException("Shared history account identity is not verified")
        FollowerLossStore.decode(body, userId)?.let { observations ->
            TwidgetStore.withAccountGeneration(context, username, generation) { FollowerLossStore.save(context, userId, observations) }
        }
        return history to com.tjg.twidget.data.FollowerContext.parse(JSONObject(body).optJSONObject("followerContext"))
    }

    internal fun availableHistory(body: String, userId: String, username: String): List<HistorySample>? {
        val verified = ownedHistory(body, userId) ?: return null
        val root = JSONObject(body)
        if (!root.optString("userName").trimStart('@').equals(username.trimStart('@'), true)) return verified
        // Handle-only history is useful for chart context, but remains estimated:
        // it cannot become evidence for deltas, ownership, or Brief claims.
        val legacy = parseHistory(root.optJSONArray("legacyHistory") ?: JSONArray()).map { it.copy(estimated = true) }
        return legacy + verified
    }

    internal fun ownedHistory(body: String, userId: String): List<HistorySample>? {
        val root = JSONObject(body)
        if (userId.isBlank() || root.optString("userId") != userId) return null
        return parseHistory(root.optJSONArray("history") ?: JSONArray())
    }

    fun migrateHandle(context: Context, old: String, next: String, userId: String): Boolean {
        val settings = TwidgetStore.settings(context)
        if (!settings.shareHistory) return false
        val endpoint = TwidgetStore.bridgeEndpoint(settings)
        request(context, "POST", "${endpoint.url}/history/${encode(old)}/handle", JSONObject()
            .put("username", next).put("userId", userId).toString(), endpoint.token)
        return true
    }

    private fun parseHistory(array: JSONArray): List<HistorySample> =
        NetworkResponseParsers.parseBridgeHistoryArray(array)

    private fun needsSync(context: Context, username: String): Boolean =
        poolPrefs(context).getLong("synced_${username.lowercase(Locale.US)}", 0L) < System.currentTimeMillis() - SYNC_INTERVAL_MS &&
            poolPrefs(context).getLong("attempted_${username.lowercase(Locale.US)}", 0L) <
                System.currentTimeMillis() - RETRY_DELAY_MS

    private fun markAttempted(context: Context, username: String) {
        poolPrefs(context).edit()
            .putLong("attempted_${username.lowercase(Locale.US)}", System.currentTimeMillis())
            .apply()
    }

    private fun markSynced(context: Context, username: String) {
        poolPrefs(context).edit()
            .putLong("synced_${username.lowercase(Locale.US)}", System.currentTimeMillis())
            .apply()
    }

    internal fun clearTimestamps(context: Context, username: String) {
        val account = username.lowercase(Locale.US)
        poolPrefs(context).edit().remove("attempted_$account").remove("synced_$account").apply()
    }

    private fun poolPrefs(context: Context) =
        context.getSharedPreferences(POOL_PREFS, Context.MODE_PRIVATE)

    private fun encode(username: String): String =
        URLEncoder.encode(username, StandardCharsets.UTF_8.name())

    private fun request(context: Context, method: String, url: String, body: String?, apiKey: String): String {
        val startedAt = System.currentTimeMillis()
        val headers = buildMap {
            if (apiKey.isNotBlank()) {
                put("X-Rettiwt-Api-Key", apiKey)
                put("Authorization", "Bearer $apiKey")
            }
            if (body != null) put("Content-Type", "application/json")
        }
        try {
            val response = if (method == "GET") {
                HttpTransport.get(ReportOperation.BRIDGE_HISTORY, url, headers)
            } else {
                HttpTransport.post(ReportOperation.BRIDGE_HISTORY, url, body.orEmpty(), headers)
            }
            BridgeLog.record(context, method, url, response.code, response.body, System.currentTimeMillis() - startedAt, requestBody = body)
            if (response.code !in 200..299) {
                val error = runCatching { JSONObject(response.body) }.getOrNull()
                val detail = error?.optJSONObject("detail")
                throw BridgeImportException(
                    status = response.code,
                    code = error?.optString("error").orEmpty().ifBlank { "pool_http_error" },
                    expectedFollowers = detail?.optLong("expected")?.takeIf { detail.has("expected") },
                    detectedFollowers = detail?.optLong("reconstructed")?.takeIf { detail.has("reconstructed") },
                    message = "Pool HTTP ${response.code}: ${response.body.take(200)}",
                    comparisonDay = detail?.optString("date")?.takeIf { it.isNotBlank() },
                )
            }
            return response.body
        } catch (error: Exception) {
            BridgeLog.record(context, method, url, null, null, System.currentTimeMillis() - startedAt, requestBody = body, error = error.message)
            throw error
        }
    }
}

data class BridgeAnalyticsImport(
    val accepted: Int,
    val checkedAnchors: Int,
    val history: List<HistorySample>,
)

class BridgeImportException(
    val status: Int,
    val code: String,
    val expectedFollowers: Long?,
    val detectedFollowers: Long?,
    message: String,
    val comparisonDay: String? = null,
) : IllegalStateException(message)
