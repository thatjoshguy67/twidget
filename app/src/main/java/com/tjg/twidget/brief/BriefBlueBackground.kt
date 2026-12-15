package com.tjg.twidget.brief

import android.graphics.*
import android.graphics.drawable.Drawable
import java.time.DayOfWeek
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal enum class BriefBlueTheme { MORNING, AFTERNOON, EVENING, NIGHT, WEEKEND;
    companion object {
        fun current(now: ZonedDateTime = ZonedDateTime.now()): BriefBlueTheme = when {
            now.hour < 5 || now.hour >= 23 -> NIGHT
            now.hour >= 17 -> EVENING
            now.hour >= 12 -> AFTERNOON
            now.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> WEEKEND
            else -> MORNING
        }
    }
}

/** Shared by the Brief page and its dashboard material. */
internal fun briefBackgroundPalette(theme: BriefBlueTheme, night: Boolean, subdued: Boolean = false): List<Int> {
        return (if (night) when (theme) {
            BriefBlueTheme.MORNING -> longArrayOf(0xFF123650, 0xFF142B3D, 0xFF4AA1F4, 0xFFE3A974, 0xFF63BACA)
            BriefBlueTheme.AFTERNOON -> longArrayOf(0xFF003B63, 0xFF112F4A, 0xFF008FE5, 0xFF15B6D5, 0xFF2978E6)
            BriefBlueTheme.EVENING -> longArrayOf(0xFF2B1645, 0xFF171A36, 0xFF9B58D0, 0xFFCD7D9B, 0xFF4660C9)
            BriefBlueTheme.NIGHT -> longArrayOf(0xFF02091C, 0xFF0C1029, 0xFF194A86, 0xFF423F87, 0xFF126276)
            BriefBlueTheme.WEEKEND -> longArrayOf(0xFF073B3E, 0xFF162B43, 0xFF24BDA5, 0xFF367FE0, 0xFF7CA897)
        } else when (theme) {
            BriefBlueTheme.MORNING -> longArrayOf(0xFFE9E9E0, 0xFFFFF3DE, 0xFF65B6F4, 0xFFFFD6A3, 0xFFA8DCD6)
            BriefBlueTheme.AFTERNOON -> longArrayOf(0xFFAFE5F5, 0xFFEAF6FF, 0xFF32B3EC, 0xFF4ED9DC, 0xFF75ACF5)
            BriefBlueTheme.EVENING -> longArrayOf(0xFFDDD3F2, 0xFFFBE8E6, 0xFFA885DD, 0xFFE6AFBA, 0xFF91A5EA)
            BriefBlueTheme.NIGHT -> longArrayOf(0xFFCDD4E8, 0xFFE2E7F1, 0xFF789AC9, 0xFF9B96D2, 0xFF81ADB8)
            BriefBlueTheme.WEEKEND -> longArrayOf(0xFFD1F0E4, 0xFFE5EFF9, 0xFF56C5AA, 0xFF7CB9F3, 0xFFB8D49E)
        }).map { colour ->
            val softened = if (night) colour.toInt() else androidx.core.graphics.ColorUtils.blendARGB(
                colour.toInt(), 0xFFF4F5F8.toInt(), .2f)
            if (subdued) androidx.core.graphics.ColorUtils.blendARGB(softened,
                if (night) 0xFF0C1119.toInt() else 0xFFECEFF6.toInt(), .55f) else softened
        }
}

/** A continuous colour field. After the reveal, only the mesh coordinates change. */
internal class BriefBlueBackground(private val theme: BriefBlueTheme, private val night: Boolean,
    subdued: Boolean = false, private val density: Float = 1f,
    paletteOverride: List<Int>? = null) : Drawable() {
    private val palette = paletteOverride ?: briefBackgroundPalette(theme, night, subdued)
    private val paint = Paint(Paint.DITHER_FLAG)
    private val vertices = FloatArray((COLUMNS + 1) * (ROWS + 1) * 2)
    private val colours = IntArray(vertices.size / 2)
    private val enteringColours = IntArray(colours.size)
    private val baseRows = IntArray(ROWS + 1) { row ->
        androidx.core.graphics.ColorUtils.blendARGB(palette[0], palette[1], row.toFloat() / ROWS)
    }
    private var wide = 0f
    private var motion = 0f
    private var entranceProgress = 1f
    fun setEntranceProgress(value: Float) { entranceProgress = value.coerceIn(0f, 1f); invalidateSelf() }
    fun setMotionProgress(value: Float) { motion = value; invalidateSelf() }
    var revealProgress: Float = 1f
        private set
    fun setUnlockProgress(value: Float) { revealProgress = value.coerceIn(0f, 1f); invalidateSelf() }

    /** Onboarding already shows the complete, dimmed mesh. Continue from that exact frame. */
    fun setBriefReveal(progress: Float, fromOnboarding: Boolean) {
        entranceProgress = if (fromOnboarding) 1f else progress
        val initialLight = if (fromOnboarding) 0f else .45f
        revealProgress = initialLight + (1f - initialLight) * smooth(progress)
        invalidateSelf()
    }

    private var opacity = 255
    private var filter: ColorFilter? = null

    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        wide = smooth((bounds.width() / density.coerceAtLeast(.1f) - 400f) / 600f)
        for (row in 0..ROWS) for (column in 0..COLUMNS) {
            colours[row * (COLUMNS + 1) + column] = sample(column.toFloat() / COLUMNS, row.toFloat() / ROWS)
        }
    }

    // Blend the three accents along broad, curved transitions spanning the entire window.
    // Morning and evening light enter from the opposite side of the sky.
    private fun sample(x: Float, y: Float): Int {
        val u = if (theme == BriefBlueTheme.MORNING || theme == BriefBlueTheme.EVENING) 1f - x else x
        val side = smooth(u + .12f * sin(5f * y - .7f))
        val depth = y + (.11f + .05f * wide) * sin(4.2f * u + 2.3f * y - .7f)
        val middle = when (theme) {
            BriefBlueTheme.MORNING -> .33f
            BriefBlueTheme.AFTERNOON -> .43f
            BriefBlueTheme.EVENING -> .17f
            BriefBlueTheme.NIGHT -> .36f
            BriefBlueTheme.WEEKEND -> .53f
        } + .08f * wide
        val sky = (.10f + .86f * side) * (1f - smooth((depth + .02f) / .65f))
        val haze = (.94f - .86f * side) * (1f - smooth(abs(depth - middle) / .52f))
        val horizon = (.18f + .72f * side) * smooth((depth - .29f) / .51f) *
            (1f - .7f * smooth((y - .72f) / .38f))
        val strength = if (night && theme == BriefBlueTheme.NIGHT) .43f else if (night) .63f else .67f
        val background = androidx.core.graphics.ColorUtils.blendARGB(palette[0], palette[1], y)
        fun channel(shift: Int): Int {
            val base = (background shr shift) and 255
            val a = ((palette[2] shr shift) and 255) - base
            val b = ((palette[3] shr shift) and 255) - base
            val c = ((palette[4] shr shift) and 255) - base
            return (base + strength * (sky * a + haze * b + horizon * c) + .5f).toInt().coerceIn(0, 255)
        }
        return Color.rgb(channel(16), channel(8), channel(0))
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun updateMesh(width: Float, height: Float, entrance: Float) {
        val angle = motion * (2f * Math.PI.toFloat())
        var index = 0
        for (row in 0..ROWS) {
            val y = row.toFloat() / ROWS
            val drift = .12f * sin(angle + 5f * y) + .05f * cos(2f * angle - 3f * y)
            // Let the colour arrive near the heading first, then diffuse down the page.
            val mix = if (entranceProgress >= 1f) 1f else .05f + .95f * smooth(1.22f * entranceProgress - .22f * y)
            for (column in 0..COLUMNS) {
                if (entranceProgress < 1f) {
                    val vertex = row * (COLUMNS + 1) + column
                    enteringColours[vertex] = androidx.core.graphics.ColorUtils.blendARGB(baseRows[row], colours[vertex], mix)
                }
                val x = column.toFloat() / COLUMNS
                val lift = (.10f + .025f * wide) * cos(angle - 3.6f * x + 1.8f * y) + .09f * (1f - entrance)
                // The edge weights pin all four sides while allowing the colours to flow along them.
                vertices[index++] = width * (x + 4f * x * (1f - x) * drift)
                vertices[index++] = height * (y + 4f * y * (1f - y) * lift)
            }
        }
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        val entrance = smooth(entranceProgress)
        paint.colorFilter = filter
        updateMesh(width, height, entrance)
        paint.alpha = opacity
        val frame = if (entranceProgress < 1f) enteringColours else colours
        canvas.drawBitmapMesh(white, COLUMNS, ROWS, vertices, 0, frame, 0, paint)
        if (revealProgress < 1f) {
            paint.color = Color.BLACK
            paint.alpha = (opacity * (if (night) .58f else .20f) * (1f - revealProgress)).toInt()
            canvas.drawRect(0f, 0f, width, height, paint)
        }
        canvas.restoreToCount(save)
    }
    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { filter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private const val COLUMNS = 24
        private const val ROWS = 32
        // Canvas multiplies this neutral texel by the interpolated vertex colours.
        private val white by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) } }
        const val MOTION_PERIOD_MS = 18_000L
        fun motionPhase(at: Long = android.os.SystemClock.elapsedRealtime()): Float =
            (at % MOTION_PERIOD_MS).toFloat() / MOTION_PERIOD_MS
    }
}
