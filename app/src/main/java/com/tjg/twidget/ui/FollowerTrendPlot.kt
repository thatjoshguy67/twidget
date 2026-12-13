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
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import androidx.core.graphics.ColorUtils
import com.tjg.twidget.R

internal fun followerCalloutColor(accent: Int) = ColorUtils.blendARGB(accent, Color.WHITE, .58f)

/** A weekly total is a continuous trend. Losses are discrete observations, with a zero baseline. */
internal class FollowerTrendPlot(
    context: Context,
    private val days: List<Day>,
    private val losses: Boolean,
    private val sidePanel: Boolean,
    private val zeroBased: Boolean,
    private val gradient: (Float, Float) -> Shader,
) {
    data class Day(val label: String, val value: Long?, val estimated: Boolean, val tooltip: String, val amount: String = "")

    private val density = context.resources.displayMetrics.density
    private val accent = context.getColor(if (losses) R.color.metric_red else R.color.twidget_blue)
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
    private val latest = days.indexOfLast { it.value != null }
    private val empty = context.getString(if (losses) R.string.no_daily_losses else R.string.comparison_pending)
    private val low = days.minOfOrNull { it.value ?: Long.MAX_VALUE } ?: 0L
    private val high = days.maxOfOrNull { it.value ?: Long.MIN_VALUE } ?: 0L
    val description = if (latest < 0) empty else days.joinToString(". ") { it.tooltip }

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
        val step = plot.width() / days.size
        fun x(i: Int) = step * (i + .5f)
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
            if (days[i].value == null) {
                hits[i].setEmpty()
                val saved = canvas.save()
                canvas.clipRect(i * step, plot.top, (i + 1) * step, plot.bottom)
                paint.strokeWidth = 1.5f * density
                paint.color = ColorUtils.setAlphaComponent(muted, 38)
                var left = -plot.height()
                while (left < (i + 1) * step) {
                    canvas.drawLine(left, plot.bottom, left + plot.height(), plot.top, paint)
                    left += 4.5f * density
                }
                canvas.restoreToCount(saved)
            } else {
                hits[i].set(i * step, 0f, if (i == days.lastIndex) width.toFloat() else (i + 1) * step, height.toFloat())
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
            text.color = if (index == selected) accent else muted
            canvas.drawText(labels[index], lefts[index], height - text.descent(), text)
        }
        text.color = muted
        if (losses) {
            val half = minOf(step * .24f, 11f * density)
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
        val radius = if (sidePanel) 6f * density else 8f * density
        val cx = if (sidePanel) x(selected).coerceIn(minOf(radius, plot.centerX()), maxOf(width - radius, plot.centerX())) else x(selected)
        if (active in days.indices && bubbleText != null) {
            val padding = minOf(9f * density, width / 4f)
            val label = TextUtils.ellipsize(days[selected].amount, bubbleText, width - 2 * padding, TextUtils.TruncateAt.END).toString()
            val size = bubbleText.measureText(label) + 2 * padding
            val left = (cx - size / 2).coerceIn(0f, (width - size).coerceAtLeast(0f))
            paint.style = Paint.Style.FILL
            paint.color = followerCalloutColor(accent)
            canvas.drawRoundRect(left, 0f, left + size, bubbleHeight, bubbleHeight / 2, bubbleHeight / 2, paint)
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
            canvas.drawCircle(cx, cy, radius, paint)
            paint.color = if (days[selected].estimated) background else accent
            canvas.drawCircle(cx, cy, radius * .5625f, paint)
        }
    }
}
