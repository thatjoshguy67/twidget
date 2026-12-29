package com.tjg.twidget.core

import com.tjg.twidget.followers.TopFollower
import com.tjg.twidget.followers.TopFollowersBridgeSync
import com.tjg.twidget.followers.TopFollowersState
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class BridgeReadCooldownTest {
    private val url = "https://bridge.example/history/a"
    private fun limited(seconds: String, error: String = "rate_limited") =
        HttpTransport.Response(429, """{"error":"$error"}""", mapOf("retry-after" to listOf(seconds)))

    @Test fun sharedWindowExpiresAndConcurrentResponsesCannotShortenIt() {
        var time = 0L
        val window = BridgeReadCooldown { time }
        window.observe(url, limited("20"))
        time = 19500
        assertEquals(1L, window.remaining("https://bridge.example/analytics/b"))
        assertEquals(0L, window.remaining("https://other.example/history/a"))
        time = 20000
        assertEquals(0L, window.remaining(url))
        window.observe(url, limited("bad"))
        window.observe(url, limited("2"))
        assertEquals(60L, window.remaining(url))
    }

    @Test fun analyticsThrottleStopsFollowerReadBeforeNetworkButLeavesOtherProvidersAlone() {
        val hits = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val first = hits.incrementAndGet() == 1
            val body = (if (first) """{"error":"rate_limited"}""" else "{}").toByteArray()
            exchange.responseHeaders.add("Retry-After", "30")
            exchange.sendResponseHeaders(if (first) 429 else 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.address.port}"
            assertEquals(429, HttpTransport.get(ReportOperation.BRIDGE_ANALYTICS, "$root/analytics/a").code)
            val error = assertThrows(HttpTransport.HttpException::class.java) {
                HttpTransport.get(ReportOperation.BRIDGE_FOLLOWERS, "$root/history/b/top-followers")
            }
            assertEquals(429, error.code)
            assertEquals(1, hits.get())
            assertEquals(200, HttpTransport.get(ReportOperation.FX_PROFILE, "$root/profile").code)
            assertEquals(2, hits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test fun individualQuotasAreIsolated() {
        val window = BridgeReadCooldown { 0L }
        window.observe(url, limited("3600", "history_registration_limited"))
        assertEquals(0L, window.remaining(url))
    }

    @Test fun dashboardOnlyRecovers429WithUsableRanking() {
        val state = TopFollowersState(complete = true, completedAt = 42,
            top = listOf(TopFollower("1", "test", "Test", 3, false, "")))
        fun read(code: Int, cache: TopFollowersState) = TopFollowersBridgeSync.dashboardRanking(
            { throw HttpTransport.HttpException(code, "private") }, { cache })
        assertTrue(read(429, state))
        assertThrows(HttpTransport.HttpException::class.java) { read(429, state.copy(top = emptyList())) }
        assertThrows(HttpTransport.HttpException::class.java) { read(429, state.copy(complete = false)) }
        assertThrows(HttpTransport.HttpException::class.java) { read(500, state) }
    }
}
