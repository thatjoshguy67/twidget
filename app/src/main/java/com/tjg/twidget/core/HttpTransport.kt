package com.tjg.twidget.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** Shared HTTP helpers for short-lived JSON requests across Twidget clients. */
internal object HttpTransport {
    init {
        // HttpURLConnection keep-alive is per host. Four avatar downloads need more than the default pool.
        System.setProperty("http.keepAlive", "true")
        System.setProperty("http.maxConnections", "8")
    }
    private val bridgeCooldown = BridgeReadCooldown()
    private val bridgeReads = setOf(ReportOperation.BRIDGE_HISTORY, ReportOperation.BRIDGE_FOLLOWERS,
        ReportOperation.BRIDGE_PROFILE, ReportOperation.BRIDGE_ANALYTICS, ReportOperation.BRIDGE_ACTIVITY,
        ReportOperation.BRIDGE_BACKFILL)

    data class Response(
        val code: Int,
        val body: String,
        val headers: Map<String, List<String>> = emptyMap(),
    ) {
        val retrySeconds: Long? get() = headerValues("Retry-After").firstOrNull()?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        fun headerValues(name: String): List<String> = headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value.orEmpty()
    }

    class HttpException(val code: Int, message: String, val retryAfterSeconds: Long? = null) : IllegalStateException(message) {
        val isPermanentClientError: Boolean get() = code in 400..499 && code != 408 && code != 429
    }

    fun get(
        operation: ReportOperation,
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 10_000,
        userAgent: String? = null,
    ): Response = request(operation, "GET", url, null, headers, connectTimeoutMs, readTimeoutMs, userAgent)

    fun post(
        operation: ReportOperation,
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 10_000,
        userAgent: String? = null,
    ): Response = request(operation, "POST", url, body, headers, connectTimeoutMs, readTimeoutMs, userAgent)

    private fun request(
        operation: ReportOperation,
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        userAgent: String?,
    ): Response {
        val bridgeRead = method == "GET" && operation in bridgeReads
        if (bridgeRead) {
            val remaining = bridgeCooldown.remaining(url)
            if (remaining > 0) {
                ReportLog.action(ReportLog.Event.BRIDGE_COOLDOWN, operation, remaining)
                throw HttpException(429, "Bridge read cooldown", remaining)
            }
        }
        val started = System.nanoTime()
        var connection: HttpURLConnection? = null
        var consumed = false
        val deadline = System.nanoTime() + (connectTimeoutMs.toLong() + readTimeoutMs) * 1_000_000L
        try {
            connection = openConnection(url, method, headers, connectTimeoutMs, readTimeoutMs, userAgent)
            checkActive(deadline)
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                checkActive(deadline)
                connection.outputStream.use {
                    checkActive(deadline)
                    it.write(bytes)
                }
            }
            checkActive(deadline)
            val code = connection.responseCode
            checkActive(deadline)
            val responseHeaders = connection.headerFields.filterKeys { it != null }.mapKeys { requireNotNull(it.key) }
            val success = code in 200..299
            val limit = if (success) MAX_RESPONSE_BYTES else MAX_ERROR_BYTES
            if (success) require(connection.contentLengthLong <= limit) { "HTTP response is too large" }
            val stream = if (success) connection.inputStream else connection.errorStream
            val text = stream?.use { readUtf8(it, limit, deadline, truncate = !success) }.orEmpty()
            consumed = success
            val response = Response(code, text, responseHeaders)
            if (bridgeRead && code == 429) bridgeCooldown.observe(url, response)
            ReportLog.http(operation, started, code, retrySeconds = response.retrySeconds)
            return response
        } catch (failure: IOException) {
            ReportLog.http(operation, started, error = failure)
            throw failure
        } finally {
            // Closing a fully consumed stream releases its connection to the keep-alive pool.
            // Abort incomplete/error paths explicitly instead of pooling unread data.
            if (!consumed) connection?.disconnect()
        }
    }

    private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
    private const val MAX_ERROR_BYTES = 64 * 1024

    internal fun readUtf8(input: InputStream, limit: Int, deadline: Long = Long.MAX_VALUE, truncate: Boolean = false): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (!truncate || output.size() < limit) {
            checkActive(deadline)
            val count = input.read(buffer, 0, if (truncate) minOf(buffer.size, limit - output.size()) else buffer.size)
            if (count < 0) break
            require(output.size().toLong() + count <= limit) { "HTTP response is too large" }
            output.write(buffer, 0, count)
        }
        checkActive(deadline)
        return output.toString(StandardCharsets.UTF_8.name())
    }

    private fun checkActive(deadline: Long) {
        if (Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) {
            throw InterruptedIOException("HTTP request cancelled or timed out")
        }
    }

    fun requireSuccess(response: Response, errorPrefix: String): String {
        if (response.code !in 200..299) {
            throw HttpException(response.code, "$errorPrefix HTTP ${response.code}: ${response.body.take(300)}",
                response.retrySeconds)
        }
        return response.body
    }

    /** Opens a configured connection for streaming/binary responses. Caller must disconnect. */
    fun openConnection(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 10_000,
        userAgent: String? = null,
    ): HttpURLConnection {
        val endpoint = URL(url)
        if (endpoint.protocol != "http" && endpoint.protocol != "https") throw IOException("Expected an HTTP or HTTPS URL")
        val connection = endpoint.openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.requestMethod = method
        connection.setRequestProperty("Accept", "*/*")
        connection.setRequestProperty("Connection", "keep-alive")
        userAgent?.let { connection.setRequestProperty("User-Agent", it) }
        headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
        return connection
    }
}
