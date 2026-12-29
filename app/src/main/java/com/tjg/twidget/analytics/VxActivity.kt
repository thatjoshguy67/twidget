package com.tjg.twidget.analytics

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.core.optStringOrEmpty
import org.json.JSONObject

/** The profile feed is a sample. It can prove a post exists, never that a day was missed. */
internal object VxActivity {
    fun fetch(handle: String, userId: String, start: Long, now: Long): Set<Long> {
        require(handle.matches(Regex("[A-Za-z0-9_]{1,15}")))
        val response = HttpTransport.get(
            ReportOperation.VX_TIMELINE, "https://api.vxtwitter.com/$handle?with_tweets=true",
            connectTimeoutMs = 4000, readTimeoutMs = 5000, userAgent = "Twidget (Android)",
        )
        return parse(JSONObject(HttpTransport.requireSuccess(response, "vxTwitter")), handle, userId, start, now)
    }

    fun parse(profile: JSONObject, handle: String, userId: String, start: Long, now: Long): Set<Long> {
        val owner = profile.optStringOrEmpty("id")
        require(owner.matches(Regex("[1-9][0-9]{0,19}")) && (userId.isBlank() || owner == userId))
        require(profile.optStringOrEmpty("screen_name").equals(handle, true))
        val feed = profile.getJSONArray("latest_tweets")
        return buildSet {
            for (i in 0 until feed.length()) {
                val post = feed.optJSONObject(i) ?: continue
                if (!post.optStringOrEmpty("user_screen_name").equals(handle, true)) continue
                val id = post.optStringOrEmpty("tweetID")
                if (id.isBlank() || id != post.optStringOrEmpty("conversationID")) continue
                if (!post.has("retweetURL") || !post.isNull("retweetURL") ||
                    !post.isNull("replyingTo") || !post.isNull("replyingToID")) continue
                val seconds = post.optLong("date_epoch")
                if (seconds in 1..(now / 1000) && seconds * 1000 >= start) add(seconds * 1000)
            }
        }
    }
}
