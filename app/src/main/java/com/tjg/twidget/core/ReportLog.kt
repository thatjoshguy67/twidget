package com.tjg.twidget.core

import com.tjg.twidget.brief.BriefReviewFailure
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.json.JSONArray
import org.json.JSONObject

/** Callers supply the operation, never a URL, request payload or exception text. */
internal enum class ReportOperation {
    BRIDGE_ANALYTICS, BRIDGE_ACTIVITY, BRIDGE_BACKFILL, BRIDGE_PROFILE, BRIDGE_HISTORY,
    BRIDGE_FOLLOWERS, BRIDGE_INSTALLATION, FX_PROFILE, FX_TIMELINE, VX_TIMELINE, X_PROFILE, X_API,
    TWITTERAPIS_PROFILE, TWITTERAPIS_TIMELINE, TWITTERAPIS_CONVERSATION,
    AI_CONTEXT, GEMINI_BRIEF, GEMINI_REVIEW, OPENAI_AUTH, OPENAI_MODELS, OPENAI_GENERATE,
}

internal object ReportLog {
    enum class Event {
        START, WIDGET_REFRESH, WIDGET_RETRY, AI_LOCAL_FAILURE, AI_LOCAL, AI_CLOUD, AI_TEMPLATE,
        REVIEW_START, REVIEW_SUCCESS, REVIEW_FAILURE, REVIEW_UNAVAILABLE, REVIEW_RETRY,
        DASHBOARD_OPEN, BRIEF_OPEN, REVIEW_OPEN, IMPORT_OPEN, IMPORT_FAILED, IMPORT_COMPLETE,
        REFRESH_START, REFRESH_SUCCESS, REFRESH_FAILED, HTTP,
        BRIDGE_COOLDOWN, FOLLOWERS_CACHE, BRIEF_RETRY, BRIEF_COOLDOWN, BRIEF_REPAIR, BRIEF_REPAIR_FAILED, BRIEF_CLOUD_FAILURE,
    }

    enum class NetworkFailure { TIMEOUT, DNS, CONNECTION, TLS, INTERRUPTED, IO }

    data class Entry(
        val event: Event,
        val operation: ReportOperation? = null,
        val status: Int? = null,
        val failure: NetworkFailure? = null,
        val reason: BriefReviewFailure? = null,
        val retrySeconds: Long? = null,
    )

    data class Group(val entry: Entry, val at: Long, val count: Int = 1, val maxMs: Long? = null)

    /** Coalesce adjacent bursts, preserving the first timestamp and slowest request. */
    class History {
        private val groups = ArrayDeque<Group>()

        @Synchronized fun add(entry: Entry, at: Long, duration: Long? = null) {
            val last = groups.lastOrNull()
            if (last != null && last.entry == entry && at - last.at in 0..10 && last.count < 9999) {
                groups.removeLast()
                groups.addLast(last.copy(count = last.count + 1, maxMs = duration?.let { maxOf(it, last.maxMs ?: 0) }))
            } else {
                if (groups.size == 40) groups.removeFirst()
                groups.addLast(Group(entry, at, maxMs = duration))
            }
        }

        @Synchronized fun snapshot(): List<Group> = groups.toList()
    }

    private val start = System.nanoTime()
    private val history = History()
    private fun seconds() = (System.nanoTime() - start) / 1_000_000_000L

    fun record(event: Event, reason: BriefReviewFailure? = null) = history.add(Entry(event, reason = reason), seconds())

    fun action(action: Event, source: ReportOperation? = null, secondsLeft: Long? = null) =
        history.add(Entry(action, source, retrySeconds = secondsLeft), seconds())

    fun http(operation: ReportOperation, started: Long, code: Int? = null, error: IOException? = null, retrySeconds: Long? = null) {
        val failure = when (error) {
            null -> null
            is SocketTimeoutException -> NetworkFailure.TIMEOUT
            is UnknownHostException -> NetworkFailure.DNS
            is ConnectException -> NetworkFailure.CONNECTION
            is SSLException -> NetworkFailure.TLS
            is InterruptedIOException -> NetworkFailure.INTERRUPTED
            else -> NetworkFailure.IO
        }
        history.add(Entry(Event.HTTP, operation = operation, status = code?.takeIf { it in 100..599 }, failure = failure, retrySeconds = retrySeconds),
            seconds(), ((System.nanoTime() - started) / 1_000_000L).coerceIn(0, 600_000))
    }

    fun snapshot(): JSONArray = JSONArray().apply {
        for ((entry, at, count, maxMs) in history.snapshot()) put(JSONObject().apply {
            put("at", at)
            put("event", entry.event.name)
            entry.retrySeconds?.let { put("retrySeconds", it.coerceIn(0, 86400)) }
            put("count", count)
            entry.reason?.let { put("reason", it.name) }
            entry.operation?.let { put("operation", it.name) }
            entry.status?.let { put("status", it) }
            entry.failure?.let { put("failure", it.name) }
            maxMs?.let { put("maxMs", it) }
        })
    }
}
