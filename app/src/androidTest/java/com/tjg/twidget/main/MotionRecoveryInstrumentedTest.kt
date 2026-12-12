package com.tjg.twidget.main

import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.ui.AnimatedTitleView
import com.tjg.twidget.ui.BriefLoadingStatus
import com.tjg.twidget.ui.Sesl95SearchView
import com.tjg.twidget.ui.titleSegments
import com.tjg.twidget.widget.WallpaperPreviewLayout
import org.junit.Assert.*
import org.junit.Test

class MotionRecoveryInstrumentedTest {
    @Test fun interruptedWelcomeAndBackRestoreTheActionWithoutWaitingForLetters() {
        ActivityScenario.launch(OnboardingActivity::class.java).use { scenario ->
            fun checkWelcome() = scenario.onActivity { activity ->
                val button = activity.findViewById<View>(R.id.primary_button)
                assertTrue(button.isShown && button.isEnabled)
                assertEquals(1f, button.alpha, 0f)
                assertEquals(0f, button.translationY, 0f)
                val title = activity.findViewById<AnimatedTitleView>(R.id.overview_title)
                assertTrue(title.isShown)
                for (index in 0 until title.childCount) assertEquals(1f, title.getChildAt(index).alpha, 0f)
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            checkWelcome()
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.primary_button).performClick()
                assertTrue(activity.findViewById<View>(R.id.step_permissions).isShown)
                activity.onBackPressedDispatcher.onBackPressed()
            }
            checkWelcome()
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            checkWelcome()
            scenario.recreate()
            checkWelcome()
        }
    }

    @Test fun progressTakesOverEvenDuringAMessageSwap() {
        ActivityScenario.launch(OnboardingActivity::class.java).use { scenario ->
            lateinit var label: TextView
            scenario.onActivity { activity ->
                label = TextView(activity)
                activity.addContentView(label, android.widget.FrameLayout.LayoutParams(-1, -2))
                BriefLoadingStatus.start(label)
                assertTrue(label.text.isNotBlank())
                (label.getTag(R.id.brief_dashboard_status) as Runnable).run()
            }
            Thread.sleep(60)
            scenario.onActivity {
                BriefLoadingStatus.stop(label)
                label.text = "Downloading 10%"
                assertEquals(1f, label.alpha, 0f)
                label.text = "Downloading 20%"
            }
            Thread.sleep(350)
            scenario.onActivity {
                assertEquals("Downloading 20%", label.text.toString())
                assertEquals(1f, label.alpha, 0f)
                assertEquals(0f, label.translationY, 0f)
            }
        }
    }

    @Test fun titleMotionPreservesAccentsEmojiAndJoinedScripts() {
        fun segments(text: String): List<String> {
            val layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length,
                android.text.TextPaint().apply { textSize = 32f }, 1200).build()
            return layout.titleSegments(text).map { text.substring(it.start, it.end) }
        }
        assertEquals(listOf("a\u0300", "👩‍💻"), segments("a\u0300 👩‍💻"))
        assertEquals(listOf("مرحبا Alex"), segments("مرحبا Alex"))
    }

    @Test fun searchHintRestoresNativeColourAfterTypingOrImmediateDismissal() {
        ActivityScenario.launch(OnboardingActivity::class.java).use { scenario ->
            lateinit var search: Sesl95SearchView
            var original = 0
            scenario.onActivity { activity ->
                search = Sesl95SearchView(activity).apply { queryHint = "Find a follower" }
                activity.addContentView(search, android.widget.FrameLayout.LayoutParams(-1, -2))
                original = search.seslGetAutoCompleteView().currentHintTextColor
                assertNotEquals(0, original)
                search.expand(showKeyboard = false)
                search.collapse()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertFalse(search.isFloatingExpanded)
                assertEquals(original, search.seslGetAutoCompleteView().currentHintTextColor)
                search.expand(showKeyboard = false)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                search.setQuery("alex", false)
                assertEquals(original, search.seslGetAutoCompleteView().currentHintTextColor)
                search.onSearchMenuVisibilityChanged(true)
                search.onImeVisibilityChanged(false)
                assertTrue(search.isFloatingExpanded)
                assertEquals("alex", search.query.toString())
            }
        }
    }

    @Test fun nearCompleteBackFinishesSynchronously() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val preview = WallpaperPreviewLayout(instrumentation.targetContext)
            preview.showWallpaper = true
            preview.setBackProgress(.99f)
            var finished = false
            preview.fadeOutWallpaper { finished = true }
            assertTrue(finished)
            assertEquals(0f, preview.wallpaperRevealFraction, 0f)
        }
    }
}
