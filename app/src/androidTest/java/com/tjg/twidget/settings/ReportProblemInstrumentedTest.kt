package com.tjg.twidget.settings

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.widget.AppCompatEditText
import androidx.lifecycle.ViewModelProvider
import androidx.preference.Preference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportProblemInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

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
                val logs = first.findViewById<CheckBox>(R.id.report_logs)
                assertTrue(logs.isChecked)
                logs.performClick()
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
                assertFalse(second.findViewById<CheckBox>(R.id.report_logs).isChecked)
                assertEquals("Example", second.findViewById<AppCompatEditText>(R.id.report_title).text.toString())
                assertEquals("Steps", second.findViewById<AppCompatEditText>(R.id.report_body).text.toString())
                second.onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    @Test fun composerRestoresTextAndFrequencyAfterRecreation() {
        val intent = Intent(instrumentation.targetContext, ReportProblemActivity::class.java).putExtra("category", 0)
        ActivityScenario.launch<ReportProblemActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<AppCompatEditText>(R.id.report_title).setText("Example")
                ViewModelProvider(activity)[ReportDraft::class.java].frequency.value = 1
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val frequency = activity.findViewById<View>(R.id.report_frequency)
                assertEquals(activity.resources.getStringArray(R.array.report_frequencies)[1],
                    frequency.findViewById<TextView>(R.id.report_value).text.toString())
                assertEquals("Example", activity.findViewById<AppCompatEditText>(R.id.report_title).text.toString())
            }
        }
    }
}
