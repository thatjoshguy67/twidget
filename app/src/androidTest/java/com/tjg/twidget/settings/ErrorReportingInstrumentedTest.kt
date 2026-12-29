package com.tjg.twidget.settings

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefReviewCallbacks
import com.tjg.twidget.brief.BriefReviewPhase
import com.tjg.twidget.brief.BriefReviewScreen
import com.tjg.twidget.brief.BriefReviewState
import com.tjg.twidget.core.CrashReport
import com.tjg.twidget.core.ReportLog
import com.tjg.twidget.core.ReportOperation
import dev.oneuiproject.oneui.design.R as DesignR
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ErrorReportingInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun verifyDraft(click: () -> Unit, check: (ReportProblemActivity) -> Unit) {
        val monitor = instrumentation.addMonitor(ReportProblemActivity::class.java.name, null, false)
        try {
            click()
            val composer = monitor.waitForActivityWithTimeout(10000) as ReportProblemActivity
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                try {
                    check(composer)
                } finally {
                    composer.finish()
                }
            }
            instrumentation.waitForIdleSync()
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun snackbarUsesSafeCopyAndLeavesTheDraftEditable() {
        ActivityScenario.launch(ReportCategoriesActivity::class.java).use { scenario ->
            scenario.onActivity {
                ReportSite.SERVER.show(it, R.string.l10n_error_unknown, "Private response from example.invalid")
            }
            instrumentation.waitForIdleSync()
            verifyDraft({
                scenario.onActivity { activity ->
                    val action = activity.findViewById<ViewGroup>(android.R.id.content).descendants
                        .filterIsInstance<TextView>().first { it.text.toString() == activity.getString(R.string.report_issue) }
                    assertTrue(action.isShown)
                    action.performClick()
                }
            }) { composer ->
                val draft = ViewModelProvider(composer)[ReportDraft::class.java]
                assertEquals(5, draft.category.value)
                assertEquals(-1, draft.frequency.value)
                val title = composer.findViewById<EditText>(R.id.report_title)
                val body = composer.findViewById<EditText>(R.id.report_body)
                assertTrue(title.text.contains(composer.resources.getStringArray(R.array.report_areas)[5]))
                assertEquals(composer.getString(R.string.l10n_error_unknown) + "\n\n[SERVER / l10n_error_unknown]", body.text.toString().trim())
                assertFalse(title.text.contains("example.invalid"))
                assertFalse(composer.selectedDiagnostics()!!.contains("example.invalid"))
                body.append("Steps to reproduce")
                assertTrue(body.text.endsWith("Steps to reproduce"))
            }
        }
    }

    @Test fun inlineReviewFailureOpensAnAiDraftWithTheActualMessage() {
        ActivityScenario.launch(ReportCategoriesActivity::class.java).use { scenario ->
            verifyDraft({
                scenario.onActivity { activity ->
                    val screen = BriefReviewScreen(activity, BriefReviewCallbacks({}, {}, {}, {}))
                    activity.addContentView(screen.view, ViewGroup.LayoutParams(-1, -2))
                    screen.render(BriefReviewState(phase = BriefReviewPhase.MISSING))
                    val report = screen.view.descendants.filterIsInstance<TextView>()
                        .single { it.text.toString() == activity.getString(R.string.report_issue) }
                    assertTrue(report.isShown)
                    report.performClick()
                }
            }) { composer ->
                assertEquals(0, ViewModelProvider(composer)[ReportDraft::class.java].category.value)
                val title = composer.findViewById<EditText>(R.id.report_title)
                assertEquals(reportIssueTitle(composer.getString(R.string.review_title),
                    composer.getString(R.string.review_load_failed)), title.text.toString())
                title.setText("Custom title")
                assertEquals("Custom title", title.text.toString())
                assertEquals(composer.getString(R.string.review_load_failed) + "\n\n[REVIEW / review_load_failed]",
                    composer.findViewById<EditText>(R.id.report_body).text.toString().trim())
                assertEquals("REVIEW / review_load_failed", org.json.JSONObject(composer.selectedDiagnostics()!!).getString("origin"))
            }
        }
    }

    @Test fun crashIsOfferedOnceSurvivesRotationAndRespectsConsent() {
        val app = instrumentation.targetContext
        val recovery = CrashRecovery()
        ActivityScenario.launch(ReportCategoriesActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            val error = IllegalArgumentException("private token").apply {
                stackTrace = arrayOf(
                    StackTraceElement("com.tjg.twidget.main.Example", "bind", "user-file", 87),
                    StackTraceElement("third.party.Library", "fail", "sensitive", 12),
                )
            }
            var forwarded: Throwable? = null
            ReportLog.http(ReportOperation.FX_PROFILE, System.nanoTime(), 429)
            CrashReport.handler(app) { _, ex -> forwarded = ex }.uncaughtException(Thread.currentThread(), error)
            ReportLog.record(ReportLog.Event.START)
            assertSame(error, forwarded)
            scenario.onActivity { recovery.offer(it) }
            val deadline = SystemClock.elapsedRealtime() + 5000
            var visible = false
            while (!visible && SystemClock.elapsedRealtime() < deadline) {
                instrumentation.waitForIdleSync()
                scenario.onActivity { visible = it.supportFragmentManager.findFragmentByTag("crash_prompt") != null }
            }
            assertTrue(visible)
            assertNull(CrashReport.consume(app))
            scenario.recreate()
            verifyDraft({
                scenario.onActivity {
                    val prompt = it.supportFragmentManager.findFragmentByTag("crash_prompt") as CrashPrompt
                    (prompt.requireDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                }
            }) { composer ->
                val body = composer.findViewById<EditText>(R.id.report_body).text.toString()
                assertEquals(composer.getString(R.string.report_crash), body.trim())
                val logs = requireNotNull(composer.selectedDiagnostics())
                val beforeCrash = org.json.JSONObject(logs).getJSONArray("events")
                val response = beforeCrash.getJSONObject(beforeCrash.length() - 1)
                assertEquals("FX_PROFILE", response.getString("operation"))
                assertEquals(429, response.getInt("status"))
                assertTrue(logs.contains("Example.bind:87"))
                assertTrue(logs.contains("IllegalArgumentException"))
                for (privateText in listOf("private token", "user-file", "third.party", "sensitive")) {
                    assertFalse(logs.contains(privateText))
                }
                composer.findViewById<View>(R.id.report_logs).findViewById<View>(DesignR.id.cardview_container).performClick()
                assertNull(composer.selectedDiagnostics())
            }
            scenario.onActivity { recovery.offer(it) }
            instrumentation.waitForIdleSync()
            scenario.onActivity { assertNull(it.supportFragmentManager.findFragmentByTag("crash_prompt")) }
        }
    }
}
