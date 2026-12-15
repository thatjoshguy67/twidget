package com.tjg.twidget.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import androidx.core.graphics.ColorUtils
import com.tjg.twidget.R
import kotlin.math.roundToInt

internal fun followerCalloutColor(accent: Int) = ColorUtils.blendARGB(accent, Color.WHITE, .58f)

/** Keep the series hue on small text, where the full-strength icon colour can be too pale. */
internal fun Context.metricLabelColor(accent: Int): Int {
    val surface = getColor(R.color.oneui_card_bg)
    val ink = getColor(R.color.oneui_text_primary)
    for (step in 0..9) {
        val color = ColorUtils.blendARGB(accent, ink, step / 10f)
        if (ColorUtils.calculateContrast(color, surface) >= 4.5) return color
    }
    return ink
}

internal fun Context.seriesGradientEnd(accent: Int) =
    if (accent == getColor(R.color.twidget_blue)) getColor(R.color.chart_blue_end)
    else ColorUtils.blendARGB(accent, Color.WHITE, .23f)

internal fun Context.trendCallout(accent: Int, end: Int = seriesGradientEnd(accent)) =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
        followerCalloutColor(accent), followerCalloutColor(end),
    )).apply { cornerRadius = 32f * resources.displayMetrics.density }

/** A weekly total is a continuous trend. Losses are discrete observations, with a zero baseline. */
internal class FollowerTrendPlot(
    context: Context,
    private val days: List<Day>,
    private val losses: Boolean,
    private val sidePanel: Boolean,
    private val zeroBased: Boolean,
    private val accent: Int,
    private val gradient: (Float, Float) -> Shader,
) {
    data class Day(val label: String, val value: Long?, val estimated: Boolean, val tooltip: String, val amount: String = "")

    private val density = context.resources.displayMetrics.density
    private val background = context.getColor(R.color.oneui_card_bg)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_text_secondary)
        typeface = TwidgetFonts.forApp(context, 500)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, context.resources.displayMetrics)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trendPaint = Paint(paint).apply { strokeWidth = (if (sidePanel) 2.75f else 3.25f) * density }
    private val bubbleBackground = if (sidePanel) context.trendCallout(accent) else null
    private val bubbleText = if (sidePanel) TextPaint(text).apply {
        color = Color.BLACK
        typeface = TwidgetFonts.forApp(context, 700)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
    } else null
    private val path = Path()
    private val dots = DashPathEffect(floatArrayOf(.4f * density, 3.2f * density), 0f)
    private val dash = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    private val lossStart = context.getColor(R.color.chart_loss_start)
    private val muted = text.color
    private val selectedLabel = context.metricLabelColor(accent)
    private val latest = days.indexOfLast { it.value != null }
    private val empty = context.getString(if (losses) R.string.no_daily_losses else R.string.comparison_pending)
    private val low = days.minOfOrNull { it.value ?: Long.MAX_VALUE } ?: 0L
    private val high = days.maxOfOrNull { it.value ?: Long.MIN_VALUE } ?: 0L
    private val markerRadius = (if (sidePanel) 6f else 8f) * density
    val description = if (latest < 0) empty else days.joinToString(". ") { it.tooltip }

    private fun barHalfWidth(width: Int) = minOf(width * .24f / days.size, 11f * density)

    // Leave just enough room for the endpoint marker or bar, even on a wide foldable.
    fun pointX(index: Int, width: Int): Float {
        if (days.size < 2 || index !in days.indices) return width / 2f
        val inset = if (losses) barHalfWidth(width) else minOf(markerRadius, width / 2f)
        return inset + (width - 2 * inset) * index / days.lastIndex
    }

    private fun boundary(index: Int, width: Int) = when (index) {
        0 -> 0f
        days.size -> width.toFloat()
        else -> (pointX(index - 1, width) + pointX(index, width)) / 2
    }

    fun nearestIndex(x: Float, width: Int) =
        days.indices.firstOrNull { x < boundary(it + 1, width) } ?: days.lastIndex

    fun draw(
        canvas: Canvas, width: Int, height: Int, plot: RectF, hits: List<RectF>, active: Int, calloutHeight: Int,
    ) {
        if (latest < 0) {
            val label = TextUtils.ellipsize(empty, text, width.toFloat(), TextUtils.TruncateAt.END).toString()
            canvas.drawText(label, (width - text.measureText(label)) / 2, (height + calloutHeight - text.ascent() - text.descent()) / 2, text)
            return
        }
        val bubbleHeight = bubbleText?.let { it.descent() - it.ascent() + 6f * density } ?: calloutHeight.toFloat()
        plot.set(0f, bubbleHeight / 2f, width.toFloat(), height - text.fontSpacing - 9f * density)
        if (plot.isEmpty) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * .8f
        paint.color = ColorUtils.setAlphaComponent(muted, 64)
        canvas.drawLine(plot.left, plot.top, plot.right, plot.top, paint)
        canvas.drawLine(plot.left, plot.bottom, plot.right, plot.bottom, paint)
        fun x(i: Int) = pointX(i, width)
        val step = if (days.size > 1) x(1) - x(0) else 0f
        val firstY = minOf(bubbleHeight + 14f * density, plot.centerY())
        val lastY = maxOf(plot.bottom - 11f * density, firstY)
        fun level(value: Long): Float {
            if (losses) {
                if (value == 0L) return plot.bottom
                val barHeight = (plot.bottom - firstY) * (value.toFloat() / high.coerceAtLeast(1))
                return plot.bottom - maxOf(4f * density, barHeight)
            }
            val fraction = if (zeroBased) {
                val top = maxOf(high, 0L).toDouble()
                if (low == 0L && high == 0L) 1f else ((top - value) / (top - minOf(low, 0L))).toFloat()
            } else MetricChartScale.followerFraction(value, low, high)
            return firstY + fraction * (lastY - firstY)
        }
        fun y(i: Int) = level(days[i].value ?: 0L)
        val baseline = if (zeroBased && low <= 0L) level(0L) else plot.bottom
        if (baseline != plot.bottom) {
            paint.color = ColorUtils.setAlphaComponent(muted, 140)
            canvas.drawLine(plot.left, baseline, plot.right, baseline, paint)
        }
        days.indices.forEach { i ->
            val leftEdge = boundary(i, width)
            val rightEdge = boundary(i + 1, width)
            if (days[i].value == null) {
                hits[i].setEmpty()
                val saved = canvas.save()
                canvas.clipRect(leftEdge, plot.top, rightEdge, plot.bottom)
                paint.strokeWidth = 1.5f * density
                paint.color = ColorUtils.setAlphaComponent(muted, 38)
                var left = -plot.height()
                while (left < rightEdge) {
                    canvas.drawLine(left, plot.bottom, left + plot.height(), plot.top, paint)
                    left += 4.5f * density
                }
                canvas.restoreToCount(saved)
            } else {
                hits[i].set(leftEdge, 0f, rightEdge, height.toFloat())
            }
        }

        // Thin the dates evenly at large text sizes, keeping the month and the latest date.
        val selected = if (active in days.indices) active else latest
        val labels = days.map { TextUtils.ellipsize(it.label, text, plot.width(), TextUtils.TruncateAt.END).toString() }
        val widths = labels.map(text::measureText)
        val lefts = widths.mapIndexed { i, w -> (x(i) - w / 2).coerceIn(0f, (width - w).coerceAtLeast(0f)) }
        val indices = if (sidePanel && active in days.indices) listOf(active)
        else if (sidePanel && (labels.first() == labels.last() ||
                lefts.first() + widths.first() + 8f * density > lefts.last())) listOf(days.lastIndex)
        else if (sidePanel) listOf(0, days.lastIndex)
        else (1..days.size).firstNotNullOfOrNull { stride ->
            val candidates = days.indices.filter { it % stride == 0 || it == days.lastIndex }
            candidates.takeIf { ticks -> ticks.zipWithNext().all { (i, j) ->
                lefts[i] + widths[i] + 6f * density <= lefts[j]
            } }
        } ?: listOf(days.lastIndex)
        for (index in indices) {
            text.color = if (index == selected) selectedLabel else muted
            canvas.drawText(labels[index], lefts[index], height - text.descent(), text)
        }
        text.color = muted
        if (losses) {
            val half = barHalfWidth(width)
            trendPaint.style = Paint.Style.FILL
            days.forEachIndexed { i, day ->
                val value = day.value ?: return@forEachIndexed
                val top = if (value == 0L) plot.bottom - 1.5f * density else y(i)
                val radius = minOf(half, (plot.bottom - top) / 2)
                trendPaint.shader = LinearGradient(0f, top, 0f, plot.bottom, lossStart, accent, Shader.TileMode.CLAMP)
                trendPaint.alpha = if (i == selected) 255 else 195
                canvas.drawRoundRect(x(i) - half, top, x(i) + half, plot.bottom, radius, radius, trendPaint)
            }
        } else {
            // Horizontal tangents at extrema keep the curve inside the two daily observations.
            fun tangent(i: Int): Float {
                if (days.getOrNull(i - 1)?.value == null || days.getOrNull(i + 1)?.value == null) return 0f
                val before = y(i) - y(i - 1)
                val after = y(i + 1) - y(i)
                return if (before * after <= 0f) 0f else 2 * before * after / (before + after)
            }
            fun curveTo(i: Int) {
                path.cubicTo(x(i - 1) + step / 3, y(i - 1) + tangent(i - 1) / 3,
                    x(i) - step / 3, y(i) - tangent(i) / 3, x(i), y(i))
            }

            // Close each continuous run at the baseline so gaps stay clear and joins have no seams.
            path.rewind()
            for (i in 1..days.lastIndex) {
                if (days[i - 1].value == null || days[i].value == null) continue
                if (days.getOrNull(i - 2)?.value == null) {
                    path.moveTo(x(i - 1), baseline)
                    path.lineTo(x(i - 1), y(i - 1))
                }
                curveTo(i)
                if (days.getOrNull(i + 1)?.value == null) {
                    path.lineTo(x(i), baseline)
                    path.close()
                }
            }
            trendPaint.style = Paint.Style.FILL
            // Mirror the fade at zero when daily changes include losses.
            val depth = maxOf(baseline - level(high), level(low) - baseline, 1f)
            trendPaint.shader = LinearGradient(0f, baseline - depth, 0f, baseline,
                ColorUtils.setAlphaComponent(accent, 84), ColorUtils.setAlphaComponent(accent, 5),
                if (zeroBased && low < 0L) Shader.TileMode.MIRROR else Shader.TileMode.CLAMP)
            canvas.drawPath(path, trendPaint)

            // Use the visible stroke bounds so the two blues survive even on a flat week.
            val halfStroke = trendPaint.strokeWidth / 2
            trendPaint.shader = gradient(level(high) - halfStroke, level(low) + halfStroke)
            trendPaint.style = Paint.Style.STROKE
            for (i in 1..days.lastIndex) {
                if (days[i - 1].value == null || days[i].value == null) continue
                trendPaint.pathEffect = if (days[i - 1].estimated || days[i].estimated) dash else null
                path.rewind()
                path.moveTo(x(i - 1), y(i - 1))
                curveTo(i)
                canvas.drawPath(path, trendPaint)
            }
            trendPaint.pathEffect = null
            trendPaint.style = Paint.Style.FILL
            days.indices.forEach { i ->
                if (i != selected && days[i].value != null &&
                    days.getOrNull(i - 1)?.value == null && days.getOrNull(i + 1)?.value == null) {
                    canvas.drawCircle(x(i), y(i), 3f * density, trendPaint)
                }
            }
        }
        val cx = x(selected)
        if (active in days.indices && bubbleText != null && bubbleBackground != null) {
            val padding = minOf(9f * density, width / 4f)
            val label = TextUtils.ellipsize(days[selected].amount, bubbleText, width - 2 * padding, TextUtils.TruncateAt.END).toString()
            val size = bubbleText.measureText(label) + 2 * padding
            val left = (cx - size / 2).coerceIn(0f, (width - size).coerceAtLeast(0f))
            bubbleBackground.setBounds(left.roundToInt(), 0, (left + size).roundToInt(), bubbleHeight.roundToInt())
            bubbleBackground.draw(canvas)
            canvas.drawText(label, left + padding, (bubbleHeight - bubbleText.ascent() - bubbleText.descent()) / 2, bubbleText)
        }
        if (days[selected].value == null) return
        val cy = y(selected)
        val end = cy - (if (losses) 2f else 7f) * density
        paint.color = muted
        paint.strokeWidth = 1.6f * density
        paint.pathEffect = dots
        if ((!sidePanel || active >= 0) && end > bubbleHeight + 2f * density)
            canvas.drawLine(cx, bubbleHeight + 2f * density, cx, end, paint)
        paint.pathEffect = null
        if (!losses) {
            paint.style = Paint.Style.FILL
            paint.color = followerCalloutColor(accent)
            canvas.drawCircle(cx, cy, markerRadius, paint)
            paint.color = if (days[selected].estimated) background else accent
            canvas.drawCircle(cx, cy, markerRadius * .5625f, paint)
        }
    }
}
