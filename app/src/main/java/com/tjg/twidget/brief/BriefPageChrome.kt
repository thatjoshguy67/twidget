package com.tjg.twidget.brief

import android.view.View
import android.content.res.ColorStateList
import android.graphics.Color
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout
import com.tjg.twidget.R

/** Native floating controls sit directly above the animated page background. */
internal object BriefPageChrome {
    private fun fadeUnderToolbar(scroll: NestedScrollView) {
        // Transparent SESL edges fade the scrolling content itself, leaving the live mesh visible.
        scroll.seslSetFadingEdgeEnabled(true)
        scroll.seslSetFadingEdgeColor(Color.TRANSPARENT)
        scroll.seslHideBottomFadingEdge(true)
    }

    fun compact(root: View, onBack: () -> Unit) {
        root.findViewById<Toolbar>(R.id.brief_back).apply {
            title = null
            setNavigationIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_back)
            setNavigationContentDescription(R.string.back)
            setNavigationOnClickListener { onBack() }
        }
        listOf<View>(root.findViewById(R.id.brief_app_bar), root.findViewById(R.id.brief_collapsing_toolbar),
            root.findViewById(R.id.brief_back)).forEach {
            it.setBackgroundColor(Color.TRANSPARENT)
            it.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }
        val appBar = root.findViewById<AppBarLayout>(R.id.brief_app_bar)
        // The same native fixed-height configuration used by ToolbarLayout(expandable=false).
        appBar.isEnabled = false
        appBar.seslSetCustomHeight(root.resources.getDimensionPixelSize(androidx.appcompat.R.dimen.sesl_action_bar_height_with_padding) + appBar.paddingTop)
        fadeUnderToolbar(root.findViewById(R.id.brief_scroll))
        fadeUnderToolbar(root.findViewById(R.id.brief_provider_required))
    }

    fun navigationInset(scroll: NestedScrollView, bottom: Int) {
        scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, bottom)
        scroll.clipToPadding = false
    }

    fun review(root: View, title: Int, onBack: () -> Unit): Toolbar {
        val toolbar = root.findViewById<Toolbar>(R.id.review_toolbar).apply {
            setTitle(title)
            setNavigationIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_back)
            setNavigationContentDescription(R.string.back)
            setNavigationOnClickListener { onBack() }
        }
        root.findViewById<CollapsingToolbarLayout>(R.id.review_collapsing_toolbar).title = root.context.getString(title)
        val appBar = root.findViewById<AppBarLayout>(R.id.review_app_bar)
        // SESL applies a surface tint as the app bar collapses unless it is cleared too.
        listOf<View>(appBar, toolbar, root.findViewById(R.id.review_collapsing_toolbar)).forEach {
            it.setBackgroundColor(Color.TRANSPARENT)
            it.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }
        val scroll = root.findViewById<NestedScrollView>(R.id.review_scroll)
        (toolbar.parent as? FloatingToolbarLayout)?.setNestedScrollView(scroll)
        fadeUnderToolbar(scroll)
        return toolbar
    }
}
