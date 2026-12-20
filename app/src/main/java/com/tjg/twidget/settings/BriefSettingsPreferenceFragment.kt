package com.tjg.twidget.settings

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import com.tjg.twidget.brief.BriefAiCoordinator
import com.tjg.twidget.brief.BriefLocalStatus
import com.tjg.twidget.brief.GeminiNanoBriefProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefProviderMode
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.BriefStore
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.InsetPreferenceFragment
import com.tjg.twidget.ui.startSettingsSubActivity
import com.tjg.twidget.ui.startRightSidePopOverActivity
import dev.oneuiproject.oneui.preference.SwitchBarPreference

class BriefSettingsPreferenceFragment : InsetPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        if (canUpdatePreferenceView()) buildScreen()
    }

    private var modelJob: Job? = null
    private var modelSummary: String? = null
    private var canDownload = false

    private fun updateModelRow(summary: String, enabled: Boolean = false) {
        modelSummary = summary
        canDownload = enabled
        findPreference<Preference>("nano_download")?.let {
            it.summary = summary
            it.isEnabled = enabled
            it.title = getString(if (enabled) R.string.nano_download else R.string.brief_prepare_local)
        }
    }

    private fun checkModel(download: Boolean = false) {
        if (modelJob?.isActive == true) return
        val app = requireContext().applicationContext
        modelJob = lifecycleScope.launch {
            if (download) {
                updateModelRow(getString(R.string.brief_provider_note_nano_downloading))
                val done = BriefAiCoordinator.downloadLocalModel(app) { progress ->
                    launch(Dispatchers.Main) { if (isAdded) updateModelRow(progress) }
                }
                if (isAdded) {
                    updateModelRow(getString(if (done) R.string.nano_ready else R.string.brief_download_failed), !done)
                    if (!done) ReportSite.BRIEF.show(requireActivity(), R.string.brief_download_failed)
                }
                return@launch
            }
            val status = withContext(Dispatchers.IO) { GeminiNanoBriefProvider.probe(app).status }
            if (isAdded) updateModelRow(getString(when (status) {
                BriefLocalStatus.AVAILABLE -> R.string.nano_ready
                BriefLocalStatus.DOWNLOADING -> R.string.brief_provider_note_nano_downloading
                BriefLocalStatus.DOWNLOADABLE -> R.string.brief_provider_note_nano_downloadable
                BriefLocalStatus.UNAVAILABLE -> R.string.brief_provider_note_nano_unavailable
            }), status == BriefLocalStatus.DOWNLOADABLE)
        }
    }

    private fun buildScreen() {
        val context = requireContext()
        val account = TwidgetStore.settings(context).username
        val screen = preferenceManager.createPreferenceScreen(context)

        screen.addPreference(SwitchBarPreference(context).apply {
            key = "brief_enabled_pref"
            isPersistent = false
            isChecked = BriefSettingsStore.enabled(context)
            setOnPreferenceChangeListener { _, value ->
                BriefSettingsStore.setEnabled(context, value as Boolean)
                true
            }
        })

        screen.addPreference(spacerCategory())
        val preview = layoutInflater.inflate(R.layout.preference_brief_preview, null)
        screen.addPreference(dev.oneuiproject.oneui.preference.LayoutPreference(context, preview).apply {
            key = "brief_preview"
            isSelectable = false
            setAllowDividerAbove(false)
            setAllowDividerBelow(false)
        })
        val intro = layoutInflater.inflate(R.layout.preference_brief_intro, null)
        screen.addPreference(dev.oneuiproject.oneui.preference.LayoutPreference(context, intro).apply {
            key = "brief_intro"
            isSelectable = false
            setAllowDividerAbove(false)
            setAllowDividerBelow(false)
        })

        screen.addPreference(spacerCategory())
        screen.addPreference(SwitchPreferenceCompat(context).apply {
            key = "brief_refresh_on_home"
            isPersistent = false
            title = getString(R.string.brief_refresh_on_home)
            summary = getString(R.string.brief_refresh_on_home_summary)
            isChecked = BriefSettingsStore.refreshOnHome(context)
            setOnPreferenceChangeListener { _, value ->
                BriefSettingsStore.setRefreshOnHome(context, value as Boolean)
                true
            }
        })

        screen.addPreference(Preference(context).apply {
            key = "brief_content_pref"
            title = getString(R.string.brief_manage_content)
            setOnPreferenceClickListener {
                requireActivity().startRightSidePopOverActivity(
                    Intent(context, BriefContentSettingsActivity::class.java),
                )
                true
            }
        })

        screen.addPreference(spacerCategory())
        val provider = BriefSettingsStore.provider(context)
        screen.addPreference(SettingsListPreference(context).apply {
            key = "brief_provider_pref"
            isPersistent = false
            title = getString(R.string.brief_provider)
            entries = arrayOf(
                getString(R.string.brief_provider_auto),
                getString(R.string.brief_provider_local),
                getString(R.string.brief_provider_cloud),
            )
            entryValues = BriefProviderMode.entries.map { it.storageId }.toTypedArray()
            value = provider.storageId
            summary = providerLabel(provider)
            setOnPreferenceChangeListener { preference, newValue ->
                val selected = BriefProviderMode.fromStorageId(newValue as String)
                BriefSettingsStore.setProvider(context, selected)
                BriefStore.resetAi(context, account)
                preference.summary = providerLabel(selected)
                postPreferenceUpdate(::buildScreen)
                true
            }
        })

        screen.addPreference(Preference(context).apply {
            key = "brief_manage_cloud_providers"
            widgetLayoutResource = R.layout.preference_widget_debug_arrow
            title = getString(R.string.brief_manage_cloud_providers)
            setOnPreferenceClickListener {
                requireActivity().startSettingsSubActivity(Intent(context, SettingsCategoryActivity::class.java)
                    .putExtra(SettingsCategoryActivity.EXTRA_PAGE, SettingsPage.DATA.name))
                true
            }
        })

        screen.addPreference(Preference(context).apply {
            key = "nano_download"
            title = getString(if (canDownload) R.string.nano_download else R.string.brief_prepare_local)
            summary = modelSummary
            isEnabled = canDownload
            setOnPreferenceClickListener { checkModel(download = true); true }
        })

        if (TwidgetStore.debugMenuUnlocked(context)) {
            screen.addPreference(spacerCategory())
            screen.addPreference(Preference(context).apply {
                key = "brief_debug_pref"
                title = getString(R.string.brief_settings_debug)
                setOnPreferenceClickListener {
                    requireActivity().startSettingsSubActivity(
                        Intent(context, BriefDebugActivity::class.java),
                    )
                    true
                }
            })
        }

        screen.addBottomInset()
        preferenceScreen = screen
        checkModel()
    }

    private fun providerLabel(provider: BriefProviderMode): String {
        val context = requireContext()
        val service = if (BriefSettingsStore.cloudConfigured(context)) BriefSettingsStore.cloudLabel(context)
            else getString(R.string.review_cloud_generic)
        return when (provider) {
            BriefProviderMode.AUTO -> getString(R.string.review_auto, service)
            BriefProviderMode.LOCAL -> getString(R.string.brief_provider_local_summary)
            BriefProviderMode.CLOUD -> getString(R.string.review_cloud, service)
        }
    }

    private fun spacerCategory() = PreferenceCategory(requireContext()).apply {
        isIconSpaceReserved = false
    }

}
