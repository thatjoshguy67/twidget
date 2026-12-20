package com.tjg.twidget.analytics

import com.tjg.twidget.core.AppLocales
import com.tjg.twidget.core.UiMessages
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.AppCompatButton
import com.tjg.twidget.R
import com.tjg.twidget.core.ReportLog
import com.tjg.twidget.settings.ReportSite
import com.tjg.twidget.bridge.BridgeImportException
import com.tjg.twidget.bridge.HistoryPool
import com.tjg.twidget.core.AppExecutors
import com.tjg.twidget.data.BridgeEndpoint
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.EdgeToEdgeActivity
import com.tjg.twidget.ui.ProfileImageLoader
import com.tjg.twidget.widget.TwidgetWidget
import dev.oneuiproject.oneui.widget.AdaptiveCoordinatorLayout
import java.text.NumberFormat
import java.time.LocalDate
import java.util.concurrent.CancellationException
import java.util.concurrent.Future

class AnalyticsImportActivity : EdgeToEdgeActivity() {
    private lateinit var username: String
    private lateinit var stats: ProfileStats
    private var parsedImport: XAnalyticsImport? = null
    private var confirmedBridge: BridgeEndpoint? = null
    private var step = STEP_INTRO
    @Volatile private var asyncGeneration = 0L
    private var activeTask: Future<*>? = null
    private var material: com.tjg.twidget.brief.BriefFlowBackground? = null

    private val csvPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readCsv(uri)
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when (step) {
                STEP_CONFIRM -> renderStep(STEP_INTRO)
                else -> cancelAndFinish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) ReportLog.record(ReportLog.Event.IMPORT_OPEN)
        username = intent.getStringExtra(EXTRA_USERNAME).orEmpty().trim().trimStart('@')
        if (username.isBlank() || TwidgetStore.accounts(this).none { it.equals(username, true) }) {
            finish()
            return
        }
        stats = TwidgetStore.currentStats(this, username)
        setContentView(R.layout.activity_import_analytics)
        material = com.tjg.twidget.brief.BriefFlowBackground(resources,
            com.tjg.twidget.brief.BriefBlueTheme.current(),
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES, phaseOffset = .18f).also {
            findViewById<View>(R.id.import_root).background = it
        }
        applyFooterScreenInsets(findViewById(R.id.import_content), findViewById(R.id.import_footer))
        findViewById<AdaptiveCoordinatorLayout>(R.id.import_root).configureAdaptiveMargin(
            AdaptiveCoordinatorLayout.MARGIN_PROVIDER_ADP_DEFAULT,
            setOf(findViewById<View>(R.id.import_content)),
        )
        onBackPressedDispatcher.addCallback(this, backCallback)
        setupAnalyticsLink()
        setupButtons()
        renderStep(STEP_INTRO, animate = false)
    }

    override fun onDestroy() {
        material?.dispose()
        cancelTask()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        material?.resumeMotion()
    }

    override fun onPause() {
        material?.pauseMotion()
        super.onPause()
    }

    private fun setupAnalyticsLink() {
        val summary = getString(R.string.import_get_stats_summary)
        val link = "analytics.x.com"
        val start = summary.indexOf(link)
        findViewById<TextView>(R.id.import_analytics_summary).apply {
            if (start >= 0) {
                text = SpannableString(summary).apply {
                    setSpan(object : ClickableSpan() {
                        override fun onClick(widget: View) = openAnalyticsInBrowser()
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = getColor(R.color.oneui_accent)
                            ds.isUnderlineText = false
                        }
                    }, start, start + link.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                movementMethod = LinkMovementMethod.getInstance()
                highlightColor = getColor(android.R.color.transparent)
            }
        }
        findViewById<View>(R.id.import_analytics_row).setOnClickListener { openAnalyticsInBrowser() }
    }

    private fun openAnalyticsInBrowser() {
        val browserPackages = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            0,
        ).map { it.activityInfo.packageName }.distinct()
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.analytics_url))).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val defaultPackage = packageManager.resolveActivity(webIntent, 0)?.activityInfo?.packageName
        val browserPackage = defaultPackage?.takeIf(browserPackages::contains) ?: browserPackages.firstOrNull()

        if (browserPackage == null) {
            ReportSite.IMPORT.show(this, R.string.import_no_browser)
            return
        }

        val browserIntent = webIntent.setPackage(browserPackage)
        runCatching { startActivity(browserIntent) }
            .onFailure { ReportSite.IMPORT.show(this, R.string.import_no_browser) }
    }

    private fun setupButtons() {
        findViewById<AppCompatButton>(R.id.import_secondary_button).setOnClickListener {
            cancelAndFinish()
        }
        findViewById<AppCompatButton>(R.id.import_primary_button).setOnClickListener {
            when (step) {
                STEP_INTRO, STEP_FAILURE -> csvPicker.launch(arrayOf("text/csv", "text/*", "application/csv", "application/vnd.ms-excel"))
                STEP_CONFIRM -> startImport()
                STEP_SUCCESS -> finish()
            }
        }
    }

    private fun readCsv(uri: Uri) {
        parsedImport = null
        runImportTask(operation = {
            val profile = TwidgetStore.currentStats(this, username)
            val parsed = contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                XAnalyticsCsvImporter.parse(reader, profile.followersCount)
            } ?: throw IllegalArgumentException(getString(R.string.analytics_import_cannot_open))
            Triple(profile, parsed, importBridge())
        }, onSuccess = { (profile, parsed, bridge) ->
            stats = profile
            parsedImport = parsed
            bindConfirmation(parsed, bridge)
            renderStep(STEP_CONFIRM)
        })
    }

    private fun importBridge(): BridgeEndpoint? {
        val settings = TwidgetStore.settings(this)
        val selfHosted = settings.dataSource == TwidgetStore.DATA_SOURCE_SELF_HOSTED && settings.bridgeUrl.isNotBlank()
        return if (settings.shareHistory || selfHosted) TwidgetStore.bridgeEndpoint(settings) else null
    }

    private fun bindConfirmation(parsed: XAnalyticsImport, bridge: BridgeEndpoint?) {
        confirmedBridge = bridge
        findViewById<TextView>(R.id.import_account_title).text = getString(R.string.import_for_account, username)
        findViewById<TextView>(R.id.import_sharing_disclosure).text = getString(
            if (bridge == null) R.string.analytics_import_confirm_local else R.string.analytics_import_confirm_bridge,
            username, parsed.movements.size, formatDate(parsed.firstDate), formatDate(parsed.lastDate),
            formatCount(stats.followersCount),
        )
        findViewById<TextView>(R.id.import_detected_value).text = parsed.detectedFollowers
            ?.let(::formatCount)
            ?: getString(R.string.import_followers_not_detected)
        val metrics = parsed.movements
            .flatMap { it.analyticsValues() }
            .filter { it.second != null }
            .map { it.first }
            .distinct()
        findViewById<TextView>(R.id.import_metrics_value).text =
            getString(R.string.import_metrics_detected_count, metrics.size)
        ProfileImageLoader.loadInto(this, findViewById(R.id.import_account_avatar), stats.profileImage)
    }

    private fun startImport() {
        val parsed = parsedImport ?: return
        val bridge = runCatching(::importBridge).getOrElse {
            showFailure(it)
            return
        }
        if (bridge != confirmedBridge) {
            bindConfirmation(parsed, bridge)
            return
        }
        val expectedUserId = stats.userId
        runImportTask(operation = { generation ->
            val account = TwidgetStore.canonicalAccount(this, username)
            val accountGeneration = TwidgetStore.accountGeneration(this, account)
            fun validateAccount(): ProfileStats {
                val current = TwidgetStore.currentStats(this, account)
                require(expectedUserId.isBlank() || current.userId == expectedUserId) {
                    "The selected account changed during import. Try again."
                }
                return current
            }
            TwidgetStore.withAccountGeneration(this, account, accountGeneration) {
                validateAccount()
                ImportedAnalyticsStore.validate(this, account, parsed.movements)
            }
            val accepted = bridge?.let { endpoint ->
                TwidgetStore.withAccountGeneration(this, account, accountGeneration) {
                    check(importBridge() == endpoint) { "The import sharing settings changed. Try again." }
                    checkImportActive(generation)
                }
                HistoryPool.importAnalytics(this, account, parsed.movements, endpoint)
            }
            TwidgetStore.withAccountGeneration(this, account, accountGeneration) {
                val current = validateAccount()
                ImportedAnalyticsStore.validate(this, account, parsed.movements)
                checkImportActive(generation)
                if (accepted != null) TwidgetStore.saveStats(this, current.copy(history = accepted.history))
                else TwidgetStore.importFollowerHistory(this, account, parsed.samples)
                ImportedAnalyticsStore.saveVerified(this, account, parsed.movements)
                InteractionStore.saveCsv(this, account, parsed.movements)
            }
            TwidgetWidget.updateAll(this)
        }, onSuccess = {
            ReportLog.record(ReportLog.Event.IMPORT_COMPLETE)
            renderStep(STEP_SUCCESS)
        })
    }

    private fun <T> runImportTask(operation: (Long) -> T, onSuccess: (T) -> Unit) {
        cancelTask()
        renderStep(STEP_LOADING)
        val generation = asyncGeneration
        activeTask = AppExecutors.submit {
            val result = runCatching {
                checkImportActive(generation)
                operation(generation)
            }
            runOnUiThread {
                if (generation != asyncGeneration || isFinishing || isDestroyed) return@runOnUiThread
                activeTask = null
                result.onSuccess(onSuccess).onFailure(::showFailure)
            }
        }
        if (activeTask == null && !isFinishing && !isDestroyed) {
            showFailure(IllegalStateException(getString(R.string.analytics_import_busy)))
        }
    }

    private fun checkImportActive(generation: Long) {
        if (generation != asyncGeneration || Thread.currentThread().isInterrupted) throw CancellationException()
    }

    private fun showFailure(error: Throwable) {
        ReportLog.record(ReportLog.Event.IMPORT_FAILED)
        val bridge = error as? BridgeImportException
        val local = error as? AnalyticsValidationException
        val csv = error as? AnalyticsCsvException
        val code = bridge?.code ?: local?.code ?: csv?.code.orEmpty()
        val expected = bridge?.expectedFollowers ?: local?.expectedFollowers ?: csv?.cachedFollowers
            ?: stats.followersCount.takeIf { stats.followersKnown }
        val detected = bridge?.detectedFollowers ?: local?.detectedFollowers ?: csv?.detectedFollowers
        val reason = when (code) {
            "analytics_follower_mismatch" -> R.string.import_failure_range
            "analytics_trend_mismatch" -> R.string.analytics_import_trend_mismatch
            "analytics_impossible_followers" -> R.string.import_failure_impossible
            "insufficient_trusted_history" -> R.string.analytics_import_not_enough_history
            "private_account_not_pooled" -> R.string.analytics_import_private
            "analytics_export_not_current" -> R.string.import_failure_old_export
            "analytics_date_gap", "invalid_analytics_rows" -> R.string.import_failure_invalid_rows
            "current_followers_unavailable", "profile_fetch_failed", "pool_http_error" -> R.string.import_failure_connection
            else -> R.string.import_failure_default
        }
        findViewById<TextView>(R.id.import_failure_reason).text =
            if (reason == R.string.import_failure_default && bridge == null && error is IllegalArgumentException) {
                UiMessages.resolve(this, error.message, R.string.l10n_error_csv_invalid)
            } else getString(reason)
        findViewById<View>(R.id.import_report).apply {
            visibility = View.VISIBLE
            setOnClickListener { ReportSite.IMPORT.open(context, reason) }
        }
        findViewById<TextView>(R.id.import_failure_help).text = getString(when (code) {
            "analytics_follower_mismatch", "analytics_trend_mismatch", "analytics_impossible_followers" -> R.string.import_failure_refresh_help
            "insufficient_trusted_history" -> R.string.import_failure_history_help
            "private_account_not_pooled" -> R.string.import_failure_private_help
            "current_followers_unavailable", "profile_fetch_failed", "pool_http_error" -> R.string.import_failure_connection_help
            else -> R.string.import_failure_file_help
        })
        val showCounts = code in setOf("analytics_follower_mismatch", "analytics_trend_mismatch") &&
            expected != null && detected != null && expected >= 0 && detected >= 0
        findViewById<View>(R.id.import_failure_counts).visibility = if (showCounts) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.import_failure_date).apply {
            val day = bridge?.comparisonDay ?: local?.comparisonDay
            visibility = if (day != null) View.VISIBLE else View.GONE
            text = day?.let {
                getString(R.string.import_failure_comparison_day, runCatching { formatDate(LocalDate.parse(it)) }.getOrDefault(it))
            }.orEmpty()
        }
        findViewById<TextView>(R.id.import_failure_detected_label).setText(
            if (code == "analytics_trend_mismatch") R.string.import_calculated_followers else R.string.import_csv_followers,
        )
        findViewById<TextView>(R.id.import_stored_value).text = expected
            ?.let(::formatCount)
            ?: getString(R.string.import_followers_not_cached)
        findViewById<TextView>(R.id.import_failure_detected_value).text = detected
            ?.let(::formatCount)
            ?: getString(R.string.import_followers_not_detected)
        findViewById<TextView>(R.id.import_failure_difference).text = if (showCounts) {
            getString(R.string.import_failure_difference, formatCount(kotlin.math.abs(expected!! - detected!!)))
        } else ""
        findViewById<ScrollView>(R.id.import_step_failure).scrollTo(0, 0)
        renderStep(STEP_FAILURE)
    }

    private fun renderStep(next: Int, animate: Boolean = true) {
        val back = next == STEP_INTRO
        step = next
        val steps = mapOf(
            STEP_INTRO to R.id.import_step_intro,
            STEP_CONFIRM to R.id.import_step_confirm,
            STEP_LOADING to R.id.import_step_loading,
            STEP_SUCCESS to R.id.import_step_success,
            STEP_FAILURE to R.id.import_step_failure,
        )
        com.tjg.twidget.ui.switchStep(steps.values.map { findViewById(it) }, findViewById(steps.getValue(step)), animate, back)
        material?.show(
            when (step) {
                STEP_CONFIRM -> com.tjg.twidget.brief.BriefFlowBackground.State.CONFIRM
                STEP_LOADING -> com.tjg.twidget.brief.BriefFlowBackground.State.LOADING
                STEP_SUCCESS -> com.tjg.twidget.brief.BriefFlowBackground.State.SUCCESS
                STEP_FAILURE -> com.tjg.twidget.brief.BriefFlowBackground.State.FAILURE
                else -> com.tjg.twidget.brief.BriefFlowBackground.State.NORMAL
            }, animate
        )
        configureButtons()
    }

    private fun configureButtons() {
        val primary = findViewById<AppCompatButton>(R.id.import_primary_button)
        val secondary = findViewById<AppCompatButton>(R.id.import_secondary_button)
        when (step) {
            STEP_INTRO, STEP_CONFIRM -> {
                secondary.visibility = View.VISIBLE
                secondary.text = getString(R.string.cancel)
                primary.visibility = View.VISIBLE
                primary.text = getString(R.string.import_action)
                primary.setTextColor(getColor(android.R.color.white))
                primary.setBackgroundResource(R.drawable.import_primary_button_bg)
                setTwoButtonMargins(secondary, primary)
            }
            STEP_LOADING -> {
                primary.visibility = View.GONE
                secondary.visibility = View.VISIBLE
                secondary.text = getString(R.string.cancel)
                setSingleButtonMargins(secondary)
            }
            STEP_FAILURE -> {
                secondary.visibility = View.VISIBLE
                secondary.text = getString(R.string.done)
                primary.visibility = View.VISIBLE
                primary.text = getString(R.string.import_try_another_file)
                primary.setTextColor(getColor(android.R.color.white))
                primary.setBackgroundResource(R.drawable.import_primary_button_bg)
                setTwoButtonMargins(secondary, primary)
            }
            STEP_SUCCESS -> {
                secondary.visibility = View.GONE
                primary.visibility = View.VISIBLE
                primary.text = getString(R.string.continue_button)
                primary.setTextColor(getColor(R.color.oneui_text_primary))
                primary.setBackgroundResource(R.drawable.onboarding_glass_button_bg)
                setSingleButtonMargins(primary)
            }
        }
    }

    private fun setTwoButtonMargins(left: View, right: View) {
        (left.layoutParams as LinearLayout.LayoutParams).apply { marginEnd = dp(6); weight = 1f }
            .also { left.layoutParams = it }
        (right.layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(6); weight = 1f }
            .also { right.layoutParams = it }
    }

    private fun setSingleButtonMargins(view: View) {
        (view.layoutParams as LinearLayout.LayoutParams).apply {
            marginStart = 0
            marginEnd = 0
            weight = 1f
        }.also { view.layoutParams = it }
    }

    private fun cancelAndFinish() {
        cancelTask()
        finish()
    }

    private fun cancelTask() {
        asyncGeneration++
        AppExecutors.cancel(activeTask)
        activeTask = null
    }

    private fun formatDate(date: LocalDate): String = AppLocales.date(date)

    private fun formatCount(value: Long): String = NumberFormat.getIntegerInstance(AppLocales.applicationLocale()).format(value)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_USERNAME = "com.tjg.twidget.extra.ANALYTICS_IMPORT_USERNAME"
        private const val STEP_INTRO = 0
        private const val STEP_CONFIRM = 1
        private const val STEP_LOADING = 2
        private const val STEP_SUCCESS = 3
        private const val STEP_FAILURE = 4
    }
}
