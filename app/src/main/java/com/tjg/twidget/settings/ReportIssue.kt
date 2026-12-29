package com.tjg.twidget.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.withResumed
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.tjg.twidget.BuildConfig
import com.tjg.twidget.R
import com.tjg.twidget.core.CrashReport
import com.tjg.twidget.main.DashboardRefreshFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

// Same order as report_areas. The server still expects Bridge for the Server category.
internal enum class ReportArea(val wireName: String) {
    AI("AI"), UI("UI"), WIDGETS("Widgets"), DASHBOARD("Dashboard"),
    DATA("Data Sources"), SERVER("Bridge"), ACCOUNTS("Accounts"), OTHER("Other")
}

/** Only app-owned strings and allowlisted dashboard labels may seed the public fields. */
internal enum class ReportSite(private val area: ReportArea, @param:StringRes private val screen: Int? = null) {
    DASHBOARD(ReportArea.DASHBOARD),
    MILESTONE(ReportArea.DASHBOARD, R.string.milestone_edit_title),
    COMPARE(ReportArea.DASHBOARD, R.string.compare_title),
    FOLLOWERS(ReportArea.DASHBOARD, R.string.top_followers),
    IMPORT(ReportArea.DATA, R.string.import_get_stats_title),
    BRIEF(ReportArea.AI, R.string.brief_title),
    REVIEW(ReportArea.AI, R.string.review_title),
    SIGN_IN(ReportArea.AI, R.string.brief_chatgpt_connect_title),
    WIDGET(ReportArea.WIDGETS),
    SERVER(ReportArea.SERVER),
    ACCOUNTS(ReportArea.ACCOUNTS),
    SETTINGS(ReportArea.UI, R.string.settings),
    NOTICES(ReportArea.UI, R.string.notices_title),
    UPDATE(ReportArea.OTHER, R.string.about_twidget),
    CRASH(ReportArea.OTHER, R.string.app_name);

    fun open(context: Context, @StringRes reason: Int, crash: String? = null) =
        openDraft(context, reason, context.getString(reason), crash)

    private fun openDraft(context: Context, @StringRes reason: Int, message: String, crash: String? = null) {
        val location = screen?.let { context.getString(it) }
            ?: context.resources.getStringArray(R.array.report_areas)[area.ordinal]
        context.startActivity(Intent(context, ReportProblemActivity::class.java).apply {
            putExtra("category", area.ordinal)
            // Only the resource-backed message reaches the title, never the snackbar's display override.
            putExtra("title", reportIssueTitle(if (this@ReportSite == CRASH) null else location, message))
            val origin = "$name / ${context.resources.getResourceEntryName(reason)}"
            val summary = if (crash == null) "$message\n\n[$origin]" else message
            putExtra("body", summary + "\n\n")
            putExtra("origin", origin)
            if (crash != null) putExtra("crash", crash)
        })
    }

    fun button(context: Context, @StringRes reason: Int) =
        AppCompatButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.report_issue)
            isAllCaps = false
            setOnClickListener { open(context, reason) }
        }

    fun show(activity: Activity, failure: DashboardRefreshFailure) {
        val message = failure.message(activity)
        showMessage(activity, message, allowWrapping = true) { openDraft(activity, R.string.sync_failed, message) }
    }

    fun show(activity: Activity, @StringRes reason: Int, display: CharSequence? = null) =
        showMessage(activity, display ?: activity.getString(reason)) { open(activity, reason) }

    private fun showMessage(activity: Activity, display: CharSequence, allowWrapping: Boolean = false, report: () -> Unit) {
        if (activity.isDestroyed || activity.isFinishing) return
        val view = activity.findViewById<View>(android.R.id.content)
        Snackbar.seslMake(view, display, Snackbar.LENGTH_LONG,
            Snackbar.SESL_SNACKBAR_TYPE_SUGGESTION)
            .apply {
                if (allowWrapping) {
                    setTextMaxLines(8)
                    if ('\n' in display) duration = 8_000
                }
            }
            .setAction(R.string.report_issue) { report() }.show()
    }
}

/** Keep errors in the dialog layout. A window snackbar would cover the input and its actions. */
internal class ReportableField(field: View, private val site: ReportSite) : LinearLayout(field.context) {
    private val message = TextView(context).apply {
        setTextColor(context.getColor(R.color.metric_red))
        setPaddingRelative(field.paddingStart, 0, field.paddingEnd, 0)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val error = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
    }

    init {
        orientation = VERTICAL
        addView(field, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(error)
        if (field is EditText) field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) = clearError()
        })
    }

    fun clearError() {
        error.visibility = GONE
    }

    fun showError(@StringRes reason: Int, display: CharSequence? = null) {
        message.text = display ?: context.getString(reason)
        error.removeAllViews()
        error.addView(message)
        error.addView(site.button(context, reason))
        error.visibility = VISIBLE
    }
}

/** The browser callback activity finishes before a user can act on its error. */
internal object PendingReports {
    var signInError: String? = null
    private val recovery = CrashRecovery()

    fun onResume(activity: AppCompatActivity) {
        if (activity is ReportProblemActivity || activity.isFinishing) return
        signInError?.let {
            signInError = null
            ReportSite.SIGN_IN.show(activity, R.string.brief_chatgpt_return_failed_title, it)
        }
        recovery.offer(activity)
    }
}

/** Share one disk read across activity transitions, even if the first screen closes. */
internal class CrashRecovery {
    private var pending: Deferred<String?>? = null
    private var checked = false

    fun offer(activity: AppCompatActivity) {
        if (checked) return
        val app = activity.applicationContext
        val read = pending ?: CoroutineScope(Dispatchers.IO).async { CrashReport.consume(app) }.also { pending = it }
        activity.lifecycleScope.launch {
            val crash = read.await()
            activity.lifecycle.withResumed {
                if (checked || activity.isFinishing || activity.supportFragmentManager.isStateSaved) return@withResumed
                checked = true
                pending = null
                if (crash != null) CrashPrompt().apply {
                    arguments = bundleOf("crash" to crash)
                }.show(activity.supportFragmentManager, "crash_prompt")
            }
        }
    }
}

class CrashPrompt : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?) =
        AlertDialog.Builder(requireContext()).setTitle(R.string.report_crash)
            .setMessage(if (BuildConfig.DEBUG) R.string.report_debug_disclosure else R.string.report_crash_prompt)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.report_issue) { _, _ ->
                ReportSite.CRASH.open(requireContext(), R.string.report_crash, requireArguments().getString("crash"))
            }.create()
}
