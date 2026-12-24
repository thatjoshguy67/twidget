package com.tjg.twidget.ui

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Live scrolling remains visible beneath system chrome, with a gradual fade into the surface. */
internal object DashboardStatusBarFade {
    fun install(root: View, scrolled: () -> Boolean) {
        val value = TypedValue()
        root.context.theme.resolveAttribute(androidx.appcompat.R.attr.roundedCornerColor, value, true)
        val surface = if (value.resourceId != 0) ContextCompat.getColor(root.context, value.resourceId) else value.data
        val fade = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(surface, surface and 0x00ffffff)).apply { alpha = 0 }
        root.overlay.add(fade)
        val extraPx = (16 * root.resources.displayMetrics.density).toInt()
        var cachedTop = -1
        var insetsDirty = true
        var lastWidth = -1
        var lastHeight = -1
        var lastAlpha = 0
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> insetsDirty = true }
        root.viewTreeObserver.addOnPreDrawListener {
            if (insetsDirty || cachedTop < 0) {
                cachedTop = ViewCompat.getRootWindowInsets(root)?.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0
                insetsDirty = false
            }
            val height = cachedTop + extraPx
            if (lastWidth != root.width || lastHeight != height) {
                lastWidth = root.width
                lastHeight = height
                fade.setBounds(0, 0, lastWidth, lastHeight)
            }
            val nextAlpha = if (cachedTop > 0 && scrolled()) 255 else 0
            if (lastAlpha != nextAlpha) {
                lastAlpha = nextAlpha
                fade.alpha = nextAlpha
            }
            true
        }
    }
}
