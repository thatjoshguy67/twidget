package com.tjg.twidget.ui

import android.content.res.Configuration
import android.view.Gravity
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.RecyclerView
import androidx.slidingpanelayout.widget.SlidingPaneLayout
import com.tjg.twidget.R
import java.util.WeakHashMap
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout

/** Bridges the OneUI8 design wrapper to SESL9's sibling floating toolbar contract. */
internal object SeslToolbarCompatibility {
    fun hasDesktopCaption(appBar: AppBarLayout): Boolean =
        Build.VERSION.SDK_INT >= 35 &&
            (appBar.getTag(R.id.sesl_desktop_caption) as? DesktopCaption)?.active == true

    fun hasDockedDesktopPane(appBar: AppBarLayout): Boolean =
        appBar.resources.configuration.screenWidthDp >= 960 && hasDesktopCaption(appBar)

    fun applyDrawerBottomInset(root: View, bottom: Int) {
        val group = root as? ViewGroup ?: return
        val slidingDrawer = descendants(group).filterIsInstance<SlidingPaneLayout>().firstOrNull()
        if (slidingDrawer != null) {
            // SESL owns both the tablet rail's bounds and its rounded surface.
            // A margin on drawer_panel alone is ignored by this container.
            slidingDrawer.seslSetDrawerMarginBottom(bottom)
        } else {
            (group.findViewById<View>(com.google.android.material.R.id.responsive_pane_drawer)
                ?: group.findViewById<View>(dev.oneuiproject.oneui.design.R.id.drawer_panel))?.let { panel ->
                val params = panel.layoutParams as? ViewGroup.MarginLayoutParams
                // DrawerLayout ignores root padding when measuring its sliding
                // child. Keep navigation clearance on the inset surface itself.
                val gap = when {
                    panel.parent is ResponsivePaneLayout && params != null -> params.marginStart
                    panel.id == com.google.android.material.R.id.responsive_pane_drawer ->
                        params?.marginStart?.takeIf { it > 0 }
                            ?: group.resources.getDimensionPixelSize(R.dimen.dashboard_drawer_surface_gap)
                    else -> 0
                }
                val target = bottom + gap + if (group is DrawerLayout) group.paddingBottom else 0
                if (params != null && params.bottomMargin != target) {
                    params.bottomMargin = target
                    panel.layoutParams = params
                }
            }
        }
    }

    fun applyTopInset(root: View, top: Int, insets: WindowInsetsCompat? = null): Boolean {
        val group = root as? ViewGroup ?: return false
        val appBar = descendants(group).filterIsInstance<AppBarLayout>().firstOrNull() ?: return false
        // Keep controls below the status bar while the scrolling coordinator
        // occupies the full window, including the region behind the status bar.
        val caption = appBar.getTag(R.id.sesl_desktop_caption) as? DesktopCaption
        if (Build.VERSION.SDK_INT >= 35 && caption != null) caption.applyInsets(top, insets)
        else appBar.setPadding(appBar.paddingLeft, top, appBar.paddingRight, appBar.paddingBottom)
        val drawerTop = top + group.resources.getDimensionPixelSize(androidx.appcompat.R.dimen.sesl_action_bar_top_padding)
        val slidingDrawer = descendants(group).filterIsInstance<SlidingPaneLayout>().firstOrNull()
        if (slidingDrawer != null) {
            // Tablet rail geometry and its rounded surface are owned by the
            // native sliding container; child layout margins are ignored there.
            slidingDrawer.seslSetDrawerMarginTop(drawerTop)
        } else {
            (group.findViewById<View>(com.google.android.material.R.id.responsive_pane_drawer)
                ?: group.findViewById<View>(dev.oneuiproject.oneui.design.R.id.drawer_panel))?.let { panel ->
                val params = panel.layoutParams as? ViewGroup.MarginLayoutParams
                val compact = panel.parent is DrawerLayout && panel.id == com.google.android.material.R.id.responsive_pane_drawer
                val desktopOverlay = compact && hasDesktopCaption(appBar)
                val gap = group.resources.getDimensionPixelSize(if (desktopOverlay)
                    R.dimen.dashboard_desktop_drawer_gap else R.dimen.dashboard_drawer_surface_gap)
                val startGap = if (hasDockedDesktopPane(appBar))
                    group.resources.getDimensionPixelSize(R.dimen.dashboard_desktop_drawer_gap) else gap
                val target = if (panel.id == com.google.android.material.R.id.responsive_pane_drawer) {
                    val inset = if (Build.VERSION.SDK_INT >= 35 && caption != null)
                        caption.drawerInset(panel, startGap) else top
                    inset + gap
                } else drawerTop
                val start = when {
                    panel.parent is ResponsivePaneLayout || desktopOverlay -> startGap
                    compact -> 0
                    else -> null
                }
                if (params != null && (params.topMargin != target || (start != null && params.marginStart != start))) {
                    params.topMargin = target
                    if (start != null) params.marginStart = start
                    panel.layoutParams = params
                }
            }
        }
        group.clipToPadding = false
        return true
    }

    fun install(root: ViewGroup) {
        val fadingViews = WeakHashMap<View, Boolean>()
        fun enableNativeFadingEdges() {
            for (view in descendants(root)) {
                if (fadingViews.containsKey(view)) continue
                when (view) {
                    is NestedScrollView -> view.seslSetFadingEdgeEnabled(true)
                    is RecyclerView -> {
                        view.seslSetFadingEdgeEnabled(true)
                        // A non-zero fading-edge color uses direct gradient drawing instead of
                        // saveUnclippedLayer(0, 0, width, topHeight), which would clip card shadows
                        // horizontally at the RecyclerView bounds.
                        if (view is DashboardRecyclerView) {
                            val tv = android.util.TypedValue()
                            if (view.context.theme.resolveAttribute(androidx.appcompat.R.attr.roundedCornerColor, tv, true)) {
                                val bg = if (tv.resourceId != 0) {
                                    androidx.core.content.ContextCompat.getColor(view.context, tv.resourceId)
                                } else {
                                    tv.data
                                }
                                if (bg != 0) view.seslSetFadingEdgeColor(bg)
                            }
                        }
                    }
                    else -> continue
                }
                fadingViews[view] = true
                // Fragment lists can already have received their first insets
                // before the native helper installs its own inset listener.
                androidx.core.view.ViewCompat.requestApplyInsets(view)
            }
        }
        enableNativeFadingEdges()
        // Preference fragments and lazy queue content attach their lists later.
        root.viewTreeObserver.addOnGlobalLayoutListener { enableNativeFadingEdges() }
        val appBars = descendants(root).filterIsInstance<AppBarLayout>().toList()
        for (appBar in appBars) {
            val coordinator = appBar.parent as? CoordinatorLayout ?: continue
            val collapsing = appBar.children.filterIsInstance<CollapsingToolbarLayout>()
                .firstOrNull() ?: continue
            if (coordinator.children.any { it is FloatingToolbarLayout }) continue
            val toolbar = collapsing.children.filterIsInstance<Toolbar>().firstOrNull() ?: continue
            val toolbarHeight = toolbar.layoutParams.height
            val collapsedToolbarHeight = maxOf(appBar.seslGetCollapsedHeight(), toolbarHeight.toFloat())
            val bottomAligned = (toolbar.layoutParams as? FrameLayout.LayoutParams)
                ?.gravity?.and(Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM
            val dashboard = root.findViewById<View>(com.tjg.twidget.R.id.dashboard_root) != null
            val floating = object : FloatingToolbarLayout(root.context) {
                override fun onConfigurationChanged(newConfig: Configuration) {
                    super.onConfigurationChanged(newConfig)
                    if (!dashboard || !hasDesktopCaption(appBar)) return
                    // DeX sends a configuration change on drop. ToolbarLayout resets the
                    // height to a fraction of the window and queues an animated collapse.
                    // This sibling is notified after the app bar, before the next measure.
                    val hidden = appBar.isLaidOut && appBar.bottom <= 0
                    appBar.seslSetCustomHeight(toolbarHeight + appBar.paddingTop)
                    if (hidden) appBar.seslSetHide(false, true) else appBar.setExpanded(false, false)
                }

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val limit = (DashboardLayoutPolicy.MAX_CONTENT_WIDTH_DP * resources.displayMetrics.density).toInt()
                    val bounded = if (dashboard && !hasDesktopCaption(appBar) && View.MeasureSpec.getSize(widthMeasureSpec) > limit)
                        View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.EXACTLY) else widthMeasureSpec
                    super.onMeasure(bounded, heightMeasureSpec)
                }
            }.apply {
                enableScrollTransition(false, true)
                id = View.generateViewId()
                elevation = maxOf(appBar.elevation, 4 * resources.displayMetrics.density)
                enableToolbarItemBackgroundTransition(true)
            }
            coordinator.addView(floating, CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                anchorId = appBar.id
                anchorGravity = (if (bottomAligned) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
                // In an anchored CoordinatorLayout, TOP places the child's bottom
                // at the anchor; BOTTOM places its top there.
                gravity = (if (bottomAligned) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
            })
            // Keep the same Toolbar and menu presenters: navigation, badges and actions
            // continue to be owned by the existing activity / OneUI design wrapper.
            var desktopHeight = false
            fun moveToolbars() {
                collapsing.children.filterIsInstance<Toolbar>().toList().forEach { bar ->
                    val height = bar.layoutParams.height
                    bar.menu.findItem(dev.oneuiproject.oneui.design.R.id.menu_item_am_cancel)?.apply {
                        icon = null
                        setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS or android.view.MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                        bar.background = null
                    }
                    if (bar.id == dev.oneuiproject.oneui.design.R.id.toolbarlayout_action_mode_toolbar) {
                        bar.viewTreeObserver.addOnPreDrawListener {
                            val cancel = bar.menu.findItem(dev.oneuiproject.oneui.design.R.id.menu_item_am_cancel)
                            descendants(bar).filterIsInstance<TextView>().filter { it.text == cancel?.title }.forEach { label ->
                                if (label.maxLines != 1) label.setSingleLine(true)
                                val width = kotlin.math.ceil(label.paint.measureText(label.text.toString())).toInt() +
                                    label.compoundPaddingLeft + label.compoundPaddingRight
                                if (label.layoutParams.width != width) {
                                    label.layoutParams = label.layoutParams.apply { this.width = width }
                                }
                            }
                            true
                        }
                    }
                    collapsing.removeView(bar)
                    if (height > 0) bar.minimumHeight = maxOf(bar.minimumHeight, height)
                    floating.addView(bar, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ))
                }
                if (toolbarHeight > 0) collapsing.minimumHeight = toolbarHeight
                val params = floating.layoutParams as CoordinatorLayout.LayoutParams
                // Controls retain the app bar's system inset when floating.
                if (params.topMargin != appBar.paddingTop) {
                    params.topMargin = appBar.paddingTop
                    floating.layoutParams = params
                }
                // A top-inset app bar must retain that inset at the
                // collapsed stop too. Otherwise content reaches the toolbar while
                // SESL still considers it collapsed, before its floating phase.
                val compact = dashboard && hasDesktopCaption(appBar)
                val collapsedHeight = (if (compact) toolbarHeight.toFloat() else collapsedToolbarHeight) + appBar.paddingTop
                // Desktop has a single header row even at the start of the list. Keep SESL's
                // hide-on-scroll phase so the buttons still float above the cards.
                if (desktopHeight && !compact) appBar.seslSetCustomHeightProportion(false, 0f)
                desktopHeight = compact
                // Fixed-height pages need room for the inset as well. Leaving
                // their old height makes SESL treat them as already hidden on entry.
                if ((compact || !appBar.isEnabled) && appBar.layoutParams.height != collapsedHeight.toInt()) {
                    appBar.seslSetCustomHeight(collapsedHeight.toInt())
                }
                if (appBar.seslGetCollapsedHeight() != collapsedHeight) {
                    appBar.seslSetCollapsedHeight(collapsedHeight)
                    appBar.requestLayout()
                }
            }
            moveToolbars()
            val caption = if (Build.VERSION.SDK_INT >= 35)
                DesktopCaption(appBar, floating, toolbarHeight, toolbar.takeIf { dashboard }, ::moveToolbars) else null
            appBar.setTag(R.id.sesl_desktop_caption, caption)
            var boundScroll: View? = null
            var selectionWasVisible = false
            floating.viewTreeObserver.addOnPreDrawListener {
                if (Build.VERSION.SDK_INT >= 35) caption?.syncButtonBlur()
                // The SESL8 wrapper never connects the new floating container to
                // its scrolling page. SESL9 uses this link to clamp the native top
                // fade while the app bar moves offscreen, even before list scrollY changes.
                val scroll = descendants(coordinator).firstOrNull {
                    it.isShown && (it is NestedScrollView || it is RecyclerView)
                }
                if (scroll != null && scroll !== boundScroll) {
                    boundScroll = scroll
                    when (scroll) {
                        is NestedScrollView -> floating.setNestedScrollView(scroll)
                        is RecyclerView -> floating.setRecyclerView(scroll)
                    }
                }
                val selectionVisible = floating.children.filterIsInstance<Toolbar>().any {
                    it.id == dev.oneuiproject.oneui.design.R.id.toolbarlayout_action_mode_toolbar && it.visibility == View.VISIBLE
                }
                if (selectionVisible != selectionWasVisible) {
                    selectionWasVisible = selectionVisible
                    // The SESL8 wrapper leaves its normal toolbar visible beneath
                    // action mode. Native floating layout measures the visible bar.
                    toolbar.visibility = if (selectionVisible) View.INVISIBLE else View.VISIBLE
                    floating.requestLayout()
                    floating.showFloatingItemBackground(selectionVisible, false)
                }
                true
            }
            // Search and selection toolbars are inflated lazily by the older wrapper.
            // Leave their stubs in place, then move each real toolbar after inflation.
            collapsing.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> moveToolbars() }
        }
    }

    private fun descendants(root: ViewGroup): Sequence<View> = sequence {
        for (child in root.children) {
            yield(child)
            if (child is ViewGroup) yieldAll(descendants(child))
        }
    }
}
