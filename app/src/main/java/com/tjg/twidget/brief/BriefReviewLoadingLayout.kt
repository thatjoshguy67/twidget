package com.tjg.twidget.brief

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.AppBarLayout
import com.tjg.twidget.R

/** A fixed sibling of the scrolling page. Reuse the tweet so its media stays loaded. */
internal class BriefReviewLoadingLayout(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val appBar by lazy { rootView.findViewById<AppBarLayout>(R.id.review_app_bar) }
    private val refresh by lazy { rootView.findViewById<SwipeRefreshLayout>(R.id.review_refresh) }
    private val scroll by lazy { rootView.findViewById<NestedScrollView>(R.id.review_scroll) }
    private val content by lazy { rootView.findViewById<View>(R.id.review_content) }
    private val behavior get() = (appBar.layoutParams as CoordinatorLayout.LayoutParams).behavior as? AppBarLayout.Behavior
    private val preventDrag = object : AppBarLayout.Behavior.DragCallback() {
        override fun canDrag(appBarLayout: AppBarLayout) = false
    }

    fun show(busy: Boolean, progress: View?) {
        if (busy != (visibility == VISIBLE)) {
            refresh.isEnabled = !busy
            refresh.visibility = if (busy) GONE else VISIBLE
            visibility = if (busy) VISIBLE else GONE
            if (busy) {
                scroll.scrollTo(0, 0)
                scroll.removeView(content)
                addView(content)
                appBar.setExpanded(false, false)
            } else {
                behavior?.setDragCallback(null)
                removeAllViews()
                content.scaleX = 1f
                content.scaleY = 1f
                scroll.addView(content)
            }
        }
        if (childCount > 1) removeViewAt(1)
        if (progress != null) addView(progress, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Measure the whole card even in a short popover, then fit it above the animation.
        content.measure(MeasureSpec.makeMeasureSpec(content.measuredWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        behavior?.setDragCallback(preventDrag)
        val start = appBar.seslGetCollapsedHeight().toInt()
        val available = (height - start - scroll.paddingBottom).coerceAtLeast(0)
        val progress = getChildAt(1)
        val progressTop = if (progress == null) available else {
            // Anchor the animation independently of tweet length, media and previous scroll.
            val offset = (available * 0.72f).toInt() - progress.height / 2
            offset.coerceIn(0, (available - progress.height - BriefReviewViews.dp(context, 16)).coerceAtLeast(0))
        }
        content.offsetTopAndBottom(start - content.top)
        content.pivotX = content.width / 2f
        content.pivotY = 0f
        val scale = (progressTop.toFloat() / content.height.coerceAtLeast(1)).coerceAtMost(1f)
        content.scaleX = scale
        content.scaleY = scale
        progress?.offsetTopAndBottom(start + progressTop - progress.top)
    }
}
