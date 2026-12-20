package com.tjg.twidget.core

import android.content.Context
import com.tjg.twidget.BuildConfig
import java.io.File

/** One local crash, never a logcat dump. Always let Android handle the original failure. */
internal object CrashReport {
    private const val MAX_SIZE = 4096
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
    private fun details(error: Throwable): String = buildString {
        appendLine("Crash in Twidget ${BuildConfig.VERSION_NAME}")
        generateSequence(error) { it.cause }.take(4).forEach { cause ->
            appendLine(cause.javaClass.name.take(160))
            cause.stackTrace.asSequence().filter { it.className.startsWith("com.tjg.twidget.") }
                .take(12).forEach { frame ->
                    appendLine("  ${frame.className.take(160)}.${frame.methodName.take(100)}:${frame.lineNumber}")
                }
        }
    }.take(MAX_SIZE)

    fun consume(context: Context): String? = runCatching {
        val file = file(context)
        if (!file.exists()) return null
        try {
            if (System.currentTimeMillis() - file.lastModified() !in 0..MAX_AGE ||
                file.length() !in 1..(MAX_SIZE * 3L)) null else file.readText()
        } finally {
            file.delete()
        }
    }.getOrNull()
}
