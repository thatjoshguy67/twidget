package com.tjg.twidget.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaAspectImageViewInstrumentedTest {
    @Test fun tallTweetDoesNotPaintOutsideItsCropWhenCapturedWithoutParentClipping() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val image = MediaAspectImageView(instrumentation.targetContext).apply { maximumMediaHeightPx = 40 }
            val source = Bitmap.createBitmap(40, 200, Bitmap.Config.ARGB_8888)
            val capture = Bitmap.createBitmap(80, 400, Bitmap.Config.ARGB_8888)
            try {
                source.eraseColor(Color.RED)
                Canvas(source).drawRect(0f, 90f, 40f, 110f, Paint().apply { color = Color.GREEN })
                image.setImageBitmap(source)
                image.measure(View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                image.layout(0, 0, 80, image.measuredHeight)
                // Replay just the image on a larger surface, as the toolbar blur can do.
                image.draw(Canvas(capture).apply { translate(0f, 180f) })
                assertEquals(Color.GREEN, capture.getPixel(40, 200))
                assertEquals("Above the thumbnail", Color.TRANSPARENT, capture.getPixel(40, 179))
                assertEquals("Below the thumbnail", Color.TRANSPARENT, capture.getPixel(40, 220))
            } finally {
                image.setImageDrawable(null)
                source.recycle()
                capture.recycle()
            }
        }
    }

    @Test fun mediaUsesOriginalRatioForFullWidthCardsAndFixedHeightGalleries() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val image = MediaAspectImageView(instrumentation.targetContext)
            for ((width, height) in listOf(400 to 200, 200 to 400, 300 to 300)) {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                image.setImageBitmap(bitmap)
                image.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                assertEquals(600 * height / width, image.measuredHeight)
                image.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(218, View.MeasureSpec.EXACTLY))
                assertEquals((218f * width / height).toInt(), image.measuredWidth)
                bitmap.recycle()
            }
        }
    }
}
