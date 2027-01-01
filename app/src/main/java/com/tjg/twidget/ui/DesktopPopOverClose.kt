package com.tjg.twidget.ui

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.appcompat.widget.Toolbar
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import com.tjg.twidget.R
import dev.oneuiproject.oneui.R as OneUiIconR
import dev.oneuiproject.oneui.design.R as OneUiDesignR

/** A real toolbar action participates in SESL's floating capsule and menu rebuilds. */
internal class DesktopPopOverClose private constructor(
    private val toolbar: Toolbar,
    private val host: MenuHost,
    private val close: () -> Unit,
) : MenuProvider {
    private val backIcon = toolbar.navigationIcon

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menu.add(Menu.NONE, R.id.desktop_popover_close, 100, OneUiDesignR.string.oui_des_common_close).apply {
            setIcon(OneUiIconR.drawable.ic_oui_close)
            icon?.setTint(toolbar.context.getColor(R.color.oneui_text_primary))
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        if (menuItem.itemId != R.id.desktop_popover_close) return false
        close()
        return true
    }

    fun remove() {
        host.removeMenuProvider(this)
        toolbar.navigationIcon = backIcon
    }

    companion object {
        fun install(activity: EdgeToEdgeActivity): DesktopPopOverClose? {
            // Review owns its toolbar directly. ToolbarLayout and About use the activity menu.
            val review = activity.findViewById<Toolbar>(R.id.review_toolbar)
            val bar = review ?: activity.findViewById<Toolbar>(OneUiDesignR.id.toolbarlayout_main_toolbar)
                ?: activity.findViewById<Toolbar>(R.id.about_toolbar) ?: return null
            val host: MenuHost = review ?: activity
            val provider = DesktopPopOverClose(bar, host) { activity.onBackPressedDispatcher.onBackPressed() }
            bar.navigationIcon = null
            host.addMenuProvider(provider)
            return provider
        }
    }
}
