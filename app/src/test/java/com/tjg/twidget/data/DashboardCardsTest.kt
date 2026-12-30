package com.tjg.twidget.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardCardsTest {
    private val available = listOf("followers", "top_followers", "engagement")

    @Test
    fun defaultsAreUsedBeforeTheUserCustomizesTheDashboard() {
        assertEquals(available, resolveDashboardCards(saved = null, available = available))
    }

    @Test
    fun removedCardsAreNotAddedBack() {
        assertEquals(
            listOf("followers", "engagement"),
            resolveDashboardCards(
                saved = listOf("followers", "engagement"),
                available = available,
            ),
        )
    }

    @Test
    fun retiredAndDuplicateCardsAreDiscardedWithoutChangingOrder() {
        assertEquals(
            listOf("engagement", "followers"),
            resolveDashboardCards(
                saved = listOf("engagement", "retired", "followers", "engagement"),
                available = available,
            ),
        )
    }

    @Test
    fun newLayoutPreservesOrderAndLeavesOptionalCardsAvailable() {
        val defaults = TwidgetStore.DEFAULT_DASHBOARD_CARDS
        assertEquals(listOf("milestone", "follower_count", "daily_streak", "top_followers"), defaults.take(4))
        assertEquals(18, defaults.size)
        assertEquals(defaults, resolveDashboardCards(defaults, TwidgetStore.AVAILABLE_DASHBOARD_CARDS))
        assertEquals(listOf("x_impressions", "likes_per_post"), resolveDashboardCards(
            listOf("x_impressions", "likes_per_post"), TwidgetStore.AVAILABLE_DASHBOARD_CARDS))
    }

    @Test
    fun yourBriefMovesFirstWithoutScramblingExistingCards() {
        assertEquals(
            listOf("milestone", "followers", "top_followers", "engagement"),
            prioritizeDashboardCard(
                listOf("followers", "top_followers", "milestone", "engagement"),
                "milestone",
            ),
        )
    }

    @Test
    fun aRemovedYourBriefCardIsNotAddedBackByTheOrderMigration() {
        val cards = listOf("followers", "top_followers", "engagement")
        assertEquals(cards, prioritizeDashboardCard(cards, "milestone"))
    }
}
