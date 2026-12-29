package com.tjg.twidget.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.main.StreakCardPolicy
import com.tjg.twidget.main.StreakCardState
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StreakCacheInstrumentedTest {
    @Test fun partialFeedPreservesLastCountAndCompleteRefreshCanResetIt() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "streak_test_${System.nanoTime()}"
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(if (name == "twidget_daily_streak") file else name, mode)
        }
        val today = LocalDate.now()
        fun day(offset: Long) = today.minusDays(offset).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val account = "test_streak"
        try {
            val days = setOf(day(4), day(3), day(2))
            DailyStreakStore.mergeOriginalActivity(context, account, days, day(9), day(2), true)
            DailyStreakStore.mergeOriginalActivity(context, account, emptySet(), day(7), day(0), false)
            val stale = DailyStreakStore.snapshot(context, account)
            assertEquals(3, stale.lastKnownStreak)
            assertEquals(StreakCardState.UNKNOWN, StreakCardPolicy.state(stale))
            assertEquals(day(2), stale.activityCheckedAt)
            DailyStreakStore.mergeOriginalActivity(context, account, emptySet(), day(7), day(0), true)
            val missed = DailyStreakStore.snapshot(context, account)
            assertEquals(StreakCardState.REVIVE, StreakCardPolicy.state(missed))
            assertEquals(0, missed.lastKnownStreak)
            DailyStreakStore.mergeOriginalActivity(context, account, setOf(day(0)), day(7), day(0), false)
            assertEquals(1, DailyStreakStore.snapshot(context, account).streak)
        } finally {
            base.deleteSharedPreferences(file)
        }
    }
}
