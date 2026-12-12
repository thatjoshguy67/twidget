package com.tjg.twidget.settings

import android.os.Bundle
import com.tjg.twidget.R
import com.tjg.twidget.ui.FoldablePopOverActivity
import dev.oneuiproject.oneui.layout.ToolbarLayout

class BriefContentSettingsActivity : FoldablePopOverActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preference_screen)
        applyPreferenceScreenInsets(findViewById(R.id.preference_toolbar_layout))
        findViewById<ToolbarLayout>(R.id.preference_toolbar_layout).apply {
            setTitle(getString(R.string.brief_manage_content))
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (savedInstanceState == null) setExpanded(false, false)
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.preference_fragment_container, BriefContentSettingsPreferenceFragment())
                .commit()
        }
    }
}
