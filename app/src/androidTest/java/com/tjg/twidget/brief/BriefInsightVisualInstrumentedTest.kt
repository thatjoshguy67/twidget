package com.tjg.twidget.brief

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BriefInsightVisualInstrumentedTest {
    @Test fun everyInsightMeasuresAndRendersAtCoverAndInnerColumnWidths() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = BriefSnapshot(username = "preview", generatedAt = 1_800_000_000_000L,
            sourceSyncedAt = 0, analyticsCachedAt = 0, followerScanCompletedAt = 0, followers = 0,
            following = 0, posts = 0, followersToday = 0, followersWeek = 0, topFollowerRanks = emptyMap(), cards = emptyList())
        val cards = BriefInsightPreview.snapshot(BriefStrings.from(context), source).cards
        instrumentation.runOnMainSync {
            for (widthDp in listOf(300, 392, 520)) for (card in cards) {
                val view = BriefInsightViews.create(context, card) { fail("Preview must not invoke actions") }
                val width = BriefReviewViews.dp(context, widthDp)
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                view.layout(0, 0, width, view.measuredHeight)
                assertTrue("${card.type} must have content", view.height > 0)
                if (widthDp == 392) assertTrue("${card.type} should remain compact", view.height <= BriefReviewViews.dp(context, 260))
                fun checkText(item: View) {
                    if (item is TextView && item.text.isNotBlank()) {
                        assertTrue("${card.type}: ${item.text} must have visible width", item.width > item.paddingLeft + item.paddingRight)
                        assertEquals("${card.type}: ${item.text} must not be ellipsized", 0,
                            (0 until (item.layout?.lineCount ?: 0)).sumOf { item.layout.getEllipsisCount(it) })
                    }
                    if (item is ViewGroup) for (i in 0 until item.childCount) checkText(item.getChildAt(i))
                }
                checkText(view)
                val bitmap = Bitmap.createBitmap(width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                if (widthDp == 392) {
                    val accents = when (card.type) {
                        BriefCardType.CONVERSATION_PULSE -> listOf(R.color.interaction_replies_color, R.color.interaction_quotes_color)
                        BriefCardType.CONTENT_PATTERN, BriefCardType.TOPIC_SPOTLIGHT -> listOf(R.color.compare_views_color)
                        BriefCardType.WEEKLY_RECAP -> listOf(R.color.interaction_original_color)
                        else -> emptyList()
                    }
                    val pixels = IntArray(width * view.height)
                    bitmap.getPixels(pixels, 0, width, 0, 0, width, view.height)
                    for (id in accents) {
                        val accent = context.getColor(id)
                        assertTrue("${card.type} missing ${context.resources.getResourceEntryName(id)}", pixels.any {
                            kotlin.math.abs(Color.red(it) - Color.red(accent)) <= 6 &&
                                kotlin.math.abs(Color.green(it) - Color.green(accent)) <= 6 &&
                                kotlin.math.abs(Color.blue(it) - Color.blue(accent)) <= 6
                        })
                    }
                    val directory = java.io.File(context.cacheDir, "brief-insight-previews").apply { mkdirs() }
                    java.io.File(directory, "${card.type.name}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                bitmap.recycle()
            }
        }
    }
}
