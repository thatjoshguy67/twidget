package com.tjg.twidget.core

import android.content.Context
import com.tjg.twidget.BuildConfig

/** Local debug installs can change artwork and fonts without changing the Git revision. */
internal fun Context.resourceCacheVersion(): String =
    if (BuildConfig.DEBUG) {
        val installedAt = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        "${BuildConfig.VERSION_NAME}-$installedAt"
    } else {
        BuildConfig.VERSION_NAME
    }
