package com.tjg.twidget.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeToEdgeInsetsTest {
    @Test fun safeAreaLeavesOnlyThePartNotCoveredByTheKeyboard() {
        assertEquals(28, remainingBottomInset(safeBottom = 28, appliedIme = 0))
        assertEquals(12, remainingBottomInset(safeBottom = 28, appliedIme = 16))
        assertEquals(0, remainingBottomInset(safeBottom = 28, appliedIme = 300))
    }
}
