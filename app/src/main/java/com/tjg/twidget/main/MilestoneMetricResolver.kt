package com.tjg.twidget.main

import android.content.Context
import com.tjg.twidget.analytics.inWindow
import com.tjg.twidget.analytics.AnalyticsBlendPolicy
import com.tjg.twidget.analytics.PostAnalytics
import com.tjg.twidget.analytics.XAnalyticsMovement
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.followers.TopFollower
import com.tjg.twidget.followers.TopFollowersState
import com.tjg.twidget.followers.TopFollowersArchiveStore
import com.tjg.twidget.followers.TopFollowersStore

internal data class MilestoneMetricSnapshot(
    val value: Double?,
    val history: List<Double>,
    val available: Boolean,
)

internal object MilestoneMetricResolver {
    internal fun verifiedFollowers(scan: TopFollowersState, archived: List<TopFollower>): Int? {
        if (!scan.complete || scan.scanned <= 0 || archived.size != scan.scanned) return null
        fun identity(user: TopFollower) = user.id.ifBlank { user.username.lowercase() }
        val ids = archived.mapTo(hashSetOf(), ::identity)
        if (ids.size != scan.scanned || "" in ids || scan.top.any { identity(it) !in ids }) return null
        return archived.count { it.verified }
    }

    fun resolve(
        context: Context,
        account: String,
        metric: MilestoneMetric,
        stats: ProfileStats,
        history: List<HistorySample>,
        analytics: PostAnalytics?,
        imported: List<XAnalyticsMovement>,
    ): MilestoneMetricSnapshot = when (metric) {
        MilestoneMetric.FOLLOWERS -> MilestoneMetricSnapshot(
            value = stats.followersCount.toDouble().takeIf { stats.followersKnown },
            history = history.filter { it.followersKnown && !it.estimated }.map { it.followers.toDouble() },
            available = stats.followersKnown,
        )
        MilestoneMetric.VERIFIED_FOLLOWERS -> {
            val scan = TopFollowersStore.read(context, account)
            val archived = TopFollowersArchiveStore.readAll(context, account)
            val verified = verifiedFollowers(scan, archived)
            MilestoneMetricSnapshot(
                value = verified?.toDouble(),
                history = emptyList(),
                available = verified != null,
            )
        }
        MilestoneMetric.ENGAGEMENT_RATE -> {
            val blend = AnalyticsBlendPolicy.blend(analytics, imported)
            val daily = blend.rate.csv.mapNotNull { row ->
                val impressions = row.impressions ?: return@mapNotNull null
                val engagements = row.engagements ?: return@mapNotNull null
                if (impressions <= 0L) null else engagements.toDouble() / impressions
            }
            MilestoneMetricSnapshot(
                value = blend.engagementRate,
                history = daily,
                available = blend.engagementRate != null,
            )
        }
        MilestoneMetric.IMPRESSIONS -> {
            val daily = imported.inWindow().mapNotNull { it.impressions?.toDouble() }
            val importedTotal = daily.takeIf { it.isNotEmpty() }?.sum()
            MilestoneMetricSnapshot(
                value = importedTotal,
                history = daily,
                available = importedTotal != null,
            )
        }
    }
}
