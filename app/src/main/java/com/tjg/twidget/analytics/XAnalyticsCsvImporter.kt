package com.tjg.twidget.analytics

import com.tjg.twidget.core.UiMessages
import com.tjg.twidget.data.HistorySample
import java.io.Reader
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

data class XAnalyticsMovement(
    val date: LocalDate,
    val newFollows: Long,
    val unfollows: Long,
    val impressions: Long? = null,
    val likes: Long? = null,
    val engagements: Long? = null,
    val bookmarks: Long? = null,
    val shares: Long? = null,
    val replies: Long? = null,
    val reposts: Long? = null,
    val quotes: Long? = null,
    val profileVisits: Long? = null,
    val postsCreated: Long? = null,
    val videoViews: Long? = null,
    val mediaViews: Long? = null,
)

data class XAnalyticsImport(
    val samples: List<HistorySample>,
    val movements: List<XAnalyticsMovement>,
    val firstDate: LocalDate,
    val lastDate: LocalDate,
    val detectedFollowers: Long?,
)

class AnalyticsCsvException(
    val cachedFollowers: Long,
    val detectedFollowers: Long?,
    message: String,
    cause: Throwable? = null,
    val code: String = "invalid_analytics_csv",
) : IllegalArgumentException(message, cause)

/**
 * Parses X Premium's Account overview CSV export. The export does not identify
 * its account and generally contains daily analytics plus follow/unfollow
 * movements rather than a follower total, so the caller must explicitly choose
 * an account and supply its live follower count as the trusted anchor.
 */
object XAnalyticsCsvImporter {
    private const val MAX_CSV_CHARS = 1_000_000
    private val dateFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, uuuu", Locale.US)
        .withResolverStyle(ResolverStyle.STRICT)

    fun parse(
        reader: Reader,
        anchorFollowers: Long,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): XAnalyticsImport {
        var detectedFollowers: Long? = null
        try {
            require(anchorFollowers >= 0L) { UiMessages.message(UiMessages.Key.ERROR_CSV_ANCHOR) }
            val records = parseCsv(reader)
            require(records.size >= 2) { UiMessages.message(UiMessages.Key.ERROR_CSV_EMPTY) }

            val header = records.first().mapIndexed { index, value ->
                value.removePrefix("\uFEFF").trim().lowercase(Locale.US) to index
            }.toMap()
            val dateIndex = header["date"] ?: throw IllegalArgumentException(UiMessages.message(UiMessages.Key.ERROR_CSV_COLUMN, "Date"))
            val followsIndex = header["new follows"]
                ?: throw IllegalArgumentException(UiMessages.message(UiMessages.Key.ERROR_CSV_COLUMN, "New follows"))
            val unfollowsIndex = header["unfollows"]
                ?: throw IllegalArgumentException(UiMessages.message(UiMessages.Key.ERROR_CSV_COLUMN, "Unfollows"))
            val followerCountIndex = listOf("followers", "follower count", "total followers")
                .firstNotNullOfOrNull(header::get)
            val requiredWidth = maxOf(dateIndex, followsIndex, unfollowsIndex) + 1
            val dataRecords = records.drop(1).filterNot { row -> row.all { it.isBlank() } }
            val followerTotals = mutableMapOf<LocalDate, Long>()
            val days = dataRecords.mapIndexed { offset, row ->
                require(row.size >= requiredWidth) { UiMessages.message(UiMessages.Key.ERROR_CSV_ROW, offset + 2, "—") }
                val movement = XAnalyticsMovement(
                    date = runCatching { LocalDate.parse(row[dateIndex].trim(), dateFormatter) }
                        .getOrElse { throw IllegalArgumentException(UiMessages.message(UiMessages.Key.ERROR_CSV_ROW, offset + 2, "Date")) },
                    newFollows = unsignedLong(row[followsIndex], offset + 2, "New follows"),
                    unfollows = unsignedLong(row[unfollowsIndex], offset + 2, "Unfollows"),
                    impressions = optionalUnsignedLong(row, header, offset + 2, "Impressions"),
                    likes = optionalUnsignedLong(row, header, offset + 2, "Likes"),
                    engagements = optionalUnsignedLong(row, header, offset + 2, "Engagements"),
                    bookmarks = optionalUnsignedLong(row, header, offset + 2, "Bookmarks"),
                    shares = optionalUnsignedLong(row, header, offset + 2, "Shares"),
                    replies = optionalUnsignedLong(row, header, offset + 2, "Replies"),
                    reposts = optionalUnsignedLong(row, header, offset + 2, "Reposts"),
                    quotes = optionalUnsignedLong(row, header, offset + 2, "Quotes"),
                    profileVisits = optionalUnsignedLong(row, header, offset + 2, "Profile visits"),
                    postsCreated = optionalUnsignedLong(row, header, offset + 2, "Create Post"),
                    videoViews = optionalUnsignedLong(row, header, offset + 2, "Video views"),
                    mediaViews = optionalUnsignedLong(row, header, offset + 2, "Media views"),
                )
                followerCountIndex?.let { index ->
                    row.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { value ->
                        followerTotals[movement.date] = unsignedLong(value.replace(",", ""), offset + 2, "Followers")
                    }
                }
                validateMetricConsistency(movement, offset + 2)
                movement
            }.sortedByDescending { it.date }

            require(days.isNotEmpty()) { UiMessages.message(UiMessages.Key.ERROR_CSV_EMPTY) }
            detectedFollowers = followerTotals[days.first().date]
            require(days.size <= 366) { UiMessages.message(UiMessages.Key.ERROR_CSV_YEAR) }
            require(days.map { it.date }.distinct().size == days.size) { UiMessages.message(UiMessages.Key.ERROR_CSV_DUPLICATE) }
            require(days.first().date == today) {
                UiMessages.message(UiMessages.Key.ERROR_CSV_OLD)
            }
            days.zipWithNext().forEach { (newer, older) ->
                require(older.date == newer.date.minusDays(1)) {
                    UiMessages.message(UiMessages.Key.ERROR_CSV_GAP, older.date, newer.date)
                }
            }

            detectedFollowers?.let { detected ->
                if (abs(detected - anchorFollowers) > XAnalyticsImportPolicy.importTolerance(0, anchorFollowers)) {
                    throw AnalyticsValidationException(
                        code = "analytics_follower_mismatch",
                        expectedFollowers = anchorFollowers,
                        detectedFollowers = detected,
                        message = "The follower count in the CSV does not match the cached account count.",
                        comparisonDay = days.first().date.toString(),
                    )
                }
            }

            var followers = anchorFollowers
            val samplesDescending = mutableListOf<HistorySample>()
            days.forEachIndexed { index, day ->
                if (followers >= 0L) {
                    samplesDescending += HistorySample(
                        dayLabel = day.date.format(DateTimeFormatter.ofPattern("MMM d", Locale.US)),
                        followers = followers,
                        following = 0L,
                        posts = 0L,
                        likes = 0L,
                        timestamp = day.date.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                        followersKnown = true,
                        followingKnown = false,
                        postsKnown = false,
                        likesKnown = false,
                        imported = true,
                    )
                }
                val movement = day.newFollows - day.unfollows
                followers -= movement
                val elapsedDays = index + 1
                val tolerance = XAnalyticsImportPolicy.importTolerance(elapsedDays, anchorFollowers)
                if (followers < -tolerance) {
                    impossibleCount(
                        cachedFollowers = anchorFollowers,
                        date = day.date.minusDays(1),
                    )
                }
            }
            val samples = samplesDescending.asReversed()

            return XAnalyticsImport(
                samples = samples,
                movements = days.asReversed(),
                firstDate = days.last().date,
                lastDate = days.first().date,
                detectedFollowers = detectedFollowers,
            )
        } catch (error: AnalyticsValidationException) {
            throw error
        } catch (error: AnalyticsCsvException) {
            throw error
        } catch (error: IllegalArgumentException) {
            throw AnalyticsCsvException(
                cachedFollowers = anchorFollowers,
                detectedFollowers = detectedFollowers,
                message = error.message ?: UiMessages.message(UiMessages.Key.ERROR_CSV_INVALID),
                cause = error,
            )
        }
    }

    private fun impossibleCount(
        cachedFollowers: Long,
        date: LocalDate,
    ): Nothing {
        throw AnalyticsCsvException(
            cachedFollowers = cachedFollowers,
            detectedFollowers = null,
            message = "The follower changes in this export would produce a negative count on $date. " +
                "X Analytics and the saved count may have updated at different times.",
            code = "analytics_impossible_followers",
        )
    }

    private fun unsignedLong(value: String, row: Int, column: String): Long {
        val clean = value.trim()
        require(clean.matches(Regex("[0-9]+"))) { UiMessages.message(UiMessages.Key.ERROR_CSV_ROW, row, column) }
        return clean.toLongOrNull() ?: throw IllegalArgumentException(UiMessages.message(UiMessages.Key.ERROR_CSV_ROW, row, column))
    }

    private fun optionalUnsignedLong(
        row: List<String>,
        header: Map<String, Int>,
        rowNumber: Int,
        column: String,
    ): Long? {
        val index = header[column.lowercase(Locale.US)] ?: return null
        require(index < row.size) { UiMessages.message(UiMessages.Key.ERROR_CSV_ROW, rowNumber, column) }
        return row[index].takeIf { it.isNotBlank() }?.let { unsignedLong(it, rowNumber, column) }
    }

    private fun validateMetricConsistency(movement: XAnalyticsMovement, rowNumber: Int) {
        val engagements = movement.engagements ?: return
        val visibleEngagements = listOf(
            movement.likes,
            movement.bookmarks,
            movement.shares,
            movement.replies,
            movement.reposts,
        ).sumOf { it ?: 0L }
        require(engagements >= visibleEngagements) {
            UiMessages.message(UiMessages.Key.ERROR_CSV_INCONSISTENT, rowNumber, engagements, visibleEngagements)
        }
    }

    private fun parseCsv(reader: Reader): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        val text = buildString {
            val buffer = CharArray(4_096)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                val count = reader.read(buffer)
                if (count < 0) break
                require(length + count <= MAX_CSV_CHARS) { UiMessages.message(UiMessages.Key.ERROR_CSV_SIZE, MAX_CSV_CHARS) }
                append(buffer, 0, count)
            }
        }
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                quoted && char == '"' && index + 1 < text.length && text[index + 1] == '"' -> {
                    field.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                !quoted && char == ',' -> {
                    row += field.toString()
                    field.setLength(0)
                }
                !quoted && (char == '\n' || char == '\r') -> {
                    row += field.toString()
                    field.setLength(0)
                    if (row.any { it.isNotEmpty() }) rows += row.toList()
                    row.clear()
                    if (char == '\r' && index + 1 < text.length && text[index + 1] == '\n') index++
                }
                else -> field.append(char)
            }
            index++
        }
        require(!quoted) { UiMessages.message(UiMessages.Key.ERROR_CSV_QUOTES) }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            if (row.any { it.isNotEmpty() }) rows += row.toList()
        }
        return rows
    }

}

object XAnalyticsImportPolicy {
    private const val DAY_MILLIS = 24 * 60 * 60 * 1000L

    fun validate(
        imported: List<HistorySample>,
        trusted: List<HistorySample>,
        currentFollowers: Long,
    ): Int {
        require(imported.isNotEmpty()) { UiMessages.message(UiMessages.Key.ERROR_CSV_EMPTY) }
        val newest = imported.maxBy { it.timestamp }
        if (abs(newest.followers - currentFollowers) > importTolerance(0, currentFollowers)) {
            throw AnalyticsValidationException(
                code = "analytics_follower_mismatch",
                expectedFollowers = currentFollowers,
                detectedFollowers = newest.followers,
                message = "The latest follower count does not match this account.",
            )
        }
        val importedByDay = imported.associateBy { it.timestamp }
        val anchors = trusted
            .filter { !it.estimated && (!it.imported || it.sharedImport) && it.followersKnown }
            .filter { importedByDay.containsKey(it.timestamp) }
            .sortedBy { it.timestamp }
        val historical = anchors.filter { it.timestamp < newest.timestamp }
        if (historical.isEmpty()) {
            throw AnalyticsValidationException(
                code = "insufficient_trusted_history",
                expectedFollowers = null,
                detectedFollowers = null,
                message = "There is not enough trusted local history to verify this CSV yet.",
            )
        }
        anchors.forEach { anchor ->
            val reconstructed = importedByDay.getValue(anchor.timestamp)
            val days = (abs(newest.timestamp - anchor.timestamp).toDouble() / DAY_MILLIS).roundToInt()
            val tolerance = importTolerance(days, currentFollowers)
            if (abs(anchor.followers - reconstructed.followers) > tolerance) {
                throw AnalyticsValidationException(
                    code = "analytics_trend_mismatch",
                    expectedFollowers = anchor.followers,
                    detectedFollowers = reconstructed.followers,
                    message = "The CSV follower trend differs from trusted local history on ${anchor.dayLabel}.",
                    comparisonDay = anchor.dayLabel,
                )
            }
        }
        return anchors.size
    }

    fun trendTolerance(days: Int, currentFollowers: Long = 0L): Long =
        maxOf(
            3L,
            ceil(currentFollowers * 0.001).toLong(),
            ceil(maxOf(0, days) / 30.0).toLong() * 2L,
        )

    // CSV exports and profile snapshots have no shared capture timestamp. Allow
    // a small, bounded difference (0.3%, rounded up), without accumulating a
    // fresh allowance per day or replacing independently observed history.
    // Keep this policy in sync with bridge/src/analytics-import.js.
    fun importTolerance(days: Int, currentFollowers: Long): Long =
        maxOf(trendTolerance(days, currentFollowers), ceil(currentFollowers * 0.003).toLong())
}

class AnalyticsValidationException(
    val code: String,
    val expectedFollowers: Long?,
    val detectedFollowers: Long?,
    message: String,
    val comparisonDay: String? = null,
) : IllegalArgumentException(message)
