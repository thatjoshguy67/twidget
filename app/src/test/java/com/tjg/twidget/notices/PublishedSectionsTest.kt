package com.tjg.twidget.notices

import com.tjg.twidget.R
import com.tjg.twidget.update.ReleaseNotice
import org.junit.Assert.assertEquals
import org.junit.Test

class PublishedSectionsTest {
    private fun release(tag: String) = ReleaseNotice(tag, tag, "", "", "-beta" in tag, "")
    private val latest = release("twidget-v1.5.0")
    private val beta = release("v1.4.0-beta.2")
    private val older = release("v1.4.0")
    private val releases = listOf(latest, older, beta)

    @Test fun installedBetaIsPromotedAboveHistory() {
        val newer = release("v1.4.0-beta.3")
        assertEquals(listOf(
            R.string.notices_latest_version to listOf(newer),
            R.string.notices_current_version to listOf(beta),
            R.string.notices_older_releases to listOf(latest, older),
        ), publishedSections(listOf(newer) + releases, "1.4.0-beta.2"))
    }

    @Test fun latestInstalledAppearsOnce() {
        val sections = publishedSections(releases, "1.5.0")
        assertEquals(R.string.notices_latest_current, sections.first().first)
        assertEquals(releases, sections.flatMap { it.second })
    }

    @Test fun debugPreviewIsSeparateAndDoesNotClaimAStableVersion() {
        val preview = latest.copy(upcoming = true)
        val sections = publishedSections(listOf(preview) + releases, "1.5.0-debug.42")
        assertEquals(listOf(R.string.notices_latest_version, R.string.notices_current_version, R.string.notices_older_releases), sections.map { it.first })
        assertEquals(listOf(beta, latest, older), sections.flatMap { it.second })
    }

    @Test fun stagingAndStablePreferTheirOwnChannel() {
        val feed = listOf(beta, latest, older)
        assertEquals(listOf(beta), publishedSections(feed, "1.4.0-dev.20261230.1134").first().second)
        assertEquals(listOf(latest), publishedSections(feed, "1.4.0").first().second)
        assertEquals(R.string.notices_latest_current, publishedSections(feed, "1.4.0-beta.2").first().first)
    }
}
