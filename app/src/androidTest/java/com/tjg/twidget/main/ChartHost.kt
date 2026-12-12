package com.tjg.twidget.main

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.data.TwidgetStore

/** No account or live credentials are required to render the chart fixtures. */
internal fun withChartHost(block: () -> Unit) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val prefs = context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
    val previous = listOf("onboarded", "refresh_on_launch").associateWith { prefs.all[it] as? Boolean }
    try {
        prefs.edit().putBoolean("onboarded", true).putBoolean("refresh_on_launch", false).commit()
        block()
    } finally {
        prefs.edit().apply {
            previous.forEach { (key, value) -> if (value == null) remove(key) else putBoolean(key, value) }
        }.commit()
    }
}
