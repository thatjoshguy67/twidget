package com.tjg.twidget.ui

import android.app.Activity
import android.content.Intent
import android.content.Context
import com.tjg.twidget.main.OnboardingActivity
import dev.oneuiproject.oneui.ktx.startPopOverActivity
import dev.oneuiproject.oneui.popover.PopOverOptions
import dev.oneuiproject.oneui.popover.PopOverSize

fun Activity.startLeftSidePopOverActivity(intent: Intent) {
    startSidePopOverActivity(intent, PopOverSide.LEFT)
}

fun Activity.startRightSidePopOverActivity(intent: Intent) {
    startSidePopOverActivity(intent, PopOverSide.RIGHT)
}

private fun Activity.startSidePopOverActivity(intent: Intent, side: PopOverSide) {
    // Keep the preferred side even while the target is full-screen so a live
    // fold/unfold transition can recreate it on the intended side.
    intent.putExtra(FoldablePopOverActivity.EXTRA_POPOVER_SIDE, side.name)
    val desktop = DesktopWindowPolicy.isDesktop(this)
    val nested = desktop && DesktopWindowPolicy.isPopOver(this)
    // A child page should keep its Back action even when it inherits a narrow pop-over.
    if (desktop && !nested) intent.putExtra(EXTRA_DESKTOP_POPOVER_ROOT, true)
    else intent.removeExtra(EXTRA_DESKTOP_POPOVER_ROOT)
    if (nested || resources.configuration.smallestScreenWidthDp >= FoldablePopOverActivity.MIN_POPOVER_WIDTH_DP) {
        intent.putExtra(FoldablePopOverActivity.EXTRA_POPOVER, true)
        startPopOverActivity(intent, sidePopOverOptions(this, side, desktop))
    } else {
        intent.removeExtra(FoldablePopOverActivity.EXTRA_POPOVER)
        startActivity(intent)
    }
}

internal const val EXTRA_DESKTOP_POPOVER_ROOT = "com.tjg.twidget.extra.DESKTOP_POPOVER_ROOT"

internal fun sidePopOverOptions(context: Context, side: PopOverSide, desktop: Boolean): PopOverOptions {
    val options = when (side) {
        PopOverSide.LEFT -> PopOverOptions.centerLeftAnchored(context)
        PopOverSide.RIGHT -> PopOverOptions.centerRightAnchored(context)
    }
    // Gallery requests the same size in either orientation. Samsung clips the panel to
    // the parent task, taking care of the caption, rounded margins and RTL placement.
    return if (desktop) options.copy(popOverSize = PopOverSize(909, 400, 909, 400)) else options
}

internal fun tweetPopOverOptions(activity: Activity): PopOverOptions =
    sidePopOverOptions(activity, PopOverSide.RIGHT, DesktopWindowPolicy.isDesktop(activity))

enum class PopOverSide {
    LEFT,
    RIGHT,
}

fun Activity.startSettingsSubActivity(intent: Intent) {
    startLeftSidePopOverActivity(intent)
}

fun Activity.startAddAccountActivity(username: String? = null, userId: String? = null) {
    startLeftSidePopOverActivity(
        Intent(this, OnboardingActivity::class.java)
            .putExtra(OnboardingActivity.EXTRA_ADD_ACCOUNT, true)
            .putExtra(OnboardingActivity.EXTRA_USERNAME, username)
            .putExtra(OnboardingActivity.EXTRA_USER_ID, userId)
    )
}
