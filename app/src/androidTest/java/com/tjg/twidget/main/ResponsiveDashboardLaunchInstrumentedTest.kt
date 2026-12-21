package com.tjg.twidget.main

import android.graphics.Rect
import android.view.View
import android.widget.GridLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout
import com.tjg.twidget.R
import dev.oneuiproject.oneui.design.R as DesignR
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResponsiveDashboardLaunchInstrumentedTest {
    @Test fun nativeUpdateDotFollowsDrawerAndSettingsAfterHeaderRefresh() = withDashboardTestLayout { context ->
        val prefs = context.getSharedPreferences(com.tjg.twidget.data.TwidgetStore.PREFS, 0)
        val saved = listOf("one_ui_sans_flex_new", "update_available", "debug_fake_update")
            .associateWith { prefs.all[it] as? Boolean }
        try {
            prefs.edit().putBoolean("one_ui_sans_flex_new", true).putBoolean("update_available", false)
                .putBoolean("debug_fake_update", false).commit()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val opened = java.util.concurrent.CountDownLatch(1)
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    activity.drawerController.renderHeader()
                    val rail = activity.findViewById<View>(DesignR.id.navRailDrawerButtonBadge)
                    if (activity.findViewById<View>(R.id.dashboard_root) is ResponsivePaneLayout) {
                        assertTrue(rail.getGlobalVisibleRect(Rect()))
                        assertNotNull(rail.background)
                    } else {
                        val toolbar = activity.findViewById<androidx.appcompat.widget.Toolbar>(DesignR.id.toolbarlayout_main_toolbar)
                        val icon = toolbar.navigationIcon as android.graphics.drawable.LayerDrawable
                        assertEquals(2, icon.numberOfLayers)
                    }
                    val gear = activity.findViewById<View>(DesignR.id.oui_des_drawer_header_button)
                    gear.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            val bounds = Rect()
                            if (gear.getGlobalVisibleRect(bounds) && bounds.width() == gear.width) {
                                gear.viewTreeObserver.removeOnPreDrawListener(this)
                                opened.countDown()
                            }
                            return true
                        }
                    })
                    activity.drawerController.setDrawerOpen(true, false)
                }
                assertTrue("Drawer fully opened", opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val gear = activity.findViewById<View>(DesignR.id.oui_des_drawer_header_button)
                    val dot = activity.findViewById<View>(DesignR.id.oui_des_drawer_header_button_badge)
                    val visible = Rect()
                    assertTrue("Badge $dot, gear $gear", dot.getGlobalVisibleRect(visible))
                    assertEquals(dot.width, visible.width())
                    assertEquals(dot.height, visible.height())
                    assertTrue(dot.top > gear.top && dot.bottom < gear.bottom)
                    assertTrue(dot.left > gear.left && dot.right < gear.right)
                    assertNotNull(dot.background)
                    prefs.edit().putBoolean("one_ui_sans_flex_new", false).putBoolean("update_available", true).apply()
                    activity.drawerController.updateNavigationBadge()
                    assertEquals(com.tjg.twidget.env.BuildVars.IN_APP_UPDATES, dot.visibility == View.VISIBLE)
                    prefs.edit().putBoolean("update_available", false).apply()
                    activity.drawerController.renderHeader()
                    assertFalse(dot.isShown)
                }
            }
        } finally {
            prefs.edit().apply {
                saved.forEach { (key, value) -> if (value == null) remove(key) else putBoolean(key, value) }
            }.commit()
        }
    }

    @Test fun nativeDrawerPreservesCardGeometry() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            val expanded = java.util.concurrent.CountDownLatch(1)
            var width = 0
            var cardWidth = 0
            scenario.onActivity { activity ->
                assertFalse("Dashboard header starts collapsed", activity.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.main_toolbar_layout).isExpanded)
                val grid = activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content)
                assertNotNull(grid)
                assertEquals(com.tjg.twidget.ui.DashboardLayoutPolicy.columns(
                    activity.resources.configuration.smallestScreenWidthDp,
                    ((grid.width - grid.paddingLeft - grid.paddingRight) / activity.resources.displayMetrics.density).toInt()), grid.columnCount)
                assertTrue(grid.childCount > 0)
                val menu = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.drawer_nav)
                assertEquals("Accounts, native group divider and add-account item",
                    com.tjg.twidget.data.TwidgetStore.accounts(activity).size + 2, menu.adapter!!.itemCount)
                width = grid.width
                cardWidth = grid.dashboardCardChildren().first().width
                val height = grid.dashboardCardChildren().first().height
                for (i in grid.dashboardCardChildren().indices) assertEquals(height, grid.dashboardCardChildren()[i].height)
                if (activity.findViewById<View>(R.id.dashboard_root) is ResponsivePaneLayout) {
                    assertTrue(activity.findViewById<View>(dev.oneuiproject.oneui.design.R.id.navRailDrawerButton)
                        .getGlobalVisibleRect(Rect()))
                }
                val drawer = activity.findViewById<View>(com.google.android.material.R.id.responsive_pane_drawer)
                val pane = activity.findViewById<View>(R.id.dashboard_root) as? ResponsivePaneLayout
                com.tjg.twidget.ui.SeslSurfaceHighlight.applyTo(drawer)
                assertNotNull("Native drawer surface receives the SESL 9.5 rim", drawer.foreground)
                assertEquals("Collapsed rail remains transparent", if (pane != null) 0 else 255, drawer.foreground.alpha)
                val expected = pane?.getPaneConfig(com.google.android.material.oneui.responsivepane.model.PaneState.OPENED)?.width ?: drawer.width
                drawer.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                    if (right - left == expected) expanded.countDown()
                }
                activity.drawerController.setDrawerOpen(true, false)
                if (drawer.width == expected) expanded.countDown()
            }
            assertTrue("Native expanded drawer must finish layout", expanded.await(5, java.util.concurrent.TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val grid = activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content)
                assertTrue(activity.drawerController.isDrawerOpen)
                val drawer = activity.findViewById<View>(com.google.android.material.R.id.responsive_pane_drawer)
                assertEquals("Expanded drawer shows the complete rim", 255, drawer.foreground.alpha)
                val root = activity.findViewById<View>(R.id.dashboard_root)
                val safe = androidx.core.view.ViewCompat.getRootWindowInsets(root)!!.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                val gap = activity.resources.getDimensionPixelSize(R.dimen.dashboard_drawer_surface_gap)
                val position = IntArray(2).also(drawer::getLocationOnScreen)
                val origin = IntArray(2).also(root::getLocationOnScreen)
                assertTrue("Floating drawer leaves a start-edge gap", if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                    position[0] + drawer.width <= origin[0] + root.width - safe.right - gap
                    else position[0] >= origin[0] + safe.left + gap)
                assertTrue("Floating drawer clears the status bar with a gap", position[1] >= origin[1] + safe.top + gap)
                assertTrue("Floating drawer clears navigation with a gap",
                    position[1] + drawer.height <= origin[1] + root.height - safe.bottom - gap)
                assertEquals(width, grid.width)
                assertEquals(cardWidth, grid.dashboardCardChildren().first().width)
                assertTrue(activity.findViewById<View>(dev.oneuiproject.oneui.design.R.id.oui_des_drawer_header_button)
                    .getGlobalVisibleRect(Rect()))
                activity.drawerController.setDrawerOpen(false, false)
            }
        }
    }
}
