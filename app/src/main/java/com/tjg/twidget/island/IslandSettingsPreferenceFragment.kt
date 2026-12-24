package com.tjg.twidget.island

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.picker.app.SeslTimePickerDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SeslPreferenceCaption
import androidx.preference.SwitchPreferenceCompat
import com.sameerasw.island.sdk.*
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.brief.TwidgetBriefActivity
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.main.dashboardIntent
import com.tjg.twidget.ui.InsetPreferenceFragment
import com.tjg.twidget.ui.ProfileImageLoader
import com.tjg.twidget.widget.WidgetAccountPickerActivity
import com.tjg.twidget.widget.bindWidgetAccount
import dev.oneuiproject.oneui.preference.InsetPreferenceCategory
import dev.oneuiproject.oneui.preference.LayoutPreference
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.*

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

    private lateinit var accountRow: View
    private val accountPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val name = result.data?.getStringExtra(WidgetAccountPickerActivity.EXTRA_ACCOUNT)
            ?: return@registerForActivityResult
        val ctx = requireContext()
        if (name.isNotEmpty() && name !in TwidgetStore.accounts(ctx)) return@registerForActivityResult
        ctx.options().edit().putString("account", name)
            .putLong("generation", TwidgetStore.accountGeneration(ctx, name)).apply()
    }

    private lateinit var preview: IslandPreview
    private var loading: Job? = null
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (canUpdatePreferenceView()) updatePreview()
    }
    private fun sources() = listOf(SETTINGS, TwidgetStore.PREFS, "twidget_daily_streak",
        "twidget_briefs", "twidget_brief_settings").map { requireContext().getSharedPreferences(it, Context.MODE_PRIVATE) }

    override fun onPause() {
        sources().forEach { it.unregisterOnSharedPreferenceChangeListener(changes) }
        loading?.cancel()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        sources().forEach { it.registerOnSharedPreferenceChangeListener(changes) }
        updatePreview()
    }

    private fun updatePreview() {
        val ctx = requireContext()
        val owner = ctx.selection()
        if (owner != null) {
            accountRow.bindWidgetAccount(ctx.options().getString("account", "").orEmpty())
        } else {
            ProfileImageLoader.loadInto(ctx, accountRow.findViewById(R.id.widget_account_avatar), "")
            accountRow.findViewById<TextView>(R.id.widget_account_name).setText(R.string.island_removed)
            accountRow.findViewById<TextView>(R.id.widget_account_handle).visibility = View.GONE
        }
        val streak = ctx.enabled("streak")
        val brief = BriefSettingsStore.enabled(ctx)
        fun visible(key: String, show: Boolean) { findPreference<Preference>(key)?.isVisible = show }
        visible("style", ctx.enabled("followers"))
        visible("compact", ctx.enabled("followers"))
        visible("remind", streak)
        visible("time", streak && ctx.enabled("remind"))
        visible("private", brief && ctx.enabled("brief"))
        findPreference<Preference>("brief")?.isEnabled = brief
        findPreference<Preference>("time")?.summary = timeText(ctx)
        findPreference<Preference>("brief")?.summary =
            if (brief) null else getString(R.string.brief_unavailable_title)
        loading?.cancel()
        loading = viewLifecycleOwner.lifecycleScope.launch {
            val now = ZonedDateTime.now()
            val state = owner?.let { withContext(Dispatchers.IO) { ctx.islandState(it, now) } }
            if (owner != ctx.selection()) return@launch
            val payload = state?.let { ctx.islandMapper().map(owner, it, now) } ?: IslandPayload()
            preview.bind(state, payload)
            findPreference<Preference>("private")?.summary = state?.brief?.let {
                it.headline ?: it.description
            } ?: getString(R.string.brief_unavailable_title)
            findPreference<Preference>("remind")?.summary = if (streak && ctx.enabled("remind")) {
                val days = state?.days ?: 0
                val line = getString(R.string.island_post)
                if (days > 0) resources.getQuantityString(R.plurals.streak_days, days, days) + " · " + line else line
            } else null
        }
    }

    private fun timeText(ctx: Context): String {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(java.util.Calendar.HOUR_OF_DAY, ctx.minute() / 60)
        calendar.set(java.util.Calendar.MINUTE, ctx.minute() % 60)
        return android.text.format.DateFormat.getTimeFormat(ctx).format(calendar.time)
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
                    true
                }
            })
        }
        accountRow = layoutInflater.inflate(R.layout.widget_account_row, null)
        fun openAccounts() {
            val selected = prefs.getString("account", "").orEmpty()
            accountPicker.launch(Intent(ctx, WidgetAccountPickerActivity::class.java)
                .putExtra(WidgetAccountPickerActivity.EXTRA_ISLAND, true)
                .putExtra(WidgetAccountPickerActivity.EXTRA_ACCOUNT, selected))
        }
        accountRow.setOnClickListener { openAccounts() }
        screen.addPreference(LayoutPreference(ctx, accountRow).apply {
            key = "account"
            setOnPreferenceClickListener { openAccounts(); true }
        })
        fun section(label: Int? = null) {
            screen.addPreference(if (label == null) InsetPreferenceCategory(ctx)
                else PreferenceCategory(ctx).apply { setTitle(label); isIconSpaceReserved = false })
        }
        section(R.string.widget_preview_section)
        preview = IslandPreview(ctx)
        screen.addPreference(LayoutPreference(ctx, preview).apply {
            key = "overview"
            isSelectable = false
            setAllowDividerBelow(false)
        })
        val inset = (resources.displayMetrics.density * 16).toInt()
        fun pill(color: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = inset * 2f
        }
        val styles = RadioGroup(ctx).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
            background = pill(ctx.getColor(R.color.oneui_bg))
            val gap = inset / 5
            setPadding(gap, gap, gap, gap)
            listOf(R.string.island_words, R.string.island_numbers).forEachIndexed { i, label ->
                addView(RadioButton(ctx).apply {
                    id = View.generateViewId()
                    setText(label)
                    textSize = 15f
                    gravity = Gravity.CENTER
                    buttonDrawable = null
                    setPadding(0, 0, 0, 0)
                    minimumHeight = inset * 5 / 2
                    val checked = intArrayOf(android.R.attr.state_checked)
                    background = StateListDrawable().apply {
                        addState(checked, pill(ctx.getColor(R.color.oneui_card_bg)))
                        addState(intArrayOf(), pill(android.graphics.Color.TRANSPARENT))
                    }
                    setTextColor(ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(
                        ctx.getColor(R.color.oneui_accent), ctx.getColor(R.color.oneui_text_secondary))))
                    isChecked = ctx.enabled("wide") == (i == 1)
                }, RadioGroup.LayoutParams(0, -2, 1f))
            }
            setOnCheckedChangeListener { group, id ->
                prefs.edit().putBoolean("wide", id == group.getChildAt(1).id).apply()
            }
        }
        val selector = FrameLayout(ctx).apply {
            setPadding(inset, 0, inset, inset)
            addView(styles, FrameLayout.LayoutParams(-1, -2))
        }
        screen.addPreference(LayoutPreference(ctx, selector).apply {
            key = "style"
            isSelectable = false
            setAllowDividerAbove(false)
        })
        section()
        toggle("followers", R.string.followers)
        toggle("compact", R.string.island_compact)
        section()
        toggle("streak", R.string.island_streak)
        toggle("remind", R.string.island_remind)
        screen.addPreference(Preference(ctx).apply {
            key = "time"
            setTitle(R.string.island_time)
            setOnPreferenceClickListener {
                val time = LocalTime.ofSecondOfDay(ctx.minute() * 60L)
                SeslTimePickerDialog(ctx, { _, hour, minutes ->
                    if (hour >= 17) {
                        prefs.edit().putInt("minute", hour * 60 + minutes).apply()
                    } else Toast.makeText(ctx, R.string.island_hours, Toast.LENGTH_LONG).show()
                }, time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                true
            }
        })
        section()
        toggle("brief", R.string.settings_your_brief, BriefSettingsStore.enabled(ctx))
        toggle("private", R.string.island_private)
        section(R.string.island_hosts)
        val grants = HostGrantStore(ctx)
        IslandSchema.ALLOWED_HOSTS.forEach { pkg ->
            screen.addPreference(SwitchPreferenceCompat(ctx).apply {
                isPersistent = false
                title = IslandIdentity.label(ctx, pkg)
                icon = runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()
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
        screen.addPreference(SeslPreferenceCaption(ctx).apply { setTitle(R.string.island_pair) })
        screen.addBottomInset()
        preferenceScreen = screen
    }
}
