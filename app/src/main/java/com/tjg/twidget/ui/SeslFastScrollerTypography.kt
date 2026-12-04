package com.tjg.twidget.ui

import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.ceil

/** SESL creates its two overlay labels directly and exposes no typography setter. */
internal object SeslFastScrollerTypography {
    private val scrollerField = RecyclerView::class.java.getDeclaredField("mFastScroller").apply { isAccessible = true }
    private val labelFields = mutableMapOf<Class<*>, List<java.lang.reflect.Field>>()
    private val previewFields = mutableMapOf<Class<*>, java.lang.reflect.Field>()
    private val updateLayoutMethods = mutableMapOf<Class<*>, java.lang.reflect.Method?>()
    private val naturalWidths = java.util.IdentityHashMap<Any, Pair<Int, Int>>()

    fun setPreviewRank(list: RecyclerView, rank: Int) {
        val scroller = scrollerField.get(list) ?: return
        val text = rank.toString()
        val labels = labels(scroller)
        labels.forEach { label ->
            label.ellipsize = null
            label.maxWidth = Int.MAX_VALUE
            if (label.text.toString() != text) label.text = text
        }
        val label = labels.firstOrNull() ?: return
        val bubble = preview(scroller)
        if (label.width <= 0 || bubble.width <= 0) return
        val natural = naturalWidths.getOrPut(scroller) { label.width to bubble.width }
        val needed = ceil(label.paint.measureText(text)).toInt() +
            label.compoundPaddingLeft + label.compoundPaddingRight
        val chrome = (natural.second - natural.first).coerceAtLeast(bubble.paddingLeft + bubble.paddingRight)
        val labelWidth = maxOf(natural.first, needed)
        val bubbleWidth = maxOf(natural.second, needed + chrome)
        labels.forEach { it.minimumWidth = labelWidth }
        relayout(scroller)
        val keepRight = list.layoutDirection != View.LAYOUT_DIRECTION_RTL
        labels.forEach { resize(it, labelWidth, keepRight) }
        resize(bubble, bubbleWidth, keepRight)
    }

    fun applyTo(list: RecyclerView) {
        val scroller = scrollerField.get(list) ?: return
        val face = TwidgetFonts.forApp(list.context, 400)
        labels(scroller).forEach { label ->
            label.typeface = face
            label.ellipsize = null
            label.maxWidth = Int.MAX_VALUE
        }
        val preview = preview(scroller)
        SeslSurfaceHighlight.mark(preview, 26f * list.resources.displayMetrics.density)
        SeslSurfaceHighlight.applyTo(preview)
    }

    private fun resize(view: View, targetWidth: Int, keepRight: Boolean) {
        if (targetWidth <= 0 || view.width <= 0 || view.width == targetWidth) return
        if (keepRight) view.setLeft(view.right - targetWidth) else view.setRight(view.left + targetWidth)
    }

    private fun relayout(scroller: Any): Boolean {
        val method = updateLayoutMethods.getOrPut(scroller.javaClass) {
            scroller.javaClass.declaredMethods.firstOrNull { it.name == "updateLayout" && it.parameterCount == 0 }
                ?.apply { isAccessible = true }
        } ?: return false
        return runCatching { method.invoke(scroller); true }.getOrDefault(false)
    }

    private fun labels(scroller: Any): List<TextView> =
        labelFields.getOrPut(scroller.javaClass) {
            listOf("mPrimaryText", "mSecondaryText").map {
                scroller.javaClass.getDeclaredField(it).apply { isAccessible = true }
            }
        }.map { it.get(scroller) as TextView }

    private fun preview(scroller: Any): View =
        previewFields.getOrPut(scroller.javaClass) {
            scroller.javaClass.getDeclaredField("mPreviewImage").apply { isAccessible = true }
        }.get(scroller) as View
}
