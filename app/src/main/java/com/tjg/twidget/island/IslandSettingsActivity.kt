package com.tjg.twidget.island

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.tjg.twidget.R
import com.tjg.twidget.ui.FoldablePopOverActivity
import com.tjg.twidget.ui.startSettingsSubActivity
import dev.oneuiproject.oneui.layout.ToolbarLayout

/** The host starts this component by name. Never forward external extras to settings. */
class IslandSettingsEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startSettingsSubActivity(Intent(this, IslandSettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}

class IslandSettingsActivity : FoldablePopOverActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preference_screen)
        applyPreferenceScreenInsets(findViewById(R.id.preference_toolbar_layout))
        findViewById<ToolbarLayout>(R.id.preference_toolbar_layout).apply {
            setTitle(getString(R.string.island))
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (savedInstanceState == null) setExpanded(false, false)
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.preference_fragment_container, IslandSettingsPreferenceFragment())
                .commit()
        }
    }
}
