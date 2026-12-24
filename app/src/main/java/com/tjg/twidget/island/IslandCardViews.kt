package com.tjg.twidget.island

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.IslandCardShape
import com.tjg.twidget.R
import com.tjg.twidget.ui.FollowerTrendFrame
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.main.StreakCardFactory
import com.tjg.twidget.ui.BriefDashboardCardLayout
import com.tjg.twidget.ui.CardValueTextView
import com.tjg.twidget.ui.FollowerCountCardView
import com.tjg.twidget.ui.StreakMaterialDrawable
import com.tjg.twidget.ui.TwidgetFonts
import com.tjg.twidget.widget.BriefWidgetArtworkRenderer
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Reuse the dashboard's layout, numeral fitting, editorial words and state artwork. */
internal fun islandCardView(
    display: Context,
    state: IslandState,
    card: BriefCardPayload,
    shape: String,
    width: Int,
    height: Int,
    dark: Boolean,
    pageRadiusPx: Float? = null,
): View {
    val wide = shape == IslandCardShape.WIDE
    val config = Configuration(display.resources.configuration).apply {
        val mode = if (dark || pageRadiusPx != null) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
        val density = display.resources.displayMetrics.density
        screenWidthDp = (width / density).roundToInt()
        screenHeightDp = (height / density).roundToInt()
    }
    val ctx = ContextThemeWrapper(display.createConfigurationContext(config), R.style.Theme_Twidget)
    val inflater = LayoutInflater.from(ctx)
    fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).roundToInt()
    if (pageRadiusPx != null) {
        // Match Island’s outline in both the live surface and the transition bitmap.
        if (card.key == "streak") {
            return StreakCardFactory.createBrief(ctx, requireNotNull(state.activity), cornerRadiusPx = pageRadiusPx).apply {
                (background as StreakMaterialDrawable).setBaseColor(Color.BLACK)
            }
        }
        return inflater.inflate(R.layout.metric_card_followers, null).apply {
            (background.mutate() as GradientDrawable).apply {
                setColor(Color.BLACK)
                cornerRadius = pageRadiusPx
            }
            TwidgetFonts.dashboardHeading(findViewById(R.id.metric_label))
            val detail = findViewById<TextView>(R.id.followers_delta)
            TwidgetFonts.setRole(detail, TwidgetFonts.Role.CHART_DELTA)
            findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
                .bindObservations(state.week, detail, state.delta)
        }
    }
    return when (card.key) {
        "followers" -> if (!wide) {
            FollowerCountCardView(ctx).apply {
                setPadding(dp(13), dp(12), dp(13), dp(12))
                setBackgroundResource(R.drawable.dashboard_card_bg)
                val stats = TwidgetStore.currentStats(ctx, state.owner.name)
                bind(stats.copy(followersCount = requireNotNull(state.followers), followersKnown = true),
                    state.delta)
            }
        } else {
            val numbers = NumberFormat.getIntegerInstance(config.locales[0])
            LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(19), 0, dp(19), 0)
                setBackgroundResource(R.drawable.dashboard_card_bg)
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(ctx).apply {
                        text = card.title
                        textSize = 16f
                        setTextColor(ctx.getColor(R.color.oneui_text_primary))
                        TwidgetFonts.dashboardHeading(this)
                    })
                    state.delta?.let { delta ->
                        addView(TextView(ctx).apply {
                            val change = numbers.format(delta)
                            text = ctx.getString(R.string.island_delta, if (delta > 0) "+$change" else change)
                            textSize = 13f
                            setTextColor(ctx.getColor(when {
                                delta < 0 -> R.color.metric_red
                                delta > 0 -> R.color.dashboard_count_editorial_delta
                                else -> R.color.oneui_text_secondary
                            }))
                        })
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(CardValueTextView(ctx).apply {
                    text = numbers.format(requireNotNull(state.followers))
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    setTextColor(ctx.getColor(R.color.oneui_text_primary))
                    includeFontPadding = false
                    maxLines = 1
                    configure(36f, 100)
                }, LinearLayout.LayoutParams(0, -1, 1.25f))
            }
        }
        "streak" -> {
            val snapshot = requireNotNull(state.activity)
            StreakCardFactory.create(ctx, snapshot).apply {
                if (wide) {
                    setPadding(dp(14), dp(9), dp(16), dp(9))
                    setTag(R.id.dashboard_stat_expanded, true)
                    StreakCardFactory.bindWeek(this, snapshot)
                    setTag(R.id.dashboard_stat_detail_expanded, "")
                    findViewById<CardValueTextView>(R.id.followers_value).apply {
                        text = card.subtitle
                        configure(30f, 100)
                    }
                }
            }
        }
        "brief" -> (inflater.inflate(R.layout.brief_dashboard_card, null) as BriefDashboardCardLayout).apply {
            stateListAnimator = null
            val brief = requireNotNull(state.brief)
            setGlowType(brief.hero, brief.today, brief.week, brief.streak)
            findViewById<ImageView>(R.id.brief_dashboard_icon).setImageBitmap(
                brief.icon(ctx, state.owner.name, dp(48)))
            findViewById<TextView>(R.id.brief_dashboard_title).text = brief.headline ?: card.title
            findViewById<TextView>(R.id.brief_dashboard_message).text = card.subtitle
        }
        else -> error("Unknown card")
    }
}

// Never send another account’s profile image to a host.
internal fun BriefPreview.icon(context: Context, account: String, size: Int) =
    BriefWidgetArtworkRenderer.stateIcon(context, artwork, account, size,
        context.getColor(R.color.brief_explore_title), useProfileImages = false)
