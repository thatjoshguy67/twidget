package com.tjg.twidget.data

import com.tjg.twidget.analytics.InteractionStore
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccountHandleMigrationTest {
    @Test fun journalRoundTripsExpandedCardsAsASet() {
        val key = "dashboard_large_cards:new"
        for (cards in listOf(emptySet(), setOf("followers", "likes"))) {
            val journalEntry = JSONObject(AccountHandleMigration.encodeValue(key, cards).toString())
            assertEquals("stringSet", journalEntry.getString("type"))
            assertEquals(cards, AccountHandleMigration.decodeValue(key, journalEntry))
        }
    }

    @Test fun journalRepairsLegacyStringifiedDashboardSets() {
        val legacy = JSONObject().put("type", "string").put("value", "[followers, likes]")
        assertEquals(setOf("followers", "likes"), AccountHandleMigration.decodeValue("dashboard_large_cards:new", legacy))
        assertEquals("[followers, likes]", AccountHandleMigration.decodeValue("milestone_label_new", legacy))
    }

    @Test fun onlyAnEmptyInteractionPlaceholderCanBeIgnoredAsAMigrationCollision() {
        assertTrue(InteractionStore.isEmptyRecord("twidget_interactions", """{"daily":[],"posts":[]}"""))
        assertFalse(InteractionStore.isEmptyRecord("twidget_interactions", """{"daily":[{}],"posts":[]}"""))
        assertFalse(InteractionStore.isEmptyRecord("twidget_analytics", """{"daily":[],"posts":[]}"""))
    }

    @Test fun onlyExactAccountKeysMove() {
        assertEquals("profile_new", AccountHandleMigration.mainKey("profile_old", "old", "new"))
        assertEquals("chart_range_new_followers", AccountHandleMigration.mainKey("chart_range_old_followers", "old", "new"))
        assertEquals("today_open_new", AccountHandleMigration.mainKey("today_open_Old", "Old", "new"))
        assertNull(AccountHandleMigration.mainKey("profile_older", "old", "new"))
        assertNull(AccountHandleMigration.mainKey("chart_range_old_extra_followers", "old", "new"))
        assertEquals("new", AccountHandleMigration.companionKey("twidget_milestone_celebrations", "old", "old", "new"))
        assertEquals("new_goals", AccountHandleMigration.companionKey("twidget_account_goals", "old_goals", "old", "new"))
        assertNull(AccountHandleMigration.companionKey("twidget_account_goals", "old_extra_goals", "old", "new"))
        assertNull(AccountHandleMigration.companionKey("twidget_daily_streak", "old_extra_version", "old", "new"))
        assertNull(AccountHandleMigration.mainKey("x_api_token", "old", "new"))
        assertNull(AccountHandleMigration.mainKey("widget_account_1", "old", "new"))
    }
}
