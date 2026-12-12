package com.tjg.twidget.ui

import com.tjg.twidget.core.AppLocales
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.ColorUtils
import com.tjg.twidget.R
import com.tjg.twidget.analytics.ImportedChartPoint
import com.tjg.twidget.data.HistorySample
import com.tjg.twidget.data.TwidgetStore
import java.text.NumberFormat
import java.util.Locale

class MetricChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), DashboardCardDesign.Scalable {
    private var cardDesignScale = 1f
    override fun applyCardDesignScale(scale: Float) {
        cardDesignScale = scale
        fun sp(value: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            value, resources.displayMetrics)
        axisLabelPaint.textSize = sp(14f)
        dateLabelPaint.textSize = sp(10f)
        tooltipTextPaint.textSize = sp(12f)
        areaStripePaint.strokeWidth = 2f * resources.displayMetrics.density * scale
        linePaint.strokeWidth = 2f * resources.displayMetrics.density * scale
    }
    private val axisLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_text_primary)
        textSize = 14f * resources.displayMetrics.scaledDensity
        typeface = TwidgetFonts.forApp(context, 400)
    }
    private val dateLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_text_primary)
        textSize = 10f * resources.displayMetrics.scaledDensity
        typeface = TwidgetFonts.forApp(context, 700)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_divider)
        style = Paint.Style.FILL
        this@apply.alpha = 105
    }
    private val tooltipTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_card_bg)
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = TwidgetFonts.forApp(context, 700)
    }
    private val tooltipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_text_primary)
        setShadowLayer(
            6f * resources.displayMetrics.density,
            0f,
            3f * resources.displayMetrics.density,
            Color.argb(90, 0, 0, 0),
        )
    }
    private val tooltipStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_accent)
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val areaFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_divider)
        style = Paint.Style.FILL
        this@apply.alpha = 35
    }
    private val areaStripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_text_secondary)
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        this@apply.alpha = 55
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.oneui_text_secondary)
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this@apply.alpha = 105
    }
    private val linePath = Path()
    private val areaPath = Path()
    private val plotClipPath = Path()
    private val barRect = RectF()
    private val plotRect = RectF()
    private val tooltipRect = RectF()
    private val barHitBounds = mutableListOf<RectF>()
    private val numberFormat = NumberFormat.getIntegerInstance(AppLocales.applicationLocale())
    private var labels: List<String> = emptyList()
    private var estimated: List<Boolean> = emptyList()
    private var values: List<Long> = emptyList()
    private var known: List<Boolean> = emptyList()
    internal var zeroBasedScale: Boolean = false
    private var averageValues: List<Long> = emptyList()
    private var unfollowValues: List<Long?> = emptyList()
    private var unfollowDescriptions: List<String?> = emptyList()

    private fun lossDescription(index: Int): String = unfollowDescriptions.getOrNull(index)
        ?: unfollowValues.getOrNull(index)?.let { context.getString(R.string.chart_unfollows, numberFormat.format(it)) }
        ?: context.getString(R.string.no_daily_losses)

    fun setUnfollowSeries(values: List<Long?>, descriptions: List<String?> = emptyList()) {
        unfollowValues = values.takeIf { it.size == this.values.size } ?: emptyList()
        unfollowDescriptions = descriptions.takeIf { it.size == this.values.size } ?: emptyList()
        contentDescription = labels.indices.joinToString(". ") { index ->
            "${labels[index]}: ${numberFormat.format(this.values[index])}" + if (unfollowValues.any { it != null }) ". ${lossDescription(index)}" else ""
        }
        invalidate()
    }
    private var barGradient: LinearGradient? = null
    private var activeIndex = -1
    private val hideTooltipRunnable = Runnable { clearActiveBar() }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val longPressRunnable = Runnable {
        touchMoved = true
        performLongClick()
    }
    private var downX = 0f
    private var downY = 0f
    private var touchMoved = false
    var onChartTapListener: (() -> Unit)? = null
    /** Standalone dashboard graphs already receive their outer inset from the card. */
    var compactCardInsets: Boolean = false
        set(value) { field = value; invalidate() }
    /** Card radius minus its outer inset, supplied by the shared dashboard shell. */
    internal var plotCornerRadiusPx: Float = 18f * resources.displayMetrics.density
        set(value) { if (field != value) { field = value; invalidate() } }
    /** The compact dashboard hides its summary and gives the plot a native, full-width inset. */
    internal var graphOnlyLayout: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }

    init {
        // Paint shadows on custom shapes require software rendering. The view
        // is small, and this keeps the tooltip visibly elevated in both themes.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        isClickable = true
        isFocusable = true
    }

    fun setData(samples: List<HistorySample>, selector: (HistorySample) -> Long) {
        known = List(samples.size) { true }
        labels = samples.map(HistorySample::dayLabel)
        estimated = samples.map(HistorySample::estimated)
        values = samples.map(selector)
        averageValues = emptyList()
        unfollowValues = emptyList()
        unfollowDescriptions = emptyList()
        barHitBounds.clear()
        repeat(labels.size) { barHitBounds += RectF() }
        removeCallbacks(hideTooltipRunnable)
        activeIndex = -1
        invalidate()
    }

    /**
     * Sets the account-average series drawn behind the primary bars. Keeping
     * this separate prevents the current week from being presented as its own
     * historical average. An empty or misaligned series intentionally hides it.
     */
    fun setAverageSeries(values: List<Long>) {
        averageValues = values.takeIf { it.size == this.values.size } ?: emptyList()
        invalidate()
    }

    fun setSeries(points: List<ImportedChartPoint>) {
        known = List(points.size) { true }
        labels = points.map(ImportedChartPoint::label)
        estimated = List(points.size) { false }
        values = points.map(ImportedChartPoint::value)
        averageValues = emptyList()
        unfollowValues = emptyList()
        unfollowDescriptions = emptyList()
        barHitBounds.clear()
        repeat(labels.size) { barHitBounds += RectF() }
        removeCallbacks(hideTooltipRunnable)
        activeIndex = -1
        invalidate()
    }

    /** Keep absent days visible as unknown slots, never as zero observations. */
    internal fun setOptionalSeries(points: List<Pair<String, Long?>>) {
        setSeries(points.map { ImportedChartPoint(it.first, it.second ?: 0) })
        known = points.map { it.second != null }
        contentDescription = points.joinToString(". ") { "${it.first}: ${it.second?.let(numberFormat::format) ?: "--"}" }
    }

    // The dashboard owns its single outer inset. Only the date glyphs and their
    // three-dp separation from the plot need space inside this view.
    private fun bottomLabelSpace(density: Float): Float {
        if (!compactCardInsets) return 34f * density
        val bounds = android.graphics.Rect()
        val glyphHeight = labels.maxOfOrNull { label ->
            dateLabelPaint.getTextBounds(label, 0, label.length, bounds)
            bounds.height()
        } ?: 0
        return glyphHeight + 6f * density
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        val density = resources.displayMetrics.density
        val top = if (compactCardInsets) 0f else 12f * density
        val accent = context.getColor(R.color.oneui_accent)
        val (seriesTop, seriesBottom) = MetricChartScale.insetPlot(top,
            (height - bottomLabelSpace(density)).coerceAtLeast(top + 1f), 4f * density)
        barGradient = LinearGradient(
            0f,
            seriesTop,
            0f,
            seriesBottom,
            intArrayOf(accent, if (compactCardInsets) 0xff85a3de.toInt() else ColorUtils.blendARGB(accent, Color.WHITE, 0.35f)),
            null,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (labels.isEmpty()) return

        val density = resources.displayMetrics.density
        val narrow = graphOnlyLayout || (compactCardInsets && width / resources.displayMetrics.density < 190f)
        axisLabelPaint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            (if (compactCardInsets) 12f else 14f) * (if (compactCardInsets) cardDesignScale else 1f), resources.displayMetrics)
        dateLabelPaint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            (if (graphOnlyLayout) 12f else if (compactCardInsets) 10f else 12f) * (if (compactCardInsets) cardDesignScale else 1f), resources.displayMetrics)
        val labelInset = (if (compactCardInsets) 0f else 20f) * density
        val right = (if (compactCardInsets) 0f else 20f) * density
        val top = if (compactCardInsets) 0f else 12f * density
        val bottomLabels = bottomLabelSpace(density)
        val chartBottom = height - bottomLabels
        val maxUnfollows = unfollowValues.filterNotNull().maxOrNull() ?: 0L
        val hasUnfollows = maxUnfollows > 0L
        val upperBottom = if (hasUnfollows) top + (chartBottom - top) * .66f else chartBottom
        val (seriesTop, seriesBottom) = MetricChartScale.insetPlot(top, upperBottom, 4f * density)
        val chartHeight = seriesBottom - seriesTop
        if (chartHeight <= 0f) return
        // The numbered axis belongs to the current week's bars. Including the
        // long-term account average here compresses small but real day-to-day
        // differences and makes every current bar appear maxed out.
        val observed = values.filterIndexed { index, _ -> known.getOrElse(index) { true } }
        val (scaleMin, scaleMax) = if (zeroBasedScale) MetricChartScale.zeroBasedBounds(observed)
            else MetricChartScale.primaryAxisBounds(observed, averageValues)
        val scaleRange = (scaleMax - scaleMin).coerceAtLeast(1)
        val fullAxisLabels = MetricChartScale.axisLabels(scaleMin, scaleMax)
        val axisLabels = if (compactCardInsets && fullAxisLabels.distinct().size < fullAxisLabels.size)
            MetricChartScale.axisLabels(scaleMin, scaleMax, 3).distinct() else fullAxisLabels
        val lossAxisLabel = if (hasUnfollows)
            context.getString(R.string.peak_losses, numberFormat.format(maxUnfollows))
        else null
        // Reserve a real gutter after the widest formatted Y label. A fixed
        // plot origin collapses this gap as soon as values gain commas/digits.
        val axisWidth = maxOf(axisLabels.maxOf(axisLabelPaint::measureText), lossAxisLabel?.let(axisLabelPaint::measureText) ?: 0f)
        val left = labelInset + axisWidth + (if (narrow) 6f else if (compactCardInsets) 10f else 8f) * density
        val widthAvailable = width - left - right
        if (widthAvailable <= 0f) return
        val barSlot = widthAvailable / labels.size
        val stride = barSlot
        val barWidth = (barSlot * 0.54f).coerceAtMost(
            (if (compactCardInsets) 23f * resources.displayMetrics.density * cardDesignScale else 24f * density))
        fun heightFor(value: Long): Float {
            if (zeroBasedScale) return (chartHeight * (value - scaleMin) / scaleRange).coerceIn(0f, chartHeight)
            val normalized = (value - scaleMin).coerceAtLeast(0)
            return if (value <= 0) {
                4f * density
            } else {
                (chartHeight * normalized / scaleRange).coerceIn(14f * density, chartHeight)
            }
        }
        fun yFor(value: Long): Float = seriesTop + chartHeight * MetricChartScale.yFraction(value, scaleMin, scaleMax)
        // Both series share the labelled axis. Stretching the historical average
        // to its own range makes an older, lower total appear above today's bars.
        fun averageYFor(value: Long): Float = yFor(value)

        // Draw only as many x-labels as actually fit, keeping the newest one.
        val maxLabelWidth = labels.maxOf { dateLabelPaint.measureText(it) } + 2f * density
        val labelStep = kotlin.math.ceil(maxLabelWidth / stride).toInt().coerceAtLeast(1)
        val allDatesFit = stride >= maxLabelWidth + 4f * resources.displayMetrics.density
        val dateIndices = if (graphOnlyLayout && !allDatesFit) setOf(0, labels.lastIndex / 2, labels.lastIndex)
            else labels.indices.filter { (labels.lastIndex - it) % labelStep == 0 }.toSet()

        // Keep the plot as one softly rounded surface while axes and dates
        // remain outside the clipped region, matching the compact Figma card.
        plotRect.set(left, top, width - right, chartBottom)
        val plotCheckpoint = canvas.save()
        plotClipPath.reset()
        val plotRadius = if (compactCardInsets) plotCornerRadiusPx.coerceAtLeast(0f) else 10f * density
        plotClipPath.addRoundRect(plotRect, plotRadius, plotRadius, Path.Direction.CW)
        canvas.clipPath(plotClipPath)

        // The Figma graph uses four alternating rear columns rather than
        // horizontal rules, keeping the average line and bars easy to scan.
        labels.indices.filter { it % 2 == 0 }.forEach { index ->
            val columnLeft = left + index * stride
            canvas.drawRect(columnLeft, top, columnLeft + barSlot, chartBottom, gridPaint)
        }

        // The linked Figma graph uses the account average as a light,
        // diagonal-hatched area behind the primary current-week bars.
        linePath.reset()
        areaPath.reset()
        averageValues.firstOrNull()?.let { firstValue ->
            val firstY = averageYFor(firstValue)
            linePath.moveTo(left, firstY)
            areaPath.moveTo(left, firstY)
        }
        averageValues.forEachIndexed { index, value ->
            val x = left + index * stride + barSlot / 2f
            val y = averageYFor(value)
            linePath.lineTo(x, y)
            areaPath.lineTo(x, y)
        }
        if (averageValues.size > 1 && averageValues.max() > scaleMin && averageValues.min() < scaleMax) {
            val plotRight = width - right
            val lastY = averageYFor(averageValues.last())
            linePath.lineTo(plotRight, lastY)
            areaPath.lineTo(plotRight, lastY)
            areaPath.lineTo(plotRight, seriesBottom)
            areaPath.lineTo(left, seriesBottom)
            areaPath.close()
            canvas.drawPath(areaPath, areaFillPaint)
            val checkpoint = canvas.save()
            canvas.clipPath(areaPath)
            val stripeGap = 6f * density
            areaStripePaint.strokeWidth = (if (graphOnlyLayout) 1f else 2f) * density
            linePaint.strokeWidth = (if (graphOnlyLayout) 1f else 2f) * density
            linePaint.alpha = if (graphOnlyLayout) 65 else 105
            var stripeX = left - chartHeight
            while (stripeX < width - right) {
                canvas.drawLine(stripeX, seriesBottom, stripeX + chartHeight, seriesTop, areaStripePaint)
                stripeX += stripeGap
            }
            canvas.restoreToCount(checkpoint)
            canvas.drawPath(linePath, linePaint)
        }

        barPaint.shader = barGradient

        labels.forEachIndexed { index, _ ->
            val value = values[index]
            val barHeight = heightFor(value)
            val x = left + index * stride + (barSlot - barWidth) / 2f
            barRect.set(x, seriesBottom - barHeight, x + barWidth, seriesBottom)
            barHitBounds[index].set(left + index * stride, top, left + index * stride + barSlot, chartBottom)
            if (!known.getOrElse(index) { true }) {
                val dash = "–"
                canvas.drawText(dash, x + barWidth / 2 - axisLabelPaint.measureText(dash) / 2,
                    seriesBottom - 4f * density, axisLabelPaint)
                return@forEachIndexed
            }
            if (zeroBasedScale && value == 0L && scaleMin == 0L) {
                // A measured zero gets a baseline mark; an unknown slot is a dash.
                barRect.top = (seriesBottom - 2f * density).coerceAtLeast(seriesTop)
            }
            if (zeroBasedScale && scaleMin < 0) {
                val baseline = yFor(0)
                val end = yFor(value)
                barRect.set(x, minOf(baseline, end), x + barWidth, maxOf(baseline, end).coerceAtLeast(minOf(baseline, end) + 1f))
            }
            // Estimated (interpolated) bars render translucent so real data
            // reads solid at a glance.
            barPaint.alpha = if (estimated[index]) 80 else 255
            if (hasUnfollows) {
                val corner = minOf(6f * density, barWidth / 2f)
                val path = Path().apply {
                    addRoundRect(barRect, floatArrayOf(barWidth/2f,barWidth/2f,barWidth/2f,barWidth/2f,
                        corner,corner,corner,corner), Path.Direction.CW)
                }
                canvas.drawPath(path, barPaint)
            } else canvas.drawRoundRect(barRect, barWidth / 2f, barWidth / 2f, barPaint)
            barPaint.alpha = 255
        }
        barPaint.shader = null
        if (hasUnfollows) {
            val baseline = upperBottom + 2f * density
            val lowerBottom = chartBottom - 4f * density
            val lowerHeight = (lowerBottom - baseline).coerceAtLeast(1f)
            val maximum = maxUnfollows
            labels.indices.forEach { index ->
                val amount = unfollowValues.getOrNull(index)
                val x = left + index * stride + (barSlot - barWidth) / 2f
                if (amount == null || amount == 0L) {
                    val marker = if (amount == null) "–" else numberFormat.format(0)
                    canvas.drawText(marker, x + (barWidth - axisLabelPaint.measureText(marker)) / 2f,
                        baseline + lowerHeight / 2f - (axisLabelPaint.ascent() + axisLabelPaint.descent()) / 2, axisLabelPaint)
                } else {
                    val end = baseline + lowerHeight * amount / maximum
                    barPaint.shader = LinearGradient(0f, baseline, 0f, end,
                        0xfff6bdbd.toInt(), 0xffff3838.toInt(), Shader.TileMode.CLAMP)
                    barRect.set(x, baseline, x + barWidth, end)
                    val corner = minOf(6f * density, barWidth / 2f)
                    val path = Path().apply {
                        addRoundRect(barRect, floatArrayOf(corner,corner,corner,corner,
                            barWidth/2f,barWidth/2f,barWidth/2f,barWidth/2f), Path.Direction.CW)
                    }
                    barPaint.alpha = if (unfollowDescriptions.getOrNull(index) != null) 170 else 255
                    canvas.drawPath(path, barPaint)
                }
            }
            barPaint.alpha = 255
            barPaint.shader = null
        }
        canvas.restoreToCount(plotCheckpoint)

        if (hasUnfollows) {
            val label = lossAxisLabel ?: "–"
            canvas.drawText(label, left - axisLabelPaint.measureText(label) - 6f * density,
                chartBottom - 4f * density, axisLabelPaint)
        }
        val axisTextBounds = android.graphics.Rect()
        axisLabels.forEachIndexed { index, label ->
            val y = seriesTop + chartHeight * index / (axisLabels.size - 1).coerceAtLeast(1)
            axisLabelPaint.getTextBounds(label, 0, label.length, axisTextBounds)
            val baseline = when (index) {
                0 -> seriesTop - axisTextBounds.top
                axisLabels.lastIndex -> seriesBottom - axisTextBounds.bottom
                else -> y - (axisTextBounds.top + axisTextBounds.bottom) / 2f
            }
            val gutter = (if (narrow) 6f else if (compactCardInsets) 10f else 8f) * density
            canvas.drawText(label, left - gutter - axisLabelPaint.measureText(label), baseline, axisLabelPaint)
        }
        var nextLabelLeft = Float.POSITIVE_INFINITY
        // Place newest-first and check the final clamped bounds. Even when the
        // nominal step fits, right-edge clamping can push the last date into its neighbour.
        labels.indices.reversed().forEach { index ->
            val label = TextUtils.ellipsize(labels[index], dateLabelPaint,
                minOf(width - right, widthAvailable * 2f).coerceAtLeast(1f), TextUtils.TruncateAt.END).toString()
            if (index in dateIndices) {
                val x = left + index * stride + (barSlot - barWidth) / 2f
                val labelWidth = dateLabelPaint.measureText(label)
                val dateTextBounds = android.graphics.Rect().also { dateLabelPaint.getTextBounds(label, 0, label.length, it) }
                val minimumLeft = left - labelWidth / 2f
                val labelX = (x + barWidth / 2f - labelWidth / 2f)
                    .coerceIn(minimumLeft, (width - right - labelWidth).coerceAtLeast(minimumLeft))
                if (labelX + labelWidth + 4f * resources.displayMetrics.density <= nextLabelLeft) {
                    canvas.drawText(label, labelX, if (compactCardInsets) height - dateTextBounds.bottom.toFloat() else height - 8f * density, dateLabelPaint)
                    nextLabelLeft = labelX
                }
            }
        }

        // Tooltips are an overlay. Drawing one inside the bar loop lets later
        // bars paint over it, which clips the bubble on selected early days.
        if (activeIndex in labels.indices) {
            val label = labels[activeIndex]
            val value = values[activeIndex]
            val x = left + activeIndex * stride + (barSlot - barWidth) / 2f
            drawTooltip(
                canvas = canvas,
                label = "$label  ${if (estimated[activeIndex]) "~" else ""}${if (known.getOrElse(activeIndex) { true }) numberFormat.format(value) else "--"}" +
                    if (unfollowValues.any { it != null }) " · " + lossDescription(activeIndex) else "",
                anchorX = x + barWidth / 2f,
                anchorY = yFor(value),
                chartLeft = left,
                chartRight = width - right,
                chartTop = top,
                density = density,
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(hideTooltipRunnable)
                removeCallbacks(longPressRunnable)
                downX = event.x
                downY = event.y
                touchMoved = false
                if (isLongClickable) postDelayed(longPressRunnable, longPressTimeout)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(event.x - downX)
                val dy = kotlin.math.abs(event.y - downY)
                if (dx > touchSlop || dy > touchSlop) {
                    touchMoved = true
                    removeCallbacks(longPressRunnable)
                    clearActiveBar()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (!touchMoved) {
                    val hitBar = barHitBounds.any { it.contains(event.x, event.y) }
                    if (hitBar) {
                        updateActiveBar(event.x, event.y, fromTouch = true)
                        postDelayed(hideTooltipRunnable, TOUCH_TOOLTIP_TIMEOUT_MS)
                    } else {
                        onChartTapListener?.invoke()
                    }
                }
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                clearActiveBar()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                removeCallbacks(hideTooltipRunnable)
                updateActiveBar(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                clearActiveBar()
                return true
            }
        }
        return super.onHoverEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideTooltipRunnable)
        removeCallbacks(longPressRunnable)
        clearActiveBar()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != VISIBLE) {
            removeCallbacks(hideTooltipRunnable)
            removeCallbacks(longPressRunnable)
            clearActiveBar()
        }
        super.onWindowVisibilityChanged(visibility)
    }

    private fun updateActiveBar(x: Float, y: Float, fromTouch: Boolean = false) {
        val nextIndex = barHitBounds.indexOfFirst { it.contains(x, y) }
        if (nextIndex != activeIndex) {
            activeIndex = nextIndex
            if (fromTouch && nextIndex >= 0) TwidgetHaptics.selection(this)
            invalidate()
        }
    }

    private fun clearActiveBar() {
        if (activeIndex != -1) {
            activeIndex = -1
            invalidate()
        }
    }

    private fun drawTooltip(
        canvas: Canvas,
        label: String,
        anchorX: Float,
        anchorY: Float,
        chartLeft: Float,
        chartRight: Float,
        chartTop: Float,
        density: Float,
    ) {
        val availableWidth = (chartRight - chartLeft).toInt()
        if (availableWidth <= 0) return
        val horizontalPadding = minOf(9f * density, availableWidth / 4f)
        val verticalPadding = 6f * density
        val textWidth = minOf(kotlin.math.ceil(tooltipTextPaint.measureText(label)).toInt(),
            (availableWidth - horizontalPadding * 2f).toInt()).coerceAtLeast(1)
        val availableHeight = height - paddingBottom - chartTop - verticalPadding * 2f
        val lineHeight = tooltipTextPaint.fontSpacing
        if (availableHeight < lineHeight) return
        val layout = StaticLayout.Builder.obtain(label, 0, label.length, tooltipTextPaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(minOf(3, (availableHeight / lineHeight).toInt()).coerceAtLeast(1))
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val rectWidth = (textWidth + horizontalPadding * 2f).coerceAtMost(availableWidth.toFloat())
        val rectHeight = layout.height + verticalPadding * 2f
        // Long loss intervals and translated dates can be wider than the plot.
        // Wrap first so the positioning range always has a valid upper bound.
        val rectLeft = (anchorX - rectWidth / 2f).coerceIn(chartLeft, (chartRight - rectWidth).coerceAtLeast(chartLeft))
        val rectTop = (anchorY - rectHeight - 8f * density).coerceIn(chartTop,
            (height - paddingBottom - rectHeight).coerceAtLeast(chartTop))

        tooltipRect.set(rectLeft, rectTop, rectLeft + rectWidth, rectTop + rectHeight)
        canvas.drawRoundRect(tooltipRect, 14f * density, 14f * density, tooltipPaint)
        canvas.drawRoundRect(tooltipRect, 14f * density, 14f * density, tooltipStrokePaint)
        val save = canvas.save()
        canvas.translate(rectLeft + horizontalPadding, rectTop + verticalPadding)
        layout.draw(canvas)
        canvas.restoreToCount(save)
    }

    private companion object {
        private const val TOUCH_TOOLTIP_TIMEOUT_MS = 1_500L
    }
}

internal object MetricChartScale {
    /** Weekly totals determine the zoom; older averages must not flatten daily variation. */
    fun primaryAxisBounds(
        primary: List<Long>,
        background: List<Long>,
    ): Pair<Long, Long> = axisBounds(primary)

    // Picks a [min, max] window for the y-axis. The highest observed value is
    // always the top gridline, so the bars use all available vertical space.
    // Near-flat cumulative counts keep a three-step zoomed window beneath it.
    fun axisBounds(values: List<Long>): Pair<Long, Long> {
        val rawMax = (values.maxOrNull() ?: 0).coerceAtLeast(0)
        val rawMin = (values.minOrNull() ?: 0).coerceAtLeast(0)
        val spread = rawMax - rawMin
        val zoom = rawMin > 0 && spread > 0 && spread <= rawMax / 3
        if (!zoom) return 0L to rawMax.coerceAtLeast(3)

        val step = niceStep((spread * 1.5 / 3).coerceAtLeast(1.0))
        val min = (rawMax - step * 3).coerceAtLeast(0)
        return min to rawMax
    }

    fun zeroBasedBounds(values: List<Long>): Pair<Long, Long> {
        val min = (values.minOrNull() ?: 0).coerceAtMost(0)
        val max = (values.maxOrNull() ?: 0).coerceAtLeast(0)
        if (min == max) return 0L to 3L
        // Allocate whole, evenly spaced ticks on both sides of zero. The
        // plotted bounds and labels must describe the same numeric scale.
        val step = niceStep((max.toDouble() - min.toDouble()) / 3.0)
        val lowerSteps = kotlin.math.ceil(-min.toDouble() / step).toLong()
        val upperSteps = kotlin.math.ceil(max.toDouble() / step).toLong()
        val totalSteps = lowerSteps + upperSteps
        val spare = (3L - totalSteps).coerceAtLeast(0L)
        return -(lowerSteps * step) to ((upperSteps + spare) * step)
    }

    fun axisLabels(min: Long, max: Long, tickCount: Int = 4): List<String> {
        val values = if (tickCount == 3) listOf(max.toDouble(), min + (max - min) / 2.0, min.toDouble())
            else listOf(max.toDouble(), min + (max - min) * 2 / 3.0, min + (max - min) / 3.0, min.toDouble())
        val format = NumberFormat.getNumberInstance(AppLocales.applicationLocale()).apply {
            maximumFractionDigits = 1
            minimumFractionDigits = 0
            isGroupingUsed = false
        }
        fun labels(digits: Int): List<String> {
            format.maximumFractionDigits = digits
            return values.map { value ->
                when {
                    kotlin.math.abs(value) >= 1_000_000_000 -> format.format(value / 1_000_000_000.0) + "b"
                    kotlin.math.abs(value) >= 1_000_000 -> format.format(value / 1_000_000.0) + "m"
                    kotlin.math.abs(value) >= 1_000 -> format.format(value / 1_000.0) + "k"
                    else -> format.format(value)
                }
            }
        }
        for (digits in 1..3) {
            val result = labels(digits)
            if (result.distinct().size == result.size) return result
        }
        // A small zoom window around a large total needs full integers rather
        // than repeated abbreviated ticks.
        return values.map { NumberFormat.getIntegerInstance(AppLocales.applicationLocale()).format(it) }
    }

    /** Keep pill caps clear of the plot mask without changing the numeric range. */
    fun insetPlot(top: Float, bottom: Float, inset: Float): Pair<Float, Float> {
        val padding = inset.coerceIn(0f, ((bottom - top) / 4f).coerceAtLeast(0f))
        return top + padding to bottom - padding
    }

    fun yFraction(value: Long, min: Long, max: Long): Float {
        val range = (max - min).coerceAtLeast(1)
        val clamped = value.coerceIn(min, max)
        return (max - clamped).toFloat() / range
    }

    private fun niceStep(value: Double): Long {
        if (value <= 1.0) return 1
        val magnitude = Math.pow(10.0, Math.floor(Math.log10(value)))
        val normalized = value / magnitude
        val rounded = when {
            normalized <= 1.0 -> 1.0
            normalized <= 2.0 -> 2.0
            normalized <= 5.0 -> 5.0
            else -> 10.0
        }
        return (rounded * magnitude).toLong().coerceAtLeast(1)
    }

}
