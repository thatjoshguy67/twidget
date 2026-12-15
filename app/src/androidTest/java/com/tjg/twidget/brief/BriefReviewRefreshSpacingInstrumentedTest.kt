package com.tjg.twidget.brief

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.airbnb.lottie.LottieAnimationView
import com.google.android.material.appbar.AppBarLayout
import com.tjg.twidget.R
import com.tjg.twidget.ui.SeslToolbarCompatibility
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BriefReviewRefreshSpacingInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun generationStaysFixedAndResultsScrollAfterSuccessOrFailure() {
        ActivityScenario.launch(BriefCoachTestActivity::class.java).use { scenario ->
            lateinit var screen: BriefReviewScreen
            lateinit var root: ViewGroup
            lateinit var scroll: NestedScrollView
            lateinit var refresh: SwipeRefreshLayout
            lateinit var completed: BriefReviewState
            scenario.onActivity { activity ->
                activity.setContentView(R.layout.activity_brief_tweet_review)
                root = activity.findViewById(R.id.review_root)
                SeslToolbarCompatibility.install(root)
                BriefPageChrome.review(root, R.string.review_title) {}
                scroll = root.findViewById(R.id.review_scroll)
                refresh = root.findViewById(R.id.review_refresh)
                BriefPageChrome.navigationInset(scroll, BriefReviewViews.dp(activity, 32))
                screen = BriefReviewScreen(activity, BriefReviewCallbacks({}, {}, {}, {}), root.findViewById(R.id.review_loading))
                root.findViewById<ViewGroup>(R.id.review_content).addView(screen.view)
                completed = BriefReviewDebugFixtures.state(activity, "quoted")
                screen.render(BriefReviewState())
            }
            fun render(state: BriefReviewState) {
                scenario.onActivity { screen.render(state) }
                instrumentation.waitForIdleSync()
            }
            fun bounds(view: View) = Rect().also { rect ->
                assertTrue(view.getGlobalVisibleRect(rect))
                assertEquals(view.height, rect.height())
            }
            fun checkFixed(): Rect {
                var spinner = Rect()
                scenario.onActivity { activity ->
                    assertFalse(scroll.isShown)
                    assertFalse(refresh.isEnabled)
                    assertEquals(0, scroll.scrollY)
                    val views = root.descendants()
                    assertFalse(views.any { it is TextView && it.text == activity.getString(R.string.review_next_steps_intro) })
                    spinner = bounds(views.filterIsInstance<LottieAnimationView>().first())
                    val label = bounds(views.first { it is TextView && it.text == activity.getString(R.string.review_generating) })
                    assertTrue(label.bottom <= bounds(root).bottom - scroll.paddingBottom)
                    val card = Rect()
                    assertTrue(screen.view.getGlobalVisibleRect(card))
                    assertTrue(card.bottom < spinner.top)
                }
                return spinner
            }
            try {
                render(BriefReviewDebugFixtures.state(instrumentation.targetContext, "generating"))
                val first = checkFixed()
                render(completed)
                scenario.onActivity {
                    assertTrue(refresh.isEnabled && scroll.isShown)
                    scroll.scrollTo(0, scroll.height)
                    assertTrue(scroll.scrollY > 0)
                    root.findViewById<AppBarLayout>(R.id.review_app_bar).setExpanded(true, false)
                }
                instrumentation.waitForIdleSync()
                render(completed.copy(phase = BriefReviewPhase.GENERATING))
                assertEquals(first, checkFixed())
                scenario.onActivity {
                    swipe(root, 0.8f, 0.25f)
                    swipe(root, 0.25f, 0.8f)
                }
                instrumentation.waitForIdleSync()
                assertEquals(first, checkFixed())
                render(completed.copy(phase = BriefReviewPhase.FAILED, failure = BriefReviewFailure.NETWORK))
                scenario.onActivity { activity ->
                    assertTrue(refresh.isEnabled && scroll.isShown)
                    assertTrue(scroll.canScrollVertically(1))
                    assertTrue(root.descendants().any { it is TextView && it.text == activity.getString(R.string.review_previous_kept) })
                    assertEquals(1f, root.findViewById<View>(R.id.review_content).scaleY)
                }
            } finally {
                scenario.onActivity { screen.dispose() }
            }
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }

    private fun swipe(view: View, start: Float, end: Float) {
        val down = SystemClock.uptimeMillis()
        for (step in 0..10) {
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                10 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val event = MotionEvent.obtain(down, down + step * 16L, action,
                view.width / 2f, view.height * (start + (end - start) * step / 10f), 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }
}
