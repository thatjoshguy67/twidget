package com.tjg.twidget.bridge

import android.content.Context
import androidx.work.*
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.TwidgetStore
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Local migration remains usable offline; opt-in bridge moves retry durably. */
class BridgeHandleMigrationWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
        if (!TwidgetStore.settings(applicationContext).shareHistory) return Result.success()
        if (runAttemptCount >= 5) return Result.failure()
        val pending = synchronized(TwidgetStore) {
            TwidgetStore.recoverAccountMigration(applicationContext)
            prefs.all.filterKeys { it.startsWith(PENDING_PREFIX) }
        }
        var retry = false
        var permanentFailure = false
        pending.forEach { (key, value) ->
            if (isStopped || !TwidgetStore.settings(applicationContext).shareHistory) return Result.success()
            if (synchronized(TwidgetStore) { prefs.getString(key, null) != value }) return@forEach
            try {
                val record = JSONObject(value as String)
                val next = TwidgetStore.canonicalAccount(applicationContext, record.getString("next"))
                if (!HistoryPool.migrateHandle(applicationContext, record.getString("old"), next, record.getString("userId"))) {
                    return Result.success()
                }
            } catch (error: Exception) {
                if (error !is HttpTransport.HttpException || !error.isPermanentClientError) {
                    retry = true
                    return@forEach
                }
                permanentFailure = true
            }
            synchronized(TwidgetStore) {
                if (prefs.getString(key, null) == value && !prefs.edit().remove(key).commit()) retry = true
            }
        }
        return when {
            retry -> Result.retry()
            permanentFailure -> Result.failure()
            else -> Result.success()
        }
    }
    companion object {
        internal const val PENDING_PREFIX = "bridge_handle_migration_"

        fun enqueueIfPending(context: Context) {
            if (!TwidgetStore.settings(context).shareHistory) return
            val pending = synchronized(TwidgetStore) {
                TwidgetStore.recoverAccountMigration(context)
                context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE).all.keys.any { it.startsWith(PENDING_PREFIX) }
            }
            if (!pending) return
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "twidget-handle-migrations", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<BridgeHandleMigrationWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
            )
        }
    }
}
