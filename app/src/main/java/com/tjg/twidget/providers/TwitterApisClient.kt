package com.tjg.twidget.providers

import com.tjg.twidget.core.optStringOrEmpty
import android.content.Context
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.SecureCredentialStore
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONObject

data class TwitterApisTimelinePage(
    val tweets: List<JSONObject>,
    val nextCursor: String,
    val hasMore: Boolean,
)

object TwitterApisClient {
    const val WEBSITE_URL = "https://twitterapis.com"
    private const val PROFILE_ENDPOINT = "https://api.twitterapis.com/twitter/user/info"
    private const val TIMELINE_ENDPOINT = "https://api.twitterapis.com/twitter/user/tweets"

    /** Full profile-provider access remains bring-your-own-key only. */
    fun hasCredentials(context: Context): Boolean =
        SecureCredentialStore.read(context, SecureCredentialStore.TWITTERAPIS_API_KEY).isNotBlank()

    fun fetchProfile(context: Context, username: String): ProfileStats {
        val apiKey = SecureCredentialStore.read(context, SecureCredentialStore.TWITTERAPIS_API_KEY)
        require(apiKey.isNotBlank()) { "TwitterAPIs key is not configured" }
        val url = "$PROFILE_ENDPOINT?username=${encode(username.trim().trimStart('@'))}"
        val response = HttpTransport.get(ReportOperation.TWITTERAPIS_PROFILE,
            url,
            headers = mapOf("Authorization" to "Bearer $apiKey"),
            userAgent = "Twidget (Android)",
        )
        return parseProfile(HttpTransport.requireSuccess(response, "TwitterAPIs"), username)
    }

    internal fun parseProfile(body: String, requestedUsername: String): ProfileStats {
        val root = JSONObject(body)
        val data = root.optJSONObject("data")
        val userContainer = data?.optJSONObject("user") ?: root.optJSONObject("user")
        val user = userContainer?.optJSONObject("result")
            ?: data?.optJSONObject("result")
            ?: root.optJSONObject("result")
            ?: userContainer
            ?: data
            ?: root
        val legacy = user.optJSONObject("legacy")
        val metrics = user.optJSONObject("public_metrics")
        val sources = listOfNotNull(user, legacy, metrics)
        fun string(vararg names: String): String = sources.firstNotNullOfOrNull { source ->
            names.firstNotNullOfOrNull { name -> source.optStringOrEmpty(name).takeIf(String::isNotBlank) }
        }.orEmpty()
        fun count(vararg names: String): Long = sources.firstNotNullOfOrNull { source ->
            names.firstNotNullOfOrNull { name ->
                source.takeIf { it.has(name) && !it.isNull(name) }?.optLong(name)
            }
        } ?: 0L
        fun known(vararg names: String): Boolean = sources.any { source ->
            names.any { source.has(it) && !source.isNull(it) }
        }
        fun boolean(vararg names: String): Boolean? = sources.firstNotNullOfOrNull { source ->
            names.firstNotNullOfOrNull { name ->
                source.takeIf { it.has(name) && !it.isNull(name) }?.optBoolean(name)
            }
        }
        val handle = string("username", "screen_name", "userName")
            .ifBlank { requestedUsername }.trimStart('@')
        require(handle.isNotBlank() && (known("followers_count", "followers") || string("name").isNotBlank())) {
            "TwitterAPIs returned an unrecognized profile response"
        }
        return ProfileStats(
            userId = string("id_str", "rest_id", "id", "userId").takeIf { it.matches(Regex("[0-9]+")) }.orEmpty(),
            fullName = string("name").ifBlank { handle },
            userName = handle,
            followersCount = count("followers_count", "followers"),
            followingsCount = count("following_count", "friends_count", "following"),
            statusesCount = count("tweet_count", "statuses_count", "tweets"),
            likeCount = count("favourites_count", "favorites_count", "like_count", "likes"),
            profileImage = highResolutionAvatar(string("profile_image_url", "profile_image_url_https", "profileImageUrl")),
            isVerified = boolean("is_blue_verified", "verified"),
            isPrivate = boolean("protected", "is_private"),
            followersKnown = known("followers_count", "followers"),
            followingKnown = known("following_count", "friends_count", "following"),
            postsKnown = known("tweet_count", "statuses_count", "tweets"),
            likesKnown = known("favourites_count", "favorites_count", "like_count", "likes"),
        )
    }

    /** Recent timeline reads use the user's personal key. */
    fun fetchTimelinePage(context: Context, username: String, cursor: String): TwitterApisTimelinePage {
        val apiKey = SecureCredentialStore.read(context, SecureCredentialStore.TWITTERAPIS_API_KEY)
        require(apiKey.isNotBlank()) { "TwitterAPIs key is not configured" }
        val url = buildString {
            append(TIMELINE_ENDPOINT)
                .append("?userName=")
                .append(encode(username.trim().trimStart('@')))
            if (cursor.isNotBlank()) append("&cursor=").append(encode(cursor))
        }
        val response = HttpTransport.get(ReportOperation.TWITTERAPIS_TIMELINE,
            url,
            headers = mapOf("Authorization" to "Bearer ${apiKey.trim()}"),
            userAgent = "Twidget (Android)",
        )
        return parseTimelinePage(HttpTransport.requireSuccess(response, "TwitterAPIs"))
    }

    internal fun fetchConversationPage(context: Context, id: String, thread: Boolean): JSONObject {
        require(id.matches(Regex("[0-9]+")))
        val apiKey = SecureCredentialStore.read(context, SecureCredentialStore.TWITTERAPIS_API_KEY)
        require(apiKey.isNotBlank())
        val endpoint = if (thread) "thread" else "replies"
        val response = HttpTransport.get(ReportOperation.TWITTERAPIS_CONVERSATION, "https://api.twitterapis.com/twitter/tweet/$endpoint?id=$id" +
            if (thread) "" else "&sort=latest",
            headers = mapOf("Authorization" to "Bearer ${apiKey.trim()}"),
            connectTimeoutMs = 3000, readTimeoutMs = 5000, userAgent = "Twidget (Android)")
        val root = JSONObject(HttpTransport.requireSuccess(response, "TwitterAPIs"))
        return root.optJSONObject("data") ?: root
    }

    internal fun parseTimelinePage(body: String): TwitterApisTimelinePage {
        val root = JSONObject(body)
        val container = root.optJSONObject("data") ?: root
        val array = container.optJSONArray("tweets") ?: root.optJSONArray("tweets")
        val tweets = buildList {
            if (array != null) for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let(::add)
            }
        }
        val nextCursor = sequenceOf(container, root)
            .map { it.optStringOrEmpty("next_cursor").ifBlank { it.optStringOrEmpty("nextCursor") } }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        val hasMore = sequenceOf(container, root)
            .firstOrNull { it.has("has_more") || it.has("hasMore") }
            ?.let { it.optBoolean("has_more", it.optBoolean("hasMore")) }
            ?: nextCursor.isNotBlank()
        return TwitterApisTimelinePage(tweets, nextCursor, hasMore)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    internal fun highResolutionAvatar(url: String): String = url.trim()
        .let { if (it.startsWith("//")) "https:$it" else it }
        .replace(Regex("^http://pbs\\.twimg\\.com/", RegexOption.IGNORE_CASE), "https://pbs.twimg.com/")
        .replace("_normal.", "_400x400.")
        .replace("name=normal", "name=400x400")
}
