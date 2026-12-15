package com.tjg.twidget.brief

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BriefBackgroundMaterialInstrumentedTest {
    @Test fun morningUsesTheAfternoonMeshWithItsOwnPalette() {
        for (dark in listOf(false, true)) for (width in listOf(360, 1000)) {
            val morning = BriefBlueBackground(BriefBlueTheme.MORNING, dark)
            val reference = BriefBlueBackground(BriefBlueTheme.AFTERNOON, dark,
                paletteOverride = briefBackgroundPalette(BriefBlueTheme.MORNING, dark))
            val actual = Bitmap.createBitmap(width, 600, Bitmap.Config.ARGB_8888)
            val expected = Bitmap.createBitmap(width, 600, Bitmap.Config.ARGB_8888)
            try {
                for (phase in listOf(0f, .25f, .75f)) {
                    fun render(field: BriefBlueBackground, bitmap: Bitmap) {
                        field.setBounds(0, 0, bitmap.width, bitmap.height)
                        field.setMotionProgress(phase)
                        field.draw(Canvas(bitmap))
                    }
                    render(morning, actual)
                    render(reference, expected)
                    assertTrue("Morning mesh differs at width=$width dark=$dark phase=$phase", actual.sameAs(expected))
                }
            } finally {
                actual.recycle()
                expected.recycle()
            }
        }
    }

    @Test fun theGradientFillsWideWindowsAndLoopsWithoutAJump() {
        val bitmap = Bitmap.createBitmap(1000, 700, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val field = BriefBlueBackground(BriefBlueTheme.AFTERNOON, night = true)
        fun frame(phase: Float): IntArray {
            bitmap.eraseColor(Color.TRANSPARENT)
            field.setMotionProgress(phase)
            field.draw(canvas)
            return IntArray(35 * 50) { bitmap.getPixel(it % 50 * 20 + 10, it / 50 * 20 + 10) }
        }
        try {
            field.setBounds(0, 0, 320, 700)
            field.draw(canvas)
            field.bounds = canvas.clipBounds
            val start = frame(0f)
            val halfway = frame(.5f)
            val end = frame(1f)
            assertTrue(start.all { Color.alpha(it) == 255 })
            assertTrue(start.indices.all { distance(start[it], end[it]) <= 1 })
            for (column in 0..4) {
                val strip = start.indices.filter { it % 50 / 10 == column }
                assertTrue("Motion reaches strip $column", strip.count { distance(start[it], halfway[it]) > 2 } > strip.size / 3)
            }
            // Adjacent samples should blend gradually across the unfolded screen.
            val largestStep = start.indices.filter { it % 50 != 0 }.maxOf { distance(start[it - 1], start[it]) }
            assertTrue("Maximum colour step was $largestStep", largestStep < 16)
            field.alpha = 96
            assertTrue("The same background can be translucent", frame(.25f).all { Color.alpha(it) in 95..97 })
        } finally {
            bitmap.recycle()
        }
    }

    private fun distance(a: Int, b: Int) = maxOf(kotlin.math.abs(Color.red(a) - Color.red(b)),
        kotlin.math.abs(Color.green(a) - Color.green(b)), kotlin.math.abs(Color.blue(a) - Color.blue(b)))

    @Test fun morningRevealBlendsGraduallyAndPreservesTheOnboardingFrame() {
        val bitmap = Bitmap.createBitmap(360, 570, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val field = BriefBlueBackground(BriefBlueTheme.MORNING, night = true).apply {
            bounds = canvas.clipBounds
            setMotionProgress(.2f)
        }
        try {
            fun sample() = listOf(bitmap.getPixel(60, 90), bitmap.getPixel(310, 180), bitmap.getPixel(90, 390))
            field.setUnlockProgress(0f)
            field.draw(canvas)
            val onboarding = sample()
            field.setBriefReveal(0f, fromOnboarding = true)
            field.draw(canvas)
            assertEquals("No change of material on Continue", onboarding, sample())
            val frames = (0..60).map { step ->
                field.setBriefReveal(step / 60f, fromOnboarding = false)
                field.draw(canvas)
                sample()
            }
            for (point in 0..2) {
                val colours = frames.map { it[point] }
                assertTrue("Visible gradual reveal at sample $point", colours.distinct().size > 25)
                assertTrue("No sudden colour change", colours.zipWithNext().all { (a, b) -> distance(a, b) <= 6 })
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun reviewStartsOnTheBriefFrameAndFadesToItsQuieterPalette() {
        for (width in listOf(360, 1000)) {
            val bitmap = Bitmap.createBitmap(width, 600, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            fun frame(field: BriefBlueBackground, progress: Float = 1f): IntArray {
                field.bounds = canvas.clipBounds
                field.setMotionProgress(.37f)
                field.setEntranceProgress(progress)
                field.draw(canvas)
                return IntArray(20 * 20) { bitmap.getPixel((it % 20 * 2 + 1) * width / 40, it / 20 * 30 + 15) }
            }
            try {
                for (dark in listOf(false, true)) for (theme in BriefBlueTheme.entries) {
                    val brief = frame(BriefBlueBackground(theme, dark))
                    val review = BriefBlueBackground(theme, dark, subdued = true)
                    val label = "$theme dark=$dark width=$width"
                    assertArrayEquals(label, brief, frame(review, 0f))
                    val middle = frame(review, .5f)
                    val end = frame(review)
                    assertFalse(label, brief.contentEquals(end))
                    assertTrue("Halfway colours should follow the same mesh for $label", middle.indices.all {
                        distance(middle[it], ColorUtils.blendARGB(brief[it], end[it], .5f)) <= 2
                    })
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun reviewMaterialIsDimmerInDarkModeAndQuieterInLightMode() {
        for (dark in listOf(false, true)) for (theme in BriefBlueTheme.entries) {
            fun render(quiet: Boolean) = Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888).also { bitmap ->
                BriefBlueBackground(theme, dark, subdued = quiet).apply {
                    setBounds(0, 0, 100, 200); setMotionProgress(.25f); draw(Canvas(bitmap))
                }
            }
            val main = render(false)
            val review = render(true)
            fun average(bitmap: Bitmap): Double {
                val pixels = IntArray(20_000)
                bitmap.getPixels(pixels, 0, 100, 0, 0, 100, 200)
                return pixels.map { if (dark) ColorUtils.calculateLuminance(it) else {
                    val channels = listOf(Color.red(it), Color.green(it), Color.blue(it))
                    (channels.max() - channels.min()).toDouble()
                } }.average()
            }
            assertTrue("Review backdrop stays subordinate: $theme/$dark", average(review) < average(main))
            main.recycle(); review.recycle()
        }
    }

    @Test fun dayPartsHaveDistinctPalettesAndTheSameMaterialBrightensContinuously() {
        val grid = Bitmap.createBitmap(1_000, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(grid)
        try {
            for ((row, dark) in listOf(false, true).withIndex()) {
                val averages = mutableListOf<DoubleArray>()
                BriefBlueTheme.entries.forEachIndexed { index, theme ->
                    val material = BriefBlueBackground(theme, dark).apply { setBounds(0, 0, 200, 400); setMotionProgress(.25f) }
                    fun frame(progress: Float) = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888).also {
                        material.setUnlockProgress(progress); material.draw(Canvas(it))
                    }
                    val locked = frame(0f)
                    val middle = frame(.5f)
                    val open = frame(1f)
                    try {
                        fun light(image: Bitmap) = ColorUtils.calculateLuminance(image.getPixel(100, 200))
                        assertTrue("Unlock has a real intermediate tone: $theme/$dark", light(locked) < light(middle) && light(middle) < light(open))
                        val pixels = IntArray(80_000)
                        open.getPixels(pixels, 0, 200, 0, 0, 200, 400)
                        val samples = (pixels.indices step 97).map { pixels[it] }
                        if (dark) {
                            assertTrue("White text stays legible across $theme",
                                samples.all { ColorUtils.calculateContrast(Color.WHITE, it) >= 4.5 })
                        } else {
                            assertTrue("Light blends stay bright across $theme",
                                samples.all { maxOf(Color.red(it), Color.green(it), Color.blue(it)) >= 235 })
                        }
                        val channels = listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)
                        assertTrue("Accents vary across multiple channels in $theme/$dark",
                            channels.count { samples.maxOf(it) - samples.minOf(it) >= 50 } >= 2)
                        averages += doubleArrayOf(pixels.sumOf { Color.red(it).toDouble() } / pixels.size,
                            pixels.sumOf { Color.green(it).toDouble() } / pixels.size,
                            pixels.sumOf { Color.blue(it).toDouble() } / pixels.size)
                        canvas.drawBitmap(open, index * 200f, row * 400f, null)
                        canvas.drawText(theme.name, index * 200f + 12, row * 400f + 24,
                            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) Color.WHITE else Color.BLACK; textSize = 18f })
                    } finally { locked.recycle(); middle.recycle(); open.recycle() }
                }
                for (a in averages.indices) for (b in a + 1 until averages.size) {
                    assertTrue("Day parts must differ in colour, not only glow position: $a/$b/$dark ${averages[a].toList()} ${averages[b].toList()}",
                        (0..2).maxOf { kotlin.math.abs(averages[a][it] - averages[b][it]) } > 10)
                }
            }
        } finally {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            java.io.File(context.getExternalFilesDir(null), "brief-day-part-palettes.png").outputStream().use {
                grid.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            grid.recycle()
        }
    }
}
