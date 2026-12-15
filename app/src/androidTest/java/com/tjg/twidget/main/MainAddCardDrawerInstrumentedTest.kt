package com.tjg.twidget.main

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.MotionEvent
import android.view.InputDevice
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import android.os.SystemClock
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.tjg.twidget.R
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.DashboardRecyclerView
import com.tjg.twidget.ui.setCardCornerRadius
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class MainAddCardDrawerInstrumentedTest {
    @Test fun addCardFloatsAboveNavigationOnlyWhileEditing() = withDashboardTestLayout { context ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        TwidgetStore.saveDashboardCards(context, listOf("posts", "likes", "following", "followers",
            "follower_ratio", "post_rate", "engagement_mix", "avg_views", "avg_engagements"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun transition(show: Boolean, change: (MainEditModeController) -> Unit) {
                scenario.onActivity { activity ->
                    val fab = activity.findViewById<View>(R.id.dashboard_add_card)
                    val actions = activity.findViewById<View>(R.id.dashboard_edit_actions)
                    change(activity.editModeController)
                    assertEquals(show, fab.isClickable)
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        // Seek deterministically even when the emulator drops frames during layout.
                        val motion = actions.getTag(R.id.dashboard_mode_transition) as ValueAnimator
                        assertTrue(motion.isStarted)
                        motion.setCurrentFraction(.45f)
                        assertTrue(fab.isShown && actions.alpha in 0.001f..0.999f)
                        val container = activity.findViewById<View>(R.id.dashboard_add_card_motion)
                        assertTrue(container.translationY > 0f && container.scaleX < 1f)
                        motion.end()
                    }
                    assertEquals(show, fab.isShown)
                }
            }
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<View>(R.id.dashboard_add_card).isShown)
            }
            transition(true) { it.setEditMode(true) }
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.findViewById<View>(R.id.dashboard_root)
                val fab = activity.findViewById<ExtendedFloatingActionButton>(R.id.dashboard_add_card)
                assertTrue(fab.isShown)
                assertEquals(activity.getString(R.string.add_card), fab.text.toString())
                assertNotNull(fab.icon)
                assertEquals(activity.getColor(R.color.oneui_accent), fab.backgroundTintList?.defaultColor)
                fun checkPress(pressed: Boolean, expectedScale: Float) {
                    fab.isPressed = pressed
                    fab.jumpDrawablesToCurrentState()
                    assertEquals(expectedScale, fab.scaleX, .001f)
                    assertEquals(expectedScale, fab.scaleY, .001f)
                }
                checkPress(true, .96f)
                checkPress(false, 1f)
                val rect = Rect()
                assertTrue(fab.getGlobalVisibleRect(rect))
                assertEquals(fab.height, rect.height())
                assertEquals(fab.width, rect.width())
                val bounds = Rect().also { activity.findViewById<View>(R.id.main_toolbar_layout).getGlobalVisibleRect(it) }
                val nav = androidx.core.view.ViewCompat.getRootWindowInsets(root)!!
                    .getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
                assertEquals(bounds.exactCenterX(), rect.exactCenterX(), 1f)
                assertEquals("FAB clears system navigation", (bounds.bottom - nav - activity.dp(12)).toFloat(), rect.bottom.toFloat(), 2f)
                val grid = activity.findViewById<View>(R.id.dashboard_content)
                val fade = activity.findViewById<View>(R.id.dashboard_edit_actions)
                assertTrue("Fade extends above the button", fade.height >= fab.height + nav + activity.dp(64))
                assertNotNull(fade.background)
                assertTrue("Last card clears the button", grid.paddingBottom >= bounds.bottom - rect.top)
            }
            transition(false) { it.beginDashboardDrag(DashboardCardType.POSTS, null) }
            transition(true) { it.finishDashboardDrag(false) }
            scenario.onActivity { activity ->
                val actions = activity.findViewById<View>(R.id.dashboard_edit_actions)
                if (ValueAnimator.areAnimatorsEnabled()) {
                    activity.editModeController.beginDashboardDrag(DashboardCardType.POSTS, null)
                    val leaving = actions.getTag(R.id.dashboard_mode_transition) as ValueAnimator
                    leaving.setCurrentFraction(.45f)
                    val alpha = actions.alpha
                    activity.editModeController.finishDashboardDrag(false)
                    assertEquals("Reversal preserves opacity", alpha, actions.alpha, .001f)
                    assertFalse(leaving.isStarted)
                    (actions.getTag(R.id.dashboard_mode_transition) as ValueAnimator).end()
                }
                assertTrue(activity.findViewById<View>(R.id.dashboard_add_card).performClick())
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val catalogue = windowViews().first { it.isShown && it.contentDescription == activity.getString(R.string.add_cards_title) }
                val window = catalogue.rootView.layoutParams as android.view.WindowManager.LayoutParams
                val standard = requireNotNull(androidx.appcompat.app.AlertDialog.Builder(activity).create().window)
                // Android applies the dialog theme's window attributes when decor is installed.
                standard.decorView
                assertNotEquals(0, standard.attributes.windowAnimations)
                assertEquals(standard.attributes.windowAnimations, window.windowAnimations)
                val sheet = catalogue.rootView.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                assertEquals(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED, behavior.state)
            }
            transition(false) { it.setEditMode(false) }
        }
    }

    @Test fun darkEditShadowRemainsVisibleAgainstBlack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val configuration = android.content.res.Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
            val darkContext = context.createConfigurationContext(configuration)
            val density = darkContext.resources.displayMetrics.density
            fun dp(value: Int) = (value * density).toInt()
            val shadow = com.tjg.twidget.ui.CardShadowView(darkContext, dp(20).toFloat())
            shadow.layout(0, 0, dp(172), dp(152))
            val bitmap = Bitmap.createBitmap(shadow.width, shadow.height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLACK)
            shadow.draw(Canvas(bitmap))
            assertTrue("Dark shadow is visible just outside the card",
                Color.red(bitmap.getPixel(dp(32), dp(76))) > 0)
            assertEquals("Compact shadow stays clear of the distant clipping edge", Color.BLACK,
                bitmap.getPixel(dp(16), dp(76)))
            bitmap.recycle()
        }
    }

    @Test fun drawerShowsPreviewsAndAddsCardsWithoutDuplicates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var gestureDownTime = 0L
        fun cancelTouch() {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        cancelTouch()
        fun touch(action: Int, x: Float, y: Float) {
            if (action == MotionEvent.ACTION_DOWN) gestureDownTime = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(gestureDownTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
            event.recycle()
        }
        val context = instrumentation.targetContext
        fun observeTransition(activity: MainActivity, appears: Boolean): CountDownLatch {
            val observed = CountDownLatch(1)
            val grid = activity.findViewById<ViewGroup>(R.id.dashboard_content)
            // Only wrappers already on screen can animate a transition. A recycled
            // tile joining midway is bound directly in its destination state.
            val original = grid.dashboardCardChildren().filterIsInstance<ViewGroup>()
                .filter { it.getGlobalVisibleRect(Rect()) }.associateWith { it.tag }
            val sampled = mutableSetOf<View>()
            val target = if (appears) .97f else 1f
            val fadingShadows = mutableSetOf<View>()
            lateinit var listener: android.view.ViewTreeObserver.OnPreDrawListener
            listener = android.view.ViewTreeObserver.OnPreDrawListener {
                val cards = original.keys.filter { it.parent === grid && it.tag == original[it] &&
                    it.getTag(R.id.dashboard_card_held) != true }
                for (card in cards) {
                    if (card.getTag(R.id.dashboard_motion_editing) != appears) continue
                    val motion = card.getTag(R.id.dashboard_mode_transition) as? ValueAnimator
                    if (card !in sampled && motion?.isRunning == true && movesSmoothly(card, motion, target)) {
                        sampled.add(card)
                    }
                    val shadow = card.getChildAt(0)
                    if (shadow is com.tjg.twidget.ui.CardShadowView && shadow.alpha in 0.001f..0.999f)
                        fadingShadows.add(card)
                }
                if (cards.isNotEmpty() && cards.all { it in sampled && it.scaleX == target &&
                        it.scaleY == target && (!appears || it in fadingShadows) }) {
                    observed.countDown()
                    grid.viewTreeObserver.removeOnPreDrawListener(listener)
                }
                true
            }
            grid.viewTreeObserver.addOnPreDrawListener(listener)
            grid.postDelayed({ if (grid.viewTreeObserver.isAlive) grid.viewTreeObserver.removeOnPreDrawListener(listener) },
                ViewConfiguration.getLongPressTimeout() + 2000L)
            return observed
        }
        val prefs = context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
        val saved = prefs.all
        try {
            prefs.edit().clear().putBoolean("onboarded", true).putString("username", "drawer_test")
                .putBoolean("refresh_on_launch", false).commit()
            TwidgetStore.saveStats(context, ProfileStats("Preview account", "drawer_test", 7813, 344, 490, 17000))
            // Include optional cards such as Unfollows so only the four fixtures are available.
            val cards = TwidgetStore.AVAILABLE_DASHBOARD_CARDS.filterNot {
                it in setOf(DashboardCardType.FOLLOWERS.id, DashboardCardType.FOLLOWING.id,
                    DashboardCardType.MILESTONE.id, DashboardCardType.DAILY_STREAK.id)
            }
            TwidgetStore.dashboardCards(context) // Complete first-run migrations before hiding fixture cards.
            TwidgetStore.saveDashboardCards(context, cards)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                SystemClock.sleep(600)
                scenario.onActivity { activity ->
                    val tweetBackground = androidx.appcompat.content.res.AppCompatResources.getDrawable(
                        activity, R.drawable.metric_card_clickable_bg,
                    )!!.mutate() as android.graphics.drawable.RippleDrawable
                    val radius = activity.dp(28).toFloat()
                    tweetBackground.setCardCornerRadius(radius)
                    for (layer in 0 until tweetBackground.numberOfLayers) {
                        assertEquals("Tweet surface and ripple mask match the edit border",
                            radius, (tweetBackground.getDrawable(layer) as android.graphics.drawable.GradientDrawable).cornerRadius, 0f)
                    }
                }
                instrumentation.runOnMainSync {
                    val button = windowViews().filterIsInstance<android.widget.Button>().first {
                        it.text.toString() == context.getString(R.string.top_followers_enable_shared_history)
                    }
                    assertTrue("Shared-history label fits with horizontal padding",
                        button.paint.measureText(button.text.toString()) + button.compoundPaddingLeft +
                            button.compoundPaddingRight <= button.width + 1)
                }
                scenario.onActivity { activity ->
                    activity.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.main_toolbar_layout)
                        .setExpanded(false, animate = false)
                }
                SystemClock.sleep(150)
                scenario.onActivity { activity ->
                    val scroll = activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content)
                    val appBar = allViews(activity.findViewById(android.R.id.content))
                        .filterIsInstance<com.google.android.material.appbar.AppBarLayout>().first()
                    scroll.startNestedScroll(androidx.core.view.ViewCompat.SCROLL_AXIS_VERTICAL)
                    val consumed = IntArray(2)
                    scroll.dispatchNestedPreScroll(0, appBar.height * 2, consumed, null)
                    scroll.scrollBy(0, activity.dp(300))
                    scroll.stopNestedScroll()
                }
                SystemClock.sleep(300)
                val positionBeforeOverflow = IntArray(2)
                var profileIcon: android.graphics.drawable.Drawable? = null
                var noticesIcon: android.graphics.drawable.Drawable? = null
                scenario.onActivity { activity ->
                    val toolbar = activity.findViewById<androidx.appcompat.widget.Toolbar>(
                        dev.oneuiproject.oneui.design.R.id.toolbarlayout_main_toolbar)
                    activity.onPrepareOptionsMenu(toolbar.menu)
                    val heading = allViews(toolbar).filterIsInstance<TextView>().first { it.text == toolbar.title }
                    assertEquals("Scrolled tablet heading is hidden before opening overflow", 0f, heading.alpha, 0.01f)
                    profileIcon = toolbar.menu.findItem(R.id.menu_open_profile).icon
                    noticesIcon = toolbar.menu.findItem(R.id.menu_notices).icon
                    activity.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren().first().getLocationInWindow(positionBeforeOverflow)
                    assertTrue("Overflow opens", toolbar.showOverflowMenu())
                }
                SystemClock.sleep(250)
                scenario.onActivity { activity ->
                    val toolbar = activity.findViewById<androidx.appcompat.widget.Toolbar>(
                        dev.oneuiproject.oneui.design.R.id.toolbarlayout_main_toolbar)
                    activity.onPrepareOptionsMenu(toolbar.menu)
                    val heading = allViews(toolbar).filterIsInstance<TextView>().first { it.text == toolbar.title }
                    assertEquals("Opening overflow keeps the tablet heading hidden", 0f, heading.alpha, 0.01f)
                    assertSame("Preparing overflow retains the profile icon", profileIcon, toolbar.menu.findItem(R.id.menu_open_profile).icon)
                    assertSame("Preparing overflow retains the notices icon", noticesIcon, toolbar.menu.findItem(R.id.menu_notices).icon)
                    val position = IntArray(2)
                    activity.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren().first().getLocationInWindow(position)
                    assertArrayEquals("Opening overflow does not shift dashboard content", positionBeforeOverflow, position)
                    toolbar.hideOverflowMenu()
                }
                SystemClock.sleep(150)
                scenario.onActivity { activity ->
                    val toolbar = activity.findViewById<androidx.appcompat.widget.Toolbar>(
                        dev.oneuiproject.oneui.design.R.id.toolbarlayout_main_toolbar)
                    val heading = allViews(toolbar).filterIsInstance<TextView>().first { it.text == toolbar.title }
                    assertEquals("Closing overflow keeps the tablet heading hidden", 0f, heading.alpha, 0.01f)
                    activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content).apply {
                        scrollToPosition(requireNotNull(adapter).itemCount - 1)
                    }
                    activity.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.main_toolbar_layout)
                        .setExpanded(false, animate = false)
                }
                instrumentation.waitForIdleSync()
                lateinit var entryObserved: CountDownLatch
                var normalVerticalMargins = 0 to 0
                scenario.onActivity {
                    assertTrue("Bottom edit button is available in normal mode",
                        it.findViewById<View>(R.id.dashboard_edit_button).isShown)
                    entryObserved = observeTransition(it, appears = true)
                    val params = it.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren().first().layoutParams as ViewGroup.MarginLayoutParams
                    normalVerticalMargins = params.topMargin to params.bottomMargin
                    it.findViewById<View>(R.id.dashboard_edit_button).performClick()
                    assertTrue("Bottom button enters edit mode", it.editModeController.editMode)
                    assertEquals(View.GONE, it.findViewById<View>(R.id.dashboard_edit_button).visibility)
                }
                assertTrue("Every card shrinks smoothly and fades in its shadow", entryObserved.await(2, TimeUnit.SECONDS))
                scenario.onActivity {
                    val params = it.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren().first().layoutParams as ViewGroup.MarginLayoutParams
                    assertEquals("Edit mode adds no extra vertical spacing", normalVerticalMargins, params.topMargin to params.bottomMargin)
                }
                scenario.onActivity { it.editModeController.setEditMode(false) }
                SystemClock.sleep(250)
                scenario.onActivity { activity ->
                    assertFalse("Leaving edit mode preserves the compact header",
                        activity.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.main_toolbar_layout).isExpanded)
                }
                var editContentClicks = 0
                val editTapBounds = Rect()
                scenario.onActivity { it.editModeController.setEditMode(true) }
                // RecyclerView binds edit controls on the next layout, changing the child indices.
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val wrapper = activity.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren().first() as ViewGroup
                    val content = wrapper.children.single { it.getTag(R.id.dashboard_card_content) == true }
                    content.setOnClickListener { editContentClicks++ }
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, content.importantForAccessibility)
                    assertTrue("Edited card has laid out before tapping", content.getGlobalVisibleRect(editTapBounds))
                }
                touch(MotionEvent.ACTION_DOWN, editTapBounds.centerX().toFloat(), editTapBounds.centerY().toFloat())
                touch(MotionEvent.ACTION_UP, editTapBounds.centerX().toFloat(), editTapBounds.centerY().toFloat())
                scenario.onActivity { activity ->
                    assertEquals("Edit mode taps cannot activate card content", 0, editContentClicks)
                    activity.editModeController.showAddCardDialog()
                }
                SystemClock.sleep(500)
                var anchoredBottom = 0
                var compactHeight = 0
                var intermediateHeight = 0
                // Sample the actual section animator even if the emulator skips a frame.
                fun sectionMotion() = windowViews().first { it.transitionName == "catalogue_content" }
                    .getTag(R.id.dashboard_mode_transition) as ValueAnimator
                fun pauseSectionOpening() {
                    val motion = sectionMotion()
                    assertTrue(motion.isStarted)
                    motion.pause()
                    motion.setCurrentFraction(.25f)
                }
                instrumentation.runOnMainSync {
                    val initialSheet = windowViews().first { it.id == com.google.android.material.R.id.design_bottom_sheet }
                    anchoredBottom = initialSheet.bottom
                    compactHeight = initialSheet.height
                    assertTrue(windowViews().any { it.contentDescription?.toString() == "Add cards" && it.isShown })
                    val metricsRow = windowViews().first { it.contentDescription?.toString()?.startsWith("Account and audience,") == true } as ViewGroup
                    assertEquals("2", (metricsRow.getChildAt(metricsRow.childCount - 1) as android.widget.TextView).text.toString())
                    val tweetsRow = windowViews().first { it.contentDescription?.toString()?.startsWith("Tweet analysis,") == true } as ViewGroup
                    assertFalse(tweetsRow.isEnabled)
                    assertEquals(0.5f, tweetsRow.alpha)
                    assertEquals("All added", (tweetsRow.getChildAt(tweetsRow.childCount - 1) as android.widget.TextView).text.toString())
                    captureDrawer("figma-drawer-collapsed.png", (244 * context.resources.displayMetrics.density).toInt())
                    windowViews().first { it.contentDescription?.toString()?.startsWith("Your Brief,") == true }.performClick()
                    pauseSectionOpening()
                    assertTrue(windowViews().any { it.contentDescription?.toString() == "Add Your Brief" && it.isShown })
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    intermediateHeight = windowViews().first { it.id == com.google.android.material.R.id.design_bottom_sheet }.height
                    assertTrue("Drawer height moves gradually", intermediateHeight > compactHeight)
                    sectionMotion().end()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    val sheet = windowViews().first { it.id == com.google.android.material.R.id.design_bottom_sheet }
                    assertTrue("Drawer does not snap immediately to its final height", sheet.height > intermediateHeight)
                    assertEquals("Expanded drawer stays anchored to the bottom", anchoredBottom, sheet.bottom)
                    val row = windowViews().first { it.contentDescription?.toString()?.startsWith("Account and audience,") == true }
                    assertTrue(row.performClick())
                    pauseSectionOpening()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    val closing = windowViews().first { it.transitionName == "catalogue_section_BRIEF" }
                    val opening = windowViews().first { it.transitionName == "catalogue_section_METRICS" }
                    assertTrue("Old category folds shut while the new category opens", closing.height > 0 && opening.height > 0)
                    assertEquals("Category previews retain full opacity", 1f, opening.alpha)
                    captureDrawer("figma-drawer-accordion-midpoint.png")
                    sectionMotion().end()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    val sheet = windowViews().first { it.id == com.google.android.material.R.id.design_bottom_sheet }
                    assertEquals("Switching categories keeps the drawer anchored", anchoredBottom, sheet.bottom)
                    assertFalse("Only one category is open", windowViews().any { it.contentDescription?.toString() == "Add Your Brief" && it.isShown })
                    captureDrawer("figma-drawer-expanded.png")
                    val catalogueScroll = windowViews().filterIsInstance<androidx.core.widget.NestedScrollView>()
                        .first { it.transitionName == "catalogue_scroll" }
                    assertFalse("Drawer avoids SESL window-inset fade bands", catalogueScroll.seslIsFadingEdgeEnabled())
                    catalogueScroll.scrollTo(0, (240 * context.resources.displayMetrics.density).toInt())
                    captureDrawer("figma-drawer-scrolled-edges.png")
                    catalogueScroll.scrollTo(0, 0)
                    val preview = windowViews().first { it.contentDescription?.toString() == "Add Follower graph" }
                    assertTrue("Preview panel is visible", preview.isShown)
                    val thumbnail = (preview as ViewGroup).getChildAt(0)
                    val bitmap = Bitmap.createBitmap(thumbnail.width, thumbnail.height, Bitmap.Config.ARGB_8888)
                    thumbnail.draw(Canvas(bitmap))
                    assertEquals("Card preview corners are transparent", 0, Color.alpha(bitmap.getPixel(0, 0)))
                    assertTrue("The card preview contains content", Color.alpha(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)) > 0)
                    bitmap.recycle()
                    assertTrue(preview.performClick())
                    assertEquals(cards + DashboardCardType.FOLLOWERS.id, TwidgetStore.dashboardCards(context))
                    val updatedRow = windowViews().first { it.contentDescription?.toString()?.startsWith("Account and audience,") == true } as ViewGroup
                    assertEquals("1", (updatedRow.getChildAt(updatedRow.childCount - 1) as android.widget.TextView).text.toString())
                    assertFalse("Added card disappears from the catalogue", windowViews().any {
                        it.contentDescription?.toString() == "Add Follower graph"
                    })
                }
                SystemClock.sleep(500)
                instrumentation.runOnMainSync {
                    captureDrawer("figma-drawer-single-preview.png")
                    val sheet = windowViews().first { it.id == com.google.android.material.R.id.design_bottom_sheet }
                    assertEquals("Removing an added preview keeps the drawer anchored", anchoredBottom, sheet.bottom)
                    val catalogueScroll = windowViews().filterIsInstance<androidx.core.widget.NestedScrollView>()
                        .first { it.transitionName == "catalogue_scroll" }
                    assertTrue("Fade viewport stays inside the resized drawer", catalogueScroll.height <= sheet.height)
                }
                scenario.onActivity { activity ->
                    activity.editModeController.addDashboardCard(DashboardCardType.FOLLOWERS)
                    assertEquals(1, TwidgetStore.dashboardCards(context).count { it == DashboardCardType.FOLLOWERS.id })
                    // Adding a card scrolls to the end. Bring the intended drop target back into view.
                    activity.findViewById<com.tjg.twidget.ui.DashboardRecyclerView>(R.id.dashboard_content).scrollToPosition(0)
                }
                instrumentation.waitForIdleSync()
                val drawerPickup = Rect()
                val compressed = CountDownLatch(1)
                instrumentation.runOnMainSync {
                    val option = windowViews().first {
                        it.transitionName == "catalogue_variant_following_1" && it.isShown
                    } as ViewGroup
                    val preview = option.getChildAt(0)
                    assertTrue(preview.getGlobalVisibleRect(drawerPickup))
                    preview.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            if (preview.scaleX < 1f) {
                                preview.viewTreeObserver.removeOnPreDrawListener(this)
                                compressed.countDown()
                            }
                            return true
                        }
                    })
                }
                val beforeDrawerDrag = TwidgetStore.dashboardCards(context)
                touch(MotionEvent.ACTION_DOWN, drawerPickup.centerX().toFloat(), drawerPickup.centerY().toFloat())
                assertTrue("Drawer hold animates the preview before pickup", compressed.await(2, TimeUnit.SECONDS))
                SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 250L)
                scenario.onActivity {
                    assertEquals("Holding a drawer preview picks up its card", DashboardCardType.FOLLOWING.id, it.editModeController.draggedCardId)
                    assertEquals("Pickup does not persist a card before drop", beforeDrawerDrag, TwidgetStore.dashboardCards(context))
                }
                assertFalse("Pickup dismisses the drawer", windowViews().any { it.contentDescription?.toString() == "Add cards" && it.isShown })
                val firstSlot = Rect()
                scenario.onActivity {
                    val target = it.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren()
                        .first { card -> card.tag == beforeDrawerDrag.first() }
                    assertTrue("First slot is visible", target.getGlobalVisibleRect(firstSlot))
                }
                // The preview was picked up at its centre. Overlap the destination tile fully.
                val dropX = firstSlot.exactCenterX()
                val dropY = firstSlot.exactCenterY()
                touch(MotionEvent.ACTION_MOVE, dropX, dropY)
                SystemClock.sleep(220)
                touch(MotionEvent.ACTION_UP, dropX, dropY)
                SystemClock.sleep(100)
                scenario.onActivity {
                    val card = it.findViewById<ViewGroup>(R.id.dashboard_content).dashboardCardChildren().first() as ViewGroup
                    assertTrue("Dropped card has a landing bounce", kotlin.math.abs(card.scaleX - 1f) > 0.0001f)
                    assertTrue("Edit mode cards have the soft shadow", card.getChildAt(0) is com.tjg.twidget.ui.CardShadowView)
                    val grid = it.findViewById<ViewGroup>(R.id.dashboard_content)
                    assertFalse("Dashboard column does not crop card shadows", (grid.parent as ViewGroup).clipChildren)
                    val decor = it.window.decorView
                    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                    decor.draw(Canvas(bitmap))
                    val gridPosition = IntArray(2)
                    grid.getLocationInWindow(gridPosition)
                    val shadowX = gridPosition[0] - it.dp(8)
                    val shadowY = gridPosition[1] + card.top + card.height / 2
                    assertTrue("Compact dashboard shadow is gone before the clipped edge",
                        kotlin.math.abs(Color.red(bitmap.getPixel(shadowX, shadowY)) -
                            Color.red(bitmap.getPixel(gridPosition[0] - it.dp(20), shadowY))) <= 1)
                    it.openFileOutput("dashboard-edit-shadows.png", Context.MODE_PRIVATE).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    bitmap.recycle()
                }
                SystemClock.sleep(250)
                assertEquals("Drawer card lands in the chosen slot", DashboardCardType.FOLLOWING.id, TwidgetStore.dashboardCards(context).first())
                assertEquals(1, TwidgetStore.dashboardCards(context).count { it == DashboardCardType.FOLLOWING.id })
                lateinit var activity: MainActivity
                lateinit var dashboard: DashboardRecyclerView
                scenario.onActivity {
                    activity = it
                    dashboard = it.findViewById(R.id.dashboard_content)
                    dashboard.scrollToPosition(0)
                }
                // The edit jiggle runs continuously. Wait for the specific UI state
                // instead of waiting for the whole main queue to become idle.
                fun awaitDashboard(message: String, condition: () -> Boolean) {
                    val deadline = SystemClock.uptimeMillis() + 3000
                    do {
                        var ready = false
                        instrumentation.runOnMainSync { ready = condition() }
                        if (ready) return
                        SystemClock.sleep(32)
                    } while (SystemClock.uptimeMillis() < deadline)
                    fail(message)
                }
                val following = DashboardCardType.FOLLOWING.id
                awaitDashboard("The dropped card settles at the top") {
                    !dashboard.isLayoutRequested && dashboard.findViewWithTag<View>(following)?.scaleX == .97f
                }
                lateinit var exitObserved: CountDownLatch
                instrumentation.runOnMainSync {
                    exitObserved = observeTransition(activity, appears = false)
                    activity.editModeController.setEditMode(false)
                }
                assertTrue("Exit smoothly restores card size", exitObserved.await(2, TimeUnit.SECONDS))
                val pickup = Rect()
                val viewport = Rect()
                lateinit var heldEntryObserved: CountDownLatch
                instrumentation.runOnMainSync {
                    val card = dashboard.findViewWithTag<ViewGroup>(following)
                    assertFalse("Normal mode cards have no shadow", card.getChildAt(0) is com.tjg.twidget.ui.CardShadowView)
                    assertTrue(card.getGlobalVisibleRect(pickup))
                    heldEntryObserved = observeTransition(activity, appears = true)
                }
                touch(MotionEvent.ACTION_DOWN, pickup.exactCenterX(), pickup.exactCenterY())
                val holdTimeout = ViewConfiguration.getLongPressTimeout().toLong()
                assertTrue("Unheld cards animate when a hold enters editing",
                    heldEntryObserved.await(holdTimeout + 2000, TimeUnit.MILLISECONDS))
                instrumentation.runOnMainSync {
                    assertTrue("Holding enters edit mode", activity.editModeController.editMode)
                    assertNull("A stationary hold opens actions without dragging", activity.editModeController.draggedCardId)
                    assertTrue(windowViews().any { it.id == R.id.popup_item_layout && it.isShown })
                }
                touch(MotionEvent.ACTION_UP, pickup.exactCenterX(), pickup.exactCenterY())
                instrumentation.runOnMainSync {
                    assertTrue("Actions stay open after release", activity.dashboardBinder.dismissCardMenu())
                }
                awaitDashboard("Dismissal returns the card to the grid") {
                    val card = dashboard.findViewWithTag<View>(following)
                    card.scaleX == .97f && card.getGlobalVisibleRect(pickup) && dashboard.getGlobalVisibleRect(viewport)
                }
                touch(MotionEvent.ACTION_DOWN, pickup.exactCenterX(), pickup.exactCenterY())
                awaitDashboard("Holding in edit mode lifts the card") {
                    dashboard.findViewWithTag<View>(following).getTag(R.id.dashboard_card_held) == true
                }
                val x = viewport.exactCenterX()
                touch(MotionEvent.ACTION_MOVE, x, (viewport.bottom - 12).toFloat())
                var downScroll = 0
                awaitDashboard("Moving after the hold starts dragging and scrolls near the bottom") {
                    downScroll = dashboard.computeVerticalScrollOffset()
                    activity.editModeController.draggedCardId == following && downScroll > activity.dp(100)
                }
                touch(MotionEvent.ACTION_MOVE, x, (viewport.top + 12).toFloat())
                awaitDashboard("Holding near the top scrolls back up") {
                    dashboard.computeVerticalScrollOffset() < downScroll
                }
                touch(MotionEvent.ACTION_UP, x, (viewport.top + 12).toFloat())
            }
        } finally {
            cancelTouch()
            prefs.edit().clear().apply {
                saved.forEach { (key, value) -> when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                } }
            }.commit()
        }
    }

    // A busy Fold may render fewer than three frames. Sample the running animator
    // before drawing and restore its play time so it still has to finish naturally.
    private fun movesSmoothly(card: View, motion: ValueAnimator, target: Float): Boolean {
        val time = motion.currentPlayTime
        try {
            val shrinking = target < 1f
            var previous = if (shrinking) 1f else .97f
            for (fraction in floatArrayOf(.2f, .45f, .7f)) {
                motion.setCurrentFraction(fraction)
                val scale = card.scaleX
                if (card.scaleY != scale || scale <= minOf(previous, target) || scale >= maxOf(previous, target)) return false
                previous = scale
            }
            return true
        } finally {
            motion.currentPlayTime = time
        }
    }

    private fun captureDrawer(filename: String, cropHeight: Int? = null) {
        val root = windowViews().first { it.contentDescription?.toString() == "Add cards" }
        val bitmap = Bitmap.createBitmap(root.width, cropHeight?.coerceAtMost(root.height) ?: root.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = 28 * root.resources.displayMetrics.density
        canvas.clipPath(android.graphics.Path().apply {
            addRoundRect(0f, 0f, root.width.toFloat(), root.height.toFloat(), radius, radius, android.graphics.Path.Direction.CW)
        })
        root.draw(canvas)
        java.io.File(root.context.filesDir, filename).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun windowViews(): List<View> = WindowInspector.getGlobalWindowViews().flatMap { allViews(it) }
    private fun allViews(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { allViews(view.getChildAt(it)) } else emptyList()
}
