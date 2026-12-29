package com.tjg.twidget.followers

import android.content.Context
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportLog
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.tjg.twidget.brief.BriefEngine
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.TwidgetAppVisibility
import com.tjg.twidget.widget.TwidgetBriefWidget
import com.tjg.twidget.widget.TwidgetWidget
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Downloads completed bridge rankings without exposing server scan progress in the client UI. */
class TopFollowersBridgeSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val username = inputData.getString(KEY_USERNAME).orEmpty().trim().trimStart('@')
        if (username.isBlank() || !TwidgetStore.settings(applicationContext).shareHistory ||
            TwidgetStore.accounts(applicationContext).none { it.equals(username, ignoreCase = true) }) {
            return Result.success()
        }
        return try {
            if (inputData.getBoolean(KEY_REQUEST_SCAN, false)) {
                val remote = TopFollowersBridgeCache.startScan(applicationContext, username)
                when {
                    remote.scanning -> return Result.retry()
                    remote.error.isNotBlank() -> return Result.failure()
                }
            }
            if (TopFollowersBridgeSync.refresh(applicationContext, username, notifyChanges = true) == null) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val ACTION_UPDATED = "com.tjg.twidget.TOP_FOLLOWERS_UPDATED"
        const val EXTRA_USERNAME = "username"
        private const val KEY_USERNAME = "username"
        private const val KEY_REQUEST_SCAN = "request_scan"

        fun enqueueScanRequest(context: Context, username: String) {
            val clean = username.trim().trimStart('@')
            if (clean.isBlank() || !TwidgetStore.settings(context).shareHistory) return
            val request = OneTimeWorkRequestBuilder<TopFollowersBridgeSyncWorker>()
                .setInputData(
                    Data.Builder()
                        .putString(KEY_USERNAME, clean)
                        .putBoolean(KEY_REQUEST_SCAN, true)
                        .build(),
                )
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "twidget-top-followers-bridge-${clean.lowercase(Locale.US)}",
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}

internal object TopFollowersBridgeSync {
    // Dashboard pulls need the ranking, not a forced re-download of every archive page.
    fun refreshDashboard(context: Context, username: String): Boolean = dashboardRanking(
        refresh = { refresh(context, username, notifyChanges = false) },
        cached = { TopFollowersStore.read(context, username) },
    )

    internal fun dashboardRanking(refresh: () -> TopFollowersState?, cached: () -> TopFollowersState): Boolean =
        try {
            refresh()?.complete == true
        } catch (error: HttpTransport.HttpException) {
            if (error.code != 429) throw error
            val previous = cached()
            if (!previous.complete || previous.top.isEmpty() || previous.completedAt <= 0) throw error
            ReportLog.action(ReportLog.Event.FOLLOWERS_CACHE)
            true
        }

    fun refresh(
        context: Context,
        username: String,
        notifyChanges: Boolean,
        forceArchiveRefresh: Boolean = false,
    ): TopFollowersState? {
        val previousState = TopFollowersStore.read(context, username)
        val previousArchive = if (notifyChanges && previousState.complete) TopFollowersArchiveStore.readAll(context, username) else emptyList()
        val latest = TopFollowersBridgeCache.fetch(
            context,
            username,
            completedAfter = if (forceArchiveRefresh) 0L else previousState.completedAt,
        ) ?: return null
        if (!forceArchiveRefresh && latest.completedAt <= previousState.completedAt && previousState.complete) {
            return previousState
        }

        if (TwidgetStore.accounts(context).none { it.equals(username, ignoreCase = true) }) {
            TopFollowersStore.clear(context, username)
            return null
        }
        val completed = latest.copy(
            scanning = false,
            complete = true,
            error = "",
            activeRunId = "",
        )
        TopFollowersStore.write(context, username, completed)
        context.applicationContext.sendBroadcast(
            Intent(TopFollowersBridgeSyncWorker.ACTION_UPDATED)
                .setPackage(context.packageName)
                .putExtra(TopFollowersBridgeSyncWorker.EXTRA_USERNAME, username),
        )

        if (notifyChanges) notifyNewFollower(context, username, previousState, previousArchive, completed)
        if (BriefSettingsStore.enabled(context) && username.equals(
                TwidgetStore.settings(context).username,
                ignoreCase = true,
            )
        ) {
            runCatching { BriefEngine.rebuild(context, username, force = true) }
            TwidgetBriefWidget.updateAll(context)
        }
        TwidgetWidget.updateAll(context)
        return completed
    }

    internal fun notifyNewFollower(
        context: Context,
        username: String,
        previous: TopFollowersState,
        previousArchive: List<TopFollower>,
        completed: TopFollowersState,
    ): Boolean {
        if (!previous.complete || !completed.complete || completed.completedAt <= previous.completedAt ||
            TwidgetAppVisibility.isVisible()) return false
        // A partial archive must not make an already ranked follower look new.
        val ranked = newHighRankingFollower(previous.top + previousArchive, completed.top) ?: return false
        return TopFollowersNotificationHelper.showNewHighRankingFollower(context, username, ranked.follower, ranked.rank)
    }
}

internal data class NewHighRankingFollower(
    val follower: TopFollower,
    val rank: Int,
)

internal fun newHighRankingFollower(
    previous: List<TopFollower>,
    current: List<TopFollower>,
    maxRank: Int = 50,
): NewHighRankingFollower? {
    if (previous.isEmpty() || current.isEmpty() || maxRank <= 0) return null
    // Legacy snapshots can lack IDs. Only fall back to handles if either side lacks an ID.
    val ids = mutableSetOf<String>()
    val handles = mutableSetOf<String>()
    val handlesWithoutId = mutableSetOf<String>()
    for (user in previous) {
        val handle = user.normalizedHandle()
        handles.add(handle)
        if (user.id.isBlank()) handlesWithoutId.add(handle) else ids.add(user.id)
    }
    return TopFollowersBrowserPolicy.apply(current)
        .take(maxRank)
        .firstOrNull { (_, user) ->
            val handle = user.normalizedHandle()
            if (user.id.isBlank()) handle !in handles
            else user.id !in ids && handle !in handlesWithoutId
        }
        ?.let { NewHighRankingFollower(it.follower, it.rank) }
}

private fun TopFollower.normalizedHandle(): String = username.trim().trimStart('@').lowercase(Locale.US)
