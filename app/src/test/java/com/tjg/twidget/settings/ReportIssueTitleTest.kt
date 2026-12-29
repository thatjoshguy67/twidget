package com.tjg.twidget.settings

import org.junit.Assert.*
import org.junit.Test

class ReportIssueTitleTest {
    @Test fun dashboardIncludesEachAffectedFeatureWithoutRetryInstructions() {
        val message = "Posting streak · Service unavailable. Try again later.\n" +
            "Top followers · Too many requests. Try again later."
        assertEquals("Dashboard — Posting streak · Service unavailable / Top followers · Too many requests",
            reportIssueTitle("Dashboard", message))
    }

    @Test fun sameScreenDifferentFailuresProduceDistinctTitles() {
        assertEquals("Your Brief — Your cloud provider is temporarily unavailable",
            reportIssueTitle("Your Brief", "Your cloud provider is temporarily unavailable. Please try again later."))
        assertEquals("Your Brief — The model didn’t return a complete response",
            reportIssueTitle("Your Brief", "The model didn’t return a complete response. Try again."))
        assertEquals("Twidget closed unexpectedly", reportIssueTitle(null, "Twidget closed unexpectedly"))
    }

    @Test fun keepsLocalizedTextAndVersionNumbers() {
        assertEquals("Comptes — Connexion impossible", reportIssueTitle("Comptes", "Connexion impossible. Réessayez."))
        assertEquals("Update — Version 1.4.0 failed", reportIssueTitle("Update", "Version 1.4.0 failed. Retry."))
    }

    @Test fun longTitlesStayWithinTheServiceLimitWithoutSplittingSurrogates() {
        val title = reportIssueTitle(null, "a".repeat(118) + "📱more")
        assertEquals("a".repeat(118) + "…", title)
        assertTrue(reportIssueTitle("Dashboard", "Example ".repeat(30)).length <= 120)
    }
}
