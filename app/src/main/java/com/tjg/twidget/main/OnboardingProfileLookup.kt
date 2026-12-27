package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.SharedProfileDetails
import com.tjg.twidget.providers.FxTwitterClient
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal object OnboardingProfileLookup {
    private val profileHandle = Regex("""<meta\s+property="profile:username"\s+content="([A-Za-z0-9_]{1,15})"""")
    private val profileRecord = """value:"{\"data\":{\"user_result_by_screen_name\":"""
    private val numericId = Regex("[0-9]{1,20}")

    fun resolvePost(
        input: OnboardingHandleInput.Lookup,
        savedId: (String) -> String,
        readPost: (String) -> String = { id ->
            HttpTransport.requireSuccess(HttpTransport.get(ReportOperation.FX_TIMELINE,
                "https://api.fxtwitter.com/i/status/$id", userAgent = "Twidget (Android)"), "FxTwitter")
        },
        fetchById: (String) -> ProfileStats = FxTwitterClient::fetchProfileById,
    ): ProfileStats {
        val postId = requireNotNull(input.postId)
        require(postId.matches(Regex("[1-9][0-9]{0,19}")))
        val tweet = JSONObject(readPost(postId)).getJSONObject("tweet")
        check(tweet.getString("id") == postId)
        val author = tweet.getJSONObject("author")
        val username = OnboardingHandleInput.normalize(author.getString("screen_name"))
        check(OnboardingHandleInput.isValid(username) && (input.username.isEmpty() || input.username == username))
        return verifiedById(username, author.getString("id"), savedId(username), fetchById)
    }

    // Some provider parsers substitute the requested handle when the response omits it.
    // Use their ID only as a hint and verify the current owner before confirmation.
    fun verifySelected(
        username: String, savedId: String, selected: ProfileStats,
        fetchById: (String) -> ProfileStats = FxTwitterClient::fetchProfileById,
    ): ProfileStats {
        check(OnboardingHandleInput.sameAccount(selected.userName, username))
        return verifiedById(username, selected.userId, savedId, fetchById)
    }

    private fun verifiedById(username: String, id: String, savedId: String, fetchById: (String) -> ProfileStats): ProfileStats {
        check(numericId.matches(id) && (savedId.isEmpty() || savedId == id))
        val profile = fetchById(id)
        check(profile.userId == id && OnboardingHandleInput.sameAccount(profile.userName, username))
        return complete(profile)
    }

    private fun complete(profile: ProfileStats): ProfileStats {
        check(numericId.matches(profile.userId) &&
            profile.followersKnown && profile.followingKnown && profile.postsKnown &&
            profile.followersCount >= 0 && profile.followingsCount >= 0 && profile.statusesCount >= 0
        ) { "Incomplete profile." }
        return profile
    }

    // vxTwitter is an ID hint only. Never use its cached counts or accept a different owner.
    internal fun publicIdHint(handle: String): String =
        HttpTransport.requireSuccess(
            HttpTransport.get(ReportOperation.X_PROFILE, "https://api.vxtwitter.com/$handle",
                connectTimeoutMs = 4000, readTimeoutMs = 5000, userAgent = "Twidget (Android)"),
            "vxTwitter",
        )

    private fun discover(
        username: String,
        savedId: String,
        fetch: (String, String) -> ProfileStats,
        readHint: ((String) -> String)?,
    ): ProfileStats {
        try {
            return fetch(username, savedId)
        } catch (missing: HttpTransport.HttpException) {
            if (missing.code != 404 || savedId.isNotEmpty() || readHint == null) throw missing
            val hint = try {
                JSONObject(readHint(username))
            } catch (_: IOException) {
                throw missing
            } catch (_: HttpTransport.HttpException) {
                throw missing
            } catch (_: JSONException) {
                throw missing
            }
            val handle = hint.opt("screen_name") as? String ?: throw missing
            val id = when (val raw = hint.opt("id")) {
                is Long, is Int, is String -> raw.toString()
                else -> throw missing
            }
            if (!OnboardingHandleInput.sameAccount(handle, username) ||
                !numericId.matches(id) || id.startsWith('0')) throw missing
            return verifiedById(username, id, savedId) { fetch(username, it) }
        }
    }

    fun resolve(
        handle: String,
        savedId: String,
        fetch: (String, String) -> ProfileStats = FxTwitterClient::fetchProfile,
        readProfile: (String) -> String = ::publicProfile,
        fallbackProfile: ((String) -> ProfileStats?)? = null,
        readHint: ((String) -> String)? = null,
    ): ProfileStats {
        val username = OnboardingHandleInput.normalize(handle)
        require(OnboardingHandleInput.isValid(username))
        val profile = try {
            discover(username, savedId, fetch, readHint)
        } catch (error: HttpTransport.HttpException) {
            // FxTwitter sometimes returns 404 even for active accounts, including lookups by ID.
            if (error.code != 404) throw error
            val html = readProfile(username)
            parseProfile(html, username) ?: run {
                // A successful X response may be just the JavaScript shell. Never
                // retry past a conflicting owner or an incomplete owner record.
                check(!profileHandle.containsMatchIn(html) && !html.contains(profileRecord)) {
                    "X account could not be verified."
                }
                // Retry once by handle, even if the initial request used a saved ID.
                // The final identity check still pins the result to that ID.
                val recovered = try {
                    fetch(username, "")
                } catch (retry: HttpTransport.HttpException) {
                    if (retry.code != 404) throw retry
                    checkNotNull(fallbackProfile?.invoke(username)) { "X account could not be verified." }
                }
                complete(recovered)
            }
        }
        check(OnboardingHandleInput.sameAccount(profile.userName, username) &&
            (savedId.isEmpty() || savedId == profile.userId)) { "X account identity changed." }
        return profile
    }

    private fun publicProfile(username: String): String = HttpTransport.requireSuccess(
        HttpTransport.get(ReportOperation.X_PROFILE, "https://x.com/$username", connectTimeoutMs = 4000, readTimeoutMs = 5000,
            userAgent = "Twidget (Android)"),
        "X profile",
    )

    /** Decode only the profile owner's embedded JSON, never script, timeline authors or mentions. */
    internal fun parseProfile(html: String, username: String): ProfileStats? {
        val owner = profileHandle.find(html)?.groupValues?.get(1) ?: return null
        if (!OnboardingHandleInput.sameAccount(owner, username)) return null
        var offset = 0
        // X may include an abbreviated record before the complete profile.
        repeat(8) {
            val start = html.indexOf(profileRecord, offset)
            if (start < 0) return null
            offset = start + profileRecord.length
            val user = runCatching {
                val value = JSONTokener(html.substring(start + "value:".length, minOf(start + 65536, html.length)))
                    .nextValue() as String
                JSONObject(value).getJSONObject("data").getJSONObject("user_result_by_screen_name").getJSONObject("result")
            }.getOrNull() ?: return@repeat
            if (user.optString("__typename") != "User") return@repeat
            val core = user.optJSONObject("core") ?: return@repeat
            val handle = core.optString("screen_name")
            val id = user.optString("rest_id")
            if (!numericId.matches(id) || !OnboardingHandleInput.sameAccount(handle, username)) return@repeat
            val counts = user.optJSONObject("relationship_counts") ?: return@repeat
            val followers = counts.optLong("followers", -1)
            val following = counts.optLong("following", -1)
            val posts = user.optJSONObject("tweet_counts")?.optLong("tweets", -1) ?: -1L
            if (followers < 0 || following < 0 || posts < 0) return@repeat
            val avatar = user.optJSONObject("avatar")?.optString("image_url").orEmpty()
            return ProfileStats(
                fullName = (core.opt("name") as? String).orEmpty().ifBlank { handle },
                userName = handle, userId = id,
                followersCount = followers, followingsCount = following, statusesCount = posts,
                likeCount = 0, likesKnown = false,
                profileImage = avatar.takeIf { it.startsWith("https://pbs.twimg.com/") }.orEmpty(),
                isVerified = user.optJSONObject("verification")?.opt("is_blue_verified") as? Boolean,
                isPrivate = user.optJSONObject("privacy")?.opt("protected") as? Boolean,
                profileDetails = SharedProfileDetails(bio = user.optJSONObject("profile_bio")?.opt("description") as? String),
            )
        }
        return null
    }
}
