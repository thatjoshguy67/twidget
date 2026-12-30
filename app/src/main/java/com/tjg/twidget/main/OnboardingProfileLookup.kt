package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.providers.FxTwitterClient
import java.io.IOException

internal object OnboardingProfileLookup {
    private val numericId = Regex("[1-9][0-9]{0,19}")

    fun resolve(
        handle: String,
        savedId: String,
        bridge: (String) -> ProfileStats?,
        direct: (String, String) -> ProfileStats = FxTwitterClient::fetchProfile,
        followerId: String = "",
    ): ProfileStats {
        val username = OnboardingHandleInput.normalize(handle)
        require(OnboardingHandleInput.isValid(username))
        // Only use the direct route when the bridge is unreachable or predates
        // setup support. Never retry a rejected owner or repeat the provider chain.
        val result = try {
            bridge(username)
        } catch (error: IOException) {
            if (Thread.currentThread().isInterrupted) throw error
            null
        }
        val profile = result ?: try {
            direct(username, savedId)
        } catch (error: HttpTransport.HttpException) {
            // A lone FxTwitter 404 is not reliable evidence that the handle is missing.
            if (error.code == 404) throw IllegalStateException("Account lookup unavailable", error)
            throw error
        }
        check(OnboardingHandleInput.sameAccount(profile.userName, username) &&
            numericId.matches(profile.userId) && (savedId.isEmpty() || savedId == profile.userId) &&
            (!numericId.matches(followerId) || followerId == profile.userId)) {
            "X account identity changed."
        }
        check(profile.followersKnown && profile.followingKnown && profile.postsKnown &&
            profile.followersCount >= 0 && profile.followingsCount >= 0 && profile.statusesCount >= 0
        ) { "Incomplete profile." }
        return profile
    }
}
