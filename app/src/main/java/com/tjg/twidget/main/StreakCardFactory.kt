package com.tjg.twidget.main

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tjg.twidget.R
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.data.StreakSnapshot
import com.tjg.twidget.ui.TwidgetFonts
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

internal enum class StreakCardState {
    UNKNOWN,
    SAFE,
    RECORD,
    NEEDS_ACTIVITY,
    EXPIRING,
    REVIVE,
}

internal object StreakCardPolicy {
    private val expiryWarningStarts = LocalTime.of(23, 50)

    fun covers(snapshot: StreakSnapshot, day: java.time.LocalDate, today: java.time.LocalDate = java.time.LocalDate.now()): Boolean {
        val zone = java.time.ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return snapshot.activityComplete && snapshot.activityWindowStartAt in 1..start &&
            snapshot.activityCheckedAt >= (if (day == today) start else end)
    }

    fun displayCount(snapshot: StreakSnapshot, state: StreakCardState): Int? =
        if (state == StreakCardState.UNKNOWN) snapshot.lastKnownStreak else snapshot.streak

    fun state(snapshot: StreakSnapshot, localTime: LocalTime = LocalTime.now()): StreakCardState = when {
        snapshot.streak <= 0 && !covers(snapshot, LocalDate.now().minusDays(1)) -> StreakCardState.UNKNOWN
        snapshot.streak <= 0 -> StreakCardState.REVIVE
        snapshot.activeToday && snapshot.longestStreak > 1 &&
            snapshot.streak >= snapshot.longestStreak &&
            snapshot.streak > snapshot.previousLongestStreak -> StreakCardState.RECORD
        snapshot.activeToday -> StreakCardState.SAFE
        !localTime.isBefore(expiryWarningStarts) -> StreakCardState.EXPIRING
        else -> StreakCardState.NEEDS_ACTIVITY
    }
}

internal object StreakCardFactory {
    fun createBrief(context: Context, snapshot: StreakSnapshot, stateOverride: StreakCardState? = null): LinearLayout =
        create(context, snapshot, stateOverride = stateOverride).apply {
            minimumHeight = (160 * resources.displayMetrics.density).roundToInt()
            background.alpha = Color.alpha(context.getColor(R.color.brief_card_surface))
            setTag(R.id.dashboard_stat_expanded, true)
            val best = bindWeek(this, snapshot)
            contentDescription = "$contentDescription. ${context.getString(R.string.dashboard_activity_week)}. $best"
            com.tjg.twidget.ui.DashboardCardDensity.apply(this, resources.displayMetrics.widthPixels)
        }

    /** One account snapshot supplies both the count and the seven calendar days. */
    fun bindWeek(root: android.view.View, snapshot: StreakSnapshot): String {
        val panel = root.findViewById<LinearLayout>(R.id.dashboard_stat_context)
        val context = panel.context
        val today = LocalDate.now()
        val locale = AppLocales.applicationLocale()
        val weekday = DateTimeFormatter.ofPattern("EEEEE", locale)
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        val week = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        for (offset in 6L downTo 0L) {
            val day = today.minusDays(offset)
            val (drawable, status) = when {
                day.toString() in snapshot.activeDays -> R.drawable.ic_streak_posted to R.string.streak_day_active
                StreakCardPolicy.covers(snapshot, day, today) -> R.drawable.ic_streak_inactive to R.string.streak_day_inactive
                else -> R.drawable.ic_streak_unknown to R.string.streak_day_unknown
            }
            week.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(context, 2), 0, dp(context, 2), 0)
                    setImageResource(drawable)
                    contentDescription = "${day.format(date)}: ${context.getString(status)}"
                }, LinearLayout.LayoutParams(-1, dp(context, 22)))
                addView(TextView(context).apply {
                    text = day.format(weekday)
                    textSize = 11f
                    includeFontPadding = false
                    typeface = TwidgetFonts.forApp(context, 400)
                    setTextColor(context.getColor(R.color.oneui_text_secondary))
                    gravity = Gravity.CENTER
                    maxLines = 1
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 8) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        panel.gravity = Gravity.CENTER_VERTICAL
        panel.addView(week, LinearLayout.LayoutParams(-1, -2))
        val best = if (StreakCardPolicy.state(snapshot) == StreakCardState.UNKNOWN && snapshot.lastKnownStreak != null)
            context.getString(R.string.streak_last_known)
        else if (snapshot.longestStreak == 0 && StreakCardPolicy.state(snapshot) == StreakCardState.UNKNOWN)
            context.getString(R.string.streak_day_unknown)
        else "${context.getString(R.string.dashboard_best_streak)} ${snapshot.longestStreak}"
        root.setTag(R.id.dashboard_stat_detail_expanded, best)
        return best
    }

    private fun label(state: StreakCardState): Int = when (state) {
        StreakCardState.SAFE -> R.string.streak_card_steady
        StreakCardState.RECORD -> R.string.streak_card_record
        StreakCardState.NEEDS_ACTIVITY, StreakCardState.EXPIRING -> R.string.streak_card_save
        StreakCardState.UNKNOWN -> R.string.streak_day_unknown
        StreakCardState.REVIVE -> R.string.streak_card_restart
    }

    private fun background(context: Context, state: StreakCardState): android.graphics.drawable.Drawable {
        val night = context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val end = when (state) {
            StreakCardState.SAFE -> if (night) 0xFF003263.toInt() else 0xFFC3E1FF.toInt()
            StreakCardState.RECORD -> if (night) 0xFF004C45.toInt() else 0xFFB2FBF5.toInt()
            StreakCardState.NEEDS_ACTIVITY, StreakCardState.EXPIRING ->
                if (night) 0xFF601F00.toInt() else 0xFFFFD5C0.toInt()
            StreakCardState.UNKNOWN -> context.getColor(R.color.oneui_card_bg)
            StreakCardState.REVIVE -> if (night) 0xFF470000.toInt() else 0xFFFFC8C8.toInt()
        }
        return com.tjg.twidget.ui.StreakMaterialDrawable(context, end, dp(context, 28).toFloat())

    }

    fun create(
        context: Context,
        snapshot: StreakSnapshot,
        titleOverride: String? = null,
        detailOverride: String? = null,
        existing: LinearLayout? = null,
        stateOverride: StreakCardState? = null,
    ): LinearLayout {
        val state = stateOverride ?: StreakCardPolicy.state(snapshot)
        val night = context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val labelRes = label(state)
        val count = StreakCardPolicy.displayCount(snapshot, state)
        val detail = detailOverride ?: when (state) {
            StreakCardState.SAFE, StreakCardState.RECORD -> context.getString(R.string.streak_safe_until_tomorrow)
            StreakCardState.NEEDS_ACTIVITY -> context.getString(R.string.streak_post_to_continue)
            StreakCardState.EXPIRING -> context.getString(R.string.streak_expiring_soon)
            StreakCardState.UNKNOWN -> context.getString(if (count == null) R.string.streak_day_unknown else R.string.streak_last_known)
            StreakCardState.REVIVE -> context.getString(R.string.streak_revive)
        }
        val dayCount = count ?: 0
        val title = titleOverride
            ?: context.resources.getQuantityString(R.plurals.streak_days, dayCount, dayCount)

        return (existing ?: android.view.LayoutInflater.from(context).inflate(
            R.layout.metric_card_small_stat, null, false,
        ) as LinearLayout).apply {
            minimumHeight = 0
            setTag(R.id.dashboard_stat_streak, true)
            background = background(context, state)
            findViewById<ImageView>(R.id.metric_platform_icon).apply {
                setImageResource(R.drawable.ic_streak_fire)
                imageTintList = ColorStateList.valueOf(context.getColor(R.color.oneui_text_secondary))
            }
            findViewById<TextView>(R.id.metric_label).apply {
                text = context.getString(R.string.dashboard_tweet_streak)
                setTextColor(context.getColor(R.color.oneui_text_secondary))
                com.tjg.twidget.ui.TwidgetFonts.dashboardHeading(this)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(this,
                    androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE)
                textSize = 14f
            }
            (findViewById<ImageView>(R.id.metric_platform_icon).layoutParams as LinearLayout.LayoutParams)
                .marginEnd = dp(context, 6)
            findViewById<com.tjg.twidget.ui.CardValueTextView>(R.id.followers_value).apply {
                text = count?.toString() ?: "—"
                setPadding(0, 0, 0, 0)
                configure(64f, 100, minimumWidth = 85)
                setTextColor(if (night) Color.WHITE else Color.BLACK)
            }
            findViewById<TextView>(R.id.stat_detail).apply {
                text = if (state == StreakCardState.UNKNOWN) detail else if (dayCount == 0) context.getString(R.string.dashboard_streak_start) else context.resources.getQuantityString(R.plurals.dashboard_streak_days, dayCount)
                setTextColor(context.getColor(R.color.oneui_text_secondary))
            }
            contentDescription = if (count == null)
                "${context.getString(R.string.dashboard_tweet_streak)}. $detail"
            else if (state == StreakCardState.UNKNOWN) "${context.getString(R.string.dashboard_tweet_streak)}. $title. $detail"
            else "${context.getString(labelRes)}. $title. $detail"
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
