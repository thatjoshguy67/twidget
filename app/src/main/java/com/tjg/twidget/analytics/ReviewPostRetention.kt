package com.tjg.twidget.analytics

/** A rolling review cohort, independent of the provider's weekly totals. */
internal object ReviewPostRetention {
    fun merge(current: PostAnalytics, previous: PostAnalytics?): List<PostSummary> {
        fun measured(posts: List<PostSummary>, cachedAt: Long) = posts.map {
            if (it.observedAt > 0) it else it.copy(observedAt = cachedAt)
        }
        val fresh = measured(current.recentPosts + current.recentReplies, current.cachedAt)
        val previousPosts = previous?.takeIf { it.userName.equals(current.userName, true) }?.let {
            measured(it.reviewPosts + it.recentPosts + it.recentReplies, it.cachedAt)
        }.orEmpty()
        val retained = fresh + current.reviewPosts + current.historicalPosts + previousPosts
        return retained.filter {
            PostAgeComparison.valid(it) && it.timestamp in 1..maxOf(current.cachedAt, current.historicalCheckedAt) &&
                it.authorUserName.trimStart('@').equals(current.userName.trimStart('@'), true)
        }.latestMeasurements(current.cachedAt)
            .filter { !it.isReply || publicInteractions(it.likes, it.replies, it.reposts, it.quotes) >= 10 }
            .sortedByDescending { it.timestamp }.take(10)
    }
}
