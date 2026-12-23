package com.tjg.twidget.main

import com.tjg.twidget.bridge.FollowerLossStore
import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.ui.FollowerTrendFrame
import com.tjg.twidget.ui.TwidgetFonts
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import com.tjg.twidget.ui.DashboardRecyclerView
import com.tjg.twidget.ui.BriefLoadingStatus
import com.tjg.twidget.ui.TwidgetHaptics
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import com.airbnb.lottie.LottieAnimationView
import com.tjg.twidget.R
import com.tjg.twidget.analytics.ActivityClient
import com.tjg.twidget.analytics.MetricSample
import com.tjg.twidget.analytics.AnalyticsClient
import com.tjg.twidget.analytics.ImportedAnalyticsStore
import com.tjg.twidget.analytics.XAnalyticsMovement
import com.tjg.twidget.brief.BriefHomeRefresh
import com.tjg.twidget.brief.BriefEngine
import com.tjg.twidget.brief.BriefCardType
import com.tjg.twidget.brief.BriefHomeCardCopy
import com.tjg.twidget.brief.BriefStrings
import com.tjg.twidget.brief.BriefStore
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.TwidgetBriefActivity
import com.tjg.twidget.data.HistoryRange
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.followers.TopFollowersCardBinder
import com.tjg.twidget.ui.MetricChartView
import com.tjg.twidget.ui.setCardCornerRadius
import dev.oneuiproject.oneui.widget.TipsCard
import dev.oneuiproject.oneui.R as OneUiIconR
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

// Cards align within each row and occupy one or two grid columns.
internal enum class DashboardCardSize(val span: Int, val heightDp: Int) {
    HALF(1, 214),
    MILESTONE(2, 214),
    FULL(2, 214),
    CHART(2, 214),
    TOP_FOLLOWERS(2, 214),
    POST(2, 214),
}

internal enum class DashboardCardType(val id: String, val labelRes: Int, val size: DashboardCardSize) {
    ENGAGEMENT_MIX("engagement_mix", R.string.interaction_mix_title, DashboardCardSize.FULL),
    ORIGINAL_REPLIES("original_replies", R.string.interaction_split_title, DashboardCardSize.HALF),
    FOLLOWER_RATIO("follower_ratio", R.string.follower_ratio, DashboardCardSize.HALF),
    POST_RATE("post_rate", R.string.post_rate, DashboardCardSize.HALF),
    LIKES_PER_POST("likes_per_post", R.string.likes_per_post, DashboardCardSize.HALF),
    ENGAGEMENT_RATE("engagement_rate", R.string.engagement_rate, DashboardCardSize.HALF),
    AVG_VIEWS("avg_views", R.string.avg_views, DashboardCardSize.HALF),
    TOTAL_VIEWS("total_views", R.string.total_views, DashboardCardSize.HALF),
    AVG_ENGAGEMENTS("avg_engagements", R.string.avg_engagements, DashboardCardSize.HALF),
    MEDIAN_ENGAGEMENTS("median_engagements", R.string.median_engagements, DashboardCardSize.HALF),
    X_IMPRESSIONS("x_impressions", R.string.x_impressions, DashboardCardSize.HALF),
    X_ENGAGEMENTS("x_engagements", R.string.x_engagements, DashboardCardSize.HALF),
    X_PROFILE_VISITS("x_profile_visits", R.string.x_profile_visits, DashboardCardSize.HALF),
    X_LIKES_RECEIVED("x_likes_received", R.string.x_likes_received, DashboardCardSize.HALF),
    MILESTONE("milestone", R.string.brief_title, DashboardCardSize.MILESTONE),
    DAILY_STREAK("daily_streak", R.string.daily_streak, DashboardCardSize.HALF),
    GROWTH_PACE("growth_pace", R.string.growth_pace, DashboardCardSize.HALF),
    BEST_DAY("best_day", R.string.best_recent_day, DashboardCardSize.HALF),
    MOMENTUM("momentum", R.string.momentum, DashboardCardSize.HALF),
    AUDIENCE_BALANCE("audience_balance", R.string.audience_balance, DashboardCardSize.HALF),
    ACCOUNT_HEALTH("account_health", R.string.account_health, DashboardCardSize.HALF),
    TOP_FOLLOWERS("top_followers", R.string.top_followers, DashboardCardSize.TOP_FOLLOWERS),
    ALL_TIME_POST("all_time_post", R.string.all_time_banger, DashboardCardSize.POST),
    BEST_POST("best_post_card", R.string.best_post, DashboardCardSize.POST),
    WORST_POST("worst_post_card", R.string.worst_post, DashboardCardSize.POST),
    FOLLOWER_COUNT("follower_count", R.string.follower_count, DashboardCardSize.HALF),
    FOLLOWERS("followers", R.string.follower_graph, DashboardCardSize.CHART),
    UNFOLLOWS("unfollows", R.string.unfollows, DashboardCardSize.CHART),
    FOLLOWING("following", R.string.following, DashboardCardSize.CHART),
    POSTS("posts", R.string.posts, DashboardCardSize.CHART),
    LIKES("likes", R.string.profile_likes, DashboardCardSize.CHART);

    @get:androidx.annotation.ColorRes
    val trendColor: Int get() = when (this) {
        LIKES, LIKES_PER_POST, X_LIKES_RECEIVED -> R.color.interaction_likes_color
        POSTS, POST_RATE -> R.color.interaction_original_color
        FOLLOWING -> R.color.interaction_following_color
        AVG_VIEWS, TOTAL_VIEWS, X_IMPRESSIONS -> R.color.compare_views_color
        UNFOLLOWS -> R.color.metric_red
        else -> R.color.twidget_blue
    }

    val preferredHeightDp: Int get() = when (this) {
        ENGAGEMENT_MIX -> 160
        ORIGINAL_REPLIES -> 160
        TOP_FOLLOWERS -> 176
        MILESTONE -> 160
        else -> 160
    }
    fun preferredHeightDp(context: android.content.Context): Int = when (this) {
        ENGAGEMENT_MIX -> (160 + 65 * (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f)).toInt()
        FOLLOWERS, UNFOLLOWS, ORIGINAL_REPLIES -> (160 + 60 * (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f)).toInt()
        TOP_FOLLOWERS -> 176
        MILESTONE -> context.resources.configuration.let {
            com.tjg.twidget.ui.DashboardLayoutPolicy.briefHeightDp(it.screenWidthDp, it.screenHeightDp, it.fontScale)
        }
        else -> 160
    }
    val supportsSizeVariants: Boolean get() = size == DashboardCardSize.HALF || this == FOLLOWING || this == POSTS || this == LIKES
    val previewSpans: List<Int> get() = if (supportsSizeVariants) listOf(1, 2) else listOf(size.span)
    fun span(context: android.content.Context, account: String = TwidgetStore.settings(context).username): Int =
        if (!supportsSizeVariants) size.span else if (TwidgetStore.isDashboardCardExpanded(context, id, account)) 2 else 1

    companion object {
        fun fromId(id: String): DashboardCardType? = entries.firstOrNull { it.id == id }
    }
}

internal data class InsightSpec(
    val label: String,
    val value: String,
    val detail: String,
    val accent: Int,
    val progress: Int? = null,
)

internal data class ChartBinding(
    val layoutRes: Int,
    val valueId: Int,
    val deltaId: Int,
    val chartId: Int,
    val value: String,
    val known: (HistorySample) -> Boolean,
    val selector: (HistorySample) -> Long,
)

internal class MainDashboardBinder(
    private val activity: MainActivity,
) {
    private val editModeController get() = activity.editModeController
    private val cardResize = DashboardCardResize(activity)
    private val cardMenu = DashboardCardMenu(activity)
    internal fun dismissCardMenu() = cardMenu.dismissIfShowing()
    internal fun resizeCard(card: DashboardCardType) = cardResize.toggle(card)
    private val nativeCards = DashboardRecyclerController(activity, this)
    internal val isResizing get() = cardResize.isActive
    internal fun previewSpan(card: DashboardCardType): Int = nativeCards.span(card)
    internal fun cardIds(): List<String> = nativeCards.cardIds
    internal fun applyCardOrder(order: List<String>) = nativeCards.applyOrder(order)
    internal fun prepareAddedCard(card: DashboardCardType, span: Int, order: List<String>, rawY: Float, ready: (View?) -> Unit) =
        nativeCards.prepareAddedCard(card, span, order, rawY, ready)
    internal fun startPreparedCardDrag(card: DashboardCardType, source: View) = nativeCards.startDrag(card, source)
    internal fun finishCardDrag(order: List<String>) { nativeCards.finishDrag(order); applyDeferredBinding() }
    internal fun previewCardResize(card: DashboardCardType, span: Int, order: List<String>) = nativeCards.previewResize(card, span, order)
    internal fun finishCardResize(card: DashboardCardType, order: List<String>) { nativeCards.finishResize(card, order); applyDeferredBinding() }
    internal fun scrollToCard(id: String, offset: Int = 0) = nativeCards.scrollToCard(id, offset)
    internal fun dispose() {
        cardMenu.dismiss()
        activity.findViewById<ViewGroup>(R.id.dashboard_content)?.let { grid ->
            for (index in 0 until grid.childCount) {
                val child = grid.getChildAt(index)
                (child.getTag(R.id.dashboard_card_gesture) as? DashboardCardGesture)?.cancel()
                child.findViewById<TextView>(R.id.brief_dashboard_status)?.let(BriefLoadingStatus::stop)
            }
        }
        cardResize.dispose()
    }
    private var deferredBinding = false
    private fun applyDeferredBinding() {
        if (deferredBinding) activity.findViewById<View>(R.id.dashboard_content)?.post {
            if (deferredBinding && !activity.isDestroyed) { deferredBinding = false; activity.render(refreshRemote = false) }
        }
    }
    private var header: View? = null
    private var footer: View? = null

    fun animateEditModeChange(enabled: Boolean, onTransitionStart: () -> Unit, render: () -> Unit) {
        val list = activity.findViewById<DashboardRecyclerView>(R.id.dashboard_content)
        val row = list?.let { grid -> (0 until grid.childCount).map(grid::getChildAt)
            .firstOrNull { grid.getChildAdapterPosition(it) > 0 && it.bottom > 0 } }
        val position = row?.let { list.getChildAdapterPosition(it) }
        val top = row?.top
        render()
        if (list != null && position != null && top != null) {
            list.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    list.viewTreeObserver.removeOnPreDrawListener(this)
                    list.layoutManager?.findViewByPosition(position)?.let { anchor ->
                        // Compare layout positions, excluding the scale/jiggle and
                        // the app bar's independent window movement.
                        list.scrollBy(0, anchor.top - top)
                    }
                    return true
                }
            })
        }
        list?.post { onTransitionStart() }
    }

    fun bindContent(refreshRemote: Boolean = true) {
        val host = activity.findViewById<FrameLayout>(R.id.main_content_host)
        val page = host.findViewById<View>(R.id.main_account_page)
            ?: LayoutInflater.from(activity).inflate(R.layout.main_account_page, host, false)
                .also { host.addView(it, 0) }
        bindPage(page, activity.selectedAccount, refreshRemote)
    }

    private var reusableContent: View? = null
    private fun inflateCard(layout: Int): View = reusableContent
        ?.takeIf { it.getTag(R.id.dashboard_content_layout_resource) == layout }
        ?: LayoutInflater.from(activity).inflate(layout, null, false).apply {
            setTag(R.id.dashboard_content_layout_resource, layout)
        }

    private var renderSnapshot: TwidgetStore.AccountSnapshot? = null

    private fun bindPage(page: View, account: String, refreshRemote: Boolean) {
        if (!editModeController.onDashboardBinding(account)) { deferredBinding = true; return }
        deferredBinding = false
        cardMenu.validate(account, editModeController.editMode)
        val snapshot = TwidgetStore.accountSnapshot(activity, account)
        renderSnapshot = snapshot
        val stats = snapshot.stats
        // Post analytics load from cache instantly; a background refresh below
        // repaints when fresh data arrives.
        activity.analytics = AnalyticsClient.cached(activity, account)
        // Daily samples drive the numbers; the chart list is the same week
        // bucketed down to a readable bar count. Analytics are fixed to the
        // weekly window — the old range chips are gone.
        val history = TwidgetStore.rangedHistory(snapshot.history, HistoryRange.WEEK)
        val chartHistory = TwidgetStore.chartHistory(snapshot.history, HistoryRange.WEEK)
        val fullHistory = snapshot.history
        activity.importedAnalytics = ImportedAnalyticsStore.recent(activity, account)
        val container = page.findViewById<DashboardRecyclerView>(R.id.dashboard_content) ?: return
        val notices = header ?: LayoutInflater.from(activity).inflate(R.layout.dashboard_notices, container, false).also { header = it }
        val editFooter = footer ?: LayoutInflater.from(activity).inflate(R.layout.dashboard_edit_footer, container, false).also { footer = it }
        nativeCards.attach(container, notices, editFooter)
        activity.findViewById<androidx.swiperefreshlayout.widget.SwipeRefreshLayout>(R.id.main_refresh)
            .setOnChildScrollUpCallback { _, _ ->
                container.canScrollVertically(-1) || editModeController.editMode ||
                    activity.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.main_toolbar_layout).appBarLayout.top < 0
            }
        container.clipChildren = false
        container.clipToPadding = false
        // Soft shadows extend past the grid; its wrapping column must not crop them.
        (container.parent as? ViewGroup)?.apply {
            clipChildren = false
            clipToPadding = false
        }
        // Let the blur reach the viewport margins rather than ending at the
        // scrolling child's rectangular bounds.
        page.findViewById<ViewGroup>(R.id.dashboard_scroll).apply {
            clipChildren = false
            clipToPadding = false
        }
        (page as? ViewGroup)?.apply {
            clipChildren = false
            clipToPadding = false
        }
        activity.findViewById<ViewGroup>(R.id.main_content_host).apply {
            clipChildren = false
            clipToPadding = false
        }
        activity.findViewById<ViewGroup>(R.id.main_refresh).apply {
            clipChildren = false
            clipToPadding = false
            // Bound dashboard drawing below the app bar while retaining shadows
            // within the scroll viewport.
            (parent as? ViewGroup)?.apply {
                clipChildren = true
                clipToPadding = true
            }
        }
        bindPrivateAccountNotice(notices, stats)
        bindHistoryNotice(notices, chartHistory)
        editFooter.layoutParams.height = if (editModeController.editMode) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
        editFooter.findViewById<TextView>(R.id.dashboard_edit_button).apply {
            visibility = if (editModeController.editMode) View.GONE else View.VISIBLE
            background = GradientDrawable().apply {
                cornerRadius = activity.dp(40).toFloat()
                setColor(activity.getColor(R.color.dashboard_edit_button_bg))
            }
            val icon = AppCompatResources.getDrawable(activity, OneUiIconR.drawable.ic_oui_edit)?.apply {
                setTint(activity.getColor(R.color.oneui_text_secondary))
            }
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
            compoundDrawablePadding = activity.dp(6)
            elevation = activity.dp(10).toFloat()
            setOnClickListener { editModeController.setEditMode(true) }
        }
        val cards = TwidgetStore.dashboardCards(activity, activity.selectedAccount)
            .mapNotNull(DashboardCardType::fromId)
            .filter { !it.requiresAnalyticsImport() || editModeController.hasAnalyticsImport() }
            .filter { it != DashboardCardType.MILESTONE || isDefaultAccount(account) }
        nativeCards.submit(account, cards, editModeController.editMode, cardSignatures(account, snapshot, fullHistory, cards))

        activity.syncController.updateRefreshIndicator()
        if (refreshRemote) {
            activity.syncController.maybeRefreshProfile(account)
            activity.syncController.maybeRefreshTopFollowers(account)
            activity.syncController.maybeRefreshAnalytics(account)
            activity.syncController.maybeRefreshStreak(account)
        }
    }

    private fun bindHistoryNotice(page: View, chartHistory: List<HistorySample>) {
        val notice = page.findViewById<TipsCard>(R.id.history_notice) ?: return
        if (TwidgetStore.isEstimateTipDismissed(activity) || chartHistory.none { it.estimated }) {
            notice.visibility = View.GONE
            return
        }
        notice.setTitle(activity.getString(R.string.estimated_notice_title))
        notice.setSummary(activity.getString(R.string.estimated_notice))
        // The account page is reused on refresh; add the action only once.
        if (notice.findViewById<View>(R.id.history_notice_dismiss) == null) {
            notice.addButton(activity.getString(R.string.estimated_notice_dismiss)) {
                TwidgetStore.dismissEstimateTip(activity)
                notice.visibility = View.GONE
            }.apply {
                id = R.id.history_notice_dismiss
                minimumHeight = activity.dp(48)
            }
        }
        notice.visibility = View.VISIBLE
    }

    private fun bindPrivateAccountNotice(page: View, stats: ProfileStats) {
        page.findViewById<TextView>(R.id.private_account_notice)?.visibility =
            if (stats.isPrivate == true) View.VISIBLE else View.GONE
    }

    // Net change across the whole visible range (last bucket minus first).
    private fun rangeDelta(history: List<HistorySample>, selector: (HistorySample) -> Long): Long {
        if (history.size < 2) return 0
        return selector(history.last()) - selector(history.first())
    }

    fun createCardPreview(card: DashboardCardType, span: Int = card.span(activity, activity.selectedAccount), catalogue: Boolean = false): View {
        val account = activity.selectedAccount
        val snapshot = TwidgetStore.accountSnapshot(activity, account)
        renderSnapshot = snapshot
        return createCardContent(
            card, account, snapshot.stats,
            TwidgetStore.rangedHistory(snapshot.history, HistoryRange.WEEK),
            TwidgetStore.chartHistory(snapshot.history, HistoryRange.WEEK),
            snapshot.history, span,
        )
    }

    private fun createCardContent(
        card: DashboardCardType, account: String, stats: ProfileStats,
        history: List<HistorySample>, chartHistory: List<HistorySample>, fullHistory: List<HistorySample>,
        span: Int = editModeController.cardSpan(card),
    ): View = when {
        card in INTERACTION_CARDS -> InteractionCards.create(activity, card, account)
        card == DashboardCardType.FOLLOWERS || card == DashboardCardType.UNFOLLOWS ->
            createFollowerGraph(card, account, stats, chartHistory, fullHistory)
        card == DashboardCardType.FOLLOWER_COUNT -> FollowerCountCard.create(activity, stats,
            renderSnapshot?.todayDeltaOrNull({ it.followersKnown }) { it.followers }, span, reusableContent)
        card == DashboardCardType.TOP_FOLLOWERS -> createTopFollowersCard(account)
        card in POST_CARD_TYPES -> activity.postAnalyticsBinder.createGridCard(card, account)
        card.size == DashboardCardSize.CHART -> createChartCard(card, account, stats, chartHistory, span)
        card == DashboardCardType.MILESTONE -> createBriefCard(stats, account)
        card == DashboardCardType.DAILY_STREAK -> createStreakCard(stats)
        card == DashboardCardType.FOLLOWER_RATIO || card == DashboardCardType.AUDIENCE_BALANCE ->
            InteractionCards.comparison(activity, R.string.follower_ratio,
                R.string.followers, R.string.following, stats.followersCount.takeIf { stats.followersKnown },
                stats.followingsCount.takeIf { stats.followingKnown }, null, span == 2)
        else -> createInsightCard(card, stats, history)
    }.let { root ->
        if (root.findViewById<View>(R.id.dashboard_stat_context) != null) {
            DashboardStatContext.bind(activity, card, root, stats, history, span == 2, fullHistory)
        }
        sharedGraphStat(root, span == 2)
    }

    /** History graphs use the same value, title and supporting text as small stats. */
    private fun sharedGraphStat(root: View, expanded: Boolean): View {
        val summary = root.findViewById<android.widget.LinearLayout>(R.id.dashboard_graph_summary) ?: return root
        val body = summary.parent as android.view.ViewGroup
        val chart = (0 until body.childCount).map { body.getChildAt(it) }.filterIsInstance<MetricChartView>().singleOrNull() ?: return root
        val value = (0 until summary.childCount).map { summary.getChildAt(it) }
            .filterIsInstance<TextView>().firstOrNull { it.id != R.id.metric_label && it !is com.tjg.twidget.ui.CardValueTextView } ?: return root
        val delta = (0 until summary.childCount).map { summary.getChildAt(it) }
            .filterIsInstance<com.tjg.twidget.ui.CardValueTextView>().firstOrNull()
        val label = root.findViewById<TextView>(R.id.metric_label).text
        return inflateCard(R.layout.metric_card_small_stat).apply {
            setTag(R.id.dashboard_stat_detail_compact, null)
            setTag(R.id.dashboard_stat_detail_expanded, null)
            findViewById<TextView>(R.id.metric_label).text = label
            findViewById<com.tjg.twidget.ui.CardValueTextView>(R.id.followers_value).apply {
                text = value.text
                configure(56f, 100, minimumWidth = 85)
                com.tjg.twidget.ui.TwidgetFonts.setRole(this, com.tjg.twidget.ui.TwidgetFonts.Role.DASHBOARD_VALUE)
            }
            findViewById<TextView>(R.id.stat_detail).apply {
                text = delta?.text
                delta?.let { setTextColor(it.currentTextColor) }
            }
            (root.getTag(R.id.dashboard_stat_detail_expanded) as? CharSequence)?.let { detail ->
                setTag(R.id.dashboard_stat_detail_compact, delta?.text)
                setTag(R.id.dashboard_stat_detail_expanded, detail)
                findViewById<TextView>(R.id.stat_detail).setTextColor(activity.getColor(R.color.oneui_text_secondary))
            }
            setTag(R.id.dashboard_stat_expanded, expanded)
            body.removeView(chart)
            findViewById<android.widget.LinearLayout>(R.id.dashboard_stat_context).apply {
                removeAllViews()
                addView(chart, android.widget.LinearLayout.LayoutParams(-1, -1))
            }
            contentDescription = root.contentDescription
        }
    }

    private fun createInsightCard(card: DashboardCardType, stats: ProfileStats, history: List<HistorySample>): View {
        val spec = insightSpec(card, stats, history)
        return inflateCard(R.layout.metric_card_small_stat).apply {
            findViewById<ImageView>(R.id.metric_platform_icon).apply {
                setImageResource(com.tjg.twidget.ui.AppAppearance.logoDrawable(activity))
                visibility = View.VISIBLE
            }
            findViewById<TextView>(R.id.metric_label).text = spec.label
            findViewById<TextView>(R.id.followers_value).apply {
                text = spec.value
                (this as? com.tjg.twidget.ui.CardValueTextView)?.configure(56f, 100, minimumWidth = 85)
                com.tjg.twidget.ui.TwidgetFonts.setRole(this, com.tjg.twidget.ui.TwidgetFonts.Role.DASHBOARD_VALUE)
            }
            findViewById<TextView>(R.id.stat_detail).apply {
                text = spec.detail
                visibility = if (spec.detail.isBlank()) View.GONE else View.VISIBLE
            }
            contentDescription = listOf(spec.label, spec.value, spec.detail).filter(String::isNotBlank).joinToString(". ")
        }
    }

    private fun createBriefCard(stats: ProfileStats, account: String): View {
        val root = inflateCard(R.layout.brief_dashboard_card)
        updateBriefCardData(root, account, rebuildAsync = true)
        bindBriefGeneration(root, BriefHomeRefresh.showsAnimation(activity))
        root.setOnClickListener {
            if (!editModeController.editMode && isDefaultAccount(account)) {
                BriefSettingsStore.setEnabled(activity, true)
                activity.startActivity(TwidgetBriefActivity.intent(activity, account))
            }
        }
        return root
    }

    fun findBriefCard(): View? {
        val page = activity.findViewById<View>(R.id.main_account_page) ?: return null
        val recycler = page.findViewById<DashboardRecyclerView>(R.id.dashboard_content) ?: return null
        val holder = recycler.findViewHolderForItemId(DashboardCardType.MILESTONE.ordinal.toLong())
        val holderContent = (holder?.itemView as? ViewGroup)?.let { wrapper ->
            (0 until wrapper.childCount).map { wrapper.getChildAt(it) }
                .firstOrNull { it.getTag(R.id.dashboard_card_content) == true }
        }
        // ConcatAdapter may remap/collide with the child adapter's ordinal IDs.
        // Validate the content before treating an ID lookup as the Brief card.
        if (holderContent is com.tjg.twidget.ui.BriefDashboardCardLayout) return holderContent

        for (i in 0 until recycler.childCount) {
            val child = recycler.getChildAt(i)
            val content = (child as? ViewGroup)?.let { wrapper ->
                (0 until wrapper.childCount).map { wrapper.getChildAt(it) }
                    .firstOrNull { it.getTag(R.id.dashboard_card_content) == true }
            } ?: child
            if (content is com.tjg.twidget.ui.BriefDashboardCardLayout ||
                content.findViewById<View>(R.id.brief_dashboard_generating) != null) {
                return content
            }
        }
        return null
    }

    private fun updateBriefCardData(root: View, account: String, rebuildAsync: Boolean = false) {
        val cached = BriefStore.read(activity, account)
        val snapshot = cached ?: BriefEngine.rebuild(activity, account)
        if (cached != null && rebuildAsync) {
            com.tjg.twidget.core.AppExecutors.execute {
                val updated = BriefEngine.rebuild(activity.applicationContext, account)
                if (updated.generatedAt != cached.generatedAt ||
                    updated.headline != cached.headline ||
                    updated.subheading != cached.subheading ||
                    updated.providerUsed != cached.providerUsed) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) onBriefPresentationUpdated()
                    }
                }
            }
        }
        val presentation = BriefStore.presentation(activity, account, snapshot)
        val summary = presentation?.summary() ?: BriefHomeCardCopy.empty(activity)
        val heroType = presentation?.heroType ?: BriefCardType.SUMMARY
        val streak = com.tjg.twidget.data.DailyStreakStore.snapshot(activity, account)
        (root as? com.tjg.twidget.ui.BriefDashboardCardLayout)?.setGlowType(heroType,
            snapshot.followersToday, snapshot.followersWeek, streak.streak)
        root.findViewById<ImageView>(R.id.brief_dashboard_icon)?.apply {
            setImageBitmap(com.tjg.twidget.widget.BriefWidgetArtworkRenderer.stateIcon(
                activity, com.tjg.twidget.brief.BriefHomeIconPolicy.artworkType(heroType,
                    snapshot.followersToday, snapshot.followersWeek, streak.streak),
                account, activity.dp(60), activity.getColor(R.color.brief_explore_title)))
        }
        val headline = summary.title
        val description = if (presentation == null) summary.body
            else BriefHomeCardCopy.description(activity, heroType, streak)
        root.findViewById<TextView>(R.id.brief_dashboard_title)?.text = headline
        root.findViewById<TextView>(R.id.brief_dashboard_message)?.text = description
        root.contentDescription =
            listOf(activity.getString(R.string.brief_title), headline, description).distinct().joinToString(". ")
    }

    fun updateBriefGeneration(generating: Boolean) {
        val root = findBriefCard()
        if (root == null) {
            bindContent(refreshRemote = false)
            return
        }
        val account = activity.selectedAccount
        if (!generating) {
            updateBriefCardData(root, account)
        }
        bindBriefGeneration(root, generating)
    }

    fun onBriefPresentationUpdated() {
        val root = findBriefCard()
        val account = activity.selectedAccount
        if (root != null) {
            updateBriefCardData(root, account)
            val isGenerating = BriefHomeRefresh.showsAnimation(activity)
            if (!isGenerating && root.getTag(R.id.brief_transition_animating) != true) {
                bindBriefGeneration(root, false)
            }
        } else {
            bindContent(refreshRemote = false)
        }
    }

    private fun bindBriefGeneration(root: View, generating: Boolean) {
        val contentGroup = root.findViewById<View>(R.id.brief_dashboard_content_group)
        val generatingGroup = root.findViewById<View>(R.id.brief_dashboard_generating_group)
        val lottie = root.findViewById<LottieAnimationView>(R.id.brief_dashboard_generating)
        val title = root.findViewById<TextView>(R.id.brief_dashboard_title)
        val message = root.findViewById<TextView>(R.id.brief_dashboard_message)
        val status = root.findViewById<TextView>(R.id.brief_dashboard_status)
        val icon = root.findViewById<View>(R.id.brief_dashboard_icon)

        val wasGenerating = (root.getTag(R.id.brief_generation_active) == true) ||
            (generatingGroup?.visibility == View.VISIBLE)
        root.setTag(R.id.brief_generation_active, generating)

        if (!generating) {
            if (root.getTag(R.id.brief_transition_animating) == true) {
                return
            }
            if (wasGenerating && ValueAnimator.areAnimatorsEnabled()) {
                root.setTag(R.id.brief_transition_animating, true)
                val exitInterpolator = PathInterpolator(0.4f, 0f, 1f, 1f)
                val enterInterpolator = PathInterpolator(0.33f, 0f, 0.24f, 1f)
                val enterOffset = activity.dp(6).toFloat()

                BriefLoadingStatus.stop(status, settle = false)
                lottie.animate().cancel()
                generatingGroup?.animate()?.cancel()

                fun startEntrance() {
                    if (!root.isAttachedToWindow || root.getTag(R.id.brief_generation_active) == true) {
                        root.setTag(R.id.brief_transition_animating, false)
                        return
                    }
                    (root as? com.tjg.twidget.ui.BriefDashboardCardLayout)?.startNowCardEntranceAnimation {
                        root.setTag(R.id.brief_transition_animating, false)
                    }

                    val revealGroup = contentGroup ?: title
                    revealGroup.apply {
                        animate().cancel()
                        visibility = View.VISIBLE
                        alpha = 0f
                        translationY = enterOffset
                        animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setDuration(330L)
                            .setInterpolator(enterInterpolator)
                            .withLayer()
                            .withEndAction {
                                root.setTag(R.id.brief_transition_animating, false)
                            }
                            .start()
                    }
                    if (contentGroup != null) {
                        title.visibility = View.VISIBLE
                        title.alpha = 1f
                        title.translationY = 0f
                        message.visibility = View.VISIBLE
                        message.alpha = 1f
                        message.translationY = 0f
                    } else {
                        message.apply {
                            animate().cancel()
                            visibility = View.VISIBLE
                            alpha = 0f
                            translationY = enterOffset
                            animate()
                                .alpha(1f)
                                .translationY(0f)
                                .setDuration(330L)
                                .setInterpolator(enterInterpolator)
                                .withLayer()
                                .start()
                        }
                    }

                    icon.apply {
                        animate().cancel()
                        visibility = View.VISIBLE
                        alpha = 0f
                        scaleX = 0.88f
                        scaleY = 0.88f
                        animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(330L)
                            .setInterpolator(enterInterpolator)
                            .withLayer()
                            .start()
                    }
                }

                // Fade out the centered generation group before making the top icon visible,
                // otherwise revealing the icon shrinks brief_dashboard_copy and jumps the spinner downward.
                if (generatingGroup != null) {
                    generatingGroup.animate()
                        .alpha(0f)
                        .setDuration(120L)
                        .setInterpolator(exitInterpolator)
                        .withLayer()
                        .withEndAction {
                            BriefLoadingStatus.stop(status)
                            lottie.cancelAnimation()
                            generatingGroup.visibility = View.GONE
                            generatingGroup.alpha = 1f
                            startEntrance()
                        }
                        .start()
                } else {
                    lottie.animate()
                        .alpha(0f)
                        .setDuration(120L)
                        .setInterpolator(exitInterpolator)
                        .withLayer()
                        .withEndAction {
                            lottie.cancelAnimation()
                            lottie.visibility = View.GONE
                            lottie.alpha = 1f
                        }
                        .start()

                    status.animate()
                        .alpha(0f)
                        .setDuration(120L)
                        .setInterpolator(exitInterpolator)
                        .withLayer()
                        .withEndAction {
                            BriefLoadingStatus.stop(status)
                            status.visibility = View.GONE
                            status.alpha = 1f
                            status.translationY = 0f
                            startEntrance()
                        }
                        .start()
                }
            } else {
                root.setTag(R.id.brief_transition_animating, false)
                BriefLoadingStatus.stop(status)
                lottie.cancelAnimation()
                generatingGroup?.animate()?.cancel()
                generatingGroup?.visibility = View.GONE
                generatingGroup?.alpha = 1f
                lottie.visibility = View.GONE
                lottie.alpha = 1f

                contentGroup?.animate()?.cancel()
                contentGroup?.visibility = View.VISIBLE
                contentGroup?.alpha = 1f
                contentGroup?.translationY = 0f

                title.animate().cancel()
                title.visibility = View.VISIBLE
                title.alpha = 1f
                title.translationY = 0f

                message.animate().cancel()
                message.visibility = View.VISIBLE
                message.alpha = 1f
                message.translationY = 0f

                status.visibility = View.GONE
                status.alpha = 1f
                status.translationY = 0f

                icon.animate().cancel()
                icon.visibility = View.VISIBLE
                icon.alpha = 1f
                icon.scaleX = 1f
                icon.scaleY = 1f
            }
            return
        }

        root.setTag(R.id.brief_transition_animating, false)
        contentGroup?.animate()?.cancel()
        contentGroup?.visibility = View.GONE
        title.animate().cancel()
        message.animate().cancel()
        icon.animate().cancel()
        lottie.animate().cancel()
        status.animate().cancel()
        generatingGroup?.animate()?.cancel()

        title.visibility = View.GONE
        message.visibility = View.GONE
        icon.visibility = View.GONE

        generatingGroup?.visibility = View.VISIBLE
        generatingGroup?.alpha = 1f

        status.visibility = View.VISIBLE
        status.alpha = 1f
        status.translationY = 0f

        lottie.visibility = View.VISIBLE
        lottie.alpha = 1f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            lottie.cancelAnimation()
            lottie.progress = .5f
        } else if (!lottie.isAnimating) lottie.playAnimation()

        BriefLoadingStatus.start(status)
    }

    /**
     * Generation uses the Erkunden card's 100dp minimum, the same frame as the
     * finished card. The Now card tweens a height change over 330ms with
     * FastOutSlowIn and snaps when the height does not change.
     */
    private fun settleBriefHeight(wrapper: FrameLayout) {
        val generating = BriefHomeRefresh.showsAnimation(activity)
        wrapper.setTag(R.id.brief_generation_active, generating)
        (wrapper.getTag(R.id.brief_generation_height) as? ValueAnimator)?.cancel()
        wrapper.setTag(R.id.brief_generation_height, null)
        wrapper.setTag(R.id.dashboard_resize_animating, null)
        wrapper.layoutParams.height = activity.dp(DashboardCardType.MILESTONE.preferredHeightDp(activity))
        wrapper.requestLayout()
    }

    private fun isDefaultAccount(account: String): Boolean =
        account.equals(TwidgetStore.settings(activity).username, ignoreCase = true)

    private fun createStreakCard(stats: ProfileStats): View =
        StreakCardFactory.create(activity, ActivityClient.snapshot(activity, stats.userName), existing = reusableContent as? LinearLayout)

    private fun createTopFollowersCard(account: String): View {
        return TopFollowersCardBinder(
            activity = activity,
            requestNotificationPermission = { activity.requestTopFollowersNotificationPermission() },
        ).create(account)
    }

    private fun createFollowerGraph(
        card: DashboardCardType, account: String, stats: ProfileStats,
        week: List<HistorySample>, history: List<HistorySample>,
    ): View = inflateCard(R.layout.metric_card_followers).apply {
        val lossesOnly = card == DashboardCardType.UNFOLLOWS
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        fun range(from: Long, to: Long) = android.text.format.DateUtils.formatDateRange(activity, from, to,
            android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_MONTH)
        val today = date(now)
        val dates = (6L downTo 0L).map { today.minusDays(it) }
        val movements = activity.importedAnalytics.associateBy { it.date }
        val canShare = TwidgetStore.settings(activity).shareHistory && stats.isPrivate != true
        val observed = if (canShare) FollowerLossStore.dailyObservations(
            FollowerLossStore.all(activity, stats.userId), zone, now) else emptyMap()
        val losses = dates.map { movements[it]?.unfollows ?: observed[it]?.lost }
        val ranges = dates.map { day ->
            observed[day]?.takeIf { movements[day] == null }?.let { range(it.from, it.to) }
        }
        val title = findViewById<TextView>(R.id.metric_label)
        val count = findViewById<TextView>(R.id.followers_value)
        val detail = findViewById<TextView>(R.id.followers_delta)
        val chart = findViewById<MetricChartView>(R.id.followers_chart)
        TwidgetFonts.dashboardHeading(title)
        val frame = findViewById<FollowerTrendFrame>(R.id.follower_trend_frame)
        TwidgetFonts.setRole(detail, TwidgetFonts.Role.CHART_DELTA)
        title.contentDescription = null
        chart.onChartTapListener = null
        if (lossesOnly) {
            title.setText(R.string.unfollows)
            // A multi-day scan is a fallback summary only, never a daily bar.
            val interval = if (canShare && losses.all { it == null })
                FollowerLossStore.latest(activity, stats.userId, now) else null
            frame.bindLosses(dates, losses, ranges, detail, interval?.let { "≈${fullCount(it.lost)}" }.orEmpty(),
                interval?.let { range(it.from, it.to) }.orEmpty())
        } else {
            val decline = stats.followerContext?.overlapsDecline(stats, history.filter { it.followersKnown }) == true
            title.setText(if (decline) R.string.follower_event_chart_heading else R.string.followers)
            title.contentDescription = if (decline) "${title.text}. ${activity.getString(R.string.follower_event_caveat)}" else null
            val delta = renderSnapshot?.todayDeltaOrNull({ it.followersKnown }) { it.followers }?.takeUnless { it == 0L }
            val byDate = week.associateBy { date(it.timestamp) }
            val samples = dates.map { day ->
                val sample = byDate[day]
                if (stats.followersKnown && day == date(stats.syncedAt) &&
                    (sample == null || sample.estimated || !sample.followersKnown || stats.syncedAt >= sample.timestamp)) {
                    HistorySample(AppLocales.formatDate(stats.syncedAt), stats.followersCount, 0, 0, 0, stats.syncedAt)
                } else sample
            }
            frame.bind(
                samples, dates, losses, ranges, detail, delta,
                if (stats.followersKnown) fullCount(stats.followersCount) else "—",
            )
            if (METRIC_HISTORY_DRILL_DOWN_ENABLED) chart.onChartTapListener = {
                if (!editModeController.editMode) activity.startActivity(MetricChartActivity.intent(activity, account, "followers"))
            }
        }
        contentDescription = listOf(title.contentDescription ?: title.text, count.text, detail.text)
            .filter { it.isNotEmpty() }.joinToString(". ")
    }

    private fun createChartCard(
        card: DashboardCardType,
        account: String,
        stats: ProfileStats,
        chartHistory: List<HistorySample>,
        span: Int,
    ): View {
        val (value, known, selector) = when (card) {
            DashboardCardType.FOLLOWING -> Triple(
                if (stats.followingKnown) fullCount(stats.followingsCount) else "—",
                { s: HistorySample -> s.followingKnown },
                { s: HistorySample -> s.following },
            )
            DashboardCardType.POSTS -> Triple(
                if (stats.postsKnown) fullCount(stats.statusesCount) else "—",
                { s: HistorySample -> s.postsKnown },
                { s: HistorySample -> s.posts },
            )
            DashboardCardType.LIKES -> Triple(
                if (stats.likesKnown) fullCount(stats.likeCount) else "—",
                { s: HistorySample -> s.likesKnown },
                { s: HistorySample -> s.likes },
            )
            else -> error("Compact cards do not have chart layouts.")
        }
        val delta = renderSnapshot?.todayDeltaOrNull(known, selector)
        return inflateCard(R.layout.metric_card_small_stat).apply {
            setTag(R.id.dashboard_stat_detail_compact, null)
            setTag(R.id.dashboard_stat_detail_expanded, null)
            setTag(R.id.dashboard_stat_expanded, span == 2)
            val labelView = findViewById<TextView>(R.id.metric_label).apply { setText(card.labelRes) }
            findViewById<com.tjg.twidget.ui.CardValueTextView>(R.id.followers_value).apply {
                text = value
                configure(56f, 100, minimumWidth = 85)
                com.tjg.twidget.ui.TwidgetFonts.setRole(this, com.tjg.twidget.ui.TwidgetFonts.Role.DASHBOARD_VALUE)
            }
            findViewById<TextView>(R.id.stat_detail).apply {
                text = if (value == "—" || delta == null) "—" else TwidgetStore.signedNumber(delta)
                setTextColor(activity.getColor(when {
                    delta == null || delta == 0L -> R.color.oneui_text_secondary
                    delta < 0 -> R.color.metric_red
                    else -> R.color.dashboard_count_delta
                }))
                visibility = View.VISIBLE
            }
            val chart = MetricChartView(activity).apply {
                compactCardInsets = true
                seriesColor = activity.getColor(card.trendColor)
                setData(chartHistory, selector, known)
                showSideTrend()
            }
            findViewById<android.widget.LinearLayout>(R.id.dashboard_stat_context).apply {
                removeAllViews()
                addView(chart, android.widget.LinearLayout.LayoutParams(-1, -1))
            }
            contentDescription = listOfNotNull(
                labelView.text,
                if (value == "—") activity.getString(R.string.milestone_unavailable) else value,
                if (value == "—") null else delta?.let { TwidgetStore.signedNumber(it) }
                    ?: activity.getString(R.string.comparison_pending),
            ).joinToString(". ")
            if (METRIC_HISTORY_DRILL_DOWN_ENABLED) {
                val openHistory = {
                    if (!editModeController.editMode) {
                        activity.startActivity(MetricChartActivity.intent(activity, account, card.id))
                    }
                }
                setOnClickListener { openHistory() }
                chart.onChartTapListener = openHistory
            }
        }
    }

    internal fun createRecyclerCard(card: DashboardCardType): FrameLayout {
        val snapshot = renderSnapshot ?: TwidgetStore.accountSnapshot(activity, activity.selectedAccount)
        return createDashboardCardWrapper(card, createCardContent(card, activity.selectedAccount, snapshot.stats,
            TwidgetStore.rangedHistory(snapshot.history, HistoryRange.WEEK),
            TwidgetStore.chartHistory(snapshot.history, HistoryRange.WEEK), snapshot.history))
    }

    internal fun bindRecyclerCard(wrapper: FrameLayout, card: DashboardCardType, refreshContent: Boolean, reuseContent: Boolean = true) {
        if (refreshContent) {
            val previous = (0 until wrapper.childCount).map { wrapper.getChildAt(it) }
                .firstOrNull { it.getTag(R.id.dashboard_card_content) == true }
            val snapshot = renderSnapshot ?: TwidgetStore.accountSnapshot(activity, activity.selectedAccount)
            reusableContent = if (reuseContent && card !in INTERACTION_CARDS && card !in POST_CARD_TYPES && card != DashboardCardType.TOP_FOLLOWERS) previous else null
            val next = try { createCardContent(card, activity.selectedAccount, snapshot.stats,
                TwidgetStore.rangedHistory(snapshot.history, HistoryRange.WEEK),
                TwidgetStore.chartHistory(snapshot.history, HistoryRange.WEEK), snapshot.history) }
                finally { reusableContent = null }
            if (next !== previous) {
                // Edit shadows include an opaque surface: keep replacement
                // content above that shadow and below the border/remove button.
                val contentIndex = wrapper.indexOfChild(previous).coerceAtLeast(0)
                wrapper.removeView(previous)
                next.setTag(R.id.dashboard_card_content, true)
                com.tjg.twidget.ui.SeslSurfaceHighlight.remove(next)
                wrapper.addView(next, contentIndex, FrameLayout.LayoutParams(-1, -1))
            }
            next.setTag(R.id.dashboard_design_applied_size, null)
        }
        if (card == DashboardCardType.MILESTONE && refreshContent) settleBriefHeight(wrapper)
        updateCardEditing(wrapper, card)
    }

    private fun createDashboardCardWrapper(card: DashboardCardType, content: View): FrameLayout =
        object : FrameLayout(activity) {
            private val gesture = DashboardCardGesture(this,
                canStart = { event -> (0 until childCount).map(::getChildAt).filterIsInstance<ImageButton>().none {
                    it.isEnabled && it.visibility == View.VISIBLE && event.x >= it.left && event.x < it.right && event.y >= it.top && event.y < it.bottom
                } },
                onHold = { cancelContentTouch(); handleDashboardCardHold(card, this, pointerHeld = true) },
                onDrag = { nativeCards.startDrag(card, this) },
                onRelease = { cardMenu.release() },
                onCancel = { cardMenu.dismiss() })
            init { setTag(R.id.dashboard_card_gesture, gesture) }
            private fun cancelContentTouch() {
                val now = android.os.SystemClock.uptimeMillis()
                val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                // Cancel chart tooltips and child ripples without cancelling
                // RecyclerView's original pointer used for a subsequent drag.
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            private var touchingEditButton = false
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val measuredHeightSpec = (getTag(R.id.dashboard_drag_height) as? Int)?.let {
                    View.MeasureSpec.makeMeasureSpec(it, View.MeasureSpec.EXACTLY)
                } ?: heightMeasureSpec
                val current = (0 until childCount).map { getChildAt(it) }
                    .firstOrNull { it.getTag(R.id.dashboard_card_content) == true } ?: content
                com.tjg.twidget.ui.DashboardCardDesign.apply(current, View.MeasureSpec.getSize(measuredHeightSpec),
                    View.MeasureSpec.getSize(widthMeasureSpec))
                val radius = activity.dp(28).toFloat()
                for (index in 0 until childCount) {
                    val decoration = getChildAt(index)
                    if (decoration is com.tjg.twidget.ui.CardShadowView) decoration.setCornerRadius(radius)
                    else if (decoration.tag == EDIT_BORDER_TAG)
                        (decoration.background as? GradientDrawable)?.cornerRadius = radius
                }
                super.onMeasure(widthMeasureSpec, measuredHeightSpec)
            }
            private val resizeClip = android.graphics.Path()
            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                super.onLayout(changed, left, top, right, bottom)
                // Size animation changes the wrapper bounds without measuring
                // its text again. Decorations follow those bounds, not the
                // target measurement, and the shadow remains outside the card.
                if (getTag(R.id.dashboard_resize_animating) is DashboardResizeFrame) {
                    for (index in 0 until childCount) {
                        val decoration = getChildAt(index)
                        if (decoration.tag == EDIT_BORDER_TAG) decoration.layout(0, 0, width, height)
                        else if (decoration is com.tjg.twidget.ui.CardShadowView) {
                            val inset = activity.dp(com.tjg.twidget.ui.CardShadow.PADDING_DP)
                            decoration.layout(-inset, -inset, width + inset, height + inset)
                        }
                    }
                }
            }
            override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
                val frame = getTag(R.id.dashboard_resize_animating) as? DashboardResizeFrame
                if (frame == null || child.getTag(R.id.dashboard_card_content) != true)
                    return super.drawChild(canvas, child, drawingTime)
                resizeClip.reset()
                val clipRadius = activity.dp(28).toFloat()
                resizeClip.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), clipRadius,
                    clipRadius, android.graphics.Path.Direction.CW)
                val save = canvas.save()
                canvas.clipPath(resizeClip)
                var result = false
                frame.draw(canvas, child, width, height) {
                    result = super.drawChild(canvas, child, drawingTime)
                }
                canvas.restoreToCount(save)
                return result
            }
            override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
                if (!editModeController.editMode) return super.onInterceptTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    touchingEditButton = (0 until childCount).map { getChildAt(it) }
                        .filter { it.isEnabled && it.visibility == View.VISIBLE && it is ImageButton }.any { button ->
                            event.x >= button.left && event.x < button.right && event.y >= button.top && event.y < button.bottom
                        }
                }
                // The wrapper owns pickup gestures. Card links, buttons and
                // charts must never receive this stream while editing.
                return !touchingEditButton
            }
            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                gesture.onTouch(event) || super.dispatchTouchEvent(event)
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                DashboardCardMotion.applyBase(this, editModeController.editMode)
            }
            override fun onDetachedFromWindow() {
                gesture.cancel()
                DashboardCardMotion.cancel(this)
                super.onDetachedFromWindow()
            }
        }.apply {
            clipChildren = false
            clipToPadding = false
            tag = card.id
            setTag(R.id.dashboard_card_span, editModeController.cardSpan(card))
            setTag(R.id.dashboard_preferred_height, card.preferredHeightDp(activity))
            val longPressHandler = object : View.OnLongClickListener {
                override fun onLongClick(view: View): Boolean = handleDashboardCardHold(card, this@apply, pointerHeld = false)

                // API 34+ uses our action-specific feedback; older releases retain automatic pickup.
                override fun onLongClickUseDefaultHapticFeedback(view: View): Boolean = false
            }
            content.setTag(R.id.dashboard_card_content, true)
            com.tjg.twidget.ui.SeslSurfaceHighlight.remove(content)
            setTag(R.id.dashboard_surface_outline_host, true)
            com.tjg.twidget.ui.SeslSurfaceHighlight.mark(this, activity.dp(28).toFloat())
            com.tjg.twidget.ui.SeslSurfaceHighlight.applyTo(this)
            addView(content, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
            setOnLongClickListener(longPressHandler)
            updateCardEditing(this, card)
        }

    private fun updateCardEditing(wrapper: FrameLayout, card: DashboardCardType) = with(wrapper) {
        val content = (0 until childCount).map { getChildAt(it) }.firstOrNull { it.getTag(R.id.dashboard_card_content) == true } ?: return@with
        val enabled = editModeController.editMode
        val hadControls = (0 until childCount).any { getChildAt(it) is ImageButton }
        if (enabled) {
            (content as? dev.oneuiproject.oneui.delegates.ViewRoundedCorner)?.roundedCorners = 0
            content.background?.mutate()?.setCardCornerRadius(activity.dp(28).toFloat())
        }
        isFocusable = enabled
        contentDescription = if (enabled) activity.getString(card.labelRes) else null
        content.importantForAccessibility = if (enabled) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        content.findViewById<View>(R.id.dashboard_view_report)?.visibility = if (enabled) View.INVISIBLE else View.VISIBLE
        if (enabled && card.supportsSizeVariants) {
            val label = activity.getString(if (card.span(activity, activity.selectedAccount) == 2)
                R.string.dashboard_shrink_card else R.string.dashboard_expand_card, activity.getString(card.labelRes))
            androidx.core.view.ViewCompat.replaceAccessibilityAction(this,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(R.id.dashboard_resize_action, label),
                label) { _, _ -> editModeController.resizeDashboardCard(card); true }
        }
        if (enabled && (!hadControls || getTag(R.id.dashboard_motion_editing) != true)) {
            isFocusable = true
            contentDescription = activity.getString(card.labelRes)
            for ((actionId, label, offset) in listOf(
                Triple(R.id.dashboard_move_earlier_action, R.string.dashboard_move_earlier, -1),
                Triple(R.id.dashboard_move_later_action, R.string.dashboard_move_later, 1))) {
                androidx.core.view.ViewCompat.replaceAccessibilityAction(this,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(actionId, activity.getString(label)),
                    activity.getString(label)) { _, _ -> editModeController.moveCard(card, offset) }
            }
            androidx.core.view.ViewCompat.replaceAccessibilityAction(this,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    R.id.dashboard_move_to_action, activity.getString(R.string.dashboard_move_to)),
                activity.getString(R.string.dashboard_move_to)) { _, _ -> editModeController.showMoveCardDialog(card) }
            setOnKeyListener { _, key, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.isCtrlPressed) {
                    val direction = when (key) {
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_UP -> -1
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 1
                        else -> 0
                    }
                    val horizontal = key == android.view.KeyEvent.KEYCODE_DPAD_LEFT || key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    direction != 0 && editModeController.moveCard(card, if (horizontal && layoutDirection == View.LAYOUT_DIRECTION_RTL) -direction else direction)
                } else false
            }
            content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            clipChildren = false
            clipToPadding = false
            (content as? dev.oneuiproject.oneui.delegates.ViewRoundedCorner)?.roundedCorners = 0
        }
        if (enabled && !hadControls) {
            val radius = activity.dp(28).toFloat()
            val inset = activity.dp(com.tjg.twidget.ui.CardShadow.PADDING_DP)
            addView(com.tjg.twidget.ui.CardShadowView(activity, radius), 0,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                    setMargins(-inset, -inset, -inset, -inset)
                })
            addView(removeCardButton(card), FrameLayout.LayoutParams(activity.dp(28), activity.dp(28), Gravity.TOP or Gravity.END).apply {
                // Keep the entire button inside the card even when the grid clips its edges.
                topMargin = activity.dp(2)
                marginEnd = activity.dp(2)
            })
        }
        if (!enabled && hadControls) {
            setOnKeyListener(null)
            for (id in listOf(R.id.dashboard_move_earlier_action, R.id.dashboard_move_later_action, R.id.dashboard_move_to_action, R.id.dashboard_resize_action))
                androidx.core.view.ViewCompat.removeAccessibilityAction(this, id)
        }
        val controls = (0 until childCount).map(::getChildAt).filter {
            it is com.tjg.twidget.ui.CardShadowView || it is ImageButton || it.tag == EDIT_BORDER_TAG
        }
        controls.forEach { control ->
            if (hadControls && control.isEnabled == enabled) return@forEach
            control.animate().cancel()
            control.isEnabled = enabled
            if (control is ImageButton) {
                control.isClickable = enabled
                control.isFocusable = enabled
                control.importantForAccessibility = if (enabled) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            if (isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
                if (!hadControls) control.alpha = 0f
                control.animate().alpha(if (enabled) 1f else 0f).setDuration(120)
                    .withEndAction { if (!enabled && !control.isEnabled) removeView(control) }.start()
            } else if (!enabled) removeView(control)
            else control.alpha = 1f
        }
        DashboardCardMotion.applyBase(this, enabled)
    }

    private fun handleDashboardCardHold(card: DashboardCardType, wrapper: View, pointerHeld: Boolean): Boolean {
        wrapper.setTag(R.id.dashboard_card_held, true)
        if (!editModeController.editMode) editModeController.setEditMode(true)
        else TwidgetHaptics.selection(wrapper)
        DashboardCardMotion.lift(wrapper)
        cardMenu.show(card, wrapper, pointerHeld)
        return true
    }

    private fun removeCardButton(card: DashboardCardType): ImageButton =
        ImageButton(activity).apply {
            setImageResource(OneUiIconR.drawable.ic_oui_minus)
            imageTintList = ColorStateList.valueOf(activity.getColor(R.color.metric_red))
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(activity.getColor(R.color.dashboard_remove_button_bg))
                setStroke(activity.dp(1), activity.getColor(R.color.dashboard_edit_border))
            }
            elevation = activity.dp(12).toFloat()
            if (Build.VERSION.SDK_INT >= 28) {
                outlineAmbientShadowColor = 0x40000000
                outlineSpotShadowColor = 0x40000000
            }
            setPadding(activity.dp(3), activity.dp(3), activity.dp(3), activity.dp(3))
            contentDescription = activity.getString(R.string.delete)
            setOnClickListener { editModeController.removeDashboardCard(card.id) }
        }

    private fun fullCount(value: Long): String =
        NumberFormat.getIntegerInstance(AppLocales.applicationLocale()).format(value)

    private fun bindMetric(
        root: View,
        card: DashboardCardType,
        valueId: Int,
        deltaId: Int,
        chartId: Int,
        value: String,
        delta: Long?,
        history: List<HistorySample>,
        known: (HistorySample) -> Boolean,
        selector: (HistorySample) -> Long,
    ) {
        root.contentDescription = listOfNotNull(root.findViewById<TextView>(R.id.metric_label).text,
            if (value == "—") activity.getString(R.string.milestone_unavailable) else value,
            if (value == "—") null else delta?.let { TwidgetStore.signedNumber(it) }
                ?: activity.getString(R.string.comparison_pending)).joinToString(". ")
        root.findViewById<TextView>(valueId)?.apply {
            text = value
            // textStyle="bold" renders Samsung's lighter bold cut; force the
            // same true 700 weight the insight cards use.
            typeface = com.tjg.twidget.ui.TwidgetFonts.forApp(activity, 700)
        }
        root.findViewById<TextView>(deltaId)?.apply {
            (this as? com.tjg.twidget.ui.CardValueTextView)?.configure(24f, 60)
            text = if (value == "—" || delta == null) "—" else TwidgetStore.signedNumber(delta)
            setTextColor(activity.getColor(when { delta == null || delta == 0L -> R.color.oneui_text_secondary; delta < 0 -> R.color.metric_red; else -> R.color.dashboard_count_delta }))
            visibility = View.VISIBLE
        }
        root.findViewById<MetricChartView>(chartId)?.apply {
            compactCardInsets = true
            seriesColor = activity.getColor(card.trendColor)
            setData(history, selector, known)
            showSideTrend()
        }
    }

    private fun insightSpec(card: DashboardCardType, stats: ProfileStats, history: List<HistorySample>): InsightSpec {
        val followersDelta = rangeDelta(history) { it.followers }
        return when (card) {
            DashboardCardType.FOLLOWER_RATIO, DashboardCardType.AUDIENCE_BALANCE ->
                error("Comparison cards have their own layout")
            DashboardCardType.POST_RATE -> {
                val points = DashboardDailyPosts.points(renderSnapshot?.history ?: TwidgetStore.fullHistory(activity, stats.userName), stats)
                val observed = points.mapNotNull { it.net }
                val period = "${AppLocales.formatDate(points.first().timestamp, "MMMd")}–${AppLocales.formatDate(points.last().timestamp, "MMMd")}"
                InsightSpec(label = activity.getString(R.string.post_rate),
                    value = if (observed.isNotEmpty()) decimal(observed.average(), "") else "—",
                    detail = if (observed.isNotEmpty()) activity.getString(
                        if (observed.size == 7) R.string.dashboard_period_net else R.string.dashboard_observed_net_period,
                        TwidgetStore.signedNumber(observed.sum()), period)
                        else activity.getString(R.string.unknown_profile_status),
                    accent = activity.getColor(R.color.metric_green))
            }
            DashboardCardType.LIKES_PER_POST -> {
                val sample = activity.dashboardAnalytics.posts.filter { it.likesKnown }
                InsightSpec(
                    label = activity.getString(R.string.likes_per_post),
                    value = if (sample.isEmpty()) "—" else decimal(sample.map { it.likes }.average(), ""),
                    detail = if (sample.isEmpty()) activity.syncController.postStatus() else
                        coverage(sample.size, 0),
                    accent = activity.getColor(R.color.interaction_likes_color),
                )
            }
            DashboardCardType.MILESTONE -> {
                val milestoneSettings = TwidgetStore.milestoneSettings(activity, stats.userName)
                val spec = MilestonePolicy.resolveCardSpec(
                    followersCount = stats.followersCount,
                    followersKnown = stats.followersKnown,
                    settings = milestoneSettings,
                    autoNextMilestone = ::nextMilestone,
                    autoPreviousMilestone = ::previousMilestone,
                    compactNumber = TwidgetStore::compactNumber,
                    goalReachedText = activity.getString(R.string.milestone_goal_reached),
                    unknownFollowersText = activity.getString(R.string.milestone_unknown_followers),
                    toNextMilestone = { remaining, target ->
                        activity.getString(R.string.to_next_milestone, remaining, target)
                    },
                    milestoneLabel = activity.getString(R.string.milestone_progress),
                )
                InsightSpec(
                    label = spec.label,
                    value = spec.value,
                    detail = spec.detail,
                    accent = activity.getColor(R.color.oneui_accent),
                    progress = spec.progress,
                )
            }
            DashboardCardType.DAILY_STREAK -> {
                val streak = ActivityClient.snapshot(activity, stats.userName)
                InsightSpec(
                    label = activity.getString(R.string.daily_streak),
                    value = if (streak.streak > 0) {
                        activity.resources.getQuantityString(R.plurals.daily_streak_days, streak.streak, streak.streak)
                    } else {
                        activity.getString(R.string.daily_streak_none)
                    },
                    detail = when {
                        streak.activeToday -> activity.getString(R.string.daily_streak_active_today)
                        streak.streak > 0 && streak.lastActiveDay != null ->
                            activity.getString(R.string.daily_streak_last_active, streak.lastActiveDay)
                        else -> activity.getString(R.string.daily_streak_keep_going)
                    },
                    accent = if (streak.streak > 0) {
                        activity.getColor(R.color.metric_green)
                    } else {
                        activity.getColor(R.color.oneui_text_secondary)
                    },
                )
            }
            DashboardCardType.GROWTH_PACE -> {
                val daily = dailyAverage(history) { it.followers }
                InsightSpec(
                    label = activity.getString(R.string.insight_growth),
                    value = TwidgetStore.signedNumber(followersDelta),
                    detail = activity.getString(R.string.per_day, signedDecimal(daily)),
                    accent = if (followersDelta < 0) activity.getColor(R.color.metric_red) else activity.getColor(R.color.dashboard_count_delta),
                )
            }
            DashboardCardType.BEST_DAY -> {
                val best = bestRecentDay(history)
                InsightSpec(
                    label = activity.getString(R.string.insight_best_day),
                    value = if (best == null) "—" else TwidgetStore.signedNumber(best.second),
                    detail = best?.first ?: activity.getString(R.string.no_recent_gain),
                    accent = activity.getColor(R.color.metric_green),
                )
            }
            DashboardCardType.MOMENTUM -> {
                val sharedDecline = stats.followerContext?.overlapsDecline(stats, history) == true
                val momentum = if (sharedDecline) activity.getString(R.string.follower_event_context_needed) to activity.getColor(R.color.oneui_text_secondary) else momentum(history)
                InsightSpec(
                    label = activity.getString(R.string.momentum),
                    value = momentum.first,
                    detail = if (sharedDecline) activity.getString(R.string.follower_event_caveat) else activity.getString(R.string.per_range, TwidgetStore.signedNumber(followersDelta)),
                    accent = momentum.second,
                )
            }
            DashboardCardType.ACCOUNT_HEALTH -> InsightSpec(
                label = activity.getString(R.string.account_health),
                value = activity.getString(when (stats.isPrivate) {
                    true -> R.string.private_profile
                    false -> R.string.public_profile
                    null -> R.string.interaction_missing
                }),
                detail = activity.getString(when (stats.isVerified) {
                    true -> R.string.verified
                    false -> R.string.not_verified
                    null -> R.string.verification_unknown
                }),
                accent = activity.getColor(R.color.oneui_text_secondary),
            )
            DashboardCardType.ENGAGEMENT_RATE, DashboardCardType.AVG_VIEWS, DashboardCardType.TOTAL_VIEWS,
            DashboardCardType.AVG_ENGAGEMENTS, DashboardCardType.MEDIAN_ENGAGEMENTS -> analyticsSpec(card)
            DashboardCardType.X_IMPRESSIONS, DashboardCardType.X_ENGAGEMENTS,
            DashboardCardType.X_PROFILE_VISITS, DashboardCardType.X_LIKES_RECEIVED -> {
                val values = activity.importedAnalytics.mapNotNull { card.importedValue(it) }
                InsightSpec(activity.getString(card.labelRes),
                    if (values.isEmpty()) "—" else TwidgetStore.compactNumber(values.sum()),
                    if (values.isEmpty()) activity.getString(R.string.import_x_analytics_hint)
                    else activity.getString(R.string.csv_coverage, values.size),
                    activity.getColor(card.trendColor))
            }
            else -> error("Chart cards do not have insight specs.")
        }
    }

    private fun coverage(posts: Int, days: Int): String = when {
        days > 0 && posts > 0 -> activity.getString(R.string.mixed_coverage, posts, days)
        days > 0 -> activity.getString(R.string.csv_coverage, days)
        posts > 0 -> activity.getString(R.string.post_coverage, posts)
        activity.analytics == null -> activity.syncController.postStatus()
        else -> activity.getString(R.string.stats_empty)
    }

    private fun analyticsSpec(card: DashboardCardType): InsightSpec {
        val data = activity.dashboardAnalytics
        val sample: MetricSample = when (card) {
            DashboardCardType.ENGAGEMENT_RATE -> data.rate
            DashboardCardType.AVG_VIEWS, DashboardCardType.TOTAL_VIEWS -> data.views
            else -> data.engagements
        }
        val publicOnly = card == DashboardCardType.TOTAL_VIEWS || card == DashboardCardType.MEDIAN_ENGAGEMENTS
        val value = when (card) {
            DashboardCardType.TOTAL_VIEWS -> data.totalViews?.let(TwidgetStore::compactNumber)
            DashboardCardType.MEDIAN_ENGAGEMENTS -> data.medianEngagements?.roundToLong()?.let(TwidgetStore::compactNumber)
            DashboardCardType.ENGAGEMENT_RATE -> data.engagementRate?.let { AppLocales.percent(it, 2) }
            else -> sample.value?.roundToLong()?.let(TwidgetStore::compactNumber)
        }
        return InsightSpec(activity.getString(card.labelRes), value ?: "—",
            coverage(sample.publicCount, if (publicOnly) 0 else sample.csv.size), activity.getColor(card.trendColor))
    }

    // Average per real elapsed day — samples can have gaps, so count days
    // between the first and last sample rather than counting samples.
    private fun dailyAverage(history: List<HistorySample>, selector: (HistorySample) -> Long): Double {
        if (history.size < 2) return 0.0
        val days = ((history.last().timestamp - history.first().timestamp) / DAY_MILLIS).coerceAtLeast(1)
        return rangeDelta(history, selector).toDouble() / days
    }

    private fun bestRecentDay(history: List<HistorySample>): Pair<String, Long>? =
        history.zipWithNext()
            .map { (previous, current) -> current.dayLabel to (current.followers - previous.followers) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }

    private fun momentum(history: List<HistorySample>): Pair<String, Int> {
        if (history.size < 4) return activity.getString(R.string.flat) to activity.getColor(R.color.oneui_text_secondary)
        val middle = history.lastIndex / 2
        val firstHalf = history[middle].followers - history.first().followers
        val secondHalf = history.last().followers - history[middle].followers
        val threshold = maxOf(2L, (abs(firstHalf) * 0.25).roundToLong())
        return when {
            secondHalf > firstHalf + threshold -> activity.getString(R.string.accelerating) to activity.getColor(R.color.metric_green)
            secondHalf < firstHalf - threshold -> activity.getString(R.string.cooling) to activity.getColor(R.color.metric_red)
            firstHalf == 0L && secondHalf == 0L -> activity.getString(R.string.flat) to activity.getColor(R.color.oneui_text_secondary)
            else -> "Steady" to activity.getColor(R.color.oneui_accent)
        }
    }

    private fun nextMilestone(value: Long): Long {
        var step = 100L
        while (value >= step * 10) step *= 10
        return ((value / step) + 1) * step
    }

    private fun previousMilestone(milestone: Long): Long {
        var step = 100L
        while (milestone > step * 10) step *= 10
        return milestone - step
    }

    private fun signedDecimal(value: Double): String =
        if (abs(value) >= 10.0) {
            TwidgetStore.signedNumber(value.roundToLong())
        } else {
            val sign = if (value > 0) "+" else ""
            String.format(AppLocales.applicationLocale(), "%s%.1f", sign, value)
        }

    private fun decimal(value: Double, suffix: String): String =
        String.format(AppLocales.applicationLocale(), "%.1f%s", value, suffix)

    private fun cardSignatures(
        account: String,
        snapshot: TwidgetStore.AccountSnapshot,
        fullHistory: List<HistorySample>,
        cards: List<DashboardCardType>,
    ): Map<DashboardCardType, Int> {
        val stats = snapshot.stats
        val statsSig = java.util.Objects.hash(
            stats.syncedAt, stats.followersCount, stats.followersKnown,
            stats.followingsCount, stats.followingKnown, stats.statusesCount, stats.postsKnown,
            stats.likeCount, stats.likesKnown, stats.isPrivate, stats.isVerified,
        )
        val historySig = java.util.Objects.hash(
            fullHistory.size,
            fullHistory.firstOrNull()?.timestamp,
            fullHistory.lastOrNull()?.timestamp,
            fullHistory.lastOrNull()?.followers,
            fullHistory.lastOrNull()?.following,
            fullHistory.lastOrNull()?.posts,
            fullHistory.lastOrNull()?.likes,
        )
        val analytics = activity.analytics
        val analyticsSig = java.util.Objects.hash(
            analytics?.cachedAt, analytics?.postsAnalyzed, analytics?.bangerComplete,
            analytics?.banger?.url, analytics?.best?.url, analytics?.worst?.url,
            activity.syncController.postsFailed,
        )
        val imported = activity.importedAnalytics
        val importedSig = java.util.Objects.hash(imported.size, imported.lastOrNull()?.date)
        val streakSig by lazy {
            val s = ActivityClient.snapshot(activity, account)
            val days = com.tjg.twidget.data.DailyStreakStore.activeDays(activity, account).size
            java.util.Objects.hash(s.streak, s.activeToday, s.lastActiveDay, s.longestStreak, days)
        }
        val topFollowersSig by lazy {
            val tf = com.tjg.twidget.followers.TopFollowersStore.read(activity, account)
            java.util.Objects.hash(tf.completedAt, tf.complete, tf.scanned, tf.top.size)
        }
        val briefSig by lazy {
            val b = BriefStore.read(activity, account)
            java.util.Objects.hash(
                b?.generatedAt, b?.headline, b?.subheading, b?.providerUsed,
                BriefHomeRefresh.showsAnimation(activity),
            )
        }
        val interactionSig by lazy {
            val inter = com.tjg.twidget.analytics.InteractionStore.all(activity, account)
            java.util.Objects.hash(inter.daily.size, inter.daily.lastOrNull()?.date)
        }
        return cards.associateWith { card ->
            val span = editModeController.cardSpan(card)
            when {
                card in INTERACTION_CARDS -> java.util.Objects.hash(span, interactionSig, importedSig)
                card == DashboardCardType.TOP_FOLLOWERS -> java.util.Objects.hash(span, topFollowersSig)
                card in POST_CARD_TYPES -> java.util.Objects.hash(span, analyticsSig)
                card == DashboardCardType.MILESTONE -> java.util.Objects.hash(span, briefSig, statsSig, streakSig)
                card == DashboardCardType.DAILY_STREAK -> java.util.Objects.hash(span, streakSig)
                card == DashboardCardType.ENGAGEMENT_RATE ||
                    card == DashboardCardType.AVG_VIEWS ||
                    card == DashboardCardType.TOTAL_VIEWS ||
                    card == DashboardCardType.AVG_ENGAGEMENTS ||
                    card == DashboardCardType.MEDIAN_ENGAGEMENTS ||
                    card == DashboardCardType.LIKES_PER_POST -> java.util.Objects.hash(span, analyticsSig, importedSig)
                card.requiresAnalyticsImport() -> java.util.Objects.hash(span, importedSig)
                else -> java.util.Objects.hash(span, statsSig, historySig)
            }
        }
    }

    private companion object {
        private const val EDIT_BORDER_TAG = "dashboard_edit_border"
        private const val EDIT_CARD_SCALE = 0.97f
                private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        private val INTERACTION_CARDS = setOf(DashboardCardType.ENGAGEMENT_MIX, DashboardCardType.ORIGINAL_REPLIES)
        private val POST_CARD_TYPES = setOf(
            DashboardCardType.ALL_TIME_POST,
            DashboardCardType.BEST_POST,
            DashboardCardType.WORST_POST,
        )
    }
}

// Keep the compact dashboard charts visible in 1.2, but do not expose the
// unfinished full-history page from Followers, Following, Posts, or Likes.
private const val METRIC_HISTORY_DRILL_DOWN_ENABLED = false

internal fun DashboardCardType.requiresAnalyticsImport(): Boolean = when (this) {
    DashboardCardType.X_IMPRESSIONS,
    DashboardCardType.X_ENGAGEMENTS,
    DashboardCardType.X_PROFILE_VISITS,
    DashboardCardType.X_LIKES_RECEIVED,
    -> true
    else -> false
}

internal fun DashboardCardType.importedValue(day: XAnalyticsMovement): Long? = when (this) {
    DashboardCardType.X_IMPRESSIONS -> day.impressions
    DashboardCardType.X_ENGAGEMENTS -> day.engagements
    DashboardCardType.X_PROFILE_VISITS -> day.profileVisits
    DashboardCardType.X_LIKES_RECEIVED -> day.likes
    else -> error("No imported metric for $this")
}
