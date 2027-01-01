package com.tjg.twidget.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.appcompat.widget.Toolbar
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.drawerlayout.widget.DrawerLayout
import androidx.reflect.content.res.SeslConfigurationReflector
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout
import com.google.android.material.oneui.responsivepane.model.PaneState
import dev.oneuiproject.oneui.design.R as OneUiDesignR

/** Use the activity's display and configuration. A connected monitor does not make
 * the phone, cover screen or unfolded display a desktop. */
internal object DesktopWindowPolicy {
    // Samsung Display.FLAG_EXTERNAL_DEX_HOSTING. Generic presentation displays don't qualify.
    private const val EXTERNAL_DEX_HOSTING = 0x20000

    // Use the pinned SESL configuration accessors for Samsung's per-window DeX and pop-over state.
    @SuppressLint("RestrictedApi")
    fun isDexDisplay(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < 35 || !Build.MANUFACTURER.equals("samsung", ignoreCase = true)) return false
        val display = activity.display ?: return false
        val config = activity.resources.configuration
        return isDexDisplay(display.displayId, display.flags, SeslConfigurationReflector.isDexEnabled(config))
    }

    fun isDexDisplay(displayId: Int, flags: Int, dexEnabled: Boolean): Boolean =
        dexEnabled || (displayId > Display.DEFAULT_DISPLAY && flags and EXTERNAL_DEX_HOSTING != 0)

    fun isDesktop(activity: Activity): Boolean = isDexDisplay(activity) && activity.isInMultiWindowMode

    @SuppressLint("RestrictedApi")
    fun isPopOver(activity: Activity): Boolean =
        SeslConfigurationReflector.getField_semIsPopOver(activity.resources.configuration) as? Boolean
            ?: activity.intent.getBooleanExtra(FoldablePopOverActivity.EXTRA_POPOVER, false)

    fun matches(activity: Activity): Boolean = isDesktop(activity) && !isPopOver(activity)

    fun matches(displayId: Int, flags: Int, dexEnabled: Boolean, multiWindow: Boolean, popOver: Boolean): Boolean =
        multiWindow && !popOver && isDexDisplay(displayId, flags, dexEnabled)
}

/** A horizontal interval in physical window coordinates, with an exclusive right edge. */
internal data class CaptionSpan(val left: Int, val right: Int) {
    val width get() = right - left

    fun availableSpace(controls: List<CaptionSpan>, minimumWidth: Int): CaptionSpan? {
        if (controls.isEmpty()) return null
        var start = left
        var best: CaptionSpan? = null
        fun consider(end: Int) {
            if (end - start >= minimumWidth && end - start > (best?.width ?: 0)) {
                best = CaptionSpan(start, end)
            }
        }
        for (control in controls.sortedBy { it.left }) {
            consider(minOf(control.left, right))
            start = maxOf(start, control.right)
        }
        consider(right)
        return best
    }
}

/** Share the free part of a desktop caption with SESL's normal, search and selection toolbars. */
@RequiresApi(35)
internal class DesktopCaption(
    private val appBar: AppBarLayout,
    private val floating: FloatingToolbarLayout,
    private val toolbarHeight: Int,
    private val dashboardToolbar: Toolbar?,
    private val syncToolbar: () -> Unit,
) {
    private val location = IntArray(2)
    private var safeTop = 0
    private var windowWidth = 0
    private var controls = emptyList<CaptionSpan>()
    private var toolbarSpan: CaptionSpan? = null
    val active get() = controls.isNotEmpty()
    private var buttonsFloating = false
    private var drawerInCaption = false
    // Reserve 60dp for navigation, 104dp for actions and 60dp for dragging.
    // Other screens can have search or selection controls that need more space.
    private val minimumWidth = ((if (dashboardToolbar != null) 224 else 320) *
        floating.resources.displayMetrics.density).toInt()
    private var titleHidden = false

    init {
        // The centred dashboard and the responsive rail can move independently of the window.
        floating.viewTreeObserver.addOnGlobalLayoutListener {
            if (controls.isNotEmpty()) updateLayout()
        }
    }

    fun applyInsets(top: Int, insets: WindowInsetsCompat?) {
        val wasActive = active
        safeTop = top
        windowWidth = insets?.toWindowInsets()?.frame?.width ?: 0
        val caption = WindowInsetsCompat.Type.captionBar()
        val otherBars = (WindowInsetsCompat.Type.systemBars() and caption.inv()) or WindowInsetsCompat.Type.displayCutout()
        controls = if (insets != null && insets.isVisible(caption) && top > 0 && insets.getInsets(caption).top == top &&
            insets.getInsets(otherBars).top == 0) {
            insets.getBoundingRects(caption)
                .filter { !it.isEmpty && it.top < top && it.bottom > 0 }
                .map { CaptionSpan(it.left, it.right) }
        } else emptyList()
        if (wasActive != active) floating.requestLayout()
        if (active || wasActive) updateLayout(wasActive != active)
        else appBar.setPadding(appBar.paddingLeft, top, appBar.paddingRight, appBar.paddingBottom)
    }

    // Gallery synchronises Samsung's APPEARANCE_CAPTION_BAR_BUTTONS_BACKGROUND_BLUR
    // with the SESL action capsule. Leave every other appearance bit alone.
    @SuppressLint("WrongConstant") // Samsung extension, absent from the public SDK's appearance mask.
    fun syncButtonBlur() {
        if (!active && !buttonsFloating) return
        val show = active && floating.isShown && floating.isShowingFloatingItemBackground()
        if (show == buttonsFloating || !Build.MANUFACTURER.equals("samsung", ignoreCase = true)) return
        val controller = floating.windowInsetsController ?: return
        val blur = 0x00800000
        controller.setSystemBarsAppearance(if (show) blur else 0, blur)
        buttonsFloating = show
    }

    fun drawerInset(panel: View, gap: Int): Int {
        if (!active && !drawerInCaption) return safeTop
        val rtl = panel.layoutDirection == View.LAYOUT_DIRECTION_RTL
        // Like Notes, the compact overlay covers the dashboard toolbar. Limit it to
        // the uninterrupted space at the start edge, leaving DeX controls exposed.
        if (panel.parent is DrawerLayout) {
            val normal = panel.resources.getDimensionPixelSize(
                com.google.android.material.R.dimen.sesl_responsive_pane_navigation_drawer_width)
            val available = if (rtl) windowWidth - (controls.maxOfOrNull { it.right } ?: 0)
                else controls.minOfOrNull { it.left } ?: windowWidth
            // Below the toolbar's minimum we already stack the two rows. Keep
            // the full-width drawer there and when leaving desktop mode.
            val target = if (active && available >= minimumWidth) minOf(normal, available - gap) else normal
            if (panel.layoutParams.width != target) {
                panel.layoutParams = panel.layoutParams.apply { width = target }
            }
        }
        val pane = panel.parent as? ResponsivePaneLayout
        val width = gap + (pane?.getPaneConfig(PaneState.OPENED)?.width ?: panel.layoutParams.width)
        val start = if (rtl) windowWidth - width else 0
        val fits = active && width in (gap + 1)..windowWidth &&
            controls.none { it.left < start + width && it.right > start }
        if (fits == drawerInCaption) return if (fits) 0 else safeTop
        drawerInCaption = fits
        for (id in listOf(OneUiDesignR.id.navRailDrawerButton, OneUiDesignR.id.oui_des_drawer_header_button)) {
            val button = panel.findViewById<View>(id) ?: continue
            button.post {
                button.systemGestureExclusionRects = if (fits) listOf(Rect(0, 0, button.width, button.height)) else emptyList()
            }
        }
        return if (fits) 0 else safeTop
    }

    /** The system watches this strip for window drags even when cards scroll beneath it. */
    fun isDragArea(windowX: Int, windowY: Int): Boolean {
        val span = toolbarSpan ?: return false
        if (windowY !in 0 until safeTop || windowX !in span.left until span.right) return false
        floating.getLocationInWindow(location)
        return floating.systemGestureExclusionRects.none {
            it.contains(windowX - location[0], windowY - location[1])
        }
    }

    private fun updateLayout(modeChanged: Boolean = false) {
        // SESL computes the collapsed stop on the first measure. Use the declared toolbar
        // height until laid out, then refine the horizontal fit inside the actual pane.
        val height = if (floating.isLaidOut) floating.height else toolbarHeight
        val space = if (controls.isNotEmpty() && height in 1..safeTop) {
            floating.getLocationInWindow(location)
            val width = if (floating.isLaidOut) floating.width else windowWidth
            CaptionSpan(location[0], location[0] + width).availableSpace(controls, minimumWidth)
        } else null
        toolbarSpan = space
        updateDashboardTitle()
        val left = if (space == null || !floating.isLaidOut) 0 else space.left - location[0]
        val right = if (space == null || !floating.isLaidOut) 0 else location[0] + floating.width - space.right
        val top = if (space == null) safeTop else safeTop - height
        if (left != floating.paddingLeft || right != floating.paddingRight) {
            floating.setPadding(left, floating.paddingTop, right, floating.paddingBottom)
        }
        if (modeChanged || appBar.paddingTop != top) {
            appBar.setPadding(appBar.paddingLeft, top, appBar.paddingRight, appBar.paddingBottom)
            syncToolbar()
        }
        // Only actual buttons should intercept a drag. Leave blank space and the title draggable.
        val actions = mutableListOf<Rect>()
        if (space != null) collectActions(floating, actions)
        if (floating.systemGestureExclusionRects != actions) floating.systemGestureExclusionRects = actions
    }

    @SuppressLint("VisibleForTests") // SESL exposes the actual title and subtitle TextViews.
    private fun updateDashboardTitle() {
        val toolbar = dashboardToolbar ?: return
        fun clipped(label: TextView?): Boolean {
            if (label == null || label.parent !== toolbar || label.text.isNullOrEmpty()) return false
            val layout = label.layout ?: return false
            return label.width == 0 || (0 until layout.lineCount).any { layout.getEllipsisCount(it) > 0 }
        }
        val title = toolbar.titleTextView
        val subtitle = toolbar.subtitleTextView
        val hide = active && (clipped(title) || clipped(subtitle))
        if (!hide && !titleHidden) return
        // INVISIBLE keeps both labels measured so widening the window or switching
        // to a shorter account name can bring them back without a second layout.
        val visibility = if (hide) View.INVISIBLE else View.VISIBLE
        title?.visibility = visibility
        subtitle?.visibility = visibility
        titleHidden = hide
    }

    private fun collectActions(parent: ViewGroup, result: MutableList<Rect>) {
        for (child in parent.children) {
            if (child.visibility != View.VISIBLE) continue
            if (child.isClickable || child.isLongClickable) {
                val bounds = Rect(0, 0, child.width, child.height)
                floating.offsetDescendantRectToMyCoords(child, bounds)
                if (!bounds.isEmpty) result.add(bounds)
            } else if (child is ViewGroup) collectActions(child, result)
        }
    }
}
