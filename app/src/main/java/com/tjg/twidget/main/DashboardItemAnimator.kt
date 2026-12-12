package com.tjg.twidget.main

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.tjg.twidget.R
import kotlin.math.roundToInt

/** A single unscaled copy of the outgoing content, never the controls or the shadow. */
internal class DashboardResizeFrame(private val outgoing: Bitmap?) {
    private val paint = Paint()
    var anchorRight = false
    var incomingAlpha = 1f
    var outgoingAlpha = 1f

    fun draw(canvas: Canvas, child: View, width: Int, height: Int, drawLive: () -> Unit) {
        child.background?.let { background ->
            val previous = background.copyBounds()
            background.setBounds(0, 0, width, height)
            background.draw(canvas)
            background.bounds = previous
        }
        if (outgoing != null && outgoingAlpha > 0f) {
            paint.alpha = (255 * outgoingAlpha).roundToInt()
            val x = if (anchorRight) width - outgoing.width else 0
            canvas.drawBitmap(outgoing, x.toFloat(), 0f, paint)
        }
        if (incomingAlpha > 0f) {
            val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(),
                (255 * incomingAlpha).roundToInt())
            if (anchorRight) canvas.translate((width - child.width).toFloat(), 0f)
            drawLive()
            canvas.restoreToCount(layer)
        }
    }
}

internal class DashboardItemAnimator(private val targetSpan: (String) -> Int?) : DefaultItemAnimator() {
    private class ResizeInfo(val outgoing: Bitmap) : ItemHolderInfo()
    private val edgeCurve = AccelerateDecelerateInterpolator()
    private val sizes = mutableMapOf<RecyclerView.ViewHolder, ValueAnimator>()
    init {
        supportsChangeAnimations = false
        moveDuration = 300L
        addDuration = 140L
        removeDuration = 120L
    }

    override fun recordPreLayoutInformation(state: RecyclerView.State, holder: RecyclerView.ViewHolder,
        changeFlags: Int, payloads: MutableList<Any>): ItemHolderInfo {
        val view = holder.itemView as? ViewGroup
        val span = (view?.tag as? String)?.let(targetSpan)
        if (view != null && span != null && span != view.getTag(R.id.dashboard_card_span) &&
            view.width > 0 && view.height > 0 && ValueAnimator.areAnimatorsEnabled()) {
            val content = (0 until view.childCount).map(view::getChildAt)
                .firstOrNull { it.getTag(R.id.dashboard_card_content) == true }
            if (content != null) {
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val active = view.getTag(R.id.dashboard_resize_animating) as? DashboardResizeFrame
                if (active == null) content.draw(canvas)
                else active.draw(canvas, content, view.width, view.height) { content.draw(canvas) }
                return ResizeInfo(bitmap).apply {
                    setFrom(holder)
                    left = view.x.roundToInt()
                    top = view.y.roundToInt()
                    right = left + view.width
                    bottom = top + view.height
                }
            }
        }
        return super.recordPreLayoutInformation(state, holder, changeFlags, payloads)
    }

    override fun animatePersistence(holder: RecyclerView.ViewHolder, before: ItemHolderInfo, after: ItemHolderInfo): Boolean =
        if (differentSize(before, after)) animateSize(holder, before, after) else super.animatePersistence(holder, before, after)
    override fun animateChange(old: RecyclerView.ViewHolder, fresh: RecyclerView.ViewHolder,
        before: ItemHolderInfo, after: ItemHolderInfo): Boolean =
        if (old === fresh && differentSize(before, after)) animateSize(fresh, before, after)
        else super.animateChange(old, fresh, before, after)
    private fun differentSize(a: ItemHolderInfo, b: ItemHolderInfo) =
        a is ResizeInfo || a.right - a.left != b.right - b.left || a.bottom - a.top != b.bottom - b.top

    private fun animateSize(holder: RecyclerView.ViewHolder, before: ItemHolderInfo, after: ItemHolderInfo): Boolean {
        endAnimation(holder)
        val view = holder.itemView
        val endWidth = after.right - after.left
        val endHeight = after.bottom - after.top
        val outgoing = (before as? ResizeInfo)?.outgoing
        val content = DashboardResizeFrame(outgoing)
        content.anchorRight = kotlin.math.abs(before.right - after.right) < kotlin.math.abs(before.left - after.left)
        view.setTag(R.id.dashboard_resize_animating, content)
        val expanding = endWidth >= before.right - before.left
        fun frame(time: Float) {
            // On shrink, retire the wide lines before moving the edge. On expansion,
            // let the adjacent tile clear the slot before revealing the wide lines.
            val fraction = if (outgoing == null) edgeCurve.getInterpolation(time) else {
                val revealStart = if (expanding) .76f else .43f
                content.outgoingAlpha = if (expanding) ((.86f - time) / .32f).coerceIn(0f, 1f)
                    else (1f - time / .22f).coerceIn(0f, 1f)
                content.incomingAlpha = ((time - revealStart) / (1f - revealStart)).coerceIn(0f, 1f)
                val start = if (expanding) .12f else .22f
                edgeCurve.getInterpolation(((time - start) / (.76f - start)).coerceIn(0f, 1f))
            }
            val width = ((before.right - before.left) + (endWidth - before.right + before.left) * fraction).roundToInt()
            val height = ((before.bottom - before.top) + (endHeight - before.bottom + before.top) * fraction).roundToInt()
            // Children retain the target measurement. No text fitting or
            // comparison-layout breakpoint is evaluated on animation frames.
            view.layout(view.left, view.top, view.left + width, view.top + height)
            view.translationX = (before.left - after.left) * (1f - fraction)
            view.translationY = (before.top - after.top) * (1f - fraction)
            view.invalidate()
        }
        frame(0f)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = moveDuration
            interpolator = LinearInterpolator()
            addUpdateListener { frame(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) frame(1f)
                    view.setTag(R.id.dashboard_resize_animating, null)
                    view.translationX = 0f
                    view.translationY = 0f
                    sizes.remove(holder)
                    dispatchAnimationFinished(holder)
                    view.requestLayout()
                    if (!isRunning) dispatchAnimationsFinished()
                }
            })
        }
        sizes[holder] = animator
        animator.start()
        return true
    }
    override fun endAnimation(item: RecyclerView.ViewHolder) {
        sizes[item]?.cancel()
        super.endAnimation(item)
    }
    override fun endAnimations() {
        sizes.values.toList().forEach { it.end() }
        super.endAnimations()
    }
    override fun isRunning() = sizes.isNotEmpty() || super.isRunning()
}
