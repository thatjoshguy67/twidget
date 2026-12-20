package com.tjg.twidget.settings

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.preference.Preference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.oneui.floatingactioncontainer.FloatingBottomLayout
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefFlowBackground
import dev.oneuiproject.oneui.design.R as DesignR
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.widget.CardItemView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportProblemInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun reportUsesPageSurfaceAndDistinctOutcomeColoursOnTheSharedMaterial() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 3)
        ActivityScenario.launch<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[ReportDraft::class.java].result.value = ReportResult(busy = true)
                val background = activity.findViewById<View>(R.id.report_confirmation).background
                    as BriefFlowBackground
                val bitmap = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888)
                background.setBounds(0, 0, bitmap.width, bitmap.height)
                val canvas = Canvas(bitmap)
                background.draw(canvas)
                val page = activity.getColor(R.color.oneui_bg)
                val initial = bitmap.getPixel(200, 400)
                assertTrue(kotlin.math.abs(Color.blue(initial) - Color.blue(page)) < 30)
                background.show(BriefFlowBackground.State.FAILURE, animate = false)
                background.draw(canvas)
                val error = bitmap.getPixel(72, 304)
                assertTrue(Color.red(error) > Color.green(error) + 40)
                background.show(BriefFlowBackground.State.SUCCESS, animate = false)
                background.draw(canvas)
                val sent = bitmap.getPixel(312, 480)
                assertTrue(Color.green(sent) > Color.red(sent) + 40)
                bitmap.recycle()
            }
        }
    }

    @Test fun sendingFailureAndRetryKeepGradientAndDraft() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 3)
        ActivityScenario.launch<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<TextView>(R.id.report_title).text = "Keep title"
                val draft = ViewModelProvider(activity)[ReportDraft::class.java]
                draft.media.value = Uri.parse("file:///invalid")
                draft.submit(activity.applicationContext, ProblemReport(draft.id, "Keep title", "Body", "Dashboard",
                    "Often", draft.media.value, null, null))
                assertTrue(activity.findViewById<View>(R.id.report_step_loading).isShown)
                activity.onBackPressedDispatcher.onBackPressed()
                assertFalse(activity.isFinishing)
                assertFalse(activity.findViewById<View>(R.id.report_composer).isShown)
            }
            fun awaitFailure() {
                repeat(100) {
                    var failed = false
                    scenario.onActivity { failed = it.findViewById<View>(R.id.report_step_failure).isShown }
                    if (failed) return
                    android.os.SystemClock.sleep(50)
                }
                fail("Expected a failed attachment read")
            }
            awaitFailure()
            scenario.recreate()
            scenario.onActivity { activity ->
                val gradient = activity.findViewById<View>(R.id.report_confirmation).background
                assertTrue(gradient is BriefFlowBackground)
                assertTrue(activity.findViewById<View>(R.id.report_edit).isShown)
                assertEquals(activity.getString(R.string.report_invalid), activity.findViewById<TextView>(R.id.report_error_reason).text)
                activity.findViewById<View>(R.id.report_try_again).performClick()
                assertTrue(activity.findViewById<View>(R.id.report_step_loading).isShown)
                assertSame(gradient, activity.findViewById<View>(R.id.report_confirmation).background)
            }
            awaitFailure()
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.report_edit).performClick()
                assertTrue(activity.findViewById<View>(R.id.report_composer).isShown)
                assertEquals("Keep title", activity.findViewById<TextView>(R.id.report_title).text.toString())
                assertEquals("file:///invalid", ViewModelProvider(activity)[ReportDraft::class.java].media.value.toString())
            }
        }
    }

    @Test fun submissionShowsPublicIssueAfterRecreationAndDoneReturnsSuccess() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 3)
        ActivityScenario.launchActivityForResult<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val draft = ViewModelProvider(activity)[ReportDraft::class.java]
                draft.result.value = ReportResult(busy = true)
                val gradient = activity.findViewById<View>(R.id.report_confirmation).background
                draft.result.value = ReportResult(reference = "GH-987")
                assertTrue(activity.findViewById<View>(R.id.report_step_success).isShown)
                assertSame(gradient, activity.findViewById<View>(R.id.report_confirmation).background)
            }
            instrumentation.waitForIdleSync()
            scenario.recreate()
            var opened: Intent? = null
            val monitor = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    opened = intent
                    return Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
                }
            }
            instrumentation.addMonitor(monitor)
            try {
                scenario.onActivity { activity ->
                    assertNull(activity.findViewById<View>(R.id.report_composer))
                    assertNull(activity.findViewById<View>(R.id.report_actions))
                    val link = activity.findViewById<TextView>(R.id.report_track)
                    val done = activity.findViewById<View>(R.id.report_done)
                    assertEquals(activity.getString(R.string.report_track, "987"), link.text.toString())
                    assertTrue(link.isShown && link.getGlobalVisibleRect(Rect()))
                    assertTrue(done.isShown && done.getGlobalVisibleRect(Rect()))
                    link.performClick()
                    assertEquals(Intent.ACTION_VIEW, opened?.action)
                    assertEquals("https://github.com/thatjoshguy67/twidget/issues/987", opened?.dataString)
                    done.performClick()
                }
                assertEquals(android.app.Activity.RESULT_OK, scenario.result.resultCode)
            } finally {
                instrumentation.removeMonitor(monitor)
            }
        }
    }

    @Test fun previousServerReceiptsNeverShowInternalIdsOrIncorrectLinks() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 0)
        ActivityScenario.launch<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[ReportDraft::class.java].result.value = ReportResult(reference = "TJG-123")
                assertEquals(View.GONE, activity.findViewById<View>(R.id.report_track).visibility)
                assertEquals(activity.getString(R.string.report_sent), activity.findViewById<TextView>(R.id.report_submitted_title).text)
                assertTrue(activity.findViewById<View>(R.id.report_done).isShown)
            }
        }
    }

    @Test fun nativeCategoryOpensSeparateComposerAndRetainsDraftOnBack() {
        ActivityScenario.launch(ReportCategoriesActivity::class.java).use { scenario ->
            fun select(index: Int): ReportProblemActivity {
                val monitor = instrumentation.addMonitor(ReportProblemActivity::class.java.name, null, false)
                try {
                    scenario.onActivity { activity ->
                        assertNull(activity.findViewById<View>(R.id.report_composer))
                        val categories = activity.supportFragmentManager
                            .findFragmentById(R.id.preference_fragment_container) as ReportCategoriesFragment
                        val row = requireNotNull(categories.findPreference<Preference>("report_category_$index"))
                        assertEquals(Preference::class.java, row.javaClass)
                        row.performClick()
                    }
                    val composer = monitor.waitForActivityWithTimeout(10000) as ReportProblemActivity
                    instrumentation.waitForIdleSync()
                    return composer
                } finally {
                    instrumentation.removeMonitor(monitor)
                }
            }
            val first = select(0)
            val media = Uri.parse("android.resource://${first.packageName}/${R.drawable.ic_settings_brief}")
            instrumentation.runOnMainSync {
                val card = first.findViewById<CardItemView>(R.id.report_logs)
                val row = card.findViewById<View>(DesignR.id.cardview_container)
                val logs = card.findViewById<AppCompatCheckBox>(DesignR.id.viewstub_end_view)
                assertEquals(card.width, row.width)
                assertFalse(logs.isClickable)
                assertFalse(logs.isFocusable)
                assertTrue(row.createAccessibilityNodeInfo().isCheckable)
                assertTrue(row.createAccessibilityNodeInfo().isChecked)
                assertTrue(logs.isChecked)
                row.performClick()
                assertFalse(row.createAccessibilityNodeInfo().isChecked)
                assertFalse(logs.isChecked)
                val title = first.findViewById<AppCompatEditText>(R.id.report_title)
                val body = first.findViewById<AppCompatEditText>(R.id.report_body)
                assertNotNull(title.background)
                assertNotNull(body.background)
                title.setText("Example")
                body.setText("Steps")
                val draft = ViewModelProvider(first)[ReportDraft::class.java]
                assertEquals(0, draft.category.value)
                assertEquals(-1, draft.frequency.value)
                draft.frequency.value = 1
                draft.media.value = media
                first.onBackPressedDispatcher.onBackPressed()
            }
            instrumentation.waitForIdleSync()
            scenario.recreate()
            val second = select(5)
            instrumentation.runOnMainSync {
                val draft = ViewModelProvider(second)[ReportDraft::class.java]
                assertEquals(5, draft.category.value)
                assertEquals(media, draft.media.value)
                assertEquals(1, draft.frequency.value)
                assertFalse(second.findViewById<AppCompatCheckBox>(DesignR.id.viewstub_end_view).isChecked)
                assertEquals("Example", second.findViewById<AppCompatEditText>(R.id.report_title).text.toString())
                assertEquals("Steps", second.findViewById<AppCompatEditText>(R.id.report_body).text.toString())
                second.onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    @Test fun composerKeepsFloatingActionsAndReservesNavigationOrKeyboardSpace() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 0)
        ActivityScenario.launch<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.findViewById<ToolbarLayout>(R.id.preference_toolbar_layout)
                val floating = root.findViewById<FloatingBottomLayout>(R.id.report_actions)
                assertTrue(floating.isShowingFloatingItemBackground())
                assertTrue(floating.findViewById<View>(R.id.report_attach).isClickable)
                assertTrue(floating.findViewById<View>(R.id.report_send).isClickable)
                val form = activity.findViewById<View>(R.id.report_composer)
                val label = form.findViewById<View>(R.id.report_area)
                for (id in listOf(R.id.report_title, R.id.report_body)) {
                    val field = form.findViewById<AppCompatEditText>(id)
                    assertEquals(label.left, field.left + field.paddingLeft)
                    assertEquals(label.right, field.right - field.paddingRight)
                }
                fun verifyInsets(nav: Int, keyboard: Int) {
                    val insets = WindowInsetsCompat.Builder(requireNotNull(ViewCompat.getRootWindowInsets(root)))
                        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
                        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                        .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0)
                        .build()
                    ViewCompat.dispatchApplyWindowInsets(root, insets)
                    val margin = (form.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
                    val clearance = maxOf(nav, keyboard)
                    assertEquals(clearance, root.paddingBottom + margin)
                    // Measure a compact viewport and check the bottom of the logs card.
                    val height = 1500
                    // The first layout sizes the floating buttons, the next applies their clearance.
                    repeat(2) {
                        root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, root.measuredWidth, height)
                    }
                    form.scrollTo(0, 10000)
                    val card = form.findViewById<CardItemView>(R.id.report_logs)
                    val bounds = Rect(0, 0, card.width, card.height)
                    root.offsetDescendantRectToMyCoords(card, bounds)
                    val buttons = Rect(0, 0, floating.width, floating.height)
                    root.offsetDescendantRectToMyCoords(floating, buttons)
                    assertTrue("Buttons end at ${buttons.bottom}", buttons.bottom <= height - clearance)
                    assertTrue("Logs card ends at ${bounds.bottom}, actions start at ${buttons.top}, form height ${form.height}, padding ${form.paddingBottom}, scroll ${form.scrollY}",
                        bounds.bottom <= buttons.top)
                }
                verifyInsets(72, 0)
                verifyInsets(72, 640)
                verifyInsets(24, 0)
            }
        }
    }

    @Test fun composerRestoresTextAndFrequencyAfterRecreation() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 0)
        ActivityScenario.launch<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(DesignR.id.cardview_container).performClick()
                activity.findViewById<AppCompatEditText>(R.id.report_title).setText("Example")
                ViewModelProvider(activity)[ReportDraft::class.java].frequency.value = 1
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<AppCompatCheckBox>(DesignR.id.viewstub_end_view).isChecked)
                val frequency = activity.findViewById<View>(R.id.report_frequency)
                assertEquals(activity.resources.getStringArray(R.array.report_frequencies)[1],
                    frequency.findViewById<TextView>(R.id.report_value).text.toString())
                assertEquals("Example", activity.findViewById<AppCompatEditText>(R.id.report_title).text.toString())
            }
        }
    }
}
