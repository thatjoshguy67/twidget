package com.tjg.twidget.bridge

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.tjg.twidget.core.AppExecutors
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportOperation
import com.tjg.twidget.data.SecureCredentialStore
import com.tjg.twidget.data.TwidgetStore
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Opt-in install-scoped default selection, not a claim of X account ownership. */
object PrimaryProfileReporter {
    private const val PREFS = "twidget_primary_profile"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val syncLock = Any()

    fun enqueue(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val settings = TwidgetStore.settings(app)
        if (!settings.shareHistory && prefs.getString("endpoint", null) == null) return
        val endpoint = runCatching { TwidgetStore.bridgeEndpoint(settings) }.getOrNull() ?: return
        val stats = TwidgetStore.currentStats(app, settings.username)
        val queuedFor = "${endpoint.url}:${primaryProfileUsername(settings.shareHistory, settings.username, stats.userName, stats.isPrivate)}"
        // Network retries are durable. Repeated profile hydration need not grow the work queue.
        synchronized(this) {
            if (!force && prefs.getString("queued_for", null) == queuedFor &&
                prefs.getLong("queued_at", 0L) > System.currentTimeMillis() - 60 * 60 * 1000L) return
            prefs.edit().putLong("queued_at", System.currentTimeMillis()).putString("queued_for", queuedFor).apply()
        }
        AppExecutors.execute(onRejected = { prefs.edit().remove("queued_at").apply() }) {
            WorkManager.getInstance(app).enqueueUniqueWork(
                "twidget-primary-profile", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<PrimaryProfileSyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
            )
        }
    }

    internal fun sync(context: Context, stopped: () -> Boolean): Boolean = synchronized(syncLock) {
        stopped() || sync(context)
    }

    private fun sync(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val settings = TwidgetStore.settings(context)
        val endpoint = TwidgetStore.bridgeEndpoint(settings)
        val profile = TwidgetStore.currentStats(context, settings.username)
        val username = primaryProfileUsername(settings.shareHistory, settings.username, profile.userName, profile.isPrivate)
        val previousEndpoint = prefs.getString("endpoint", null)
        if (previousEndpoint == null && username == null) return true
        val legacy = prefs.getString("install_key", null)
        val key = SecureCredentialStore.readOrCreate(context, SecureCredentialStore.PRIMARY_PROFILE_INSTALL_KEY) {
            legacy?.takeIf { it.isNotBlank() } ?: ByteArray(32).also(SecureRandom()::nextBytes)
                .joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }
        }
        if (legacy != null) check(prefs.edit().remove("install_key").commit())

        fun send(url: String, token: String, name: String?) {
            val headers = buildMap {
                put("Content-Type", "application/json")
                put("X-Twidget-Install-Key", key)
                if (token.isNotBlank()) put("Authorization", "Bearer $token")
            }
            // Never put the install capability or its request body into BridgeLog.
            val result = HttpTransport.post(ReportOperation.BRIDGE_INSTALLATION, "${url.trimEnd('/')}/installation/primary-profile",
                JSONObject().put("username", name ?: JSONObject.NULL).toString(), headers)
            if (result.code != 204) throw HttpTransport.HttpException(result.code, "Bridge primary profile HTTP ${result.code}")
        }

        if (previousEndpoint != null && (username == null || previousEndpoint != endpoint.url || prefs.getString("username", null) != username)) {
            // A timed-out clear can also have succeeded; do not later suppress a needed re-report.
            check(prefs.edit().remove("username").remove("synced_at").commit())
            // A saved endpoint predates current build restrictions. Forget a disallowed
            // report locally without sending its install key or token to any server.
            if (canClearRemoteProfile(previousEndpoint)) {
                val cleanupToken = if (previousEndpoint == endpoint.url) endpoint.token else
                    SecureCredentialStore.readForUpdate(context, SecureCredentialStore.PRIMARY_PROFILE_BRIDGE_TOKEN)
                send(previousEndpoint, cleanupToken, null)
            }
            check(prefs.edit().remove("endpoint").remove("username").remove("synced_at").commit())
            SecureCredentialStore.clear(context, SecureCredentialStore.PRIMARY_PROFILE_BRIDGE_TOKEN)
        }
        if (username == null) return true
        if (previousEndpoint == endpoint.url && prefs.getString("username", null) == username &&
            prefs.getLong("synced_at", 0L) > System.currentTimeMillis() - DAY_MS) return true
        // Persist cleanup information before sending: a timed-out write might have succeeded.
        SecureCredentialStore.write(context, mapOf(SecureCredentialStore.PRIMARY_PROFILE_BRIDGE_TOKEN to endpoint.token))
        check(prefs.edit().putString("endpoint", endpoint.url).remove("username").remove("synced_at").commit())
        send(endpoint.url, endpoint.token, username)
        check(prefs.edit().putString("username", username).putLong("synced_at", System.currentTimeMillis()).commit())
        // If a setting changed during the HTTP call, reconcile it in the durable retry.
        val latest = TwidgetStore.settings(context)
        return latest.shareHistory == settings.shareHistory && latest.username.equals(settings.username, true) &&
            TwidgetStore.bridgeEndpoint(latest) == endpoint
    }
}

internal fun canClearRemoteProfile(url: String): Boolean =
    url.isNotBlank() && TwidgetStore.isValidBridgeUrl(url)

internal fun primaryProfileUsername(shareHistory: Boolean, defaultUsername: String, observedUsername: String, isPrivate: Boolean?): String? {
    val clean = defaultUsername.trim().trimStart('@')
    return clean.lowercase(Locale.US).takeIf {
        shareHistory && isPrivate == false && Regex("[A-Za-z0-9_]{1,15}").matches(clean) &&
            clean.equals(observedUsername.trim().trimStart('@'), true)
    }
}

class PrimaryProfileSyncWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        if (runAttemptCount >= 5) return Result.failure()
        return try {
            if (PrimaryProfileReporter.sync(applicationContext) { isStopped }) Result.success() else Result.retry()
        } catch (error: HttpTransport.HttpException) {
            if (error.isPermanentClientError) Result.failure() else Result.retry()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
