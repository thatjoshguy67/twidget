package com.tjg.twidget.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.tjg.twidget.R
import com.tjg.twidget.ui.EdgeToEdgeActivity
import com.tjg.twidget.ui.InsetPreferenceFragment
import dev.oneuiproject.oneui.R as OneUiR
import dev.oneuiproject.oneui.layout.ToolbarLayout

class ReportCategoriesActivity : EdgeToEdgeActivity() {
    private var draft = Bundle()
    private val composer = registerForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) finish()
        else result.data?.extras?.let { draft = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getBundle("draft")?.let { draft = it }
        setContentView(R.layout.activity_preference_screen)
        val toolbar = findViewById<ToolbarLayout>(R.id.preference_toolbar_layout)
        applyPreferenceScreenInsets(toolbar)
        toolbar.setTitle(getString(R.string.report_problem))
        toolbar.setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.preference_fragment_container, ReportCategoriesFragment())
                .commit()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBundle("draft", draft)
        super.onSaveInstanceState(outState)
    }

    fun compose(category: Int) {
        composer.launch(Intent(this, ReportProblemActivity::class.java)
            .putExtras(draft).putExtra("category", category))
    }
}

class ReportCategoriesFragment : InsetPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = requireContext()
        val screen = preferenceManager.createPreferenceScreen(context)
        screen.addPreference(PreferenceCategory(context).apply {
            setTitle(R.string.report_select)
            isIconSpaceReserved = false
        })
        val icons = listOf(R.drawable.ic_settings_brief, R.drawable.ic_settings_appearance,
            OneUiR.drawable.ic_oui_widget_outline, R.drawable.ic_import_analytics, R.drawable.ic_settings_data,
            OneUiR.drawable.ic_oui_wifi, R.drawable.ic_settings_accounts, OneUiR.drawable.ic_oui_more)
        resources.getStringArray(R.array.report_areas).forEachIndexed { index, label ->
            screen.addPreference(Preference(context).apply {
                key = "report_category_$index"
                title = label
                icon = context.getDrawable(icons[index])?.mutate()?.apply {
                    setTint(context.getColor(R.color.oneui_text_primary))
                }
                isPersistent = false
                setOnPreferenceClickListener {
                    (requireActivity() as ReportCategoriesActivity).compose(index)
                    true
                }
            })
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }
}
