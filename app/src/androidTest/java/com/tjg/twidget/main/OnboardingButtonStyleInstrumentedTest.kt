package com.tjg.twidget.main

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.tjg.twidget.R
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.ui.DashboardReviewInfillDrawable
import org.junit.Assert.*
import org.junit.Test

class OnboardingButtonStyleInstrumentedTest {
    @Test fun glowIsLimitedToWelcomeAiAndDoneInBothDirections() {
        ActivityScenario.launch(OnboardingActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[OnboardingAccountSession::class.java].candidate =
                    ProfileStats("Example", "example", 1, 2, 3, 4)
                val go = activity.javaClass.getDeclaredMethod("goToStep", Int::class.javaPrimitiveType)
                    .apply { isAccessible = true }
                val button = activity.findViewById<TextView>(R.id.primary_button)
                val steps = listOf("OVERVIEW", "PERMISSIONS", "PROFILE", "CONFIRM", "AI", "WIDGETS", "DONE")
                for (name in steps + steps.reversed()) {
                    val step = activity.javaClass.getDeclaredField("STEP_$name").apply { isAccessible = true }.getInt(null)
                    go.invoke(activity, step)
                    val fill = (button.background as RippleDrawable).getDrawable(0)
                    if (name in setOf("OVERVIEW", "AI", "DONE")) {
                        assertTrue(name, fill is DashboardReviewInfillDrawable)
                    } else {
                        assertEquals(name, activity.getColor(R.color.oneui_accent), (fill as GradientDrawable).color?.defaultColor)
                        assertEquals(name, activity.getColor(android.R.color.white), button.currentTextColor)
                    }
                }
            }
        }
    }
}
