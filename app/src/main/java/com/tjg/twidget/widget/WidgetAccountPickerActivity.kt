package com.tjg.twidget.widget

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import com.tjg.twidget.R
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.EdgeToEdgeActivity
import com.tjg.twidget.ui.ProfileImageLoader
import com.tjg.twidget.ui.TwidgetFonts
import com.tjg.twidget.ui.VerifiedBadge
import dev.oneuiproject.oneui.layout.ToolbarLayout

class WidgetAccountPickerActivity : EdgeToEdgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preference_screen)
        val toolbar = findViewById<ToolbarLayout>(R.id.preference_toolbar_layout)
        val island = intent.getBooleanExtra(EXTRA_ISLAND, false)
        toolbar.setTitle(getString(if (island) R.string.island_account else R.string.widget_account))
        toolbar.setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        val container = findViewById<ViewGroup>(R.id.preference_fragment_container)
        val picker = layoutInflater.inflate(R.layout.widget_account_picker, container, false)
        container.addView(picker)
        applyEdgeToEdgeInsets(toolbar)

        val group = picker.findViewById<LinearLayout>(R.id.widget_account_choices)
        val selected = intent.getStringExtra(EXTRA_ACCOUNT).orEmpty()
        // The empty selection follows the main account. Its handle is also a distinct pin.
        val choices = listOf("") + TwidgetStore.accounts(this)
        choices.forEachIndexed { index, selection ->
            if (index > 0) {
                val inset = resources.getDimensionPixelSize(R.dimen.widget_settings_content_inset)
                group.addView(View(this).apply { setBackgroundColor(getColor(R.color.oneui_divider)) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = inset
                        marginEnd = inset
                    })
            }
            val row = layoutInflater.inflate(R.layout.widget_account_row, group, false)
            row.bindWidgetAccount(selection)
            row.findViewById<ImageView>(R.id.widget_account_arrow).visibility = View.GONE
            val radio = row.findViewById<RadioButton>(R.id.widget_account_radio)
            radio.visibility = View.VISIBLE
            radio.isChecked = selection.equals(selected, ignoreCase = true)
            row.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = radio.isChecked
                }
            }
            row.setOnClickListener {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_ACCOUNT, selection))
                finish()
            }
            group.addView(row)
        }
    }

    companion object {
        internal const val EXTRA_ISLAND = "island_picker"
        internal const val EXTRA_ACCOUNT = "widget_account"
    }
}

internal fun View.bindWidgetAccount(selection: String) {
    val username = selection.ifBlank { TwidgetStore.settings(context).username }.trimStart('@')
    val stats = TwidgetStore.currentStats(context, username)
    ProfileImageLoader.loadInto(context, findViewById(R.id.widget_account_avatar), stats.profileImage)
    findViewById<TextView>(R.id.widget_account_name).apply {
        text = if (selection.isBlank()) context.getString(R.string.follow_main_account)
        else VerifiedBadge.decorate(context, stats.fullName.ifBlank { username }, stats.isVerified,
            stats.isPrivate, (17 * resources.displayMetrics.density).toInt())
        TwidgetFonts.setRole(this, TwidgetFonts.Role.LABEL)
    }
    findViewById<TextView>(R.id.widget_account_handle).apply {
        visibility = if (username.isBlank()) View.GONE else View.VISIBLE
        text = context.getString(R.string.account_handle, username)
        TwidgetFonts.setRole(this, TwidgetFonts.Role.SUMMARY)
    }
}
