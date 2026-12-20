package com.tjg.twidget.settings

import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tjg.twidget.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportProblemInstrumentedTest {
    @Test fun categoryFirstAndDraftSurvivesRecreationAndBack() {
        ActivityScenario.launch(ReportProblemActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val categories = activity.findViewById<LinearLayout>(R.id.report_categories)
                assertEquals(View.VISIBLE, categories.visibility)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.report_composer).visibility)
                categories.getChildAt(0).performClick()
                assertEquals(View.GONE, categories.visibility)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.report_composer).visibility)
                val logs = activity.findViewById<CheckBox>(R.id.report_logs)
                assertTrue(logs.isChecked)
                logs.performClick()
                activity.findViewById<EditText>(R.id.report_title).setText("Example")
                val draft = ViewModelProvider(activity)[ReportDraft::class.java]
                assertEquals(-1, draft.frequency.value)
                draft.frequency.value = 1
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val frequency = activity.findViewById<View>(R.id.report_frequency)
                assertEquals(activity.resources.getStringArray(R.array.report_frequencies)[1],
                    frequency.findViewById<TextView>(R.id.report_value).text.toString())
                activity.onBackPressedDispatcher.onBackPressed()
                val list = activity.findViewById<LinearLayout>(R.id.report_categories)
                assertEquals(View.VISIBLE, list.visibility)
                list.getChildAt(1).performClick()
                assertFalse(activity.findViewById<CheckBox>(R.id.report_logs).isChecked)
                assertEquals("Example", activity.findViewById<EditText>(R.id.report_title).text.toString())
            }
        }
    }
}
