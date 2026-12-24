package com.tjg.twidget.island

import com.sameerasw.island.sdk.*
import com.tjg.twidget.data.HistorySample
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import com.tjg.twidget.brief.BriefCardType
import org.junit.Assert.*
import org.junit.Test

class IslandMapperTest {
    private val mapper = IslandMapper("test", Locale.US, "Followers", "Streak", "Your Brief",
        "Post", { "$it today" }, { "$it days" })
    private val now = ZonedDateTime.parse("2026-12-24T23:58:00Z")
    private val time = now.toInstant().toEpochMilli()
    private val account = Account("sample", 1)
    private val state = IslandState(account, 12432, time, 26, days = 14,
        covered = true, checkedAt = time, reminder = true, brief = BriefPreview("Your goal is still in view.", "See your progress."))
    private fun map(input: IslandState = state) = mapper.map(account, input, now)

    @Test fun onlyPublishedMetricCardsHavePages() {
        val payload = map().withCardSurfaces()
        for (key in listOf("followers", "streak")) {
            val page = requireNotNull(payload.surfaceCard(IslandSurfaceKey.brief(key)))
            assertTrue(requireNotNull(page.pageHeightDp) > 0)
            assertNull(page.onTap)
            assertEquals(page, payload.surfaceCard(IslandSurfaceKey.card(key, IslandCardShape.WIDE)))
            assertEquals(page, payload.surfaceCard(IslandSurfaceKey.card(key, IslandCardShape.SQUARE)))
        }
        assertNull(payload.surfaceCard("brief.brief"))
        assertNull(payload.surfaceCard("card.other.streak"))
        assertNull(map(state.copy(days = 0)).withCardSurfaces().surfaceCard("brief.streak"))
        assertNull(map(state.copy(followers = null)).withCardSurfaces().surfaceCard("brief.followers"))
        assertEquals("test.island.BRIEF", payload.surfaceCard("card.wide.brief")?.onTap?.target)
        assertEquals("test.island.DASHBOARD", payload.items.first().interactions.onTap?.target)
        assertNull(map().surfaceCard("brief.followers"))
    }

    @Test fun graphUsesRealLocalDaysAcrossDaylightSaving() {
        val local = ZonedDateTime.parse("2026-03-30T00:15:00+01:00[Europe/London]")
        fun sample(daysAgo: Long) = HistorySample("", 100 - daysAgo, 0, 0, 0,
            local.minusDays(daysAgo).toInstant().toEpochMilli())
        val history = listOf(sample(7), sample(6), sample(5).copy(estimated = true),
            sample(4).copy(followersKnown = false), sample(2).copy(followers = 0), sample(1))
        val week = followerWeek(history, sample(1).timestamp, 101, local)
        assertEquals(local.toLocalDate().minusDays(6), week.first().first)
        assertEquals(listOf(94L, null, null, null, 0L, 101L, null), week.map { it.second })
    }

    @Test fun observations() {
        val item = map().items.first()
        assertFalse(item.compactVisible)
        assertEquals(IslandCardShape.SQUARE, map().briefCards.first().shape)
        assertEquals(IslandCardShape.WIDE, map(state.copy(wide = true)).briefCards.first().shape)
        assertEquals("12.4K", item.compact.last().text)
        assertEquals("12,432", item.line?.start)
        assertEquals("+26 today", item.line?.end)
        assertEquals("-5 today", map(state.copy(delta = -5)).items.first().line?.end)
        assertEquals("Followers", map(state.copy(delta = null)).items.first().line?.end)
        assertEquals("0", map(state.copy(followers = 0)).items.first().line?.start)
        for (input in listOf(state.copy(followers = null), state.copy(syncedAt = time - IslandMapper.DAY),
            state.copy(syncedAt = time + 1), state.copy(syncedAt = 0))) {
            assertFalse(map(input).briefCards.any { it.key == "followers" })
            assertFalse(map(input).items.any { it.key == "followers" })
        }
    }

    @Test fun reminderRequiresFreshCompleteUnpostedActivity() {
        assertEquals(IslandTone.ALERT, map().items.last().line?.tone)
        for (input in listOf(state.copy(posted = true), state.copy(covered = false), state.copy(days = 0),
            state.copy(reminder = false), state.copy(checkedAt = time - IslandMapper.FRESH))) {
            assertFalse(map(input).items.any { it.key == "streak" })
        }
    }

    @Test fun rollover() {
        for (later in listOf(now.plusMinutes(3), now.plusMinutes(3).withZoneSameInstant(ZoneId.of("Europe/London")))) {
            val item = mapper.map(account, state, later).items.single()
            assertEquals("Followers", item.line?.end)
        }
    }

    @Test fun timezoneChangesWhichObservationsBelongToToday() {
        val instant = now.minusMinutes(57)
        val checked = instant.minusMinutes(3).toInstant().toEpochMilli()
        val sample = state.copy(syncedAt = checked, checkedAt = checked)
        assertEquals(2, mapper.map(account, sample, instant).items.size)
        val paris = instant.withZoneSameInstant(ZoneId.of("Europe/Paris"))
        assertEquals("Followers", mapper.map(account, sample, paris).items.single().line?.end)
    }

    @Test fun briefUsesBothDashboardLinesAndRedactsBothWhenPrivate() {
        val card = map().briefCards.last()
        assertEquals("Your goal is still in view.", card.title)
        assertEquals("See your progress.", card.subtitle)
        val hidden = map(state.copy(brief = BriefPreview(null, "Brief ready"))).briefCards.last()
        assertEquals("Your Brief", hidden.title)
        assertEquals("Brief ready", hidden.subtitle)
    }

    @Test fun briefArtworkChangesEvenWhenCopyDoesNot() {
        val hero = BriefPreview("Progress", "Today", BriefCardType.MILESTONE)
        val milestone = map(state.copy(brief = hero)).briefCards.last()
        assertEquals("brief.milestone", milestone.iconId)
        val loss = hero.copy(hero = BriefCardType.GROWTH, today = -2)
        assertEquals("brief.inactivity", map(state.copy(brief = loss)).briefCards.last().iconId)
        assertEquals("brief.growth", loss.copy(today = 3).iconId)
        assertEquals("brief.summary", BriefPreview(null, "Brief ready").iconId)
    }

    @Test fun ownershipAndOptOut() {
        for (owner in listOf(null, Account("other", 1), account.copy(generation = 2))) {
            assertEquals(IslandPayload(), mapper.map(owner, state, now))
        }
        assertEquals(IslandPayload(), map(IslandState(account)))
        assertEquals(2, map(state.copy(brief = null)).briefCards.size)
        assertEquals("test.island.BRIEF", map().briefCards.last().onTap?.target)
        assertEquals("test.island.DASHBOARD", map().briefCards.first().onTap?.target)
        assertEquals(IslandCardShape.WIDE, map().briefCards.last().shape)
    }
}
