package com.tjg.twidget.brief

import android.graphics.*
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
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
    // The two base colours show through where the three accents meet.
    val colours = if (night) when (theme) {
        BriefBlueTheme.MORNING -> longArrayOf(0xFF462542, 0xFF072739, 0xFFCE7822, 0xFF2B8CE7, 0xFF009982)
        BriefBlueTheme.AFTERNOON -> longArrayOf(0xFF00345E, 0xFF121C53, 0xFF008AFF, 0xFF00ADAA, 0xFF6354FF)
        BriefBlueTheme.EVENING -> longArrayOf(0xFF400F50, 0xFF24153E, 0xFF9944FF, 0xFFBD4B83, 0xFF465BFF)
        BriefBlueTheme.NIGHT -> longArrayOf(0xFF030C28, 0xFF100F31, 0xFF1966ED, 0xFF883DED, 0xFF00AAB4)
        BriefBlueTheme.WEEKEND -> longArrayOf(0xFF003541, 0xFF062640, 0xFF00A87E, 0xFF236EFF, 0xFF64BA39)
    } else when (theme) {
        BriefBlueTheme.MORNING -> longArrayOf(0xFFFFEDDE, 0xFFE1F9FF, 0xFFFFCD96, 0xFF92CBFF, 0xFF8EF2D1)
        BriefBlueTheme.AFTERNOON -> longArrayOf(0xFFDAF6FF, 0xFFF3F2FF, 0xFF37AEFF, 0xFF45F1D5, 0xFF819AFF)
        BriefBlueTheme.EVENING -> longArrayOf(0xFFFFE0FA, 0xFFFFDAD8, 0xFFAF78FF, 0xFFFF83A0, 0xFF838FFF)
        BriefBlueTheme.NIGHT -> longArrayOf(0xFFDFDEFF, 0xFFE2F2FF, 0xFF658DFF, 0xFFB18AFF, 0xFF54D4E4)
        BriefBlueTheme.WEEKEND -> longArrayOf(0xFFDBFFF1, 0xFFFFFADC, 0xFF35DEAE, 0xFF61BBFF, 0xFFB2EB77)
    }
    return colours.map {
        when {
            !subdued -> it.toInt()
            night -> ColorUtils.blendARGB(it.toInt(), 0xFF050C1E.toInt(), .42f)
            else -> ColorUtils.blendARGB(it.toInt(), Color.WHITE, .38f)
        }
    }
}

/** A continuous colour field. After the reveal, only the mesh coordinates change. */
internal class BriefBlueBackground(private val theme: BriefBlueTheme, private val night: Boolean,
    subdued: Boolean = false, private val density: Float = 1f,
    paletteOverride: List<Int>? = null) : Drawable() {
    private val palette = paletteOverride ?: briefBackgroundPalette(theme, night, subdued)
    private val dimColour = if (night) Color.BLACK else ColorUtils.blendARGB(palette[2], 0xFF19305F.toInt(), .5f)
    private val paint = Paint(Paint.DITHER_FLAG)
    private val vertices = FloatArray((COLUMNS + 1) * (ROWS + 1) * 2)
    private val colours = IntArray(vertices.size / 2)
    private val briefColours = if (subdued) IntArray(colours.size) else null
    private val enteringColours = IntArray(colours.size)
    private val baseRows = IntArray(ROWS + 1) { row ->
        ColorUtils.blendARGB(palette[0], palette[1], row.toFloat() / ROWS)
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
        val briefPalette = if (briefColours != null) briefBackgroundPalette(theme, night) else null
        for (row in 0..ROWS) for (column in 0..COLUMNS) {
            val index = row * (COLUMNS + 1) + column
            val x = column.toFloat() / COLUMNS
            val y = row.toFloat() / ROWS
            colours[index] = sample(x, y, palette)
            if (briefColours != null && briefPalette != null) briefColours[index] = sample(x, y, briefPalette)
        }
    }

    // Blend the three accents along broad, curved transitions spanning the entire window.
    private fun sample(x: Float, y: Float, palette: List<Int>): Int {
        val middle = when (theme) {
            BriefBlueTheme.MORNING, BriefBlueTheme.AFTERNOON -> .43f
            BriefBlueTheme.EVENING -> .17f
            BriefBlueTheme.NIGHT -> .36f
            BriefBlueTheme.WEEKEND -> .53f
        } + .08f * wide
        val u = if (theme == BriefBlueTheme.EVENING) 1f - x else x
        val side = smooth(u + .12f * sin(5f * y - .7f))
        val depth = y + (.11f + .05f * wide) * sin(4.2f * u + 2.3f * y - .7f)
        val sky = (.10f + .86f * side) * (1f - smooth((depth + .02f) / .65f))
        val haze = (.94f - .86f * side) * (1f - smooth(abs(depth - middle) / .52f))
        val horizon = (.18f + .72f * side) * smooth((depth - .29f) / .51f) *
            (1f - .7f * smooth((y - .72f) / .38f))
        // Let the base separate opposing hues instead of mixing them into grey.
        fun tint(weight: Float) = weight * (.5f + .5f * weight)
        return mixAccents(palette, y, tint(sky), tint(haze), tint(horizon))
    }

    private fun mixAccents(palette: List<Int>, y: Float, sky: Float, haze: Float, horizon: Float): Int {
        val strength = when {
            !night -> .82f
            theme == BriefBlueTheme.NIGHT -> .52f
            else -> .68f
        }
        val background = ColorUtils.blendARGB(palette[0], palette[1], y)
        fun channel(shift: Int): Int {
            val base = (background shr shift) and 255
            val a = ((palette[2] shr shift) and 255) - base
            val b = ((palette[3] shr shift) and 255) - base
            val c = ((palette[4] shr shift) and 255) - base
            return (base + strength * (sky * a + haze * b + horizon * c) + .5f).toInt().coerceIn(0, 255)
        }
        val red = channel(16)
        val green = channel(8)
        val blue = channel(0)
        if (night) return Color.rgb(red, green, blue)
        // Restore light lost when complementary colours overlap, keeping their hue.
        val peak = maxOf(red, green, blue).coerceAtLeast(1)
        val gain = 1f + .8f * (255 - peak) / peak
        return Color.rgb((red * gain).toInt(), (green * gain).toInt(), (blue * gain).toInt())
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun updateMesh(width: Float, height: Float, entrance: Float) {
        val angle = motion * (2f * Math.PI.toFloat())
        val entranceLift = if (briefColours == null) .09f * (1f - entrance) else 0f
        var index = 0
        for (row in 0..ROWS) {
            val y = row.toFloat() / ROWS
            val drift = .12f * sin(angle + 5f * y) + .05f * cos(2f * angle - 3f * y)
            // Reviews start on the fully revealed Brief frame. Only the colours settle.
            val mix = when {
                entranceProgress >= 1f -> 1f
                briefColours != null -> entrance
                else -> .05f + .95f * smooth(1.22f * entranceProgress - .22f * y)
            }
            for (column in 0..COLUMNS) {
                if (entranceProgress < 1f) {
                    val vertex = row * (COLUMNS + 1) + column
                    enteringColours[vertex] = ColorUtils.blendARGB(briefColours?.get(vertex) ?: baseRows[row], colours[vertex], mix)
                }
                val x = column.toFloat() / COLUMNS
                val lift = (.10f + .025f * wide) * cos(angle - 3.6f * x + 1.8f * y) + entranceLift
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
            paint.color = dimColour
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
