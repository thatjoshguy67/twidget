package com.tjg.twidget.island

import com.sameerasw.island.sdk.*
import com.tjg.twidget.brief.BriefCardType
import com.tjg.twidget.brief.BriefHomeIconPolicy
import java.text.NumberFormat
import java.time.ZonedDateTime
import java.util.Locale

internal data class Account(val name: String, val generation: Long)

internal data class BriefPreview(
    val headline: String?,
    val description: String,
    val hero: BriefCardType = BriefCardType.SUMMARY,
    val today: Long = 0,
    val week: Long = 0,
    val streak: Int = 0,
) {
    val artwork = BriefHomeIconPolicy.artworkType(hero, today, week, streak)
    val iconId = "brief.${artwork.name.lowercase()}"
}

internal data class IslandState(
    val owner: Account,
    val followers: Long? = null,
    val syncedAt: Long = 0,
    val delta: Long? = null,
    val compact: Boolean = false,
    val days: Int = 0,
    val posted: Boolean = false,
    val covered: Boolean = false,
    val checkedAt: Long = 0,
    val reminder: Boolean = false,
    val brief: BriefPreview? = null,
    val wide: Boolean = false,
)

internal class IslandMapper(
    packageName: String,
    private val locale: Locale,
    private val followers: String,
    private val streak: String,
    private val brief: String,
    private val post: String,
    private val today: (String) -> String,
    private val days: (Int) -> String,
) {
    private val dashboard = IslandAction(IslandActionType.OPEN_APP, "$packageName.island.DASHBOARD")
    private val openBrief = IslandAction(IslandActionType.OPEN_APP, "$packageName.island.BRIEF")

    fun map(selected: Account?, state: IslandState, now: ZonedDateTime): IslandPayload {
        if (selected != state.owner) return IslandPayload()
        val items = mutableListOf<IslandItemPayload>()
        val cards = mutableListOf<BriefCardPayload>()
        val millis = now.toInstant().toEpochMilli()
        val start = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
        val format = NumberFormat.getIntegerInstance(locale)
        val count = state.followers
        if (count != null && count >= 0 && state.syncedAt > 0 && millis - state.syncedAt in 0 until DAY) {
            val exact = format.format(count)
            val delta = state.delta?.takeIf { state.syncedAt >= start }?.let {
                today((if (it > 0) "+" else "") + format.format(it))
            }
            cards += BriefCardPayload("followers", followers, listOfNotNull(exact, delta).joinToString(" · "),
                "person", shape = if (state.wide) IslandCardShape.WIDE else IslandCardShape.SQUARE, onTap = dashboard)
            items += IslandItemPayload("followers", listOf(
                IslandCellPayload("followers.icon", iconId = "person"),
                IslandCellPayload("followers.value", text = compact(count), tone = IslandTone.NONE)),
                compactVisible = state.compact, line = IslandLinePayload(exact, delta ?: followers, "person"),
                interactions = IslandInteractionsPayload(onTap = dashboard))
        }
        if (state.days > 0) {
            val label = days(state.days)
            cards += BriefCardPayload("streak", streak, label, "fire", shape = IslandCardShape.SQUARE, onTap = dashboard)
            if (state.reminder && !state.posted && state.covered && state.checkedAt >= start &&
                millis - state.checkedAt in 0 until FRESH) {
                items += IslandItemPayload("streak", listOf(IslandCellPayload("streak.icon", iconId = "fire")),
                    compactVisible = false, line = IslandLinePayload(label, post, "fire", IslandTone.ALERT),
                    interactions = IslandInteractionsPayload(onTap = dashboard))
            }
        }
        state.brief?.takeIf { it.description.isNotBlank() }?.let {
            // The native fallback template limits titles to 32 and subtitles to 120.
            val title = it.headline?.trim()?.takeIf(String::isNotEmpty) ?: brief
            cards += BriefCardPayload("brief", title.take(32).trimEnd(Char::isHighSurrogate),
                it.description.trim().take(120).trimEnd(Char::isHighSurrogate),
                it.iconId, tone = IslandTone.NONE, onTap = openBrief)
        }
        return IslandPayload(items = items, briefCards = cards)
    }

    private fun compact(n: Long): String {
        val unit = when {
            n >= 1_000_000_000 -> 1_000_000_000L to "B"
            n >= 1_000_000 -> 1_000_000L to "M"
            n >= 1000 -> 1000L to "K"
            else -> return n.toString()
        }
        return NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = 1
            roundingMode = java.math.RoundingMode.DOWN
        }.format(n.toDouble() / unit.first) + unit.second
    }

    companion object {
        const val DAY = 86_400_000L
        const val FRESH = 15 * 60_000L
    }
}
