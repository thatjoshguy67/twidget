package com.tjg.twidget.ui

import android.content.res.Configuration
import android.graphics.Insets
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout
import com.tjg.twidget.R
import dev.oneuiproject.oneui.popover.PopOverOptions
import dev.oneuiproject.oneui.popover.PopOverSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xmlpull.v1.XmlPullParser

class DesktopCaptionInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun window(width: Int, height: Int, smallest: Int): ContextThemeWrapper {
        val configuration = Configuration().apply {
            screenWidthDp = width
            screenHeightDp = height
            smallestScreenWidthDp = smallest
            densityDpi = 160
            orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        }
        return ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(configuration), R.style.Theme_Twidget)
    }

    @Test fun coverInnerTabletAndSplitWindowsKeepTheirDashboardResourcesAndGrid() {
        instrumentation.runOnMainSync {
            fun check(width: Int, height: Int, smallest: Int, rail: Boolean, columns: Int) {
                val context = window(width, height, smallest)
                context.resources.getLayout(R.layout.activity_main).use { xml ->
                    while (xml.next() != XmlPullParser.START_TAG) {
                        check(xml.eventType != XmlPullParser.END_DOCUMENT)
                    }
                    assertEquals(if (rail) ResponsivePaneLayout::class.java.name else DrawerLayout::class.java.name, xml.name)
                }
                val list = DashboardRecyclerView(context)
                list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                assertEquals(columns, list.columnCount)
            }
            check(390, 840, 390, false, 2)
            check(840, 760, 760, true, 4)
            check(1384, 935, 935, true, 4)
            check(480, 935, 480, false, 2)
        }
    }

    @Test fun desktopOnlyChangesTheSizeAndRetainsTheNativeSideAnchors() {
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(390 to 840, 840 to 760, 1384 to 935, 400 to 612)) {
                val context = window(width, height, minOf(width, height))
                for (side in PopOverSide.entries) {
                    val original = when (side) {
                        PopOverSide.LEFT -> PopOverOptions.centerLeftAnchored(context)
                        PopOverSide.RIGHT -> PopOverOptions.centerRightAnchored(context)
                    }
                    assertEquals(original, sidePopOverOptions(context, side, desktop = false))
                    assertEquals(original.copy(popOverSize = PopOverSize(909, 400, 909, 400)),
                        sidePopOverOptions(context, side, desktop = true))
                }
            }
        }
    }

    @Test @SdkSuppress(minSdkVersion = 35)
    fun compactDrawerOverlaysTheCaptionAndRestoresItsSizeAfterResize() {
        instrumentation.runOnMainSync {
            val context = window(418, 978, 418)
            val root = DrawerLayout(context).apply { id = R.id.dashboard_root }
            val content = CoordinatorLayout(context)
            val appBar = AppBarLayout(context).apply { id = View.generateViewId() }
            val collapsing = CollapsingToolbarLayout(context)
            val panel = FrameLayout(context).apply { id = com.google.android.material.R.id.responsive_pane_drawer }
            root.addView(content, DrawerLayout.LayoutParams(-1, -1))
            content.addView(appBar, CoordinatorLayout.LayoutParams(-1, -2))
            appBar.addView(collapsing, AppBarLayout.LayoutParams(-1, -1))
            collapsing.addView(Toolbar(context), FrameLayout.LayoutParams(-1, 64))
            root.addView(panel, DrawerLayout.LayoutParams(300, -1, android.view.Gravity.START))
            SeslToolbarCompatibility.install(root)
            val caption = WindowInsets.Type.captionBar()
            fun check(width: Int, controls: Rect?, expectedWidth: Int, top: Int, rtl: Boolean = false) {
                panel.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                val desktop = controls?.let {
                    WindowInsetsCompat.toWindowInsetsCompat(WindowInsets.Builder()
                        .setFrame(width, 978).setVisible(caption, true)
                        .setInsets(caption, Insets.of(0, 68, 0, 0)).setBoundingRects(caption, listOf(it)).build())
                }
                SeslToolbarCompatibility.applyTopInset(root, if (desktop == null) 28 else 68, desktop)
                SeslToolbarCompatibility.applyDrawerBottomInset(root, 12)
                val params = panel.layoutParams as DrawerLayout.LayoutParams
                assertEquals(expectedWidth, params.width)
                assertEquals(top, params.topMargin)
                assertEquals(if (desktop == null) 0 else 10, params.marginStart)
                assertEquals(if (desktop == null) 20 else 22, params.bottomMargin)
            }
            check(418, Rect(282, 0, 418, 68), 272, 10)
            check(360, Rect(224, 0, 360, 68), 214, 10)
            check(439, Rect(303, 0, 439, 68), 293, 10)
            check(500, Rect(364, 0, 500, 68), 300, 10)
            check(418, Rect(0, 0, 136, 68), 300, 78)
            check(418, Rect(0, 0, 136, 68), 272, 10, rtl = true)
            check(418, null, 300, 36)
        }
    }

    @Test @SdkSuppress(minSdkVersion = 35)
    fun narrowDashboardSharesTheCaptionWithoutCoveringWindowButtons() {
        instrumentation.runOnMainSync {
            for (width in listOf(360, 418, 436)) {
                val context = window(width, 978, width)
                val root = CoordinatorLayout(context).apply { id = R.id.dashboard_root }
                val appBar = AppBarLayout(context).apply { id = View.generateViewId() }
                val collapsing = CollapsingToolbarLayout(context)
                val toolbar = Toolbar(context).apply {
                    title = "Name"
                    subtitle = "@short"
                }
                root.addView(appBar, CoordinatorLayout.LayoutParams(-1, -2))
                appBar.addView(collapsing, AppBarLayout.LayoutParams(-1, -1))
                collapsing.addView(toolbar, FrameLayout.LayoutParams(-1, 64))
                SeslToolbarCompatibility.install(root)
                val floating = toolbar.parent as View
                val header = appBar.getTag(R.id.sesl_desktop_caption) as DesktopCaption
                val caption = WindowInsets.Type.captionBar()
                fun layout(controls: Rect) {
                    val desktop = WindowInsetsCompat.toWindowInsetsCompat(WindowInsets.Builder()
                        .setFrame(width, 978).setVisible(caption, true)
                        .setInsets(caption, Insets.of(0, 68, 0, 0)).setBoundingRects(caption, listOf(controls)).build())
                    SeslToolbarCompatibility.applyTopInset(root, 68, desktop)
                    repeat(2) {
                        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(978, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, width, 978)
                        floating.viewTreeObserver.dispatchOnGlobalLayout()
                    }
                }
                val right = Rect(width - 136, 0, width, 68)
                layout(right)
                assertEquals(68, appBar.layoutParams.height)
                assertEquals(136, floating.paddingRight)
                assertTrue(header.isDragArea(100, 32))
                assertFalse(header.isDragArea(width - 1, 32))
                fun assertLabels(visibility: Int) {
                    assertEquals(visibility, toolbar.titleTextView?.visibility)
                    assertEquals(visibility, toolbar.subtitleTextView?.visibility)
                }
                assertLabels(View.VISIBLE)
                toolbar.title = "Long display name ".repeat(8)
                layout(right)
                assertLabels(View.INVISIBLE)
                toolbar.title = "Name"
                toolbar.subtitle = "Very long subtitle ".repeat(8)
                layout(right)
                assertLabels(View.INVISIBLE)
                toolbar.subtitle = "@short"
                layout(Rect(0, 0, 136, 68))
                assertLabels(View.VISIBLE)
                assertEquals(136, floating.paddingLeft)
                assertEquals(0, floating.paddingRight)
                assertFalse(header.isDragArea(100, 32))
                layout(Rect(200, 0, width, 68))
                assertEquals(68, appBar.paddingTop)
                assertFalse(header.isDragArea(100, 32))
            }
        }
    }

    @Test @SdkSuppress(minSdkVersion = 35)
    fun leavingDesktopRestoresTabletToolbarAndRemovesCaptionClearance() {
        instrumentation.runOnMainSync {
            val context = window(1384, 935, 935)
            val root = CoordinatorLayout(context).apply { id = R.id.dashboard_root }
            val appBar = AppBarLayout(context).apply { id = View.generateViewId() }
            val collapsing = CollapsingToolbarLayout(context)
            val toolbar = Toolbar(context)
            root.addView(appBar, CoordinatorLayout.LayoutParams(-1, -2))
            appBar.addView(collapsing, AppBarLayout.LayoutParams(-1, -1))
            collapsing.addView(toolbar, FrameLayout.LayoutParams(-1, 64))
            SeslToolbarCompatibility.install(root)
            val floating = toolbar.parent as View
            fun measure() {
                root.measure(View.MeasureSpec.makeMeasureSpec(1384, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(935, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 1384, 935)
                // Detached test views each have their own observer until attached to a window.
                floating.viewTreeObserver.dispatchOnGlobalLayout()
            }
            val caption = WindowInsets.Type.captionBar()
            val desktop = WindowInsetsCompat.toWindowInsetsCompat(WindowInsets.Builder()
                .setFrame(1384, 935).setVisible(caption, true).setInsets(caption, Insets.of(0, 68, 0, 0))
                .setBoundingRects(caption, listOf(Rect(1248, 0, 1384, 68))).build())
            SeslToolbarCompatibility.applyTopInset(root, 68, desktop)
            measure()
            assertTrue(SeslToolbarCompatibility.hasDesktopCaption(appBar))
            assertEquals("Floating toolbar ${floating.width} × ${floating.height}", 136, floating.paddingRight)
            val header = appBar.getTag(R.id.sesl_desktop_caption) as DesktopCaption
            assertTrue(header.isDragArea(120, 32))
            assertFalse(header.isDragArea(120, 68))
            assertFalse(header.isDragArea(1248, 32))
            floating.systemGestureExclusionRects = listOf(Rect(1080, 0, 1140, 60))
            assertFalse(header.isDragArea(1100, 32))
            assertTrue(header.isDragArea(1079, 32))
            // Simulate the One UI wrapper resetting the app bar on a desktop window move.
            val compactHeight = appBar.layoutParams.height
            appBar.seslSetCustomHeightProportion(false, 0f)
            root.dispatchConfigurationChanged(Configuration(context.resources.configuration))
            assertEquals("Keep the compact height before the next layout", compactHeight, appBar.layoutParams.height)
            SeslToolbarCompatibility.applyTopInset(root, 28)
            measure()
            assertFalse(SeslToolbarCompatibility.hasDesktopCaption(appBar))
            assertFalse(header.isDragArea(120, 12))
            assertEquals(28, appBar.paddingTop)
            assertEquals(0, floating.paddingRight)
            assertEquals(DashboardLayoutPolicy.MAX_CONTENT_WIDTH_DP, floating.measuredWidth)
            assertTrue(floating.systemGestureExclusionRects.isEmpty())
        }
    }
}
