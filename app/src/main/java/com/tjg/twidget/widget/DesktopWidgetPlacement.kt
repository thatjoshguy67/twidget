package com.tjg.twidget.widget

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.content.IntentCompat
import com.tjg.twidget.ui.DesktopWindowPolicy

/**
 * DeX Home places new widgets through a fullscreen proxy. Launch bounds are ignored
 * within that task, and starting a new task for result immediately reports Cancel.
 * Keep the original result recipient alive while DeX hosts the editor in its own task.
 */
internal object DesktopWidgetPlacement {
    const val REQUEST = 0x5743
    const val WAITING = "waiting_for_desktop_widget_editor"
    const val PLACEMENT_TASK = "com.tjg.twidget.extra.PLACEMENT_TASK"
    const val CALLBACK = "com.tjg.twidget.extra.WIDGET_PLACEMENT_RESULT"

    fun needsWindow(action: String?, widgetId: Int, dex: Boolean, multiWindow: Boolean, popOver: Boolean) =
        action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE && widgetId > 0 && dex && !multiWindow && !popOver

    fun launchIfNeeded(activity: WidgetConfigActivity, id: Int, state: Bundle?): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        if (state != null) {
            // Recreating the host must never open a second editor or replace an existing edit.
            if (!state.getBoolean(WAITING)) return false
        } else {
            // Only move the system widget host, never an ordinary caller's task.
            if (activity.callingActivity?.className != "android.appwidget.AppWidgetConfigActivityProxy") return false
            val display = activity.display ?: return false
            val dex = DesktopWindowPolicy.isDexDisplay(activity)
            if (!needsWindow(activity.intent.action, id, dex, activity.isInMultiWindowMode,
                    dex && DesktopWindowPolicy.isPopOver(activity))) return false
            val callback = activity.createPendingResult(REQUEST, Intent(),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT) ?: return false
            val editor = Intent(activity, DesktopWidgetConfigActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(CALLBACK, callback)
                .putExtra(PLACEMENT_TASK, activity.taskId)
            // Let DeX choose the same freeform size and placement as an ordinary edit.
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(display.displayId)
            try {
                activity.startActivity(editor, options.toBundle())
            } catch (_: android.content.ActivityNotFoundException) {
                callback.cancel()
                return false
            } catch (_: SecurityException) {
                callback.cancel()
                return false
            }
        }
        activity.setTranslucent(true)
        activity.window.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            setLayout(1, 1)
        }
        // The system proxy consumes input across the whole display even behind a
        // transparent window. Keep it out of the desktop until a result is ready.
        if (state == null) activity.moveTaskToBack(true)
        return true
    }
}

/** Only the private editor accepts a result callback. The exported activity owns the widget ID. */
internal class DesktopWidgetConfigActivity : WidgetConfigActivity() {
    private var resultSent = false

    override fun returnWidgetId() = sendResult(RESULT_OK)

    override fun onDestroy() {
        // DeX can close the task from its caption without calling finish().
        if (isFinishing) sendResult(RESULT_CANCELED)
        super.onDestroy()
    }

    private fun sendResult(result: Int) {
        if (resultSent) return
        resultSent = true
        try {
            IntentCompat.getParcelableExtra(intent, DesktopWidgetPlacement.CALLBACK, PendingIntent::class.java)
                ?.send(result) ?: return
            // Android queues pending results for stopped activities until they resume.
            val task = intent.getIntExtra(DesktopWidgetPlacement.PLACEMENT_TASK, -1)
            if (task >= 0) getSystemService(ActivityManager::class.java)
                ?.moveTaskToFront(task, ActivityManager.MOVE_TASK_NO_USER_ACTION)
        } catch (_: PendingIntent.CanceledException) {
            // The launcher already abandoned this placement.
        }
    }
}
