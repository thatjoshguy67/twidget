package com.tjg.twidget.island

import android.content.Context
import android.app.KeyguardManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.BriefHomeCardCopy
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.main.StreakCardPolicy
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefStore
import com.tjg.twidget.data.TwidgetStore
import java.time.ZonedDateTime

internal fun Context.islandState(owner: Account, now: ZonedDateTime, checkReminder: Boolean = false): IslandState {
    val name = owner.name
    val snapshot = if (enabled("followers")) TwidgetStore.accountSnapshot(this, name) else null
    val stats = snapshot?.stats?.takeIf { it.followersKnown && it.userName.trimStart('@').equals(name, true) }
    val activity = if (enabled("streak")) DailyStreakStore.snapshot(this, name) else null
    val day = now.toLocalDate()
    val due = day.atStartOfDay().plusMinutes(minute().toLong()).atZone(now.zone)
    val elapsed = now.toInstant().toEpochMilli() - due.toInstant().toEpochMilli()
    val reminder = checkReminder && enabled("remind") && elapsed in 0 until IslandMapper.FRESH && islandOnline()
    val preview = if (enabled("brief") && BriefSettingsStore.enabled(this) &&
        !BriefSettingsStore.contentRegenerationPending(this) && BriefSettingsStore.enabledContent(this).isNotEmpty()) {
        BriefStore.read(this, name)?.takeIf { it.username.equals(name, true) && it.isCurrentAccount(this) }
            ?.let { source ->
                val presentation = BriefStore.presentation(this, name, source) ?: return@let null
                if (enabled("private") || !getSystemService(android.os.PowerManager::class.java).isInteractive ||
                    getSystemService(KeyguardManager::class.java).isDeviceLocked)
                    BriefPreview(null, getString(R.string.island_ready))
                else {
                    val streak = activity ?: DailyStreakStore.snapshot(this, name)
                    BriefPreview(presentation.title, BriefHomeCardCopy.description(this, presentation.heroType, streak),
                        presentation.heroType, source.followersToday, source.followersWeek, streak.streak)
                }
            }
    } else null
    return IslandState(owner, stats?.followersCount, stats?.syncedAt ?: 0,
        snapshot?.todayDeltaOrNull({ it.followersKnown && !it.estimated }, { it.followers })
            ?.takeIf { snapshot.stats.syncedAt >= day.atStartOfDay(now.zone).toInstant().toEpochMilli() },
        enabled("compact"), activity?.streak ?: 0, activity?.activeToday == true || (activity?.lastOriginalPostAt ?: 0) >=
            day.atStartOfDay(now.zone).toInstant().toEpochMilli(),
        activity != null && StreakCardPolicy.covers(activity, day, day),
        activity?.activityCheckedAt ?: 0, reminder, preview, wide = enabled("wide"),
        week = if (stats != null) followerWeek(snapshot.history, stats.syncedAt, stats.followersCount, now) else emptyList(),
        activity = activity)
}

internal fun Context.islandOnline(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java)
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

internal fun Context.islandMapper() = IslandMapper(packageName, resources.configuration.locales[0],
    getString(R.string.followers), getString(R.string.island_streak_short), getString(R.string.settings_your_brief),
    getString(R.string.island_post), { getString(R.string.island_delta, it) },
    { resources.getQuantityString(R.plurals.streak_days, it, it) })
