package com.tjg.twidget.providers

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.core.SharedRequestCache
import com.tjg.twidget.core.optStringOrEmpty
import com.tjg.twidget.data.ProfileStats
import java.util.Locale
import org.json.JSONObject

/** Share only the public response. Recheck the expected account on every read. */
internal object VxTwitterClient {
    private val cache = SharedRequestCache<String>(60_000L)
    private val handlePattern = Regex("[A-Za-z0-9_]{1,15}")
    private val ownerPattern = Regex("[1-9][0-9]{0,19}")

    fun invalidateCompleted(handle: String) =
        cache.invalidateCompleted { it.equals(handle.trim().trimStart('@'), true) }

    fun feed(handle: String, userId: String, read: (String) -> String = ::download): JSONObject {
        require(handlePattern.matches(handle))
        val raw = cache.get(handle.lowercase(Locale.US)) { read(handle) }
        return JSONObject(raw).also { verify(it, handle, userId) }
    }

    private fun download(handle: String): String {
        val response = HttpTransport.get(
            ReportOperation.VX_TIMELINE, "https://api.vxtwitter.com/$handle?with_tweets=true",
            connectTimeoutMs = 4000, readTimeoutMs = 5000, userAgent = "Twidget (Android)",
        )
        return HttpTransport.requireSuccess(response, "vxTwitter")
    }

    fun verify(profile: JSONObject, handle: String, userId: String) {
        val owner = profile.optStringOrEmpty("id")
        require(ownerPattern.matches(owner) && (userId.isBlank() || owner == userId))
        require(handlePattern.matches(handle) && profile.optStringOrEmpty("screen_name").equals(handle, true))
    }

    fun timestamp(data: JSONObject, now: Long): Long {
        val seconds = data.optLong("fetched_on")
        require(seconds in 1..(now / 1000))
        return seconds * 1000
    }

    fun count(data: JSONObject, key: String): Long? =
        data.optStringOrEmpty(key).toLongOrNull()?.takeIf { it >= 0 }

    fun profile(data: JSONObject, previous: ProfileStats, now: Long): ProfileStats {
        verify(data, previous.userName, previous.userId)
        val at = timestamp(data, now)
        require(at >= previous.syncedAt && now - at <= 86_400_000L)
        if (at == previous.syncedAt) return previous
        val avatar = data.optStringOrEmpty("profile_image_url").takeIf { it.startsWith("https://pbs.twimg.com/") }
        val details = previous.profileDetails
        return previous.copy(
            userId = data.optStringOrEmpty("id"),
            fullName = data.optStringOrEmpty("name").ifBlank { previous.fullName },
            followersCount = requireNotNull(count(data, "followers_count")),
            followingsCount = requireNotNull(count(data, "following_count")),
            statusesCount = requireNotNull(count(data, "tweet_count")),
            followersKnown = true, followingKnown = true, postsKnown = true,
            profileImage = avatar ?: previous.profileImage,
            isPrivate = data.opt("protected") as? Boolean ?: previous.isPrivate,
            syncedAt = at, profileExpiresAt = 0,
            profileDetails = details.copy(
                bio = (data.opt("description") as? String)?.take(10000) ?: details.bio,
                location = (data.opt("location") as? String)?.take(10000) ?: details.location,
                accountCreatedAt = details.accountCreatedAt ?: data.optStringOrEmpty("created_at").ifBlank { null },
            ),
        )
    }
}
