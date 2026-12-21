package com.tjg.twidget.settings

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import com.tjg.twidget.BuildConfig
import com.tjg.twidget.R
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.core.ReportLog
import com.tjg.twidget.data.TwidgetStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

// Old servers may acknowledge a submission with an internal receipt. Never link or display it.
internal fun isReportReference(value: String) = Regex("[A-Z][A-Z0-9]{0,15}-[0-9]{1,12}").matches(value)

internal fun githubIssueNumber(reference: String): String? =
    Regex("GH-([1-9][0-9]{0,11})").matchEntire(reference)?.groupValues?.get(1)

internal data class ProblemReport(
    val id: String,
    val title: String,
    val body: String,
    val area: String,
    val frequency: String,
    val media: Uri?,
    val bug: Uri?,
    val diagnostics: String?,
) {
    internal fun fields(): Map<String, String> = buildMap {
        put("id", id)
        put("title", title)
        put("body", body)
        put("area", area)
        put("frequency", frequency)
        // Separate from legacy "logs" uploads, whose users were promised privacy.
        diagnostics?.let { put("publicDiagnostics", it) }
    }

    fun send(context: Context): ReportResult {
        // Resolve both grants before making a request. Never omit a selected file on read failure.
        val files: Map<String, ByteArray> = try {
            buildMap {
                // Older releases promised privacy for the "media" field.
                media?.let { put(if (BuildConfig.DEBUG) "media" else "publicMedia", readFile(context, it, 10)) }
                bug?.let { put("bug", readFile(context, it, 5)) }
            }
        } catch (_: IllegalArgumentException) {
            return ReportResult(R.string.report_invalid)
        } catch (_: Exception) {
            return ReportResult(R.string.report_file_error)
        }
        // Use the first-party endpoint even for people using a custom data source.
        val endpoint = ReportAuthorization.endpoint
        val boundary = UUID.randomUUID().toString()
        val contentType = "multipart/form-data; boundary=$boundary"
        val fields = fields()
        val digest = ReportAuthorization.digest(contentType) { writeReport(it, boundary, fields, files) }
        val grant = try {
            ReportAuthorization.grant(digest)
        } catch (e: ReportAuthorization.Denied) {
            return ReportResult(if (e.status == 429) R.string.report_rate_limit else R.string.report_unavailable)
        } catch (_: Exception) {
            return ReportResult(R.string.report_unavailable)
        }
        val connection = HttpTransport.openConnection(
            endpoint, "POST",
            mapOf("Content-Type" to contentType, "Authorization" to "Bearer $grant"), readTimeoutMs = 75_000,
        )
        try {
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setChunkedStreamingMode(64 * 1024)
            connection.outputStream.buffered().use { output ->
                writeReport(output, boundary, fields, files)
            }
            return when (connection.responseCode) {
                201 -> {
                    val response = connection.inputStream.use { HttpTransport.readUtf8(it, 1024) }
                    val reference = JSONObject(response).getString("reference")
                    require(isReportReference(reference))
                    ReportResult(reference = reference)
                }
                400, 413, 415 -> ReportResult(R.string.report_invalid)
                401, 403, 404, 503 -> ReportResult(R.string.report_unavailable)
                429 -> ReportResult(R.string.report_rate_limit)
                else -> ReportResult(R.string.report_retry)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun readFile(context: Context, uri: Uri, maxMiB: Int): ByteArray {
        require(uri.scheme == "content")
        return checkNotNull(context.contentResolver.openInputStream(uri)).use {
            readAttachment(it, maxMiB * 1024 * 1024)
        }
    }
}

internal data class ReportResult(val error: Int? = null, val reference: String? = null, val busy: Boolean = false)

internal fun readAttachment(input: InputStream, max: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= max)
        output.write(buffer, 0, count)
    }
    require(output.size() > 0)
    return output.toByteArray()
}

internal fun writeReport(output: OutputStream, boundary: String, fields: Map<String, String>, files: Map<String, ByteArray>) {
    fun line(value: String) = output.write((value + "\r\n").toByteArray())
    fields.forEach { (key, value) ->
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"$key\"")
        line("")
        line(value)
    }
    files.forEach { (key, bytes) ->
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"$key\"; filename=\"$key\"")
        line("Content-Type: application/octet-stream")
        line("")
        output.write(bytes)
        line("")
    }
    line("--$boundary--")
}

// No model identifier, exact dimensions, user input, URLs, absolute times or exception messages.
internal fun reportDiagnostics(context: Context, origin: String?, crash: String?): String = JSONObject().apply {
    val settings = TwidgetStore.settings(context)
    val config = context.resources.configuration
    put("schema", 1)
    put("version", BuildConfig.VERSION_NAME)
    put("flavor", BuildConfig.FLAVOR)
    put("api", Build.VERSION.SDK_INT)
    put("window", when {
        config.screenWidthDp < 600 -> "compact"
        config.screenWidthDp < 840 -> "medium"
        else -> "expanded"
    })
    put("landscape", config.orientation == Configuration.ORIENTATION_LANDSCAPE)
    put("dark", config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    put("font", when {
        config.fontScale < 1f -> "small"
        config.fontScale > 1.3f -> "large"
        config.fontScale > 1f -> "enlarged"
        else -> "default"
    })
    put("source", when (settings.dataSource) {
        TwidgetStore.DATA_SOURCE_SELF_HOSTED -> "Self-hosted"
        TwidgetStore.DATA_SOURCE_X_API -> "X API"
        TwidgetStore.DATA_SOURCE_TWITTERAPIS -> "TwitterAPIs"
        TwidgetStore.DATA_SOURCE_FXTWITTER -> "FxTwitter"
        else -> "Default"
    })
    put("sharedHistory", settings.shareHistory)
    put("refreshMinutes", settings.refreshIntervalMinutes)
    put("onLaunch", settings.refreshOnLaunch)
    origin?.let { put("origin", it) }
    // Report the events before a crash, not the new process's startup traffic.
    val previous = crash?.let { runCatching { JSONObject(it) }.getOrNull() }
    put("events", previous?.optJSONArray("events") ?: ReportLog.snapshot())
    if (previous != null) {
        put("crashVersion", previous.optString("version"))
        put("trace", previous.optJSONArray("trace"))
    }
    if (Build.VERSION.SDK_INT >= 30) {
        val reasons = runCatching {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(context.packageName, 0, 5)?.map { it.reason }
        }.getOrNull()
        if (!reasons.isNullOrEmpty()) put("exits", JSONArray(reasons))
    }
}.toString()
