package com.tjg.twidget.widget

import android.view.View
import android.view.ViewGroup
import androidx.core.widget.NestedScrollView
import com.tjg.twidget.R
import com.tjg.twidget.ui.installFloatingButtons

/** Uses SESL's button sizing, divider and floating projection without a custom surface. */
internal object WidgetConfigChrome {
    fun install(root: ViewGroup) {
        val oldBar = root.findViewById<View>(R.id.config_button_bar)
        (oldBar.parent as ViewGroup).removeView(oldBar)
        val scroll = root.findViewById<NestedScrollView>(R.id.widget_settings_scroll)
        // On One UI / API 36+, SESL's transparent edge fade wraps the top and
        // bottom strips in saveUnclippedLayer. The wallpaper preview's CLEAR
        // then clears that temporary layer, exposing the opaque page instead of
        // the wallpaper and leaving a straight cutoff at the layer boundary.
        // Keep this window-backed preview out of fade layers; other screens keep
        // the standard SESL fading installed by SeslToolbarCompatibility.
        scroll.seslSetFadingEdgeEnabled(false)
        // Stretch overscroll also isolates the content in a hardware layer,
        // hiding the wallpaper opening until the edge bounce has settled.
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        installFloatingButtons(root, scroll, R.id.config_button_bar, R.menu.widget_config_actions)
    }
}
