package com.tjg.twidget.settings

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import com.tjg.twidget.BuildConfig
import com.tjg.twidget.R
import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.TwidgetStore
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
    fun send(context: Context): ReportResult {
        // Resolve both grants before making a request. Never omit a selected file on read failure.
        val files: Map<String, ByteArray> = try {
            buildMap {
                media?.let { put("media", readFile(context, it, 10)) }
                bug?.let { put("bug", readFile(context, it, 5)) }
                diagnostics?.let { put("logs", it.toByteArray()) }
            }
        } catch (_: IllegalArgumentException) {
            return ReportResult(R.string.report_invalid)
        } catch (_: Exception) {
            return ReportResult(R.string.report_file_error)
        }
        // Use the first-party endpoint even for people using a custom data source.
        val boundary = UUID.randomUUID().toString()
        val connection = HttpTransport.openConnection(
            TwidgetStore.sharedBridgeUrl(context) + "/problem-reports", "POST",
            mapOf("Content-Type" to "multipart/form-data; boundary=$boundary"), readTimeoutMs = 75_000,
        )
        try {
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setChunkedStreamingMode(64 * 1024)
            connection.outputStream.buffered().use { output ->
                writeReport(output, boundary, mapOf("id" to id, "title" to title, "body" to body, "area" to area,
                    "frequency" to frequency), files)
            }
            return when (connection.responseCode) {
                201 -> {
                    val response = connection.inputStream.use { HttpTransport.readUtf8(it, 1024) }
                    val reference = JSONObject(response).getString("reference")
                    require(isReportReference(reference))
                    ReportResult(reference = reference)
                }
                400, 413, 415 -> ReportResult(R.string.report_invalid)
                404, 503 -> ReportResult(R.string.report_unavailable)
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

// Use structured events only. Never include raw logs, URLs or account data.
internal fun reportDiagnostics(context: Context): String = buildString {
    val settings = TwidgetStore.settings(context)
    val config = context.resources.configuration
    appendLine("Twidget ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR})")
    appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    appendLine("${Build.MANUFACTURER} ${Build.MODEL}")
    appendLine("Display: ${config.screenWidthDp} × ${config.screenHeightDp} dp, font scale ${config.fontScale}")
    val source = when (settings.dataSource) {
        TwidgetStore.DATA_SOURCE_SELF_HOSTED -> "Self-hosted"
        TwidgetStore.DATA_SOURCE_X_API -> "X API"
        TwidgetStore.DATA_SOURCE_TWITTERAPIS -> "TwitterAPIs"
        TwidgetStore.DATA_SOURCE_FXTWITTER -> "FxTwitter"
        else -> "Default"
    }
    appendLine("Data source: $source")
    appendLine("Shared history: ${settings.shareHistory}")
    appendLine("Refresh: ${settings.refreshIntervalMinutes} min, on launch: ${settings.refreshOnLaunch}")
    appendLine("App events since process start (last 40):")
    appendLine(com.tjg.twidget.core.ReportLog.snapshot())
    if (Build.VERSION.SDK_INT >= 30) {
        val reasons = runCatching {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(context.packageName, 0, 5)?.map { it.reason }
        }.getOrNull()
        if (!reasons.isNullOrEmpty()) appendLine("Recent Android process exit codes: ${reasons.joinToString()}")
    }
}
