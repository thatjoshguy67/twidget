package com.tjg.twidget.ui

import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.IdRes
import androidx.annotation.MenuRes
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.oneui.dividerbuttonlayout.DividerButtonLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingBottomLayout
import dev.oneuiproject.oneui.design.R as DesignR

/** A fixed SESL action pair above a scrolling One UI page. */
internal fun installFloatingButtons(
    root: ViewGroup,
    scroll: NestedScrollView,
    @IdRes barId: Int,
    @MenuRes menuRes: Int,
): FloatingBottomLayout {
    val buttons = DividerButtonLayout(root.context).apply {
        android.view.MenuInflater(context).inflate(menuRes, getMenu())
    }
    val floating = FloatingBottomLayout(root.context).apply {
        id = barId
        enableScrollTransition(false, true)
        addView(buttons, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
        ))
        showFloatingItemBackground(true, false)
        setNestedScrollView(scroll)
    }
    // Keep actions fixed while the native app bar and settings list scroll.
    val overlay = FrameLayout(root.context).apply {
        clipChildren = false
        clipToPadding = false
        addView(floating, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ))
    }
    root.findViewById<CoordinatorLayout>(DesignR.id.toolbarlayout_coordinator_layout)
        .addView(overlay, CoordinatorLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
    floating.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val margin = (floating.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        // A viewport ending above the gesture area already accounts for that inset.
        val viewportMargin = (scroll.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        val clearance = (floating.height + margin - viewportMargin).coerceAtLeast(0)
        if (scroll.paddingBottom != clearance) {
            scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, clearance)
        }
    }
    return floating
}
