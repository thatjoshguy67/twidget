package com.tjg.twidget.island

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.sameerasw.island.sdk.*
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.TwidgetBriefActivity
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.main.dashboardIntent
import com.tjg.twidget.ui.InsetPreferenceFragment
import dev.oneuiproject.oneui.preference.InsetPreferenceCategory
import java.time.LocalTime

internal const val SETTINGS = "twidget_island"
internal fun Context.options() = getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
internal fun Context.enabled(key: String) = options().getBoolean(key, key in setOf("followers", "streak", "brief", "private"))
internal fun Context.minute() = options().getInt("minute", 20 * 60)

internal fun Context.selection(): Account? {
    if (!TwidgetStore.isOnboarded(this)) return null
    val choice = options().getString("account", "").orEmpty()
    val requested = choice.ifEmpty { TwidgetStore.settings(this).username }
    val name = TwidgetStore.accounts(this).firstOrNull { it.isNotBlank() && it.equals(requested, true) } ?: return null
    val generation = TwidgetStore.accountGeneration(this, name)
    if (choice.isNotEmpty() && generation != options().getLong("generation", -1)) return null
    return Account(name, generation).takeIf { TwidgetStore.isCurrentAccount(this, name, generation) }
}

class IslandTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val account = selection()
        if (account != null && IslandSchema.ALLOWED_HOSTS.any(HostGrantStore(this)::isAuthorized)) {
            when (intent.action) {
                "$packageName.island.BRIEF" -> if (enabled("brief") && BriefSettingsStore.enabled(this))
                    startActivity(TwidgetBriefActivity.intent(this, account.name))
                "$packageName.island.DASHBOARD" -> if (enabled("followers") || enabled("streak"))
                    startActivity(dashboardIntent(this, account.name).setAction("$packageName.island.DASHBOARD"))
            }
        }
        finish()
    }
}

class IslandSettingsPreferenceFragment : InsetPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) = render()

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val prefs = ctx.options()
        fun toggle(id: String, label: Int, available: Boolean = true) {
            screen.addPreference(SwitchPreferenceCompat(ctx).apply {
                key = id
                isPersistent = false
                setTitle(label)
                isChecked = ctx.enabled(id)
                isEnabled = available
                setOnPreferenceChangeListener { _, value ->
                    prefs.edit().putBoolean(id, value as Boolean).apply()
                    view?.post { if (isAdded) render() }
                    true
                }
            })
        }
        val accounts = listOf("") + TwidgetStore.accounts(ctx)
        val labels = accounts.map { if (it.isEmpty()) getString(R.string.island_primary) else "@$it" }
        screen.addPreference(Preference(ctx).apply {
            setTitle(R.string.island_account)
            summary = ctx.selection()?.let {
                if (prefs.getString("account", "").isNullOrEmpty()) labels.first() + " · @" + it.name else "@${it.name}"
            } ?: getString(R.string.island_removed)
            setOnPreferenceClickListener {
                AlertDialog.Builder(ctx).setTitle(R.string.island_account).setItems(labels.toTypedArray()) { _, i ->
                    val name = accounts[i]
                    prefs.edit().putString("account", name)
                        .putLong("generation", TwidgetStore.accountGeneration(ctx, name)).apply()
                    render()
                }.show()
                true
            }
        })
        toggle("followers", R.string.followers)
        toggle("wide", R.string.island_wide, ctx.enabled("followers"))
        toggle("compact", R.string.island_compact, ctx.enabled("followers"))
        toggle("streak", R.string.island_streak)
        toggle("remind", R.string.island_remind, ctx.enabled("streak"))
        screen.addPreference(Preference(ctx).apply {
            val time = LocalTime.ofSecondOfDay(ctx.minute() * 60L)
            setTitle(R.string.island_time)
            summary = time.toString()
            isEnabled = ctx.enabled("remind") && ctx.enabled("streak")
            setOnPreferenceClickListener {
                TimePickerDialog(ctx, { _, hour, minutes ->
                    if (hour >= 17) {
                        prefs.edit().putInt("minute", hour * 60 + minutes).apply()
                        render()
                    } else Toast.makeText(ctx, R.string.island_hours, Toast.LENGTH_LONG).show()
                }, time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                true
            }
        })
        toggle("brief", R.string.settings_your_brief, BriefSettingsStore.enabled(ctx))
        toggle("private", R.string.island_private, ctx.enabled("brief") && BriefSettingsStore.enabled(ctx))
        screen.addPreference(InsetPreferenceCategory(ctx))
        screen.addPreference(Preference(ctx).apply { setSummary(R.string.island_pair); isSelectable = false })
        val grants = HostGrantStore(ctx)
        IslandSchema.ALLOWED_HOSTS.forEach { pkg ->
            screen.addPreference(SwitchPreferenceCompat(ctx).apply {
                isPersistent = false
                title = IslandIdentity.label(ctx, pkg)
                isChecked = prefs.getBoolean(pkg, true)
                setSummary(when {
                    !isChecked -> R.string.island_blocked
                    grants.isAuthorized(pkg) -> R.string.island_connected
                    else -> R.string.island_allowed
                })
                setOnPreferenceChangeListener { _, value ->
                    val allow = value as Boolean
                    prefs.edit().putBoolean(pkg, allow).apply()
                    if (!allow) grants.revoke(pkg)
                    setSummary(if (allow) R.string.island_allowed else R.string.island_blocked)
                    true
                }
            })
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }
}
