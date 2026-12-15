package com.tjg.twidget.main

import com.tjg.twidget.followers.TopFollower
import com.tjg.twidget.followers.TopFollowersState
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardAccountTest {
    @Test fun verifiedGoalRequiresTheCompleteMatchingArchive() {
        val first = TopFollower("1", "a", "Alice", 1000, false, "")
        val second = TopFollower("2", "b", "Bob", 500, true, "")
        val scan = TopFollowersState(top = listOf(first), scanned = 2, complete = true)
        assertEquals(null, MilestoneMetricResolver.verifiedFollowers(scan, scan.top))
        assertEquals(null, MilestoneMetricResolver.verifiedFollowers(scan, listOf(first, first)))
        assertEquals(null, MilestoneMetricResolver.verifiedFollowers(scan, listOf(second, first.copy(id = "3"))))
        assertEquals(1, MilestoneMetricResolver.verifiedFollowers(scan, listOf(first, second)))
        assertEquals(0, MilestoneMetricResolver.verifiedFollowers(scan, listOf(first, second.copy(verified = false))))
    }

    @Test fun launchSelectsOnlyTrackedAccountsAndPreservesTheMainAccount() {
        val accounts = listOf("Alice", "Bob")
        assertEquals("Bob", dashboardAccount(accounts, "bob", "Alice"))
        assertEquals("Alice", dashboardAccount(accounts, null, "Alice"))
        assertEquals("Bob", dashboardAccount(accounts, "removed", "Bob"))
        assertEquals("Alice", dashboardAccount(accounts, "removed", "removed"))
        assertEquals("", dashboardAccount(emptyList(), "Bob", "Alice"))
    }
}
