package com.tjg.twidget.brief

import android.view.View
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.lifecycle.lifecycleScope
import com.tjg.twidget.R
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.FoldablePopOverActivity
import com.tjg.twidget.ui.TwidgetFonts
import dev.oneuiproject.oneui.R as OneUiIconR
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch

class BriefOnboardingActivity : FoldablePopOverActivity() {
    private lateinit var username: String
    private lateinit var generation: Deferred<BriefAiResult>
    private var apiKeyPromptShown = false
    private var apiKeyDialog: androidx.appcompat.app.AlertDialog? = null
    private var providerDialog: androidx.appcompat.app.AlertDialog? = null
    private var blueBackground: BriefBlueBackground? = null
    private var backgroundMotion: ValueAnimator? = null
    private val providerSignIn = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && BriefSettingsStore.cloudConfigured(this)) providerConfigured()
    }

    private fun providerConfigured() {
        BriefStore.resetAi(this, username)
        generation = BriefLaunchGeneration.start(this, username, restartIfComplete = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("provider_prompt_shown", apiKeyPromptShown)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        providerDialog?.dismiss()
        apiKeyDialog?.dismiss()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_brief_onboarding)
        blueBackground = BriefBlueBackground(BriefBlueTheme.current(),
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES,
            density = resources.displayMetrics.density).apply {
            setUnlockProgress(0f)
            setMotionProgress(BriefBlueBackground.motionPhase())
        }
        findViewById<android.view.View>(R.id.brief_onboarding_root).background = blueBackground
        apiKeyPromptShown = savedInstanceState?.getBoolean("provider_prompt_shown") ?: false
        username = intent.getStringExtra(TwidgetBriefActivity.EXTRA_USERNAME).orEmpty()
            .trim().trimStart('@')
            .ifBlank { TwidgetStore.settings(this).username.trim().trimStart('@') }
        val defaultAccount = TwidgetStore.settings(this).username.trim().trimStart('@')
        if (username.isBlank() || !username.equals(defaultAccount, ignoreCase = true)) {
            finish()
            return
        }

        applyEdgeToEdgeInsets(findViewById(R.id.brief_onboarding_root)) { bottomInset ->
            findViewById<android.view.View>(R.id.brief_onboarding_scroll)
                .updateBottomMarginForNavigationBar(0, bottomInset)
        }
        bindChrome()
        if (savedInstanceState == null) {
            findViewById<android.view.View>(R.id.brief_onboarding_root).post {
                if (!isFinishing && !isDestroyed) {
                    com.tjg.twidget.ui.TwidgetHaptics.quickRise(findViewById(R.id.brief_onboarding_root))
                }
            }
        }
        generation = BriefLaunchGeneration.start(this, username, restartIfComplete = true, force = false)
        watchGenerationForApiKeyRequirement()
    }

    override fun allowsPopOverPresentation(): Boolean = false

    override fun onResume() {
        super.onResume()
        blueBackground?.setMotionProgress(BriefBlueBackground.motionPhase())
        if (backgroundMotion == null && ValueAnimator.areAnimatorsEnabled()) {
            backgroundMotion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = BriefBlueBackground.MOTION_PERIOD_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { blueBackground?.setMotionProgress(BriefBlueBackground.motionPhase()) }
                start()
            }
        }
    }

    override fun onPause() {
        backgroundMotion?.cancel()
        backgroundMotion = null
        super.onPause()
    }

    private fun bindChrome() {
        val tint = ColorStateList.valueOf(getColor(R.color.oneui_text_primary))
        findViewById<ImageButton>(R.id.brief_onboarding_back).apply {
            setImageDrawable(AppCompatResources.getDrawable(context, OneUiIconR.drawable.ic_oui_back))
            imageTintList = tint
            setOnClickListener { finish() }
        }
        val stats = TwidgetStore.currentStats(this, username)
        val name = stats.fullName.ifBlank { "@$username" }
        val title = findViewById<NowBriefSubtitleMotionView>(R.id.brief_onboarding_title)
        val subtitle = findViewById<TextView>(R.id.brief_onboarding_subtitle)
        val continueContainer = findViewById<android.view.View>(R.id.brief_onboarding_continue_container)
        val action = findViewById<TextView>(R.id.brief_onboarding_continue)
        TwidgetFonts.applyTo(findViewById(R.id.brief_onboarding_root))
        title.text = getString(R.string.brief_onboarding_title, name)
        if (ValueAnimator.areAnimatorsEnabled()) {
            title.prepareNowBriefOnboardingTitleMotion()
            title.startNowBriefTitleMotion(startDelayMs = 0L)
            subtitle.alpha = 0f
            subtitle.animate().alpha(1f).setStartDelay(160).setDuration(240).start()
            continueContainer.visibility = View.INVISIBLE
            continueContainer.alpha = 0f
            action.isEnabled = false
            action.isFocusable = false
            continueContainer.animate().alpha(1f).setStartDelay(360).setDuration(200)
                .withStartAction { continueContainer.visibility = View.VISIBLE }
                .withEndAction {
                    action.isEnabled = true
                    action.isFocusable = true
                }.start()
        }
        action.setOnClickListener {
            BriefSettingsStore.setOnboardingComplete(this, true)
            val waitForGeneration = briefContinueDestination(generation.isCompleted) ==
                BriefContinueDestination.SPINNER
            startActivity(
                TwidgetBriefActivity.contentIntent(
                    this,
                    username,
                    waitForLaunchGeneration = waitForGeneration,
                    fromOnboarding = true,
                    apiKeyPromptAlreadyShown = apiKeyPromptShown,
                ), android.app.ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle(),
            )
            finish()
        }
    }

    private fun watchGenerationForApiKeyRequirement() {
        lifecycleScope.launch {
            val result = runCatching { generation.await() }.getOrNull() ?: return@launch
            if (BriefGenerationCadence.isCovered(this@BriefOnboardingActivity, result.snapshot)) return@launch
            if (isFinishing || isDestroyed || apiKeyPromptShown || BriefSettingsStore.provider(this@BriefOnboardingActivity) == BriefProviderMode.LOCAL || !briefRequiresApiKey(
                    result.localStatus,
                    BriefSettingsStore.cloudConfigured(this@BriefOnboardingActivity),
                )
            ) {
                return@launch
            }
            apiKeyPromptShown = true
            providerDialog = BriefProviderSetupDialog.show(this@BriefOnboardingActivity,
                onChatGptSignIn = { providerSignIn.launch(BriefChatGptActivity.forSetup(this@BriefOnboardingActivity)) },
                onConfigured = ::providerConfigured,
                onApiKeyDialog = { keyDialog ->
                    apiKeyDialog = keyDialog
                    keyDialog.setOnDismissListener { apiKeyDialog = null }
                },
            ).also { dialog -> dialog.setOnDismissListener { providerDialog = null } }
        }
    }

    companion object {
        fun intent(context: Context, username: String) =
            Intent(context, BriefOnboardingActivity::class.java)
                .putExtra(TwidgetBriefActivity.EXTRA_USERNAME, username)
    }
}
