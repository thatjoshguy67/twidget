package com.tjg.twidget.providers

import android.content.Context
import com.tjg.twidget.bridge.BridgeLog
import com.tjg.twidget.bridge.HistoryPool
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.core.ProviderFallback
import com.tjg.twidget.core.MetricProvenance
import com.tjg.twidget.core.NetworkResponseParsers
import com.tjg.twidget.data.BridgeEndpoint
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.ProfileSuggestion
import com.tjg.twidget.data.TwidgetSettings
import com.tjg.twidget.data.TwidgetStore
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object RettiwtClient {
    fun refresh(context: Context, accountUsername: String = TwidgetStore.settings(context).username, forceSharedHistory: Boolean = false): ProfileStats {
        val requested = TwidgetStore.canonicalAccount(context, accountUsername)
        val generation = TwidgetStore.accountGeneration(context, requested)
        val previous = TwidgetStore.currentStats(context, requested)
        val settings = TwidgetStore.settings(context)
        val allowFxFallback = settings.dataSource == TwidgetStore.DATA_SOURCE_DEFAULT
        val attempt = runCatching { refreshProfile(context, requested, previous.userId, settings) }
        val fetched = attempt.getOrNull()?.let { profile ->
            if (profile.userId.isNotBlank() || !allowFxFallback) profile else {
                val identity = runCatching { FxTwitterClient.fetchProfile(profile.userName, previous.userId) }.getOrNull()
                profile.copy(userId = identity?.takeIf { it.userName.equals(profile.userName, true) }?.userId.orEmpty())
            }
        }
        val profile = if (allowFxFallback && previous.userId.isNotBlank() &&
            (fetched == null || fetched.userId != previous.userId)) {
            // Resolve the immutable ID when an old handle disappears or is recycled.
            val resolved = FxTwitterClient.fetchProfileById(previous.userId)
            val refreshed = refreshProfile(context, resolved.userName, previous.userId, settings)
            require(refreshed.userId.isBlank() || refreshed.userId == previous.userId) {
                "X account identity changed during refresh. Try again."
            }
            refreshed.copy(userId = previous.userId)
        } else fetched ?: attempt.getOrThrow()
        require(previous.userId.isBlank() || profile.userId == previous.userId) {
            "X account identity changed during refresh. Try again."
        }
        val owned = profile.copy(accountGeneration = generation, requestedUsername = requested)
        val latest = TwidgetStore.settings(context)
        if (!latest.shareHistory || latest.dataSource != settings.dataSource) return owned
        return HistoryPool.enrich(context, owned, latest, TwidgetStore.bridgeEndpoint(latest), force = forceSharedHistory)
    }

    private fun refreshProfile(context: Context, accountUsername: String, userId: String, settings: TwidgetSettings): ProfileStats {
        val username = accountUsername.trim().trimStart('@')
        if (username.isBlank()) {
            throw IllegalStateException("Username is required before syncing")
        }
        val endpoint = TwidgetStore.bridgeEndpoint(settings)
        var lastError: Exception? = null
        val useXApi = settings.dataSource == TwidgetStore.DATA_SOURCE_X_API &&
            XApiClient.hasCredentials(settings)
        val useTwitterApis = settings.dataSource == TwidgetStore.DATA_SOURCE_TWITTERAPIS &&
            TwitterApisClient.hasCredentials(context)

        if (useTwitterApis) {
            try {
                return finalize(withAvailableLikes(context, username, TwitterApisClient.fetchProfile(context, username)), username)
            } catch (error: Exception) {
                lastError = error
            }
        }

        // X API source calls api.x.com directly from the device; the bridge is
        // only a fallback. Other sources go through the bridge first and fall
        // back to the X API when the user has configured credentials.
        if (useXApi) {
            try {
                return finalize(withAvailableLikes(context, username, XApiClient.fetchProfile(context, username)), username)
            } catch (error: Exception) {
                lastError = error
            }
        }

        // Both public profile providers work independently of shared history.
        if (settings.dataSource == TwidgetStore.DATA_SOURCE_FXTWITTER) {
            try {
                val profile = ProviderFallback.directThenOptionalFallback(
                    direct = { FxTwitterClient.fetchProfile(username, userId) },
                    fallback = {
                        val feed = VxTwitterClient.feed(username, userId)
                        VxTwitterClient.profile(feed, TwidgetStore.currentStats(context, username), System.currentTimeMillis())
                    },
                )
                return finalize(profile, username)
            } catch (error: Exception) {
                if (!settings.shareHistory) throw error
                lastError = error
            }
        }

        val encoded = URLEncoder.encode(username, StandardCharsets.UTF_8.name())
        val candidates = listOf(
            "${endpoint.url}/user/$encoded",
            "${endpoint.url}/users/$encoded",
            "${endpoint.url}/details/$encoded",
            "${endpoint.url}?username=$encoded",
        ).map { url ->
            if (userId.matches(Regex("[0-9]+"))) "$url${if ('?' in url) '&' else '?'}userId=$userId" else url
        }
        for (candidate in candidates) {
            try {
                return enrichStatusFields(
                    context,
                    finalize(parseUser(read(context, candidate, endpoint.token)), username),
                    settings,
                    endpoint,
                )
            } catch (error: Exception) {
                lastError = error
                // Compatibility aliases are only useful when an older
                // self-hosted bridge says the route does not exist. Retrying
                // the same failing upstream four times can otherwise stall a
                // refresh for roughly 40 seconds.
                if (error !is HttpTransport.HttpException || error.code !in setOf(404, 405)) break
            }
        }

        if (!useXApi && !useTwitterApis && XApiClient.hasCredentials(settings)) {
            try {
                return finalize(withAvailableLikes(context, username, XApiClient.fetchProfile(context, username),
                    allowFxFallback = settings.dataSource == TwidgetStore.DATA_SOURCE_DEFAULT), username)
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException("Unable to fetch Rettiwt profile")
    }

    // Rettiwt doesn't report protected/verified status reliably. Fill unknown
    // status fields from an official bridge endpoint when available, or from
    // local X API credentials as a final source.
    private fun enrichStatusFields(
        context: Context,
        parsed: ProfileStats,
        settings: TwidgetSettings,
        endpoint: BridgeEndpoint,
    ): ProfileStats {
        if (parsed.isPrivate != null && parsed.isVerified != null) return parsed
        bridgeOfficialStatus(context, parsed.userName, endpoint)?.let { official ->
            return parsed.copy(
                isVerified = parsed.isVerified ?: official.isVerified,
                isPrivate = parsed.isPrivate ?: official.isPrivate,
            )
        }
        if (settings.dataSource == TwidgetStore.DATA_SOURCE_DEFAULT) {
            val fx = runCatching { FxTwitterClient.fetchProfile(parsed.userName, parsed.userId.ifBlank {
                TwidgetStore.currentStats(context, parsed.userName).userId
            }) }.getOrNull()
            if (fx != null && (fx.isVerified != null || fx.isPrivate != null)) {
                return parsed.copy(
                    isVerified = parsed.isVerified ?: fx.isVerified,
                    isPrivate = parsed.isPrivate ?: fx.isPrivate,
                )
            }
        }
        if (!XApiClient.hasCredentials(settings)) return parsed
        return runCatching {
            val official = XApiClient.fetchProfile(context, parsed.userName)
            parsed.copy(
                isVerified = parsed.isVerified ?: official.isVerified,
                isPrivate = parsed.isPrivate ?: official.isPrivate,
            )
        }.getOrDefault(parsed)
    }

    private fun bridgeOfficialStatus(context: Context, username: String, endpoint: BridgeEndpoint): ProfileStats? {
        val encoded = URLEncoder.encode(username.trim().trimStart('@'), StandardCharsets.UTF_8.name())
        return runCatching {
            parseUser(read(context, "${endpoint.url}/official/user/$encoded", endpoint.token))
        }.getOrNull()?.takeIf { it.isPrivate != null || it.isVerified != null }
    }

    private fun finalize(parsed: ProfileStats, requestedUsername: String): ProfileStats {
        val username = parsed.userName.ifBlank { requestedUsername }
        return parsed.copy(
            fullName = parsed.fullName.ifBlank { requestedUsername },
            userName = username,
            profileImage = highResolutionProfileImageUrl(parsed.profileImage).ifBlank { fallbackAvatarUrl(username) },
            syncedAt = parsed.syncedAt,
        )
    }

    // X user public_metrics has no profile-wide likes count. Retain the last observation
    // when a direct provider omits it.
    private fun withAvailableLikes(context: Context, username: String, official: ProfileStats, allowFxFallback: Boolean = false): ProfileStats {
        if (official.likesKnown) return official
        val previous = TwidgetStore.currentStats(context, username)
        val live = if (allowFxFallback) {
            runCatching { FxTwitterClient.fetchProfile(username, official.userId.ifBlank { previous.userId }) }.getOrNull()
        } else null
        val likes = MetricProvenance.preferLiveThenPrevious(
            liveValue = live?.likeCount,
            liveKnown = live?.likesKnown == true,
            previousValue = previous.likeCount,
            previousKnown = previous.likesKnown,
        )
        return official.copy(likeCount = likes.value, likesKnown = likes.known)
    }

    // This route verifies a candidate only. It never opts the account into
    // shared history or forwards personal X / TwitterAPIs keys.
    internal fun onboardingProfile(settings: TwidgetSettings, username: String, suggest: Boolean): ProfileStats? {
        val endpoint = TwidgetStore.bridgeEndpoint(settings)
        val response = HttpTransport.post(
            ReportOperation.BRIDGE_PROFILE, "${endpoint.url}/onboarding/profile",
            org.json.JSONObject().put("username", username).put("suggestions", suggest).toString(),
            headers = buildMap {
                put("Content-Type", "application/json")
                if (endpoint.token.isNotBlank()) put("Authorization", "Bearer ${endpoint.token}")
            },
            connectTimeoutMs = 4000, readTimeoutMs = 18000, userAgent = "Twidget (Android)",
        )
        return onboardingResponse(response)
    }

    internal class MissingProfile(val suggestions: List<ProfileSuggestion>) : IllegalStateException("Profile not found")

    internal fun onboardingResponse(response: HttpTransport.Response): ProfileStats? {
        if (response.code == 404 || response.code in 500..504) {
            val error = runCatching { org.json.JSONObject(response.body) }.getOrNull()
            if (response.code == 404) {
                if (error?.optString("error") != "profile_not_found") return null
                val users = error.optJSONArray("suggestions") ?: throw MissingProfile(emptyList())
                val suggestions = (0 until minOf(20, users.length())).mapNotNull { index ->
                    val user = users.optJSONObject(index) ?: return@mapNotNull null
                    ProfileSuggestion.from(
                        user.opt("id") as? String ?: return@mapNotNull null,
                        user.opt("username") as? String ?: return@mapNotNull null,
                        (user.opt("name") as? String).orEmpty(),
                        (user.opt("avatar") as? String).orEmpty(),
                    )
                }
                throw MissingProfile(suggestions)
            }
            if (error?.optString("error") != "profile_fetch_failed") return null
        }
        val body = HttpTransport.requireSuccess(response, "Account lookup")
        return checkNotNull(parseOnboardingProfile(body)) { "Incomplete account response." }
    }

    internal fun parseOnboardingProfile(body: String): ProfileStats? {
        val json = org.json.JSONObject(body)
        val metadata = json.optJSONObject("profileMetadata") ?: return null
        if (metadata.optBoolean("stale", true)) return null
        if (json.opt("userName") !is String || json.opt("userId") !is String) return null
        for (key in listOf("followersCount", "followingsCount", "statusesCount")) {
            val value = json.opt(key)
            if (value !is Int && value !is Long) return null
        }
        return parseUser(body).copy(history = emptyList(), historyUserId = "", followerContext = null)
    }

    private fun read(context: Context?, url: String, apiKey: String): String {
        val startedAt = System.currentTimeMillis()
        val headers = buildMap {
            if (apiKey.isNotBlank()) {
                put("X-Rettiwt-Api-Key", apiKey)
                put("Authorization", "Bearer $apiKey")
            }
        }
        try {
            val response = HttpTransport.get(ReportOperation.BRIDGE_PROFILE, url, headers)
            BridgeLog.record(context, "GET", url, response.code, response.body, System.currentTimeMillis() - startedAt)
            return HttpTransport.requireSuccess(response, "Bridge")
        } catch (error: Exception) {
            BridgeLog.record(context, "GET", url, null, null, System.currentTimeMillis() - startedAt, error = error.message)
            throw error
        }
    }

    private fun parseUser(body: String): ProfileStats = NetworkResponseParsers.parseBridgeProfile(body)

    private fun highResolutionProfileImageUrl(url: String): String =
        url.trim()
            .replace(Regex("_normal(?=\\.[A-Za-z0-9]+(?:\\?|$))"), "_400x400")
            .replace(Regex("([?&]name=)normal(?=(&|$))")) { "${it.groupValues[1]}400x400" }

    private fun fallbackAvatarUrl(username: String): String =
        "https://unavatar.io/twitter/${URLEncoder.encode(username.trimStart('@'), StandardCharsets.UTF_8.name())}"
}
