package com.tjg.twidget.data

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.json.JSONArray

data class StreakSnapshot(
    val streak: Int,
    val activeToday: Boolean,
    val lastActiveDay: String?,
    val lastOriginalPostAt: Long = 0L,
    val activityWindowStartAt: Long = 0L,
    val activityCheckedAt: Long = 0L,
    val activityComplete: Boolean = false,
    val longestStreak: Int = 0,
    val previousLongestStreak: Int = 0,
    val activeDays: Set<String> = emptySet(),
)

object DailyStreakStore {
    private const val PREFS = "twidget_daily_streak"
    private const val DATA_VERSION = 2
    private data class CachedDays(val raw: String, val days: Set<String>)
    private data class CachedSnapshot(
        val raw: String?,
        val todayKey: String,
        val version: Int,
        val latestPost: Long,
        val windowStart: Long,
        val checkedAt: Long,
        val complete: Boolean,
        val snapshot: StreakSnapshot,
    )
    private val daysCache = HashMap<String, CachedDays>()
    private val snapshotCache = HashMap<String, CachedSnapshot>()

    fun mergeOriginalActivity(
        context: Context,
        username: String,
        timestamps: Set<Long>,
        windowStartAt: Long,
        checkedAt: Long,
        complete: Boolean,
    ): Set<String> {
        synchronized(com.tjg.twidget.data.TwidgetStore) {
            val accountKey = key(username)
            val preferences = prefs(context)
            val migrated = preferences.getInt(versionKey(accountKey), 0) == DATA_VERSION
            val existing = if (migrated) activeDays(context, username) else emptySet()
            val detected = timestamps.filter { it > 0L }.mapTo(mutableSetOf()) { localDayKey(it) }
            val merged = existing + detected
            val latestDetected = timestamps.maxOrNull() ?: 0L
            val previousLatest = if (migrated) preferences.getLong(latestPostKey(accountKey), 0L) else 0L
            preferences.edit()
                .putString(accountKey, JSONArray(merged.sorted()).toString())
                .putInt(versionKey(accountKey), DATA_VERSION)
                .putLong(latestPostKey(accountKey), maxOf(previousLatest, latestDetected))
                .putLong(windowStartKey(accountKey), windowStartAt)
                .putLong(checkedAtKey(accountKey), checkedAt)
                .putBoolean(completeKey(accountKey), complete)
                .apply()
            return merged
        }
    }

    fun snapshot(context: Context, username: String): StreakSnapshot {
        val accountKey = key(username)
        val preferences = prefs(context)
        val currentVersion = preferences.getInt(versionKey(accountKey), 0)
        val raw = if (currentVersion == DATA_VERSION) preferences.getString(accountKey, null) else null
        val today = LocalDate.now(ZoneId.systemDefault())
        val todayKey = today.toString()
        val latestPost = preferences.getLong(latestPostKey(accountKey), 0L)
        val windowStart = preferences.getLong(windowStartKey(accountKey), 0L)
        val checkedAt = preferences.getLong(checkedAtKey(accountKey), 0L)
        val complete = currentVersion == DATA_VERSION && preferences.getBoolean(completeKey(accountKey), false)
        synchronized(snapshotCache) {
            snapshotCache[accountKey]?.takeIf {
                it.raw == raw && it.todayKey == todayKey && it.version == currentVersion &&
                    it.latestPost == latestPost && it.windowStart == windowStart &&
                    it.checkedAt == checkedAt && it.complete == complete
            }?.snapshot?.let { return it }
        }
        // Version 1 mixed replies with original posts and cannot be repaired
        // from the stored day alone. Hide it until the next activity refresh
        // rebuilds recent days using the original-tweet-only policy.
        val days = if (currentVersion == DATA_VERSION) activeDays(context, username) else emptySet()
        val activeToday = todayKey in days
        val streak = computeStreak(days, today)
        val lastActiveDay = days.maxOrNull()
        return StreakSnapshot(
            streak = streak,
            activeToday = activeToday,
            activeDays = days,
            lastActiveDay = lastActiveDay,
            longestStreak = computeLongestStreak(days),
            previousLongestStreak = computeLongestStreak(days - todayKey),
            lastOriginalPostAt = latestPost,
            activityWindowStartAt = windowStart,
            activityCheckedAt = checkedAt,
            activityComplete = complete,
        ).also { built ->
            synchronized(snapshotCache) {
                if (snapshotCache.size >= 8) snapshotCache.clear()
                snapshotCache[accountKey] = CachedSnapshot(
                    raw, todayKey, currentVersion, latestPost, windowStart, checkedAt, complete, built,
                )
            }
        }
    }

    fun activeDays(context: Context, username: String): Set<String> {
        val accountKey = key(username)
        val raw = prefs(context).getString(accountKey, null) ?: run {
            synchronized(daysCache) { daysCache.remove(accountKey) }
            return emptySet()
        }
        synchronized(daysCache) {
            daysCache[accountKey]?.takeIf { it.raw == raw }?.days?.let { return it }
        }
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (index in 0 until array.length()) {
                    val day = array.optString(index)
                    if (day.isNotBlank()) add(day)
                }
            }
        }.getOrDefault(emptySet()).also { parsed ->
            synchronized(daysCache) {
                if (daysCache.size >= 8) daysCache.clear()
                daysCache[accountKey] = CachedDays(raw, parsed)
            }
        }
    }

    internal fun computeStreak(activeDays: Set<String>, today: LocalDate): Int {
        var cursor = if (activeDays.contains(today.toString())) {
            today
        } else {
            today.minusDays(1)
        }
        if (!activeDays.contains(cursor.toString())) return 0
        var streak = 0
        while (activeDays.contains(cursor.toString())) {
            streak++
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    internal fun computeLongestStreak(activeDays: Set<String>): Int {
        val dates = activeDays.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()
        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        for (date in dates) {
            run = if (previous?.plusDays(1) == date) run + 1 else 1
            longest = maxOf(longest, run)
            previous = date
        }
        return longest
    }

    internal fun localDayKey(timestamp: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(timestamp).atZone(zoneId).toLocalDate().toString()

    private fun key(username: String) =
        username.trim().trimStart('@').lowercase(Locale.US)

    private fun versionKey(accountKey: String) = "${accountKey}_version"
    private fun latestPostKey(accountKey: String) = "${accountKey}_latest_original_post"
    private fun windowStartKey(accountKey: String) = "${accountKey}_window_start"
    private fun checkedAtKey(accountKey: String) = "${accountKey}_checked_at"
    private fun completeKey(accountKey: String) = "${accountKey}_complete"

    private fun prefs(context: Context) =
        com.tjg.twidget.data.AccountPreferences.open(context, PREFS)
}
