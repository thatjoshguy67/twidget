package com.tjg.twidget.core

/** Process-local, bounded diagnostics. No free-form strings, URLs, account data or exception messages. */
internal object ReportLog {
    enum class Event {
        START, HTTP, NETWORK_FAILURE, WIDGET_REFRESH, WIDGET_RETRY,
        AI_LOCAL_FAILURE, AI_LOCAL, AI_CLOUD, AI_TEMPLATE, REVIEW_SUCCESS, REVIEW_FAILURE, REVIEW_UNAVAILABLE,
    }

    private val start = System.nanoTime()
    private val events = ArrayDeque<String>()

    @Synchronized
    fun record(event: Event, status: Int? = null) {
        if (events.size == 40) events.removeFirst()
        val seconds = (System.nanoTime() - start) / 1_000_000_000
        events.addLast("+${seconds}s $event" + (status?.let { " $it" } ?: ""))
    }

    @Synchronized
    fun snapshot(): String = events.joinToString("\n")
}
