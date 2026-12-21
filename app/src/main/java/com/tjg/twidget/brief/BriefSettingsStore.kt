package com.tjg.twidget.brief

import android.content.Context
import com.tjg.twidget.R
import com.tjg.twidget.data.SecureCredentialStore
import com.tjg.twidget.data.TwidgetStore

object BriefSettingsStore {
    private const val PREFS = "twidget_brief_settings"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
    private const val KEY_SETTINGS_VIEWED = "settings_viewed"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_CONTENT_PREFIX = "content_"
    private const val KEY_CONTENT_REGENERATION_PENDING = "content_regeneration_pending"
    private const val KEY_REVIEWS_SETTINGS_SEEN = "reviews_settings_seen"
    private const val KEY_REFRESH_ON_HOME = "refresh_on_home"

    fun reviewsSettingsSeen(context: Context): Boolean = prefs(context).getBoolean(KEY_REVIEWS_SETTINGS_SEEN, false)
    fun markReviewsSettingsSeen(context: Context) {
        if (!TwidgetStore.forceShowBadges(context)) prefs(context).edit().putBoolean(KEY_REVIEWS_SETTINGS_SEEN, true).apply()
    }

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun refreshOnHome(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REFRESH_ON_HOME, false)

    fun setRefreshOnHome(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_REFRESH_ON_HOME, enabled).apply()
    }

    fun onboardingComplete(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ONBOARDING_COMPLETE, false)

    fun setOnboardingComplete(context: Context, complete: Boolean) {
        prefs(context).edit().putBoolean(KEY_ONBOARDING_COMPLETE, complete).apply()
    }

    fun settingsViewed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SETTINGS_VIEWED, false)

    fun markSettingsViewed(context: Context) {
        if (TwidgetStore.forceShowBadges(context)) return
        prefs(context).edit().putBoolean(KEY_SETTINGS_VIEWED, true).apply()
    }

    fun showSettingsBadge(context: Context): Boolean =
        TwidgetStore.forceShowBadges(context) || !onboardingComplete(context) || !settingsViewed(context)

    fun provider(context: Context): BriefProviderMode =
        BriefProviderMode.fromStorageId(prefs(context).getString(KEY_PROVIDER, null))

    internal fun modeRevision(context: Context) = prefs(context).getLong("mode_revision", 0L)

    @Synchronized fun setProvider(context: Context, provider: BriefProviderMode) {
        if (provider != this.provider(context)) prefs(context).edit().putString(KEY_PROVIDER, provider.storageId)
            .putLong("mode_revision", modeRevision(context) + 1L).apply()
    }

    fun contentEnabled(context: Context, category: BriefContentCategory): Boolean =
        !category.isRetired() && prefs(context).getBoolean(KEY_CONTENT_PREFIX + category.storageId, true)

    fun setContentEnabled(
        context: Context,
        category: BriefContentCategory,
        enabled: Boolean,
    ) {
        if (contentEnabled(context, category) == enabled) return
        prefs(context).edit().putBoolean(KEY_CONTENT_PREFIX + category.storageId, enabled).apply {
            // Review entry points do not change the automatic card prompt.
            if (category != BriefContentCategory.TWEET_REVIEWS) putBoolean(KEY_CONTENT_REGENERATION_PENDING, true)
        }.apply()
    }

    fun contentRegenerationPending(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CONTENT_REGENERATION_PENDING, false)

    fun clearContentRegenerationPending(context: Context) {
        prefs(context).edit().putBoolean(KEY_CONTENT_REGENERATION_PENDING, false).apply()
    }

    fun enabledContent(context: Context): Set<BriefContentCategory> =
        BriefContentCategory.entries.filterTo(linkedSetOf()) { contentEnabled(context, it) }

    fun contentFingerprint(context: Context): String = BriefContentCategory.entries.filterNot {
        it == BriefContentCategory.TWEET_REVIEWS || it.isRetired()
    }.joinToString(",") {
        "${it.storageId}:${contentEnabled(context, it)}"
    }

    fun cloudLabel(context: Context): String = context.getString(when (BriefOpenAi.method(context)) {
        "gemini" -> R.string.brief_cloud_service_gemini
        "chatgpt" -> R.string.brief_cloud_service_chatgpt
        "key" -> R.string.brief_cloud_service_openai
        else -> R.string.review_cloud_generic
    })

    fun reviewDestination(context: Context): String = when {
        provider(context) == BriefProviderMode.LOCAL -> context.getString(R.string.review_local_only)
        !cloudConfigured(context) -> context.getString(R.string.review_provider_needed)
        else -> context.getString(R.string.review_via, cloudLabel(context))
    }

    fun cloudConfigured(context: Context): Boolean = when (BriefOpenAi.method(context)) {
        "gemini" -> geminiApiKey(context).isNotBlank()
        "chatgpt" -> BriefOpenAi.signedIn(context)
        "key" -> SecureCredentialStore.read(context, BriefOpenAi.KEY).isNotBlank()
        else -> false
    }

    fun geminiApiKey(context: Context): String =
        SecureCredentialStore.read(context, SecureCredentialStore.GEMINI_API_KEY)

    fun setCloudApiKey(context: Context, apiKey: String) {
        BriefOpenAi.saveKey(context, "gemini", apiKey, select = false)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
