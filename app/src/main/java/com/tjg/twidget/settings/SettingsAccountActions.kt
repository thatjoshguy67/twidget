package com.tjg.twidget.settings

import androidx.appcompat.app.AlertDialog
import com.tjg.twidget.R
import com.tjg.twidget.core.AppExecutors
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.widget.TwidgetBriefWidget
import com.tjg.twidget.widget.TwidgetWidget

internal enum class AccountPopupAction {
    SET_DEFAULT,
    IMPORT_ANALYTICS,
    CHANGE_HANDLE,
    DELETE,
}

internal fun accountPopupActions(isDefault: Boolean): List<AccountPopupAction> = buildList {
    if (!isDefault) add(AccountPopupAction.SET_DEFAULT)
    add(AccountPopupAction.IMPORT_ANALYTICS)
    add(AccountPopupAction.CHANGE_HANDLE)
    add(AccountPopupAction.DELETE)
}

internal class AccountRemoval {
    var busy = false

    fun confirm(activity: android.app.Activity, username: String, refresh: () -> Unit) {
        if (busy) return
        if (TwidgetStore.accounts(activity).size <= 1) {
            ReportSite.ACCOUNTS.show(activity, R.string.cannot_delete_last_account)
            return
        }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.delete_tracked_account, username.trimStart('@')))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                if (busy) return@setPositiveButton
                busy = true
                val context = activity.applicationContext
                fun complete(error: Int?) {
                    busy = false
                    if (activity.isDestroyed || activity.isFinishing) return
                    if (error != null) ReportSite.ACCOUNTS.show(activity, error)
                    refresh()
                }
                AppExecutors.execute(onRejected = { complete(R.string.sync_failed) }) {
                    val error = runCatching {
                        synchronized(TwidgetStore) {
                            if (TwidgetStore.accounts(context).size <= 1) return@runCatching R.string.cannot_delete_last_account
                            TwidgetStore.removeAccount(context, username)
                        }
                        TwidgetWidget.updateAll(context)
                        TwidgetBriefWidget.updateAll(context)
                        null
                    }.getOrElse { R.string.sync_failed }
                    activity.runOnUiThread { complete(error) }
                }
            }.show()
    }
}
