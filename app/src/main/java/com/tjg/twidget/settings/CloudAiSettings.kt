package com.tjg.twidget.settings

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import com.tjg.twidget.brief.BriefOpenAi
import com.tjg.twidget.brief.BriefChatGptActivity
import androidx.appcompat.app.AlertDialog
import android.content.Intent
import androidx.preference.Preference
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefApiKeyDialog
import com.tjg.twidget.brief.BriefProviderMode
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.BriefStore
import com.tjg.twidget.brief.nonNullString
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.InsetPreferenceFragment

internal object CloudAiSettings {
    fun populate(fragment: InsetPreferenceFragment, screen: androidx.preference.PreferenceScreen, onChanged: () -> Unit) = with(fragment) {
        val context = requireContext()
        val account = TwidgetStore.settings(context).username
        val cloudService = BriefOpenAi.method(context)
        screen.addPreference(SettingsListPreference(context).apply {
            key = "brief_cloud_service"
            isPersistent = false
            title = getString(R.string.settings_cloud_ai_provider)
            entries = arrayOf(
                getString(R.string.brief_cloud_service_chatgpt),
                getString(R.string.brief_cloud_service_openai),
                getString(R.string.brief_cloud_service_gemini),
            )
            entryValues = arrayOf("chatgpt", "key", "gemini")
            value = cloudService
            summary = if (cloudService == "chatgpt") BriefOpenAi.active(context)?.nonNullString("email")?.takeUnless { it == "null" }
                ?.takeIf { it.isNotBlank() }?.let { getString(R.string.brief_chatgpt_account, it) }
                ?: entries[entryValues.indexOf(cloudService).coerceAtLeast(0)]
                else entries[entryValues.indexOf(cloudService).coerceAtLeast(0)]
            setOnPreferenceChangeListener { _, selected ->
                BriefOpenAi.select(context, selected as String)
                BriefStore.resetAi(context, account)
                postPreferenceUpdate(onChanged)
                true
            }
        })
        if (cloudService == "gemini") {
            screen.addPreference(Preference(context).apply {
                key = "brief_cloud_api_key_pref"
                title = getString(R.string.brief_ai_studio_key)
                val current = BriefSettingsStore.geminiApiKey(context)
                summary = if (current.isBlank()) null else getString(R.string.brief_cloud_key_configured)
                setOnPreferenceClickListener {
                    if (!canUpdatePreferenceView()) return@setOnPreferenceClickListener false
                    BriefApiKeyDialog.show(requireActivity(), required = false, method = "gemini") { key ->
                        if (BriefSettingsStore.provider(context) != BriefProviderMode.LOCAL) BriefStore.resetAi(context, account)
                        summary = if (key.isBlank()) null else {
                            getString(R.string.brief_cloud_key_configured)
                        }
                        postPreferenceUpdate(onChanged)
                    }
                    true
                }
            })
        } else if (cloudService == "chatgpt") {
            if (!BriefOpenAi.signedIn(context)) screen.addPreference(Preference(context).apply {
                key = "brief_chatgpt_sign_in"
                title = getString(R.string.brief_chatgpt_continue)
                summary = BriefOpenAi.prefs(context).getString("last_sign_in_error", null)?.let { getString(R.string.brief_chatgpt_sign_in_failed, it) }
                    ?: BriefOpenAi.active(context)?.nonNullString("email")?.takeUnless { it == "null" } ?: getString(R.string.brief_chatgpt_plan_summary)
                setOnPreferenceClickListener { startActivity(Intent(context, BriefChatGptActivity::class.java)); true }
            })
            if (!BriefOpenAi.signedIn(context) && BriefOpenAi.prefs(context).contains("last_sign_in_error")) {
                screen.addPreference(Preference(context).apply {
                    setTitle(R.string.report_issue)
                    setOnPreferenceClickListener {
                        ReportSite.SIGN_IN.open(context, R.string.brief_chatgpt_return_failed_title)
                        true
                    }
                })
            }
            if (BriefOpenAi.signedIn(context)) screen.addPreference(Preference(context).apply {
                key = "brief_chatgpt_sign_out"
                title = getString(R.string.brief_chatgpt_sign_out)
                setOnPreferenceClickListener {
                    if (!canUpdatePreferenceView()) return@setOnPreferenceClickListener false
                    isEnabled = false
                    viewLifecycleOwner.lifecycleScope.launch {
                        val revoked = try {
                            runInterruptible(Dispatchers.IO) {
                                BriefOpenAi.signOut(context).also { BriefStore.resetAi(context, account) }
                            }
                        } catch (failure: Exception) {
                            if (failure is kotlinx.coroutines.CancellationException) throw failure
                            if (canUpdatePreferenceView()) {
                                isEnabled = true
                                AlertDialog.Builder(context).setMessage(R.string.brief_credential_error)
                                    .setNeutralButton(R.string.report_issue) { _, _ -> ReportSite.SIGN_IN.open(context, R.string.brief_credential_error) }
                                    .setPositiveButton(android.R.string.ok, null).show()
                            }
                            return@launch
                        }
                        if (!canUpdatePreferenceView()) return@launch
                        onChanged()
                        if (!revoked && canUpdatePreferenceView()) AlertDialog.Builder(context)
                            .setMessage(R.string.brief_chatgpt_sign_out_local)
                            .setNeutralButton(R.string.report_issue) { _, _ -> ReportSite.SIGN_IN.open(context, R.string.brief_chatgpt_sign_out_local) }
                            .setPositiveButton(android.R.string.ok, null).show()
                    }
                    true
                }
            })
        } else if (cloudService == "key") {
            screen.addPreference(Preference(context).apply {
                title = getString(R.string.brief_openai_api_key)
                summary = getString(R.string.brief_openai_api_key_summary)
                setOnPreferenceClickListener {
                    if (!canUpdatePreferenceView()) return@setOnPreferenceClickListener false
                    BriefApiKeyDialog.show(requireActivity(), required = false, method = "key") {
                        BriefStore.resetAi(context, account)
                        if (canUpdatePreferenceView()) postPreferenceUpdate(onChanged)
                    }
                    true
                }
            })

        }

    }
}
