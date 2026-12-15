package com.tjg.twidget.analytics

import java.net.URI
import java.util.Locale

private val statusHosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com")
private val statusPath = Regex("/(?:[^/]+/status|i/web/status)/(\\d+)/?")

internal fun statusId(url: String): String? = runCatching {
    val uri = URI(url.trim())
    if (uri.scheme != "https" || uri.host?.lowercase(Locale.US) !in statusHosts) null
    else statusPath.matchEntire(uri.path)?.groupValues?.get(1)
}.getOrNull()

// Lists are scoped to an account. Keep unsupported URLs distinct from status IDs.
internal fun postKey(url: String): String = statusId(url)?.let { "status:$it" } ?: url.trim()
internal val PostSummary.identity: String get() = postKey(url)

/** Keep source order for ties, and select the newest measurement before applying sample limits. */
internal fun List<PostSummary>.latestMeasurements(fallbackAt: Long): List<PostSummary> {
    val latest = linkedMapOf<String, PostSummary>()
    fun time(post: PostSummary) = post.observedAt.takeIf { it > 0 } ?: fallbackAt
    for (post in this) {
        val key = post.identity
        val previous = latest[key]
        if (previous == null || time(post) > time(previous)) latest[key] = post
    }
    return latest.values.toList()
}
