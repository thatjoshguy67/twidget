package com.tjg.twidget.brief

import com.tjg.twidget.core.ReportLog
import com.tjg.twidget.core.HttpTransport
import java.util.concurrent.TimeUnit

/** Share provider limits across foreground, background and review requests without storing credentials. */
internal class BriefCloudCooldown(private val now: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }) {
    private data class Scope(val method: String, val revision: Long, val model: String)
    private val deadlines = mutableMapOf<Scope, Long>()

    fun remainingSeconds(route: BriefProviderConfig): Long = synchronized(deadlines) {
        val until = deadlines[Scope(route.method, route.revision, route.model)] ?: return@synchronized 0L
        ((until - now()).coerceAtLeast(0) + 999) / 1000
    }

    fun <T> request(route: BriefProviderConfig, send: () -> T): T {
        val scope = Scope(route.method, route.revision, route.model)
        synchronized(deadlines) {
            val time = now()
            deadlines.entries.removeAll { it.value <= time }
            if (scope in deadlines) throw BriefReviewException(BriefReviewFailure.QUOTA)
        }
        try {
            return send()
        } catch (error: Exception) {
            if (reviewFailure(error) == BriefReviewFailure.QUOTA) {
                val seconds = (error as? HttpTransport.HttpException)?.retryAfterSeconds ?: 60L
                ReportLog.action(ReportLog.Event.BRIEF_COOLDOWN, secondsLeft = seconds.coerceIn(1L, 86400L))
                synchronized(deadlines) {
                    val until = now() + seconds.coerceIn(1L, 86400L) * 1000
                    deadlines[scope] = maxOf(deadlines[scope] ?: until, until)
                }
            }
            throw error
        }
    }

    companion object { val shared = BriefCloudCooldown() }
}

/** One transient retry for an entire Brief, including its repair request. Runs inside runInterruptible. */
internal class BriefCloudRetry(private val pause: () -> Unit = { Thread.sleep(1000) }) {
    private var retried = false

    fun request(send: () -> String): String {
        try {
            return send()
        } catch (error: Exception) {
            val transient = when (error) {
                is HttpTransport.HttpException -> error.code in setOf(500, 502, 503, 504) &&
                    (error.retryAfterSeconds ?: 0) <= 1
                is BriefReviewException -> error.reason == BriefReviewFailure.SERVICE
                else -> false
            }
            if (retried || !transient) throw error
            ReportLog.record(ReportLog.Event.BRIEF_RETRY)
            retried = true
            pause()
            return send()
        }
    }
}
