package com.tjg.twidget.core

import java.net.URL
import org.json.JSONObject

/** The bridge shares a fixed request window across accounts and dashboard sources. */
internal class BridgeReadCooldown(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val deadlines = mutableMapOf<String, Long>()

    private fun origin(url: String) = URL(url).let { "${it.protocol}://${it.authority}" }

    @Synchronized fun remaining(url: String): Long {
        val time = now()
        deadlines.entries.removeAll { it.value <= time }
        val until = deadlines[origin(url)] ?: return 0
        return (until - time + 999) / 1000
    }

    @Synchronized fun observe(url: String, response: HttpTransport.Response) {
        // Scan, registration and provider quotas must never pause unrelated reads.
        if (response.code != 429 || runCatching { JSONObject(response.body).optString("error") }.getOrNull() != "rate_limited") return
        val seconds = response.retrySeconds?.coerceIn(1, 3600) ?: 60L
        val key = origin(url)
        deadlines[key] = maxOf(deadlines[key] ?: Long.MIN_VALUE, now() + seconds * 1000)
    }
}
