package com.tjg.twidget.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportLogTest {
    @Test fun adjacentBurstsKeepOperationTimingAndCount() {
        val history = ReportLog.History()
        val entry = ReportLog.Entry(ReportLog.Event.HTTP, ReportOperation.FX_PROFILE, 429)
        history.add(entry, 0, 500)
        history.add(entry, 10, 350)
        history.add(entry, 11, 100)
        history.add(entry.copy(operation = ReportOperation.X_API), 11, 700)
        val snapshot = history.snapshot()
        assertEquals(3, snapshot.size)
        assertEquals(ReportLog.Group(entry, 0, 2, 500), snapshot.first())
        repeat(45) { history.add(entry, 22L + 11L * it, 500) }
        assertEquals(40, history.snapshot().size)
        assertEquals(77L, history.snapshot().first().at)
    }
}
