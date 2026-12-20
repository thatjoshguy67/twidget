package com.tjg.twidget.core

import android.content.Context
import com.tjg.twidget.BuildConfig
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One local crash, never a logcat dump. Always let Android handle the original failure. */
internal object CrashReport {
    private const val MAX_SIZE = 16 * 1024
    private const val MAX_AGE = 7L * 24 * 60 * 60 * 1000

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler(handler(context, previous))
    }

    fun handler(context: Context, previous: Thread.UncaughtExceptionHandler) =
        Thread.UncaughtExceptionHandler { thread, error ->
            try {
                file(context).writeText(details(error))
            } catch (_: Throwable) {
                // Even disk and memory failures must reach the platform handler.
            } finally {
                previous.uncaughtException(thread, error)
            }
        }

    private fun file(context: Context) = File(context.noBackupFilesDir, "last-crash.txt")

    // Exception messages, source filenames and thread names can contain user input.
    private fun details(error: Throwable): String {
        val trace = JSONArray()
        generateSequence(error) { it.cause }.take(4).forEach { cause ->
            trace.put(cause.javaClass.simpleName.take(80))
            cause.stackTrace.asSequence().filter { it.className.startsWith("com.tjg.twidget.") }
                .take(8).forEach { frame ->
                    val location = "${frame.className}.${frame.methodName}:${frame.lineNumber}"
                    if (location.length <= 160 && trace.length() < 24) trace.put(location)
                }
        }
        return JSONObject().put("version", BuildConfig.VERSION_NAME)
            .put("trace", trace).put("events", ReportLog.snapshot()).toString()
    }

    fun consume(context: Context): String? = runCatching {
        val file = file(context)
        if (!file.exists()) return null
        try {
            if (System.currentTimeMillis() - file.lastModified() !in 0..MAX_AGE ||
                file.length() !in 1..MAX_SIZE.toLong()) null
            else file.readText().takeIf { it.startsWith("{") } // Never repurpose an old private trace.
        } finally {
            file.delete()
        }
    }.getOrNull()
}
