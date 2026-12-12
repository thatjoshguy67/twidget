package com.tjg.twidget.brief

import android.content.Context

/** A job owns a route, never a credential that could be reused by a different client. */
internal data class BriefProviderConfig(
    val mode: BriefProviderMode,
    val method: String,
    val account: String?,
    val revision: Long,
    val modeRevision: Long,
    val model: String,
    val review: Boolean,
    val nanoModel: BriefNanoModelMode? = null,
) {
    fun isCurrent(context: Context) = this == capture(context, review)

    fun requireCloud(context: Context) {
        val current = capture(context, review)
        if (!allows(current)) throw BriefReviewException(
            if (current.mode == BriefProviderMode.LOCAL) BriefReviewFailure.LOCAL_ONLY
            else BriefReviewFailure.AUTHENTICATION)
    }

    fun allows(current: BriefProviderConfig) = mode != BriefProviderMode.LOCAL && this == current

    fun geminiKey(context: Context): String {
        check(method == "gemini")
        val key = BriefSettingsStore.geminiApiKey(context)
        requireCloud(context)
        if (key.isBlank()) throw BriefReviewException(BriefReviewFailure.MISSING_KEY)
        return key
    }

    companion object {
        fun capture(context: Context, review: Boolean = false): BriefProviderConfig {
            val prefs = BriefOpenAi.prefs(context)
            val method = BriefOpenAi.method(context)
            return BriefProviderConfig(BriefSettingsStore.provider(context), method,
                if (method == "chatgpt") prefs.getString("account", null) else null,
                prefs.getLong("provider_revision", 0L), BriefSettingsStore.modeRevision(context),
                if (method == "gemini") BriefModelPolicy.geminiModel(context, review)
                else BriefOpenAi.selectedModel(context, review), review,
                if (review) null else BriefAiCoordinator.nanoModelMode(context))
        }
    }
}
