package com.tjg.twidget.analytics

import com.tjg.twidget.core.optStringOrEmpty
import com.tjg.twidget.providers.VxTwitterClient
import org.json.JSONObject

/** Missing posts in a profile feed never establish inactivity. */
internal object VxActivity {
    fun fetch(handle: String, userId: String, start: Long, now: Long): Set<Long> =
        parse(VxTwitterClient.feed(handle, userId), handle, userId, start, now)

    fun parse(profile: JSONObject, handle: String, userId: String, start: Long, now: Long): Set<Long> {
        VxTwitterClient.verify(profile, handle, userId)
        return posts(profile, handle, start, now, now).filterNot { it.isReply }.mapTo(mutableSetOf()) { it.timestamp }
    }

    private fun posts(profile: JSONObject, handle: String, start: Long, now: Long, fallbackAt: Long): List<PostSummary> {
        val feed = profile.getJSONArray("latest_tweets")
        val numeric = Regex("[0-9]{1,20}")
        return buildList {
            for (i in 0 until feed.length()) {
                val post = feed.optJSONObject(i) ?: continue
                if (!post.optStringOrEmpty("user_screen_name").equals(handle, true)) continue
                val id = post.optStringOrEmpty("tweetID")
                val conversation = post.optStringOrEmpty("conversationID")
                if (!numeric.matches(id) || !numeric.matches(conversation)) continue
                if (!post.has("retweetURL") || !post.isNull("retweetURL")) continue
                val seconds = post.optLong("date_epoch")
                if (seconds !in 1..(now / 1000) || seconds * 1000 < start) continue
                val observed = if (post.has("fetched_on")) {
                    val fetched = post.optLong("fetched_on")
                    if (fetched !in 1..(now / 1000)) continue
                    fetched * 1000
                } else fallbackAt
                val likes = VxTwitterClient.count(post, "likes")
                val replies = VxTwitterClient.count(post, "replies")
                val reposts = VxTwitterClient.count(post, "retweets")
                val text = post.optStringOrEmpty("text")
                add(PostSummary(
                    url = "https://x.com/$handle/status/$id", text = text.take(180),
                    authorName = post.optStringOrEmpty("user_name"), authorUserName = handle,
                    authorAvatar = post.optStringOrEmpty("user_profile_image_url").takeIf { it.startsWith("https://pbs.twimg.com/") }.orEmpty(),
                    timestamp = seconds * 1000, createdAt = post.optStringOrEmpty("date"),
                    conversationId = conversation, isReply = id != conversation ||
                        !post.isNull("replyingTo") || !post.isNull("replyingToID"),
                    likes = likes ?: 0, likesKnown = likes != null,
                    replies = replies ?: 0, repliesKnown = replies != null,
                    reposts = reposts ?: 0, repostsKnown = reposts != null,
                    views = 0, viewsKnown = false, quotes = 0, quotesKnown = false,
                    engagements = (likes ?: 0) + (replies ?: 0) + (reposts ?: 0),
                    observedAt = observed,
                ))
            }
        }.latestMeasurements(now).sortedByDescending { it.timestamp }
    }

    fun weekly(profile: JSONObject, handle: String, userId: String, previous: PostAnalytics?, now: Long): PostAnalytics {
        VxTwitterClient.verify(profile, handle, userId)
        val profileAt = VxTwitterClient.timestamp(profile, now)
        val start = now - 7 * 86_400_000L
        val prior = previous?.takeIf { it.userName.equals(handle, true) }
        // Keep complete observations intact. Never combine old views and quotes with fresh likes.
        val retained = if (prior == null) emptyList() else (prior.recentPosts + prior.recentReplies)
            .filter { it.timestamp in start..now }
            .map { if (it.observedAt > 0) it else it.copy(observedAt = prior.cachedAt) }
        val byId = retained.associateBy { it.identity }.toMutableMap()
        // The provider may read the timeline a little later than the profile.
        val sample = posts(profile, handle, start, now, profileAt).filter {
            it.observedAt in it.timestamp..now && now - it.observedAt <= 86_400_000L &&
                it.observedAt >= (byId[it.identity]?.observedAt ?: 0L) &&
                (it.likesKnown || it.repliesKnown || it.repostsKnown)
        }
        require(sample.isNotEmpty())
        val at = sample.maxOf { it.observedAt }
        if (prior != null && prior.cachedAt == at && prior.sampledPosts.isNotEmpty()) return prior
        require(at > (prior?.cachedAt ?: 0))
        for (post in sample) {
            val old = byId[post.identity]
            if (old == null || (old.observedAt < post.observedAt && !old.viewsKnown && !old.quotesKnown &&
                    old.bookmarks == null && (!old.likesKnown || post.likesKnown) &&
                    (!old.repostsKnown || post.repostsKnown) && (!old.repliesKnown || post.repliesKnown))) {
                byId[post.identity] = post
            }
        }
        val weekly = byId.values.sortedByDescending { it.timestamp }
        return AnalyticsClient.analyticsFromPosts(handle,
            VxTwitterClient.count(profile, "followers_count")?.takeIf { profileAt >= (prior?.cachedAt ?: 0L) }
                ?: prior?.followers ?: 0,
            profile.getJSONArray("latest_tweets").length(), true, weekly.filterNot { it.isReply }, weekly, at)
            .copy(sampledPosts = sample)
    }
}
