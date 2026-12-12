package com.tjg.twidget.schedule

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager
import com.tjg.twidget.data.SecureCredentialStore
import com.tjg.twidget.data.TwidgetStore
import java.io.File

/** One-time, local upgrade cleanup. Remote Buffer posts and retained draft archives are untouched. */
internal object RetiredComposerCleanup {
    fun run(context: Context) {
        val preferences = context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
        if (preferences.getBoolean("composer_retired_v1", false)) return
        val legacyKeys = preferences.all.keys.filter { it.startsWith("buffer_") || it.startsWith("schedule_") || it == "postpone_api_key" }
        val credentials = setOf(
            SecureCredentialStore.BUFFER_ACCESS_TOKEN,
            SecureCredentialStore.BUFFER_REFRESH_TOKEN,
            SecureCredentialStore.BUFFER_TOKEN_EXPIRY,
            SecureCredentialStore.LEGACY_POSTPONE_API_KEY,
        )
        val schedules = context.getSharedPreferences(ScheduleStore.PREFS_NAME, Context.MODE_PRIVATE)
        if (legacyKeys.isEmpty() && schedules.all.isEmpty() && !File(context.filesDir, "scheduled-media").exists() &&
            !SecureCredentialStore.containsAny(context, credentials)) {
            check(preferences.edit().putBoolean("composer_retired_v1", true).commit())
            return
        }
        val work by lazy { WorkManager.getInstance(context) }
        val alarms by lazy { context.getSystemService(AlarmManager::class.java) }
        ScheduleStore(context).snapshot().forEach { post ->
            work.cancelUniqueWork("buffer-publish-check-${post.id}").result.get()
            work.cancelUniqueWork("postpone-publish-check-${post.id}").result.get()
            val reminder = Intent().setClassName(context, "com.tjg.twidget.schedule.ScheduleReminderReceiver")
                .setAction("com.tjg.twidget.action.SCHEDULE_REMINDER")
            val requestCode = post.id.fold(17) { hash, character -> hash * 31 + character.code } and Int.MAX_VALUE
            PendingIntent.getBroadcast(context, requestCode, reminder,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                alarms.cancel(it)
                it.cancel()
            }
        }
        context.getSystemService(NotificationManager::class.java).apply {
            deleteNotificationChannel("scheduled_post_reminders")
            deleteNotificationChannel("buffer_post_status")
        }
        SecureCredentialStore.write(context, credentials.associateWith { "" })
        val editor = preferences.edit()
        legacyKeys.forEach(editor::remove)
        check(editor.putBoolean("composer_retired_v1", true).commit())
    }
}
