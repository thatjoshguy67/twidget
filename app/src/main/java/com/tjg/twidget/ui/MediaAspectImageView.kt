package com.tjg.twidget.ui

import android.content.Context
import kotlin.math.roundToInt

/** Reserve the media's space while loading, then prefer the decoded dimensions. */
class MediaAspectImageView(context: Context, private val pendingRatio: Float = 0f) : BoundedMediaImageView(context) {
    var maximumMediaHeightPx: Int = Int.MAX_VALUE
        set(value) { field = value; requestLayout() }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val image = drawable
        val ratio = if (image != null && image.intrinsicWidth > 0 && image.intrinsicHeight > 0) {
            image.intrinsicWidth.toFloat() / image.intrinsicHeight
        } else pendingRatio
        if (ratio <= 0f) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        when {
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
                MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY -> {
                val height = MeasureSpec.getSize(heightMeasureSpec)
                setMeasuredDimension(resolveSize((height * ratio).roundToInt(), widthMeasureSpec), height)
            }
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
                MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY -> {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val naturalHeight = (width / ratio).roundToInt()
                val height = resolveSize(minOf(naturalHeight, maximumMediaHeightPx), heightMeasureSpec)
                if (maximumMediaHeightPx != Int.MAX_VALUE) {
                    scaleType = if (height < naturalHeight) ScaleType.CENTER_CROP else ScaleType.FIT_CENTER
                }
                setMeasuredDimension(width, height)
            }
            else -> super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}
