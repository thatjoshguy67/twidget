package com.tjg.twidget.data

import com.tjg.twidget.core.UiMessages
import android.content.Context
import android.content.SharedPreferences
import com.tjg.twidget.BuildConfig
import com.tjg.twidget.R
import com.tjg.twidget.analytics.ActivityClient
import com.tjg.twidget.analytics.HistoricalAnalyticsWorker
import com.tjg.twidget.analytics.XAnalyticsImportPolicy
import com.tjg.twidget.banger.BangerClient
import com.tjg.twidget.banger.BangerScanWorker
import com.tjg.twidget.bridge.BridgeHandleMigrationWorker
import com.tjg.twidget.bridge.FollowerLossStore
import com.tjg.twidget.bridge.HistoryPool
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.core.HistoryMigrationPolicy
import com.tjg.twidget.env.BuildVars
import com.tjg.twidget.schedule.ScheduleAccountCleanup
import com.tjg.twidget.core.json
import com.tjg.twidget.main.MilestonePolicy
import com.tjg.twidget.main.MilestoneSettings
import com.tjg.twidget.update.AppVersion
import java.net.URI
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

data class ProfileStats(
    val fullName: String,
    val userName: String,
    val followersCount: Long,
    val followingsCount: Long,
    val statusesCount: Long,
    val likeCount: Long,
    val profileImage: String = "",
    val isVerified: Boolean? = null,
    val isPrivate: Boolean? = null,
    val syncedAt: Long = System.currentTimeMillis(),
    val history: List<HistorySample> = emptyList(),
    // In-memory request ownership only; never serialized into a profile or shared history.
    val accountGeneration: Long? = null,
    val followersKnown: Boolean = true,
    val followingKnown: Boolean = true,
    val postsKnown: Boolean = true,
    val likesKnown: Boolean = true,
    val userId: String = "",
    val requestedUsername: String? = null,
    val historyUserId: String = "",
    val profileDetails: SharedProfileDetails = SharedProfileDetails(),
    val profileExpiresAt: Long = 0,
    val followerContext: FollowerContext? = null,
)

data class SharedProfileDetails(val bio: String? = null, val bannerImage: String? = null,
    val location: String? = null, val website: String? = null, val accountCreatedAt: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("bio", bio ?: JSONObject.NULL)
        .put("bannerImage", bannerImage ?: JSONObject.NULL).put("location", location ?: JSONObject.NULL)
        .put("website", website ?: JSONObject.NULL).put("accountCreatedAt", accountCreatedAt ?: JSONObject.NULL)
    companion object {
        fun fromJson(json: JSONObject): SharedProfileDetails {
            fun text(key: String): String? = (json.opt(key) as? String)?.take(10_000)
            return SharedProfileDetails(text("bio"), text("bannerImage"), text("location"), text("website"), text("accountCreatedAt"))
        }
    }
}

data class HistorySample(
    val dayLabel: String,
    val followers: Long,
    val following: Long,
    val posts: Long,
    val likes: Long,
    val timestamp: Long,
    // Chart context, including stored legacy/archive estimates and render-time
    // interpolation. Estimates never feed deltas or insight numbers.
    val estimated: Boolean = false,
    val followersKnown: Boolean = true,
    val followingKnown: Boolean = true,
    val postsKnown: Boolean = true,
    val likesKnown: Boolean = true,
    // Reconstructed from an X Analytics CSV selected for this account.
    // Local imports stay on-device; sharedImport marks bridge-verified rows.
    val imported: Boolean = false,
    // True when the bridge admitted the import after server-side validation.
    val sharedImport: Boolean = false,
)

data class TwidgetSettings(
    val username: String,
    val bridgeUrl: String,
    val apiKey: String,
    val xApiToken: String,
    val xApiKey: String,
    val xApiSecret: String,
    val refreshOnLaunch: Boolean,
    val refreshIntervalMinutes: Int,
    val widgetTapAction: String,
    val dataSource: String,
    val shareHistory: Boolean,
    val useStagingBridge: Boolean = false,
)

// Resolved bridge target for the current settings: the shared Twidget bridge
// by default, or the user's own instance (with its token) when self-hosted is
// the active source. The token is never sent to the shared bridge.
data class BridgeEndpoint(val url: String, val token: String)

data class TwidgetWidgetSettings(
    val tintAlpha: Int,
    val tintColor: Int,
    val logo: String,
    val tapAction: String,
    val accountUsername: String,
    val colorMode: String,
    val fontFamily: String,
    val showDelta: Boolean = true,
    val language: String = "DEFAULT",
    val style: com.tjg.twidget.widget.WidgetStyle = com.tjg.twidget.widget.WidgetStyle.ONE_UI,
    val containedFooter: Boolean = false,
    val briefDynamic: Boolean = false,
    val briefPrimaryColor: Int = 0xFF1881FF.toInt(),
    val briefSecondaryColor: Int = 0xFF64CFFF.toInt(),
    val briefBackgroundEnabled: Boolean = true,
)

enum class HistoryRange(val labelRes: Int, val requiredDays: Int) {
    WEEK(R.string.range_7d, 7),
    MONTH(R.string.range_1m, 30),
    THREE_MONTHS(R.string.range_3m, 90),
    YEAR(R.string.range_1y, 365),
    ALL_TIME(R.string.range_all_time, 0),
}

object TwidgetStore {
    const val PREFS = "twidget_prefs"
    const val TAP_REFRESH = "refresh"
    const val TAP_PROFILE = "profile"
    const val TAP_APP = "app"
    const val DATA_SOURCE_DEFAULT = "default_rettiwt"
    const val DATA_SOURCE_SELF_HOSTED = "self_hosted_rettiwt"
    const val DATA_SOURCE_X_API = "official_x_api"
    const val DATA_SOURCE_TWITTERAPIS = "twitterapis"
    const val DATA_SOURCE_FXTWITTER = "fxtwitter"
    const val COLOR_MODE_LIGHT = "light"
    const val COLOR_MODE_DARK = "dark"
    const val COLOR_MODE_SYSTEM = "system"
    const val FONT_SYSTEM = "system"
    const val FONT_ONE_UI_SANS = "one_ui_sans"
    const val FONT_ONE_UI_SANS_FLEX = "one_ui_sans_flex"
    const val FONT_GOOGLE_SANS_FLEX = "google_sans_flex"

    private const val KEY_USERNAME = "username"
    private const val KEY_BRIDGE_URL = "bridge_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_X_API_TOKEN = "x_api_token"
    private const val KEY_X_API_KEY = "x_api_key"
    private const val KEY_X_API_SECRET = "x_api_secret"
    private const val KEY_X_API_BEARER = "x_api_bearer"
    private const val KEY_REFRESH_ON_LAUNCH = "refresh_on_launch"
    private const val KEY_REFRESH_INTERVAL = "refresh_interval"
    private const val KEY_TAP_ACTION = "tap_action"
    private const val KEY_DATA_SOURCE = "data_source"
    private const val KEY_SHARE_HISTORY = "share_history"
    private const val KEY_PROFILE = "profile"
    private const val KEY_HISTORY = "history"
    private const val KEY_ONBOARDED = "onboarded"
    private const val KEY_ACCOUNTS = "accounts"
    private const val KEY_DASHBOARD_CARDS = "dashboard_cards"
    private const val KEY_DASHBOARD_LARGE_CARDS = "dashboard_large_cards"
    private const val KEY_DASHBOARD_FOLLOWER_SPLIT = "dashboard_follower_split_v1"
    private const val KEY_DASHBOARD_CARDS_MIGRATED = "dashboard_cards_migrated_v6"
    private const val KEY_DASHBOARD_BRIEF_FIRST_MIGRATED = "dashboard_brief_first_migrated_v1"
    private const val KEY_HISTORY_MIGRATION_VERSION = "history_migration_version"
    private const val KEY_DEBUG_MENU = "debug_menu_unlocked"
    private const val KEY_USE_STAGING_BRIDGE = "debug_use_staging_bridge"
    const val KEY_FORCE_BADGES = "debug_force_badges"
    private const val KEY_FAKE_UPDATE = "debug_fake_update"
    private const val KEY_SPOOFED_APP_VERSION = "debug_spoofed_app_version"
    private const val KEY_SPOOFED_APP_VERSION_ENABLED = "debug_spoofed_app_version_enabled"
    private const val KEY_UPDATE_AVAILABLE = "update_available"
    private const val KEY_UPDATE_VERSION = "update_version"
    private const val KEY_ESTIMATE_TIP_DISMISSED = "estimate_tip_dismissed"
    private const val KEY_UPDATE_SUGGESTION_DISMISSED = "update_suggestion_dismissed"
    private const val STAGING_BRIDGE_HOST = "twidget-bridge-staging.up.railway.app"
    const val DEFAULT_BRIDGE_URL = "https://twidget-bridge-production.up.railway.app"
    internal const val STAGING_BRIDGE_URL = "https://$STAGING_BRIDGE_HOST"
    private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    private const val MAX_HISTORY_DAYS = 400
    // v5 persists per-metric provenance while retaining v4's removal of
    // estimates and preservation of legitimate flat real periods.
    private const val HISTORY_MIGRATION_VERSION = 5
    private val LEGACY_SEEDED_FOLLOWER_GAINS = listOf(18L, 9L, 21L, 15L, 14L, 26L)
    val DEFAULT_DASHBOARD_CARDS = listOf(
        "milestone",
        "followers",
        "engagement_mix",
        "original_replies",
        "follower_count",
        "top_followers",
        "daily_streak",
        "follower_ratio",
        "engagement_rate",
        "post_rate",
        "likes_per_post",
        "following",
        "avg_views",
        "total_views",
        "avg_engagements",
        "median_engagements",
        "x_impressions",
        "x_engagements",
        "x_profile_visits",
        "x_likes_received",
        "posts",
        "likes",
        "all_time_post",
        "best_post_card",
        "worst_post_card",
    )
    val AVAILABLE_DASHBOARD_CARDS = DEFAULT_DASHBOARD_CARDS + "unfollows"
    // These were fixed-width charts. Keep existing layouts wide until their owner shrinks them.
    private val wideByDefault = setOf("following", "posts", "likes")
    const val LOGO_X = "x"
    const val LOGO_TWITTER = "twitter"

    fun settings(context: Context): TwidgetSettings {
        val prefs = prefs(context)
        SecureCredentialStore.migrateFrom(context, prefs)
        return TwidgetSettings(
            username = prefs.getString(KEY_USERNAME, "") ?: "",
            bridgeUrl = selfHostedUrl(prefs),
            apiKey = SecureCredentialStore.read(context, SecureCredentialStore.BRIDGE_API_TOKEN),
            xApiToken = SecureCredentialStore.read(context, SecureCredentialStore.X_API_TOKEN),
            xApiKey = SecureCredentialStore.read(context, SecureCredentialStore.X_API_KEY),
            xApiSecret = SecureCredentialStore.read(context, SecureCredentialStore.X_API_SECRET),
            refreshOnLaunch = prefs.getBoolean(KEY_REFRESH_ON_LAUNCH, true),
            refreshIntervalMinutes = prefs.getInt(KEY_REFRESH_INTERVAL, 15).coerceIn(15, 240),
            widgetTapAction = prefs.getString(KEY_TAP_ACTION, TAP_APP) ?: TAP_APP,
            dataSource = prefs.getString(KEY_DATA_SOURCE, DATA_SOURCE_FXTWITTER) ?: DATA_SOURCE_FXTWITTER,
            shareHistory = prefs.getBoolean(KEY_SHARE_HISTORY, false),
            useStagingBridge = useStagingBridge(context),
        )
    }

    @Synchronized
    fun saveSettings(context: Context, settings: TwidgetSettings) {
        val previous = this.settings(context)
        val username = normalizeUsername(settings.username)
        val bridgeUrl = settings.bridgeUrl.trim().trimEnd('/')
        require(bridgeUrl == previous.bridgeUrl || isValidBridgeUrl(bridgeUrl)) {
            "Use an HTTPS bridge URL, or HTTP with localhost or 127.0.0.1."
        }
        SecureCredentialStore.write(
            context,
            buildMap {
                put(SecureCredentialStore.BRIDGE_API_TOKEN, settings.apiKey)
                put(SecureCredentialStore.X_API_TOKEN, settings.xApiToken)
                put(SecureCredentialStore.X_API_KEY, settings.xApiKey)
                put(SecureCredentialStore.X_API_SECRET, settings.xApiSecret)
                if (previous.xApiKey != settings.xApiKey.trim() || previous.xApiSecret != settings.xApiSecret.trim()) {
                    put(SecureCredentialStore.X_API_BEARER, "")
                }
            },
        )
        prefs(context).edit()
            .putString(KEY_USERNAME, username)
            .putString(KEY_BRIDGE_URL, bridgeUrl)
            .putBoolean(KEY_REFRESH_ON_LAUNCH, settings.refreshOnLaunch)
            .putInt(KEY_REFRESH_INTERVAL, settings.refreshIntervalMinutes.coerceIn(15, 240))
            .putString(KEY_TAP_ACTION, settings.widgetTapAction)
            .putString(KEY_DATA_SOURCE, settings.dataSource)
            .putBoolean(KEY_SHARE_HISTORY, settings.shareHistory)
            .apply()
        if (username.isNotBlank()) addAccount(context, username)
        if (previous.username != username || previous.shareHistory != settings.shareHistory ||
            previous.dataSource != settings.dataSource || previous.bridgeUrl != bridgeUrl || previous.apiKey != settings.apiKey.trim()) {
            com.tjg.twidget.bridge.PrimaryProfileReporter.enqueue(context, force = true)
        }
        if (!previous.shareHistory && settings.shareHistory) BridgeHandleMigrationWorker.enqueueIfPending(context)
        if (previous.dataSource != settings.dataSource || previous.shareHistory != settings.shareHistory) {
            accounts(context).forEach { BangerScanWorker.enqueue(context, it, force = true) }
        }
    }

    // Check the host so a saved port, path or trailing DNS dot cannot bypass the build restriction.
    internal fun isRestrictedBridgeUrl(value: String): Boolean {
        if (BuildConfig.DEBUG || value.isBlank()) return false
        val host = runCatching { URI(value).host }.getOrNull() ?: return false
        return host.trimEnd('.').equals(STAGING_BRIDGE_HOST, ignoreCase = true)
    }

    // `bridgeUrl` holds only a user-entered self-hosted URL. Older builds
    // persisted the shared bridge URL as if the user had typed it; treat that
    // stored value as "not customised".
    private fun selfHostedUrl(prefs: SharedPreferences): String =
        (prefs.getString(KEY_BRIDGE_URL, "") ?: "").trim().trimEnd('/')
            .takeUnless { isRestrictedBridgeUrl(it) || it == DEFAULT_BRIDGE_URL || it == STAGING_BRIDGE_URL }.orEmpty()

    fun useStagingBridge(context: Context): Boolean =
        BuildConfig.DEBUG && prefs(context).getBoolean(KEY_USE_STAGING_BRIDGE, true)

    fun setUseStagingBridge(context: Context, enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        prefs(context).edit().putBoolean(KEY_USE_STAGING_BRIDGE, enabled).apply()
    }

    fun sharedBridgeUrl(context: Context): String =
        if (useStagingBridge(context)) STAGING_BRIDGE_URL else DEFAULT_BRIDGE_URL

    fun bridgeEndpoint(settings: TwidgetSettings): BridgeEndpoint {
        val custom = settings.bridgeUrl.trim().trimEnd('/').takeUnless(::isRestrictedBridgeUrl).orEmpty()
        return if (settings.dataSource == DATA_SOURCE_SELF_HOSTED && custom.isNotBlank()) {
            require(isValidBridgeUrl(custom)) { "Invalid self-hosted bridge URL." }
            BridgeEndpoint(custom, settings.apiKey)
        } else {
            BridgeEndpoint(if (BuildConfig.DEBUG && settings.useStagingBridge) STAGING_BRIDGE_URL else DEFAULT_BRIDGE_URL, "")
        }
    }

    internal fun isValidBridgeUrl(value: String): Boolean {
        if (value.isEmpty()) return true
        if (isRestrictedBridgeUrl(value)) return false
        val url = runCatching { URI(value) }.getOrNull() ?: return false
        if (url.host == null || url.userInfo != null || url.rawQuery != null || url.rawFragment != null) return false
        return url.scheme.equals("https", true) ||
            (url.scheme.equals("http", true) && url.host.lowercase(Locale.US) in setOf("localhost", "127.0.0.1"))
    }

    fun forceShowBadges(context: Context): Boolean =
        debugMenuUnlocked(context) && prefs(context).getBoolean(KEY_FORCE_BADGES, false)

    fun debugMenuUnlocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEBUG_MENU, false)

    fun setDebugMenuUnlocked(context: Context, unlocked: Boolean) {
        val clearCelebrations = !unlocked && prefs(context)
            .getBoolean(com.tjg.twidget.main.MilestoneCelebration.DEBUG_FORCE_KEY, false)
        prefs(context).edit().apply {
            putBoolean(KEY_DEBUG_MENU, unlocked)
            // A faked update must not leave a phantom badge behind once the
            // debug menu (its only off switch) is hidden.
            if (!unlocked) {
                remove(KEY_FORCE_BADGES)
                remove(KEY_FAKE_UPDATE)
                remove(KEY_SPOOFED_APP_VERSION)
                remove(KEY_SPOOFED_APP_VERSION_ENABLED)
                remove(KEY_USE_STAGING_BRIDGE)
                remove(com.tjg.twidget.main.MilestoneCelebration.DEBUG_FORCE_KEY)
            }
        }.apply()
        if (clearCelebrations) com.tjg.twidget.main.MilestoneCelebration.setForceEnabled(context, false)
    }

    fun fakeUpdateAvailable(context: Context): Boolean =
        BuildVars.IN_APP_UPDATES && prefs(context).getBoolean(KEY_FAKE_UPDATE, false)

    /** Debug-only installed-version override used for GitHub release eligibility checks. */
    fun spoofedAppVersion(context: Context): String? =
        prefs(context).getString(KEY_SPOOFED_APP_VERSION, null)?.trim()?.takeIf(String::isNotBlank)

    fun spoofedAppVersionEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPOOFED_APP_VERSION_ENABLED, false)

    fun setSpoofedAppVersionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().apply {
            putBoolean(KEY_SPOOFED_APP_VERSION_ENABLED, enabled)
            if (enabled) remove(KEY_FAKE_UPDATE)
        }.apply()
    }

    fun setSpoofedAppVersion(context: Context, version: String?) {
        prefs(context).edit().apply {
            if (version.isNullOrBlank()) remove(KEY_SPOOFED_APP_VERSION)
            else {
                putString(KEY_SPOOFED_APP_VERSION, version.trim())
                remove(KEY_FAKE_UPDATE)
            }
        }.apply()
    }

    fun updateCheckVersion(context: Context, installedVersion: String): String =
        if (BuildVars.IN_APP_UPDATES && debugMenuUnlocked(context) &&
            spoofedAppVersionEnabled(context)) {
            spoofedAppVersion(context) ?: installedVersion
        } else {
            installedVersion
        }
    fun setFakeUpdateAvailable(context: Context, enabled: Boolean) {
        val preferences = prefs(context)
        val wasEnabled = preferences.getBoolean(KEY_FAKE_UPDATE, false)
        preferences.edit().apply {
            putBoolean(KEY_FAKE_UPDATE, enabled)
            if (enabled && !wasEnabled) remove(KEY_UPDATE_SUGGESTION_DISMISSED)
        }.apply()
    }

    // Powers the update badges (Settings "About Twidget" row, drawer settings
    // cog). Reflects the last completed real check, or the debug fake flag.
    fun updateAvailable(context: Context): Boolean =
        BuildVars.IN_APP_UPDATES && (fakeUpdateAvailable(context) ||
            prefs(context).getBoolean(KEY_UPDATE_AVAILABLE, false))

    fun setUpdateAvailable(context: Context, available: Boolean, version: String? = null) {
        val preferences = prefs(context)
        val wasAvailable = preferences.getBoolean(KEY_UPDATE_AVAILABLE, false)
        val previousVersion = preferences.getString(KEY_UPDATE_VERSION, null)
        preferences.edit().apply {
            putBoolean(KEY_UPDATE_AVAILABLE, available)
            if (available && !version.isNullOrBlank()) {
                putString(KEY_UPDATE_VERSION, version)
            } else {
                remove(KEY_UPDATE_VERSION)
            }
            if (available && (!wasAvailable || version != previousVersion)) {
                remove(KEY_UPDATE_SUGGESTION_DISMISSED)
            }
        }.apply()
    }

    /** Last successfully detected update, independent of whether its Settings card was dismissed. */
    fun detectedUpdateVersion(context: Context): String? {
        if (!BuildVars.IN_APP_UPDATES) return null
        val preferences = prefs(context)
        if (fakeUpdateAvailable(context)) return fakeUpdateVersion(context)
        if (!preferences.getBoolean(KEY_UPDATE_AVAILABLE, false)) return null
        val available = preferences.getString(KEY_UPDATE_VERSION, null)?.takeIf(String::isNotBlank) ?: return null
        val availableVersion = AppVersion.parse(available) ?: return null
        val installedVersion = installedAppVersion(context) ?: return null
        return available.takeIf { availableVersion > installedVersion }
    }

    fun updateSuggestionVersion(context: Context): String? {
        if (prefs(context).getBoolean(KEY_UPDATE_SUGGESTION_DISMISSED, false)) return null
        return detectedUpdateVersion(context)
    }

    private fun fakeUpdateVersion(context: Context): String {
        val current = installedAppVersion(context) ?: AppVersion(1, 0, 0, null, null)
        return AppVersion(current.major, current.minor + 1, 0, null, null).toString()
    }

    private fun installedAppVersion(context: Context): AppVersion? =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName?.let(AppVersion::parse)

    fun dismissUpdateSuggestion(context: Context) {
        prefs(context).edit().putBoolean(KEY_UPDATE_SUGGESTION_DISMISSED, true).apply()
    }

    // This chart legend is shared by every account, so acknowledgement is app-wide.
    fun isEstimateTipDismissed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ESTIMATE_TIP_DISMISSED, false)

    fun dismissEstimateTip(context: Context) {
        prefs(context).edit().putBoolean(KEY_ESTIMATE_TIP_DISMISSED, true).apply()
    }

    fun cachedXApiBearer(context: Context): String {
        SecureCredentialStore.migrateFrom(context, prefs(context))
        return SecureCredentialStore.read(context, SecureCredentialStore.X_API_BEARER)
    }

    @Synchronized
    internal fun saveXApiBearer(context: Context, token: String, credentials: TwidgetSettings) {
        val current = settings(context)
        if (current.xApiKey != credentials.xApiKey || current.xApiSecret != credentials.xApiSecret) return
        SecureCredentialStore.write(
            context,
            mapOf(SecureCredentialStore.X_API_BEARER to token),
        )
    }

    fun isOnboarded(context: Context): Boolean {
        val prefs = prefs(context)
        return prefs.getBoolean(KEY_ONBOARDED, false) ||
            normalizeUsername(prefs.getString(KEY_USERNAME, "").orEmpty()).isNotBlank()
    }

    @Synchronized
    fun completeOnboarding(context: Context, username: String) {
        val cleanUsername = normalizeUsername(username)
        val current = settings(context)
        SecureCredentialStore.write(
            context,
            mapOf(SecureCredentialStore.BRIDGE_API_TOKEN to current.apiKey),
        )
        prefs(context).edit()
            .putString(KEY_USERNAME, cleanUsername)
            .putString(KEY_BRIDGE_URL, current.bridgeUrl.trim().trimEnd('/'))
            .putBoolean(KEY_REFRESH_ON_LAUNCH, current.refreshOnLaunch)
            .putInt(KEY_REFRESH_INTERVAL, current.refreshIntervalMinutes.coerceIn(15, 240))
            .putString(KEY_TAP_ACTION, current.widgetTapAction)
            .putString(KEY_DATA_SOURCE, current.dataSource)
            .putBoolean(KEY_SHARE_HISTORY, current.shareHistory)
            .putBoolean(KEY_ONBOARDED, cleanUsername.isNotBlank())
            .remove(KEY_PROFILE)
            .remove(KEY_HISTORY)
            .apply()
        if (cleanUsername.isNotBlank()) addAccount(context, cleanUsername)
    }

    @Synchronized
    fun addOnboardingAccount(context: Context, username: String) {
        val cleanUsername = normalizeUsername(username)
        if (cleanUsername.isBlank()) return
        prefs(context).edit()
            .putBoolean(KEY_ONBOARDED, true)
            .apply()
        addAccount(context, cleanUsername)
    }

    fun widgetSettings(
        context: Context, appWidgetId: Int = 0,
        kind: com.tjg.twidget.widget.WidgetKind = com.tjg.twidget.widget.WidgetKind.forWidget(context, appWidgetId),
    ): TwidgetWidgetSettings {
        val prefs = prefs(context)
        val defaults = kind.defaultsSuffix
        val suffix = if (appWidgetId > 0) "_$appWidgetId" else defaults
        fun string(key: String, fallback: String): String =
            prefs.getString("$key$suffix", prefs.getString("$key$defaults", prefs.getString(key, fallback))) ?: fallback
        fun integer(key: String, fallback: Int): Int =
            prefs.getInt("$key$suffix", prefs.getInt("$key$defaults", prefs.getInt(key, fallback)))
        fun boolean(key: String, fallback: Boolean): Boolean =
            prefs.getBoolean("$key$suffix", prefs.getBoolean("$key$defaults", prefs.getBoolean(key, fallback)))
        val style = com.tjg.twidget.widget.WidgetStyle.resolve(string("widget_style", ""))
        return TwidgetWidgetSettings(
            tintAlpha = integer("widget_tint_alpha", 205).coerceIn(30, 245),
            tintColor = integer("widget_tint_color", 0x00FFFFFF),
            logo = string("widget_logo", com.tjg.twidget.ui.AppAppearance.logo(context)),
            tapAction = string("widget_tap_action", prefs.getString(KEY_TAP_ACTION, TAP_APP) ?: TAP_APP),
            accountUsername = string("widget_account", ""),
            colorMode = string("widget_color_mode", COLOR_MODE_SYSTEM),
            fontFamily = normalizeWidgetFont(string("widget_font_family", style.defaultFont)),
            showDelta = boolean("widget_show_delta", true),
            language = string("widget_language", "DEFAULT"),
            style = style,
            containedFooter = boolean("widget_contained_footer", false),
            briefDynamic = boolean("widget_brief_dynamic", false),
            briefPrimaryColor = integer("widget_brief_primary", 0xFF1881FF.toInt()) or 0xFF000000.toInt(),
            briefSecondaryColor = integer("widget_brief_secondary", 0xFF64CFFF.toInt()) or 0xFF000000.toInt(),
            briefBackgroundEnabled = boolean("widget_brief_background", true),
        )
    }

    fun saveWidgetSettings(
        context: Context, appWidgetId: Int, settings: TwidgetWidgetSettings,
        kind: com.tjg.twidget.widget.WidgetKind = com.tjg.twidget.widget.WidgetKind.forWidget(context, appWidgetId),
    ) {
        // Preserve the previous shared defaults for other types before changing Followers.
        // This also migrates old installations lazily without changing existing widget overrides.
        if (appWidgetId <= 0 && kind == com.tjg.twidget.widget.WidgetKind.FOLLOWERS) {
            com.tjg.twidget.widget.WidgetKind.entries.filter { it != kind }.forEach { other ->
                if (!prefs(context).contains("widget_style${other.defaultsSuffix}"))
                    saveWidgetSettings(context, 0, widgetSettings(context, kind = other), other)
            }
        }
        val suffix = if (appWidgetId > 0) "_$appWidgetId" else kind.defaultsSuffix
        prefs(context).edit()
            .putInt("widget_tint_alpha$suffix", settings.tintAlpha.coerceIn(30, 245))
            .putInt("widget_tint_color$suffix", settings.tintColor)
            .putString("widget_logo$suffix", settings.logo)
            .putString("widget_tap_action$suffix", settings.tapAction)
            .putString("widget_account$suffix", normalizeUsername(settings.accountUsername))
            .putString("widget_color_mode$suffix", settings.colorMode)
            .putString("widget_font_family$suffix", normalizeWidgetFont(settings.fontFamily))
            .putBoolean("widget_show_delta$suffix", settings.showDelta)
            .putString("widget_language$suffix", settings.language)
            .putString("widget_style$suffix", settings.style.storedValue)
            .putBoolean("widget_contained_footer$suffix", settings.containedFooter)
            .putBoolean("widget_brief_dynamic$suffix", settings.briefDynamic)
            .putInt("widget_brief_primary$suffix", settings.briefPrimaryColor)
            .putInt("widget_brief_secondary$suffix", settings.briefSecondaryColor)
            .putBoolean("widget_brief_background$suffix", settings.briefBackgroundEnabled)
            .apply()
    }

    fun normalizeWidgetFont(fontFamily: String?): String = when (fontFamily) {
        FONT_SYSTEM -> FONT_SYSTEM
        FONT_ONE_UI_SANS_FLEX -> FONT_ONE_UI_SANS_FLEX
        FONT_GOOGLE_SANS_FLEX -> FONT_GOOGLE_SANS_FLEX
        else -> FONT_ONE_UI_SANS
    }

    @Synchronized
    fun recoverAccountMigration(context: Context) { AccountHandleMigration.recover(context) }

    @Synchronized
    fun canonicalAccount(context: Context, username: String): String {
        recoverAccountMigration(context)
        val clean = normalizeUsername(username)
        return prefs(context).getString(AccountHandleMigration.REDIRECT_PREFIX + clean.lowercase(Locale.US), clean) ?: clean
    }

    @Synchronized
    internal fun isCurrentAccount(context: Context, username: String, generation: Long): Boolean {
        recoverAccountMigration(context)
        return !prefs(context).getBoolean(removedAccountKey(username), false) &&
            accountGeneration(context, username) == generation
    }

    internal fun <T> withAccountGeneration(context: Context, username: String, generation: Long, write: () -> T): T = synchronized(this) {
        check(isCurrentAccount(context, username, generation)) {
            "The account changed while data was loading. Refresh the current handle."
        }
        write()
    }

    internal fun verifiedProfileHistory(profile: ProfileStats): List<HistorySample> =
        if (profile.userId.isNotBlank() && profile.historyUserId == profile.userId) profile.history else emptyList()

    fun accounts(context: Context): List<String> {
        recoverAccountMigration(context)
        val saved = prefs(context).getString(KEY_ACCOUNTS, null)?.let { encoded ->
            runCatching {
                val array = JSONArray(encoded)
                List(array.length()) { index -> normalizeUsername(array.getString(index)) }
            }.getOrNull()
        }.orEmpty()
        val default = settings(context).username
        return (saved + default)
            .map(::normalizeUsername)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }
    }

    @Synchronized
    fun addAccount(context: Context, username: String) {
        val cleanUsername = normalizeUsername(username)
        if (cleanUsername.isBlank()) return
        val existing = accounts(context)
        val isNew = existing.none { it.equals(cleanUsername, ignoreCase = true) }
        val wasRemoved = prefs(context).getBoolean(removedAccountKey(cleanUsername), false)
        if (wasRemoved) prefs(context).edit().remove(removedAccountKey(cleanUsername))
            .remove(AccountHandleMigration.REDIRECT_PREFIX + cleanUsername.lowercase(Locale.US)).apply()
        if (!isNew) return
        val next = (existing + cleanUsername).distinctBy { it.lowercase(Locale.US) }
        prefs(context).edit()
            .putString(KEY_ACCOUNTS, JSONArray(next).toString())
            .apply()
        if (isNew) BangerScanWorker.enqueue(context, cleanUsername)
    }

    @Synchronized
    fun removeAccount(context: Context, username: String) {
        // A delayed removal for an old handle must never follow a rename redirect.
        val cleanUsername = normalizeUsername(username)
        if (cleanUsername.isBlank() || accounts(context).none { it.equals(cleanUsername, true) }) return
        val userId = currentStats(context, cleanUsername).userId
        val remaining = accounts(context).filterNot { it.equals(cleanUsername, ignoreCase = true) }
        val edit = prefs(context).edit()
            .putBoolean(removedAccountKey(cleanUsername), true)
            .putLong(accountGenerationKey(cleanUsername), accountGeneration(context, cleanUsername) + 1L)
            .putString(KEY_ACCOUNTS, JSONArray(remaining).toString())
            .remove(BridgeHandleMigrationWorker.PENDING_PREFIX + cleanUsername.lowercase(Locale.US))
        val formerHandles = mutableListOf<String>()
        // Widgets pinned to the deleted account revert to the default account.
        prefs(context).all.forEach { (key, value) ->
            if (key.startsWith("widget_account") && value is String &&
                normalizeUsername(value).equals(cleanUsername, ignoreCase = true)
            ) {
                edit.putString(key, "")
            }
            if (key.startsWith(AccountHandleMigration.REDIRECT_PREFIX) && value is String && value.equals(cleanUsername, true)) {
                val alias = key.removePrefix(AccountHandleMigration.REDIRECT_PREFIX)
                formerHandles.add(alias)
                edit.remove(BridgeHandleMigrationWorker.PENDING_PREFIX + alias)
            }
        }
        edit.apply()
        clearCachedStats(context, cleanUsername)
        com.tjg.twidget.analytics.ImportedAnalyticsStore.clear(context, cleanUsername)
        com.tjg.twidget.analytics.InteractionStore.clear(context, cleanUsername)
        com.tjg.twidget.followers.TopFollowersStore.clear(context, cleanUsername)
        FollowerLossStore.clear(context, userId)
        (formerHandles + cleanUsername).forEach { handle ->
            HistoricalAnalyticsWorker.cancel(context, handle)
            HistoryPool.clearTimestamps(context, handle)
            ActivityClient.clearRefreshTimestamps(context, handle)
        }
        BangerClient.clear(context, cleanUsername)
        BangerScanWorker.clear(context, cleanUsername)
        AccountHandleMigration.removeSourceData(context, cleanUsername)
        val cleanEdit = prefs(context).edit()
        prefs(context).all.keys.filter { AccountHandleMigration.mainKey(it, cleanUsername, cleanUsername) != null }.forEach(cleanEdit::remove)
        cleanEdit.apply()
        ScheduleAccountCleanup.removeAccountSchedules(context, cleanUsername)
        val current = settings(context)
        if (current.username.equals(cleanUsername, ignoreCase = true)) {
            saveSettings(context, current.copy(username = remaining.firstOrNull().orEmpty()))
        }
    }

    /** Called after a live lookup. Legacy accounts require an explicit user-requested change. */
    @Synchronized
    fun migrateAccount(
        context: Context,
        oldUsername: String,
        profile: ProfileStats,
        expectedGeneration: Long,
        allowLegacy: Boolean = false,
    ) {
        recoverAccountMigration(context)
        val old = normalizeUsername(oldUsername)
        val next = normalizeUsername(profile.userName)
        require(next.matches(Regex("[A-Za-z0-9_]{1,15}"))) { UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_INVALID) }
        require(accounts(context).any { it.equals(old, true) } &&
            accountGeneration(context, old) == expectedGeneration &&
            !prefs(context).getBoolean(removedAccountKey(old), false)) { UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_CHANGED) }
        if (old.equals(next, true)) return
        val previous = currentStats(context, old)
        require((previous.userId.isNotBlank() && previous.userId == profile.userId) ||
            (allowLegacy && previous.userId.isBlank())) { UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_IDENTITY) }
        require(profile.syncedAt >= previous.syncedAt) { UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_STALE) }
        require(statsJson(context, next) == null && historyJson(context, next) == null) {
            UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_EXISTS)
        }
        val store = prefs(context)
        AccountHandleMigration.assertDestinationEmpty(context, next)
        val values = linkedMapOf<String, Any?>()
        val removed = linkedSetOf<String>()
        store.all.forEach { (key, value) ->
            AccountHandleMigration.mainKey(key, old, next)?.let { destination ->
                values[destination] = value
                removed.add(key)
            }
            if ((key == KEY_USERNAME || key.startsWith("widget_account")) && value is String &&
                normalizeUsername(value).equals(old, true)) values[key] = next
        }
        // A rename must not run age-based archive compaction over the source records.
        val sourceHistory = historyJson(context, old)?.let { encoded ->
            val array = JSONArray(encoded)
            List(array.length()) { historyFromJson(array.getJSONObject(it)) }
        }.orEmpty()
        val history = mergeByDay(assignTimestamps(sourceHistory) + verifiedProfileHistory(profile) + sampleFor(profile), compactArchive = false)
        values[profileKey(next)] = statsToJson(profile.copy(userName = next)).toString()
        values[historyKey(next)] = JSONArray(history.map(::historyToJson)).toString()
        removed.addAll(listOf(profileKey(old), historyKey(old), removedAccountKey(next), AccountHandleMigration.REDIRECT_PREFIX + next.lowercase(Locale.US)))
        values[KEY_ACCOUNTS] = JSONArray(accounts(context).map { if (it.equals(old, true)) next else it }.distinctBy { it.lowercase(Locale.US) }).toString()
        values[removedAccountKey(old)] = true
        values[accountGenerationKey(old)] = expectedGeneration + 1L
        values[accountGenerationKey(next)] = accountGeneration(context, next) + 1L
        store.all.forEach { (key, value) ->
            if (key.startsWith(AccountHandleMigration.REDIRECT_PREFIX) && value is String && value.equals(old, true)) values[key] = next
        }
        values[AccountHandleMigration.REDIRECT_PREFIX + old.lowercase(Locale.US)] = next
        if (settings(context).shareHistory && profile.userId.isNotBlank()) {
            values[BridgeHandleMigrationWorker.PENDING_PREFIX + old.lowercase(Locale.US)] = JSONObject()
                .put("old", old).put("next", next).put("userId", profile.userId).toString()
        }
        AccountHandleMigration.begin(context, old, next, values, removed)
        com.tjg.twidget.bridge.BridgeHandleMigrationWorker.enqueueIfPending(context)
        com.tjg.twidget.bridge.PrimaryProfileReporter.enqueue(context, force = true)
        BangerScanWorker.clear(context, old)
        androidx.work.WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork("twidget-top-followers-bridge-${old.lowercase(Locale.US)}")
        BangerScanWorker.enqueue(context, next)
    }

    private fun legacyDashboardCards(context: Context): List<String> {
        val store = prefs(context)
        val saved = store.getString(KEY_DASHBOARD_CARDS, null)?.let { encoded ->
            runCatching {
                val array = JSONArray(encoded)
                List(array.length()) { index -> array.getString(index) }
            }.getOrNull()
        }
        var resolved = resolveDashboardCards(saved, DEFAULT_DASHBOARD_CARDS)
        if (!store.getBoolean(KEY_DASHBOARD_CARDS_MIGRATED, false)) {
            if (saved != null) {
                val merged = (resolved + listOf("milestone", "daily_streak"))
                    .filter { it in DEFAULT_DASHBOARD_CARDS }
                    .distinct()
                if (merged != resolved) {
                    saveLegacyDashboardCards(context, merged)
                    resolved = merged
                }
            }
            store.edit().putBoolean(KEY_DASHBOARD_CARDS_MIGRATED, true).apply()
        }
        if (!store.getBoolean(KEY_DASHBOARD_BRIEF_FIRST_MIGRATED, false)) {
            if (saved != null) {
                val reordered = prioritizeDashboardCard(resolved, "milestone")
                if (reordered != resolved) {
                    saveLegacyDashboardCards(context, reordered)
                    resolved = reordered
                }
            }
            store.edit().putBoolean(KEY_DASHBOARD_BRIEF_FIRST_MIGRATED, true).apply()
        }
        if (!store.getBoolean(KEY_DASHBOARD_FOLLOWER_SPLIT, false)) {
            if (saved != null && "followers" in resolved && "follower_count" !in resolved) {
                resolved = resolved.toMutableList().apply { add(indexOf("followers") + 1, "follower_count") }
                saveLegacyDashboardCards(context, resolved)
            }
            store.edit().putBoolean(KEY_DASHBOARD_FOLLOWER_SPLIT, true).apply()
        }
        return resolved
    }

    private fun dashboardProfileKey(context: Context, key: String, username: String): String =
        "$key:${canonicalAccount(context, normalizeUsername(username).ifBlank { settings(context).username }).lowercase(Locale.US)}"

    private fun ensureDashboardProfile(context: Context, username: String) {
        val store = prefs(context)
        val cardKey = dashboardProfileKey(context, KEY_DASHBOARD_CARDS, username)
        if (store.contains(cardKey)) return
        val initial = legacyDashboardCards(context)
        store.edit().putString(cardKey, JSONArray(initial).toString())
            .putStringSet(dashboardProfileKey(context, KEY_DASHBOARD_LARGE_CARDS, username),
                store.getStringSet(KEY_DASHBOARD_LARGE_CARDS, emptySet()).orEmpty().toSet()).apply()
    }

    @Synchronized
    fun dashboardCards(context: Context, username: String = settings(context).username): List<String> {
        ensureDashboardProfile(context, username)
        val saved = prefs(context).getString(dashboardProfileKey(context, KEY_DASHBOARD_CARDS, username), null)?.let { encoded ->
            runCatching { JSONArray(encoded).let { array -> List(array.length()) { array.getString(it) } } }.getOrNull()
        }
        val resolved = resolveDashboardCards(saved ?: DEFAULT_DASHBOARD_CARDS, AVAILABLE_DASHBOARD_CARDS)
        val migrationKey = dashboardProfileKey(context, "dashboard_interactions_v1", username)
        if (!prefs(context).getBoolean(migrationKey, false)) {
            val migrated = addInteractionDashboardCards(resolved)
            prefs(context).edit().putString(dashboardProfileKey(context, KEY_DASHBOARD_CARDS, username), JSONArray(migrated).toString())
                .putBoolean(migrationKey, true).apply()
            return migrated
        }
        return resolved
    }

    @Synchronized
    fun isDashboardCardExpanded(context: Context, cardId: String, username: String = settings(context).username): Boolean {
        ensureDashboardProfile(context, username)
        val sizes = dashboardSizeOverrides(context, dashboardProfileKey(context, KEY_DASHBOARD_LARGE_CARDS, username))
        return if (cardId in wideByDefault) "compact:$cardId" !in sizes else cardId in sizes
    }

    @Synchronized
    fun setDashboardCardExpanded(context: Context, cardId: String, expanded: Boolean,
        username: String = settings(context).username) {
        if (cardId !in AVAILABLE_DASHBOARD_CARDS) return
        ensureDashboardProfile(context, username)
        val key = dashboardProfileKey(context, KEY_DASHBOARD_LARGE_CARDS, username)
        val cards = dashboardSizeOverrides(context, key).toMutableSet()
        val wide = cardId in wideByDefault
        val override = if (wide) "compact:$cardId" else cardId
        if (expanded != wide) cards.add(override) else cards.remove(override)
        prefs(context).edit().putStringSet(key, cards).apply()
    }

    private fun dashboardSizeOverrides(context: Context, key: String): Set<String> {
        val store = prefs(context)
        return try {
            store.getStringSet(key, emptySet()).orEmpty()
        } catch (_: ClassCastException) {
            val value = store.all[key] as? String
            val repaired = AccountHandleMigration.decodeLegacyDashboardCards(value.orEmpty())
            store.edit().putStringSet(key, repaired).apply()
            repaired
        }
    }

    @Synchronized
    fun saveDashboardCards(context: Context, cards: List<String>, username: String = settings(context).username) {
        ensureDashboardProfile(context, username)
        val clean = cards.filter { it in AVAILABLE_DASHBOARD_CARDS }.distinct()
        prefs(context).edit().putString(dashboardProfileKey(context, KEY_DASHBOARD_CARDS, username), JSONArray(clean).toString())
            .putBoolean(dashboardProfileKey(context, "dashboard_interactions_v1", username), true).apply()
    }

    @Synchronized
    fun resetDashboardCards(context: Context, username: String = settings(context).username) {
        prefs(context).edit()
            .putString(dashboardProfileKey(context, KEY_DASHBOARD_CARDS, username), JSONArray(DEFAULT_DASHBOARD_CARDS).toString())
            .putStringSet(dashboardProfileKey(context, KEY_DASHBOARD_LARGE_CARDS, username), emptySet())
            .putBoolean(dashboardProfileKey(context, "dashboard_interactions_v1", username), true).apply()
    }

    private fun saveLegacyDashboardCards(context: Context, cards: List<String>) {
        prefs(context).edit().putString(KEY_DASHBOARD_CARDS,
            JSONArray(cards.filter { it in DEFAULT_DASHBOARD_CARDS }.distinct()).toString()).apply()
    }

    fun currentStats(context: Context, username: String = settings(context).username): ProfileStats {
        val cleanUsername = normalizeUsername(username).ifBlank { settings(context).username }
        val saved = statsJson(context, cleanUsername)?.let { encoded ->
            runCatching { statsFromJson(JSONObject(encoded)) }.getOrNull()
        }
        return saved ?: fallbackStats(context, cleanUsername)
    }

    @Synchronized
    fun accountGeneration(context: Context, username: String): Long =
        prefs(context).getLong(accountGenerationKey(username), 0L)

    private fun accountGenerationKey(username: String) = "account_generation_${normalizeUsername(username).lowercase(Locale.US)}"
    private fun removedAccountKey(username: String) = "account_removed_${normalizeUsername(username).lowercase(Locale.US)}"

    // Recent real daily samples (last week), used by the widgets.
    fun history(context: Context, username: String = settings(context).username): List<HistorySample> =
        fullHistory(context, username).filterNot { it.estimated }.takeLast(7)

    // Every stored sample, oldest first: real daily closes and archive
    // anchors, plus bridge-estimated reconstruction samples (est flag). Demo
    // samples are merged in only before onboarding and never persisted.
    data class AccountSnapshot(val stats: ProfileStats, val history: List<HistorySample>, val deltaBaseline: HistorySample?) {
        fun todayDelta(known: (HistorySample) -> Boolean, selector: (HistorySample) -> Long): Long =
            todayDeltaOrNull(known, selector) ?: 0L

        fun todayDeltaOrNull(known: (HistorySample) -> Boolean, selector: (HistorySample) -> Long): Long? {
            val baseline = deltaBaseline ?: return null
            val current = sampleFor(stats)
            return if (known(current) && known(baseline)) selector(current) - selector(baseline) else null
        }
    }

    @Synchronized
    fun accountSnapshot(context: Context, username: String): AccountSnapshot {
        val clean = normalizeUsername(username).ifBlank { settings(context).username }
        val stats = currentStats(context, clean)
        val saved = savedHistory(context, clean)
        val samples = if (isOnboarded(context)) saved else mergeByDay(demoHistory() + saved)
        val history = if (samples.isEmpty() && stats.syncedAt <= 0L) emptyList()
            else flatBackfillProfileMetrics(samples, stats).ifEmpty { listOf(sampleFor(stats)) }
        val yesterday = java.time.LocalDate.now().minusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val baseline = history.lastOrNull { it.timestamp == yesterday && !it.estimated } ?: todayOpen(context, clean)
        return AccountSnapshot(stats, history, baseline)
    }

    fun fullHistory(context: Context, username: String = settings(context).username): List<HistorySample> =
        accountSnapshot(context, username).history

    fun rangedHistory(context: Context, username: String, range: HistoryRange): List<HistorySample> {
        return rangedHistory(fullHistory(context, username), range)
    }

    fun rangedHistory(history: List<HistorySample>, range: HistoryRange): List<HistorySample> {
        val all = history.filterNot { it.estimated }
        if (range == HistoryRange.ALL_TIME) return all.ifEmpty { listOfNotNull(all.lastOrNull()) }
        return all.filter { it.timestamp >= rangeStart(all, range) }
            .ifEmpty { listOfNotNull(all.lastOrNull()) }
    }

    fun chartRange(context: Context, username: String, metricId: String): HistoryRange {
        val clean = normalizeUsername(username).ifBlank { settings(context).username }
        val saved = runCatching {
            HistoryRange.valueOf(
                prefs(context).getString(chartRangeKey(clean, metricId), HistoryRange.WEEK.name)
                    ?: HistoryRange.WEEK.name,
            )
        }.getOrDefault(HistoryRange.WEEK)
        return HistoryRangePolicy.resolveSavedRange(saved, fullHistory(context, clean))
    }

    fun saveChartRange(context: Context, username: String, metricId: String, range: HistoryRange) {
        val clean = canonicalAccount(context, username).ifBlank { settings(context).username }
        prefs(context).edit()
            .putString(chartRangeKey(clean, metricId), range.name)
            .apply()
    }

    // Chart-friendly view of the range: fixed buckets across the whole window.
    // A bucket holding a recorded sample shows it as-is; empty buckets between
    // two real data points (including anchors outside the window) get a linear
    // interpolation flagged `estimated` so the chart can draw them lighter.
    // Buckets before the first real data point are dropped, not invented.
    fun chartHistory(context: Context, username: String, range: HistoryRange): List<HistorySample> {
        return chartHistory(fullHistory(context, username), range)
    }

    fun chartHistory(all: List<HistorySample>, range: HistoryRange): List<HistorySample> {
        if (all.isEmpty()) return all
        val monthly = when (range) {
            HistoryRange.YEAR -> true
            HistoryRange.ALL_TIME -> {
                val firstDay = startOfDay(all.minOfOrNull { it.timestamp } ?: System.currentTimeMillis())
                val today = startOfDay(System.currentTimeMillis())
                (today - firstDay) > 89 * DAY_MILLIS
            }
            else -> false
        }
        val locale = AppLocales.applicationLocale()
        val skeleton = if (monthly) "MMM" else "MMMd"
        var previousEnd = rangeStart(all, range) - 1
        return bucketEnds(all, range).mapNotNull { end ->
            val bucketStart = previousEnd + 1
            previousEnd = end
            // Real sample in the bucket wins; else a stored estimate (graph
            // reconstruction); else interpolate between surrounding points.
            val sample = all.lastOrNull { it.timestamp in bucketStart..end && !it.estimated }
                ?: all.lastOrNull { it.timestamp in bucketStart..end }
                ?: estimateAt(all, end)
            sample?.copy(dayLabel = AppLocales.formatDate(sample.timestamp, skeleton, locale))
        }
    }

    private fun localDaysBefore(today: Long, days: Int): Long {
        val zone = java.time.ZoneId.systemDefault()
        return java.time.Instant.ofEpochMilli(today).atZone(zone).toLocalDate()
            .minusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun bucketEnds(all: List<HistorySample>, range: HistoryRange): List<Long> {
        val today = startOfDay(System.currentTimeMillis())
        return when (range) {
            HistoryRange.WEEK -> (6 downTo 0).map { localDaysBefore(today, it) }
            HistoryRange.MONTH -> (5 downTo 0).map { localDaysBefore(today, it * 5) }
            HistoryRange.THREE_MONTHS -> (5 downTo 0).map { localDaysBefore(today, it * 15) }
            HistoryRange.YEAR -> {
                (11 downTo 0).map { offset ->
                    val endOfMonth = Calendar.getInstance().apply {
                        timeInMillis = today
                        add(Calendar.MONTH, -offset)
                        set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
                    }
                    minOf(startOfDay(endOfMonth.timeInMillis), today)
                }
            }
            HistoryRange.ALL_TIME -> allTimeBucketEnds(all, today)
        }
    }

    private fun allTimeBucketEnds(all: List<HistorySample>, today: Long): List<Long> {
        val firstDay = startOfDay(all.minOfOrNull { it.timestamp } ?: today)
        val spanDays = ((today - firstDay) / DAY_MILLIS).coerceAtLeast(1)
        val bucketCount = minOf(12, spanDays.toInt()).coerceAtLeast(1)
        if (bucketCount == 1) return listOf(today)
        return (0 until bucketCount).map { index ->
            val fraction = index.toDouble() / (bucketCount - 1)
            startOfDay(firstDay + ((today - firstDay) * fraction).toLong())
        }
    }

    // Linear interpolation between the nearest real samples around `ts`. Null
    // when `ts` isn't bracketed by real data — charts drop those buckets.
    private fun estimateAt(all: List<HistorySample>, ts: Long): HistorySample? {
        val before = all.lastOrNull { it.timestamp <= ts } ?: return null
        val after = all.firstOrNull { it.timestamp > ts } ?: return null
        val frac = (ts - before.timestamp).toDouble() / (after.timestamp - before.timestamp)
        fun lerp(from: Long, to: Long): Long = (from + ((to - from) * frac).toLong())
        return HistorySample(
            dayLabel = "",
            followers = lerp(before.followers, after.followers),
            following = lerp(before.following, after.following),
            posts = lerp(before.posts, after.posts),
            likes = lerp(before.likes, after.likes),
            timestamp = ts,
            estimated = true,
            followersKnown = before.followersKnown && after.followersKnown,
            followingKnown = before.followingKnown && after.followingKnown,
            postsKnown = before.postsKnown && after.postsKnown,
            likesKnown = before.likesKnown && after.likesKnown,
        )
    }

    private fun rangeStart(all: List<HistorySample>, range: HistoryRange): Long {
        val today = startOfDay(System.currentTimeMillis())
        return when (range) {
            HistoryRange.WEEK -> localDaysBefore(today, 6)
            HistoryRange.MONTH -> localDaysBefore(today, 29)
            HistoryRange.THREE_MONTHS -> localDaysBefore(today, 89)
            HistoryRange.YEAR -> localDaysBefore(today, 364)
            HistoryRange.ALL_TIME -> all
                .minOfOrNull { startOfDay(it.timestamp) } ?: today
        }
    }

    @Synchronized
    fun saveStats(context: Context, stats: ProfileStats) {
        val username = normalizeUsername(stats.userName).ifBlank { settings(context).username }
        val requested = stats.requestedUsername ?: username
        if (prefs(context).getBoolean(removedAccountKey(requested), false)) return
        if (stats.accountGeneration != null && stats.accountGeneration != accountGeneration(context, requested)) return
        val previous = currentStats(context, requested)
        require(previous.userId.isBlank() || stats.userId.isBlank() || previous.userId == stats.userId) {
            "This handle now belongs to a different X account. Change the saved handle to keep your data."
        }
        if (!requested.equals(username, true)) {
            migrateAccount(context, requested, stats, accountGeneration(context, requested))
            return
        } else if (stats.userId.isNotBlank()) {
            val matching = accounts(context).filterNot { it.equals(username, true) }
                .filter { currentStats(context, it).userId == stats.userId }
            require(matching.size <= 1) { "Multiple saved accounts have this X ID." }
            matching.singleOrNull()?.let {
                migrateAccount(context, it, stats, accountGeneration(context, it))
                return
            }
        }
        if (prefs(context).getBoolean(removedAccountKey(username), false)) return
        val existingStats = statsJson(context, username)?.let { runCatching { statsFromJson(JSONObject(it)) }.getOrNull() }
        if (existingStats != null && stats.syncedAt < existingStats.syncedAt) {
            // A late response may still add archive anchors. Already stored observations win on overlap.
            val saved = savedHistory(context, username)
            val merged = mergeByDay(stats.history + sampleFor(stats) + saved)
            if (merged != saved) prefs(context).edit()
                .putString(historyKey(username), JSONArray(merged.map { historyToJson(it) }).toString()).apply()
            return
        }
        addAccount(context, username)
        recordTodayOpen(context, username, stats)
        val saved = savedHistory(context, username)
        // Bridge-estimated samples (est flag) persist so charts can render
        // them; the real-only filters in rangedHistory/history keep them out
        // of every number.
        val next = mergeByDay(saved + stats.history + sampleFor(stats))
        prefs(context).edit()
            .putString(profileKey(username), statsToJson(stats.copy(userName = username, userId = stats.userId.ifBlank { existingStats?.userId.orEmpty() }, followerContext = stats.followerContext ?: existingStats?.followerContext)).toString())
            .putString(historyKey(username), JSONArray(next.map { historyToJson(it) }).toString())
            .apply()
        if (username.equals(settings(context).username, true)) {
            com.tjg.twidget.bridge.PrimaryProfileReporter.enqueue(context)
        }
    }

    @Synchronized
    fun importFollowerHistory(context: Context, username: String, samples: List<HistorySample>): Int {
        val cleanUsername = normalizeUsername(username)
        require(cleanUsername.isNotBlank()) { UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_CHANGED) }
        require(accounts(context).any { it.equals(cleanUsername, ignoreCase = true) }) {
            UiMessages.message(UiMessages.Key.ERROR_ACCOUNT_CHANGED)
        }
        val imported = samples.filter { it.imported && it.followersKnown && !it.estimated }
        require(imported.isNotEmpty()) { UiMessages.message(UiMessages.Key.ERROR_CSV_EMPTY) }
        // A newer import can replace a previous import, while existing
        // live/bridge observations are appended last and always win on overlap.
        val saved = savedHistory(context, cleanUsername)
        val stats = currentStats(context, cleanUsername)
        require(stats.followersKnown && stats.syncedAt >= startOfDay(System.currentTimeMillis())) {
            UiMessages.message(UiMessages.Key.ERROR_CSV_SYNC)
        }
        XAnalyticsImportPolicy.validate(imported, saved, stats.followersCount)
        val replaceable = saved.filter { it.imported && !it.sharedImport }
        val trusted = saved.filterNot { it.imported && !it.sharedImport }
        val next = mergeByDay(replaceable + imported + trusted)
        prefs(context).edit()
            .putString(historyKey(cleanUsername), JSONArray(next.map { historyToJson(it) }).toString())
            .apply()
        return imported.size
    }

    // --- Live "today" delta -------------------------------------------------
    // Delta badges compare current values to yesterday's close when one is
    // recorded, else to the first values seen today (captured at the first
    // sync of the day) so deltas are live within hours of a fresh install.
    fun todayDelta(context: Context, username: String, selector: (HistorySample) -> Long): Long {
        return todayDelta(context, username, { true }, selector)
    }

    fun todayDelta(
        context: Context,
        username: String,
        known: (HistorySample) -> Boolean,
        selector: (HistorySample) -> Long,
    ): Long {
        return accountSnapshot(context, username).todayDelta(known, selector)
    }

    private fun todayOpen(context: Context, username: String): HistorySample? =
        (prefs(context).getString(todayOpenKey(username), null)
            ?: prefs(context).all.entries.firstOrNull { it.key.equals(todayOpenKey(username), ignoreCase = true) }?.value as? String)
            ?.let { encoded -> runCatching { historyFromJson(JSONObject(encoded)) }.getOrNull() }
            ?.takeIf { it.timestamp == startOfDay(System.currentTimeMillis()) }

    private fun recordTodayOpen(context: Context, username: String, stats: ProfileStats) {
        if (todayOpen(context, username) != null) return
        prefs(context).edit()
            .putString(todayOpenKey(username), historyToJson(sampleFor(stats)).toString())
            .apply()
    }

    private fun todayOpenKey(username: String) = "today_open_${normalizeUsername(username).lowercase(Locale.US)}"

    @Synchronized
    fun migrateStoredHistories(context: Context) {
        val prefs = prefs(context)
        if (prefs.getInt(KEY_HISTORY_MIGRATION_VERSION, 0) >= HISTORY_MIGRATION_VERSION) return
        val edit = prefs.edit()
        accounts(context).forEach { account ->
            val username = normalizeUsername(account)
            if (username.isBlank()) return@forEach
            if (statsJson(context, username) == null && historyJson(context, username) == null) return@forEach
            val stats = currentStats(context, username)
            val normalized = flatBackfillProfileMetrics(
                savedHistory(context, username).filterNot { it.estimated },
                stats,
            ).ifEmpty { if (stats.syncedAt > 0L) listOf(sampleFor(stats)) else emptyList() }
            edit.putString(historyKey(username), JSONArray(normalized.map { historyToJson(it) }).toString())
        }
        edit.putInt(KEY_HISTORY_MIGRATION_VERSION, HISTORY_MIGRATION_VERSION)
        edit.apply()
    }

    fun clearAccount(context: Context) {
        SecureCredentialStore.clear(context, SecureCredentialStore.BRIDGE_API_TOKEN)
        prefs(context).edit()
            .remove(KEY_API_KEY)
            .apply()
        clearCachedStats(context)
    }

    @Synchronized
    fun clearCachedStats(context: Context, username: String = settings(context).username) {
        val cleanUsername = normalizeUsername(username)
        prefs(context).edit()
            .remove(profileKey(cleanUsername))
            .remove(historyKey(cleanUsername))
            .apply()
    }

    fun followersDelta(context: Context, username: String = settings(context).username): Long =
        accountSnapshot(context, username).todayDelta({ it.followersKnown }) { it.followers }

    fun compactNumber(value: Long, locale: Locale = AppLocales.applicationLocale()): String =
        AppLocales.compact(value, locale)

    fun signedNumber(value: Long, locale: Locale = AppLocales.applicationLocale()): String =
        if (value > 0) "+${compactNumber(value, locale)}" else compactNumber(value, locale)

    fun lastSyncedText(context: Context, stats: ProfileStats = currentStats(context)): String {
        if (stats.syncedAt <= 0L) return context.getString(R.string.not_synced_yet)
        val formatterDate = AppLocales.formatDate(stats.syncedAt, "MMMdjm")
        return context.getString(R.string.last_synced, formatterDate)
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun normalizeUsername(username: String): String =
        username.trim().trimStart('@')

    private fun profileKey(username: String): String =
        if (username.isBlank()) KEY_PROFILE else "${KEY_PROFILE}_${username.lowercase(Locale.US)}"

    private fun historyKey(username: String): String =
        if (username.isBlank()) KEY_HISTORY else "${KEY_HISTORY}_${username.lowercase(Locale.US)}"

    private fun statsJson(context: Context, username: String): String? {
        val prefs = prefs(context)
        val accountJson = prefs.getString(profileKey(username), null)
        val defaultUsername = settings(context).username
        return accountJson ?: prefs.getString(KEY_PROFILE, null)
            ?.takeIf { username.equals(defaultUsername, ignoreCase = true) }
    }

    private fun historyJson(context: Context, username: String): String? {
        val prefs = prefs(context)
        val accountJson = prefs.getString(historyKey(username), null)
        val defaultUsername = settings(context).username
        return accountJson ?: prefs.getString(KEY_HISTORY, null)
            ?.takeIf { username.equals(defaultUsername, ignoreCase = true) }
    }

    fun milestoneSettings(context: Context, username: String = settings(context).username): MilestoneSettings {
        val clean = normalizeUsername(username).ifBlank { settings(context).username }
        val store = prefs(context)
        val target = store.getLong(milestoneTargetKey(clean), 0L).takeIf { it > 0L }
        return MilestoneSettings(
            target = target,
            labelRaw = store.getString(milestoneLabelKey(clean), "") ?: "",
            showPercent = store.getBoolean(milestoneShowPercentKey(clean), true),
        )
    }

    fun saveMilestoneSettings(context: Context, username: String, milestone: MilestoneSettings) {
        val clean = canonicalAccount(context, username).ifBlank { settings(context).username }
        prefs(context).edit()
            .putLong(milestoneTargetKey(clean), milestone.target ?: 0L)
            .putString(milestoneLabelKey(clean), milestone.labelRaw)
            .putBoolean(milestoneShowPercentKey(clean), milestone.showPercent)
            .apply()
    }

    fun clearMilestoneSettings(context: Context, username: String) {
        saveMilestoneSettings(context, username, MilestoneSettings())
    }

    private fun milestoneTargetKey(username: String) = "milestone_target_${username.lowercase(Locale.US)}"
    private fun milestoneLabelKey(username: String) = "milestone_label_${username.lowercase(Locale.US)}"
    private fun milestoneShowPercentKey(username: String) = "milestone_show_percent_${username.lowercase(Locale.US)}"
    private fun chartRangeKey(username: String, metricId: String) =
        "chart_range_${username.lowercase(Locale.US)}_${metricId.lowercase(Locale.US)}"

    private fun sampleFor(stats: ProfileStats): HistorySample =
        HistorySample(
            dayLabel = AppLocales.formatDate(stats.syncedAt, "MMMd"),
            followers = stats.followersCount,
            following = stats.followingsCount,
            posts = stats.statusesCount,
            likes = stats.likeCount,
            timestamp = startOfDay(stats.syncedAt),
            followersKnown = stats.followersKnown,
            followingKnown = stats.followingKnown,
            postsKnown = stats.postsKnown,
            likesKnown = stats.likesKnown,
        )

    private data class CachedSavedHistory(val encoded: String, val dayStart: Long, val samples: List<HistorySample>)
    private val savedHistoryCache = HashMap<String, CachedSavedHistory>()

    private fun savedHistory(context: Context, username: String): List<HistorySample> {
        val cacheKey = username.trim().trimStart('@').lowercase(Locale.US)
        val encoded = historyJson(context, username) ?: run {
            synchronized(savedHistoryCache) { savedHistoryCache.remove(cacheKey) }
            return emptyList()
        }
        val dayStart = startOfDay(System.currentTimeMillis())
        synchronized(savedHistoryCache) {
            savedHistoryCache[cacheKey]?.takeIf { it.encoded == encoded && it.dayStart == dayStart }?.samples?.let {
                return it
            }
        }
        val parsed = runCatching {
            val array = JSONArray(encoded)
            List(array.length()) { index -> historyFromJson(array.getJSONObject(index)) }
        }.getOrNull().orEmpty()
        val result = flattenLegacySeededRamp(mergeByDay(assignTimestamps(parsed.filter { it.dayLabel.isNotBlank() })))
        synchronized(savedHistoryCache) {
            if (savedHistoryCache.size >= 8) savedHistoryCache.clear()
            savedHistoryCache[cacheKey] = CachedSavedHistory(encoded, dayStart, result)
        }
        return result
    }

    // One sample per calendar day (the newest wins), oldest first. Daily
    // resolution for the recent window; older samples (Wayback anchors) thin
    // to one per month instead of being evicted by a hard cap.
    private fun mergeByDay(samples: List<HistorySample>, compactArchive: Boolean = true): List<HistorySample> {
        val merged = linkedMapOf<Long, HistorySample>()
        samples.sortedBy { it.timestamp }.forEach { sample ->
            val day = startOfDay(sample.timestamp)
            val current = merged[day]
            // A real measurement on a day always beats an estimate for it.
            if (current != null && !current.estimated && sample.estimated) return@forEach
            merged[day] = sample
        }
        if (!compactArchive) return merged.values.toList()
        val cutoff = startOfDay(System.currentTimeMillis()) - MAX_HISTORY_DAYS * DAY_MILLIS
        val (older, recent) = merged.values.partition { it.timestamp < cutoff }
        if (older.isEmpty()) return recent
        val monthly = linkedMapOf<Int, HistorySample>()
        older.forEach { sample ->
            val calendar = Calendar.getInstance().apply { timeInMillis = sample.timestamp }
            monthly[calendar.get(Calendar.YEAR) * 12 + calendar.get(Calendar.MONTH)] = sample
        }
        return monthly.values.toList() + recent
    }

    private fun flattenLegacySeededRamp(samples: List<HistorySample>): List<HistorySample> {
        if (!HistoryMigrationPolicy.matchesLegacySeededRamp(
                samples,
                LEGACY_SEEDED_FOLLOWER_GAINS,
                ::startOfDay,
            )
        ) return samples

        val seeded = samples.take(LEGACY_SEEDED_FOLLOWER_GAINS.size + 1)
        return mergeByDay(listOf(seeded.last()) + samples.drop(seeded.size))
    }

    // Samples saved before timestamps existed get their day reconstructed from
    // the "MMM d" label, anchored to the most recent matching date.
    private fun assignTimestamps(samples: List<HistorySample>): List<HistorySample> =
        samples.map { sample ->
            if (sample.timestamp > 0) sample else sample.copy(timestamp = timestampFromLabel(sample.dayLabel))
        }

    private fun timestampFromLabel(label: String): Long {
        val parsed = runCatching { SimpleDateFormat("MMM d", Locale.US).parse(label) }.getOrNull()
            ?: return startOfDay(System.currentTimeMillis())
        val day = Calendar.getInstance().apply {
            val currentYear = get(Calendar.YEAR)
            time = parsed
            set(Calendar.YEAR, currentYear)
        }
        if (day.timeInMillis > System.currentTimeMillis()) day.add(Calendar.YEAR, -1)
        return startOfDay(day.timeInMillis)
    }

    private fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun statsToJson(stats: ProfileStats): JSONObject = JSONObject()
        .put("userId", stats.userId)
        .put("fullName", stats.fullName)
        .put("userName", stats.userName)
        .put("followersCount", stats.followersCount)
        .put("followingsCount", stats.followingsCount)
        .put("statusesCount", stats.statusesCount)
        .put("likeCount", stats.likeCount)
        .put("profileImage", stats.profileImage)
        .put("profileDetails", stats.profileDetails.toJson()).put("profileExpiresAt", stats.profileExpiresAt)
        .put("followerContext", stats.followerContext?.toJson())
        .put("statusFieldsKnown", stats.isVerified != null || stats.isPrivate != null)
        .apply {
            stats.isVerified?.let { put("isVerified", it) }
            stats.isPrivate?.let { put("isPrivate", it) }
        }
        .put("syncedAt", stats.syncedAt)
        .put("followersKnown", stats.followersKnown)
        .put("followingKnown", stats.followingKnown)
        .put("postsKnown", stats.postsKnown)
        .put("likesKnown", stats.likesKnown)

    private fun statsFromJson(json: JSONObject): ProfileStats = ProfileStats(
        userId = json.optString("userId", ""),
        fullName = json.optString("fullName", ""),
        userName = json.optString("userName", ""),
        followersCount = json.optLong("followersCount", 0),
        followingsCount = json.optLong("followingsCount", 0),
        statusesCount = json.optLong("statusesCount", 0),
        likeCount = json.optLong("likeCount", 0),
        profileImage = json.optString("profileImage", ""),
        profileDetails = SharedProfileDetails.fromJson(json.optJSONObject("profileDetails") ?: JSONObject()),
        profileExpiresAt = json.optLong("profileExpiresAt"),
        followerContext = FollowerContext.parse(json.optJSONObject("followerContext")),
        isVerified = if (json.optBoolean("statusFieldsKnown", false) && json.has("isVerified")) json.optBoolean("isVerified") else null,
        isPrivate = if (json.optBoolean("statusFieldsKnown", false) && json.has("isPrivate")) json.optBoolean("isPrivate") else null,
        syncedAt = json.optLong("syncedAt", 0L),
        followersKnown = json.optBoolean("followersKnown", json.optLong("followersCount", 0L) > 0L),
        followingKnown = json.optBoolean("followingKnown", json.optLong("followingsCount", 0L) > 0L),
        postsKnown = json.optBoolean("postsKnown", json.optLong("statusesCount", 0L) > 0L),
        likesKnown = json.optBoolean("likesKnown", json.optLong("likeCount", 0L) > 0L),
    )

    private fun historyToJson(sample: HistorySample): JSONObject = JSONObject()
        .put("dayLabel", sample.dayLabel)
        .put("followers", sample.followers)
        .put("following", sample.following)
        .put("posts", sample.posts)
        .put("likes", sample.likes)
        .put("ts", sample.timestamp)
        .put("followersKnown", sample.followersKnown)
        .put("followingKnown", sample.followingKnown)
        .put("postsKnown", sample.postsKnown)
        .put("likesKnown", sample.likesKnown)
        .apply { if (sample.imported) put("imported", true) }
        .apply { if (sample.sharedImport) put("sharedImport", true) }
        .apply { if (sample.estimated) put("est", true) }

    private fun historyFromJson(json: JSONObject): HistorySample = HistorySample(
        dayLabel = json.optString("dayLabel", ""),
        followers = json.optLong("followers", 0),
        following = json.optLong("following", 0),
        posts = json.optLong("posts", 0),
        likes = json.optLong("likes", 0),
        timestamp = json.optLong("ts", 0),
        estimated = json.optBoolean("est", false),
        followersKnown = json.optBoolean("followersKnown", json.optLong("followers", 0L) > 0L),
        followingKnown = json.optBoolean("followingKnown", json.optLong("following", 0L) > 0L),
        postsKnown = json.optBoolean("postsKnown", json.optLong("posts", 0L) > 0L),
        likesKnown = json.optBoolean("likesKnown", json.optLong("likes", 0L) > 0L),
        imported = json.optBoolean("imported", false),
        sharedImport = json.optBoolean("sharedImport", false),
    )

    // Older builds only recorded followers, so early samples can carry zero
    // following/posts/likes. Fill those gaps flat with the nearest later
    // recorded value rather than inventing a trend.
    private fun flatBackfillProfileMetrics(samples: List<HistorySample>, stats: ProfileStats): List<HistorySample> {
        var following = stats.followingsCount.takeIf { stats.followingKnown } ?: 0L
        var posts = stats.statusesCount.takeIf { stats.postsKnown } ?: 0L
        var likes = stats.likeCount.takeIf { stats.likesKnown } ?: 0L
        return samples.asReversed().map { sample ->
            if (sample.followingKnown) following = sample.following
            if (sample.postsKnown) posts = sample.posts
            if (sample.likesKnown) likes = sample.likes
            sample.copy(
                following = if (sample.followingKnown) sample.following else following,
                posts = if (sample.postsKnown) sample.posts else posts,
                likes = if (sample.likesKnown) sample.likes else likes,
            )
        }.asReversed()
    }

    private fun fallbackStats(context: Context, accountUsername: String = settings(context).username): ProfileStats {
        val username = normalizeUsername(accountUsername).ifBlank { settings(context).username }
        return if (isOnboarded(context) && username.isNotBlank()) {
            ProfileStats(
                fullName = username,
                userName = username,
                followersCount = 0,
                followingsCount = 0,
                statusesCount = 0,
                likeCount = 0,
                profileImage = fallbackAvatarUrl(username),
                syncedAt = 0L,
                followersKnown = false,
                followingKnown = false,
                postsKnown = false,
                likesKnown = false,
            )
        } else {
            demoStats()
        }
    }

    private fun fallbackAvatarUrl(username: String): String =
        "https://unavatar.io/twitter/${username.trimStart('@')}"

    private fun demoStats(): ProfileStats = ProfileStats(
        fullName = "That Josh Guy",
        userName = "thatjoshguy",
        followersCount = 7_671,
        followingsCount = 321,
        statusesCount = 2_104,
        likeCount = 49_515,
        profileImage = "",
        syncedAt = System.currentTimeMillis(),
    )

    private fun demoHistory(): List<HistorySample> {
        val today = startOfDay(System.currentTimeMillis())
        val followerGains = listOf(25L, 40L, 30L, 38L, 22L, 52L, 109L)
        return followerGains.indices.map { index ->
            val timestamp = today - (followerGains.lastIndex - index) * DAY_MILLIS
            HistorySample(
                dayLabel = AppLocales.formatDate(timestamp),
                followers = 7_371L + followerGains.take(index + 1).sum(),
                following = 300L + index,
                posts = 2_080L + index * 4L,
                likes = 47_000L + index * 180L,
                timestamp = timestamp,
            )
        }
    }
}

internal fun resolveDashboardCards(saved: List<String>?, available: List<String>): List<String> =
    saved?.filter { it in available }?.distinct() ?: available

internal fun prioritizeDashboardCard(cards: List<String>, cardId: String): List<String> =
    if (cardId in cards) listOf(cardId) + cards.filterNot { it == cardId } else cards

internal fun addInteractionDashboardCards(cards: List<String>): List<String> {
    val added = listOf("engagement_mix", "original_replies").filterNot { it in cards }
    val index = cards.indexOf("followers").let { if (it < 0) cards.size else it + 1 }
    return cards.take(index) + added + cards.drop(index)
}
