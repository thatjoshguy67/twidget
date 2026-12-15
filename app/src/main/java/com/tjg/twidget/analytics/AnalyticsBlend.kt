package com.tjg.twidget.analytics

import java.time.LocalDate

/** Each denominator travels with the rows that contributed to its numerator. */
data class MetricSample(
    val posts: List<PostSummary>,
    val csv: List<XAnalyticsMovement>,
    val numerator: Double,
    val denominator: Double,
    val publicCount: Int,
) {
    val value: Double? get() = if (denominator > 0) numerator / denominator else null
}

data class BlendedAnalytics(
    val posts: List<PostSummary>,
    val views: MetricSample,
    val engagements: MetricSample,
    val rate: MetricSample,
    val totalViews: Long?,
    val medianEngagements: Double?,
) {
    val avgViews get() = views.value
    val avgEngagements get() = engagements.value
    val engagementRate get() = rate.value
    val livePosts get() = maxOf(posts.size, views.publicCount, engagements.publicCount)
    val importedPosts get() = (views.csv + engagements.csv).distinctBy { it.date }.sumOf { it.postsCreated ?: 0 }
    val usesImportedViews get() = views.csv.isNotEmpty()
    val usesImportedEngagements get() = engagements.csv.isNotEmpty()
    val usesImportedRate get() = rate.csv.isNotEmpty()
}

internal fun List<XAnalyticsMovement>.inWindow(today: LocalDate = LocalDate.now(), days: Int = 7): List<XAnalyticsMovement> {
    val first = today.minusDays((days.coerceAtLeast(1) - 1).toLong())
    return filter { it.date in first..today }
}

/** Never divide an account-wide aggregate by views from a capped list of post details. */
object AnalyticsBlendPolicy {
    fun blend(
        server: PostAnalytics?,
        imported: List<XAnalyticsMovement>,
        today: LocalDate = LocalDate.now(),
        windowDays: Int = 7,
    ): BlendedAnalytics {
        val recent = imported.inWindow(today, windowDays)
        val posts = server?.let { source ->
            val latest = linkedMapOf<String, PostSummary>()
            for (post in source.recentPosts + source.recentReplies + source.historicalPosts) {
                val previous = latest[post.url]
                if (previous == null || post.observedAt > (previous.observedAt.takeIf { it > 0 } ?: source.cachedAt)) {
                    latest[post.url] = post
                }
            }
            latest.values.sortedBy { it.timestamp }
        }.orEmpty()
        // Older providers can supply aggregates without any individual original posts.
        val legacy = server?.takeIf { it.recentPosts.isEmpty() && it.historicalPosts.isEmpty() && it.postsAnalyzed > 0 }
        val viewed = posts.filter { it.viewsKnown }
        val engaged = posts.filter { it.interactionsKnown }
        val paired = engaged.filter { it.viewsKnown && it.views > 0 }
        val viewDays = recent.filter { it.impressions != null && (it.postsCreated ?: 0) > 0 }
        val engagementDays = recent.filter { it.engagements != null && (it.postsCreated ?: 0) > 0 }
        val rateDays = recent.filter { it.engagements != null && (it.impressions ?: 0) > 0 }
        val legacyViews = legacy?.takeIf { it.totalViewsKnown }
        val legacyEngagements = legacy?.takeIf { it.totalEngagementsKnown }
        val viewCount = viewed.size + (legacyViews?.postsAnalyzed ?: 0)
        val engagementCount = engaged.size + (legacyEngagements?.postsAnalyzed ?: 0)
        val legacyRate = legacyViews?.takeIf { it.totalEngagementsKnown && it.totalViews > 0 }
        val publicViews = viewed.sumOf { it.views } + (legacyViews?.totalViews ?: 0)
        val publicEngagements = engaged.sumOf { it.engagements } + (legacyEngagements?.totalEngagements ?: 0)
        val counts = engaged.map { it.engagements }.sorted()
        val middle = counts.size / 2
        return BlendedAnalytics(
            posts = posts,
            views = MetricSample(viewed, viewDays,
                publicViews.toDouble() + viewDays.sumOf { requireNotNull(it.impressions) },
                viewCount.toDouble() + viewDays.sumOf { requireNotNull(it.postsCreated) },
                viewCount),
            engagements = MetricSample(engaged, engagementDays,
                publicEngagements.toDouble() + engagementDays.sumOf { requireNotNull(it.engagements) },
                engagementCount.toDouble() + engagementDays.sumOf { requireNotNull(it.postsCreated) },
                engagementCount),
            rate = MetricSample(paired, rateDays,
                paired.sumOf { it.engagements.toDouble() } + (legacyRate?.totalEngagements ?: 0L) + rateDays.sumOf { requireNotNull(it.engagements) },
                paired.sumOf { it.views.toDouble() } + (legacyRate?.totalViews ?: 0L) + rateDays.sumOf { requireNotNull(it.impressions) },
                paired.size + (legacyRate?.postsAnalyzed ?: 0)),
            totalViews = publicViews.takeIf { viewCount > 0 },
            medianEngagements = if (counts.isEmpty()) legacyEngagements?.medianEngagements
                else (counts[middle].toDouble() + counts[(counts.size - 1) / 2]) / 2,
        )
    }
}
