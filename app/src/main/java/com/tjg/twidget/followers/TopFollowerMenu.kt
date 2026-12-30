package com.tjg.twidget.followers

import android.app.Activity
import android.view.View
import androidx.appcompat.widget.PopupMenu
import com.tjg.twidget.R
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.main.OnboardingHandleInput
import com.tjg.twidget.ui.startAddAccountActivity

internal fun View.bindTopFollowerMenu(activity: Activity, follower: TopFollower) {
    setOnLongClickListener { anchor ->
        val saved = TwidgetStore.accounts(activity).any { OnboardingHandleInput.sameAccount(it, follower.username) }
        PopupMenu(activity, anchor).apply {
            menu.add(if (saved) R.string.already_in_twidget else R.string.add_to_twidget).isEnabled = !saved
            setOnMenuItemClickListener {
                activity.startAddAccountActivity(follower.username, follower.id)
                true
            }
            show()
        }
        true
    }
}
