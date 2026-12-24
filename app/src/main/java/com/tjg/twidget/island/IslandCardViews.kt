package com.tjg.twidget.island

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.IslandCardShape
import com.tjg.twidget.R
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.main.StreakCardFactory
import com.tjg.twidget.ui.BriefDashboardCardLayout
import com.tjg.twidget.ui.CardValueTextView
import com.tjg.twidget.ui.FollowerCountCardView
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
): View {
    val wide = shape == IslandCardShape.WIDE
    val config = Configuration(display.resources.configuration).apply {
        val mode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
        val density = display.resources.displayMetrics.density
        screenWidthDp = (width / density).roundToInt()
        screenHeightDp = (height / density).roundToInt()
    }
    val ctx = ContextThemeWrapper(display.createConfigurationContext(config), R.style.Theme_Twidget)
    val inflater = LayoutInflater.from(ctx)
    fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).roundToInt()
    return when (card.key) {
        "followers" -> if (wide) {
            FollowerCountCardView(ctx).apply {
                setPadding(dp(19), dp(9), dp(19), dp(9))
                setBackgroundResource(R.drawable.dashboard_card_bg)
                val stats = TwidgetStore.currentStats(ctx, state.owner.name)
                bind(stats.copy(followersCount = requireNotNull(state.followers), followersKnown = true),
                    state.delta)
            }
        } else {
            inflater.inflate(R.layout.metric_card_small_stat, null).apply {
                findViewById<ImageView>(R.id.metric_platform_icon).visibility = View.GONE
                findViewById<TextView>(R.id.metric_label).apply {
                    text = card.title
                    TwidgetFonts.dashboardHeading(this)
                }
                findViewById<CardValueTextView>(R.id.followers_value).apply {
                    text = NumberFormat.getIntegerInstance(config.locales[0]).format(requireNotNull(state.followers))
                    configure(58f, 100)
                }
                findViewById<TextView>(R.id.stat_detail).apply {
                    text = state.delta?.let { delta ->
                        val change = NumberFormat.getIntegerInstance(config.locales[0]).format(delta)
                        ctx.getString(R.string.island_delta, if (delta > 0) "+$change" else change)
                    }.orEmpty()
                    if (text.isEmpty()) visibility = View.GONE
                    else setTextColor(ctx.getColor(when {
                        (state.delta ?: 0) < 0 -> R.color.metric_red
                        (state.delta ?: 0) > 0 -> R.color.dashboard_count_editorial_delta
                        else -> R.color.oneui_text_secondary
                    }))
                }
            }
        }
        "streak" -> {
            val snapshot = DailyStreakStore.snapshot(ctx, state.owner.name)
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
