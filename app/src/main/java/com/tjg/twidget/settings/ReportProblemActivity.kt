package com.tjg.twidget.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.tjg.twidget.BuildConfig
import com.tjg.twidget.R
import com.tjg.twidget.brief.BriefBlueTheme
import com.tjg.twidget.brief.BriefFlowBackground
import com.tjg.twidget.ui.EdgeToEdgeActivity
import com.tjg.twidget.ui.installFloatingButtons
import com.tjg.twidget.ui.switchStep
import dev.oneuiproject.oneui.design.R as DesignR
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.widget.AdaptiveCoordinatorLayout
import dev.oneuiproject.oneui.widget.CardItemView
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ReportDraft(state: SavedStateHandle) : ViewModel() {
    val id = state.getLiveData("id", UUID.randomUUID().toString()).value!!
    val media = state.getLiveData<Uri?>("media", null)
    val bug = state.getLiveData<Uri?>("bug", null)
    val diagnostics = state.getLiveData<String?>("publicDiagnosticsV1", null)
    val category = state.getLiveData("category", -1)
    val sendLogs = state.getLiveData("logs", true)
    val frequency = state.getLiveData("frequency", -1)
    val result = MutableLiveData(ReportResult())
    val receipt = state.getLiveData<String>("receipt")

    // ComponentActivity seeds the next SavedStateHandle from these intent extras.
    fun forReselection(title: String, body: String) = Intent().apply {
        putExtra("id", id)
        putExtra("title", title)
        putExtra("body", body)
        putExtra("logs", sendLogs.value == true)
        putExtra("frequency", frequency.value ?: -1)
        putExtra("publicDiagnosticsV1", diagnostics.value)
        putExtra("media", media.value)
        putExtra("bug", bug.value)
        // Keep temporary document access with the picker while the composer is closed.
        val files = listOfNotNull(media.value, bug.value)
        if (files.isNotEmpty()) {
            clipData = ClipData.newRawUri(null, files.first()).apply {
                files.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private var pending: ProblemReport? = null

    fun retry(context: Context) {
        pending?.let { submit(context, it) }
    }

    fun edit() {
        pending = null
        result.value = ReportResult()
    }

    fun submit(context: Context, report: ProblemReport) {
        if (result.value?.busy == true) return
        pending = report
        result.value = ReportResult(busy = true)
        viewModelScope.launch {
            result.value = withContext(Dispatchers.IO) {
                try { report.send(context) } catch (_: Exception) { ReportResult(R.string.report_retry) }
            }
        }
    }
}

class ReportProblemActivity : EdgeToEdgeActivity() {
    private val draft by lazy { ViewModelProvider(this)[ReportDraft::class.java] }
    private val pickMedia = registerForActivityResult(OpenDocument()) { if (it != null) draft.media.value = it }
    private val pickBug = registerForActivityResult(OpenDocument()) { if (it != null) draft.bug.value = it }

    private val frequencies = listOf("Once", "Often", "Sometimes")
    private lateinit var form: NestedScrollView
    private var material: BriefFlowBackground? = null
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (draft.result.value?.busy == true) return
            if (draft.result.value?.error != null) {
                draft.edit()
                return
            }
            setResult(RESULT_CANCELED, draft.forReselection(
                form.findViewById<EditText>(R.id.report_title).text.toString(),
                form.findViewById<EditText>(R.id.report_body).text.toString(),
            ))
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        draft.receipt.value?.let {
            showProgress(ReportResult(reference = it))
            return
        }
        setContentView(R.layout.activity_report_problem)
        val toolbar = findViewById<ToolbarLayout>(R.id.preference_toolbar_layout)
        toolbar.setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        form = findViewById(R.id.report_composer)
        if (savedInstanceState == null) {
            form.findViewById<EditText>(R.id.report_title).setText(intent.getStringExtra("title"))
            form.findViewById<EditText>(R.id.report_body).apply {
                setText(intent.getStringExtra("body"))
                setSelection(length())
            }
        }
        val logs = form.findViewById<CardItemView>(R.id.report_logs)
        if (BuildConfig.DEBUG) logs.summary = getString(R.string.report_debug_logs)
        else if (intent.hasExtra("crash")) logs.summary = getString(R.string.report_crash_logs)
        // Pin the event window before unrelated requests can displace the failure.
        if (intent.hasExtra("origin")) selectedDiagnostics()
        bindLogConsent(logs)
        val bar = installFloatingButtons(toolbar, form, R.id.report_actions, R.menu.report_actions)
        val attach = bar.findViewById<View>(R.id.report_attach)
        val send = bar.findViewById<View>(R.id.report_send)
        attach.setOnClickListener { chooseAttachment() }
        send.setOnClickListener { confirmReport() }
        val gap = (16 * resources.displayMetrics.density).toInt()
        // Align the native text and underline insets with the two selection rows.
        for (id in listOf(R.id.report_title, R.id.report_body)) {
            val field = form.findViewById<EditText>(id)
            val params = field.layoutParams as ViewGroup.MarginLayoutParams
            params.marginStart = -field.paddingStart
            params.marginEnd = -field.paddingEnd
            field.layoutParams = params
        }
        // SESL can measure the content at full coordinator height and then position
        // it below the app bar. Keep the scrolling viewport within the visible page.
        val viewport = form.parent as ViewGroup
        val bounds = Rect()
        toolbar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            bounds.set(0, 0, viewport.width, viewport.height)
            toolbar.offsetDescendantRectToMyCoords(viewport, bounds)
            val overflow = (bounds.bottom - (toolbar.height - toolbar.paddingBottom)).coerceAtLeast(0)
            if (viewport.paddingBottom != overflow) viewport.setPadding(0, 0, 0, overflow)
        }
        // Keep the scroll viewport (including its fade) above system navigation.
        // The root already consumes the IME when it is taller than navigation.
        applyEdgeToEdgeInsets(toolbar) { bottom ->
            bar.updateBottomMarginForNavigationBar(gap, bottom)
            val params = form.layoutParams as ViewGroup.MarginLayoutParams
            if (params.bottomMargin != bottom) {
                params.bottomMargin = bottom
                form.layoutParams = params
            }
        }
        onBackPressedDispatcher.addCallback(this, back)
        val categories = resources.getStringArray(R.array.report_areas).toList()
        val category = form.findViewById<View>(R.id.report_area)
        val frequency = form.findViewById<View>(R.id.report_frequency)
        bindChoice(category, R.string.report_category, categories, draft.category)
        bindChoice(frequency, R.string.report_frequency, resources.getStringArray(R.array.report_frequencies).toList(), draft.frequency)
        val media = form.findViewById<Button>(R.id.report_media)
        val bug = form.findViewById<Button>(R.id.report_bug)
        val thumbnail = form.findViewById<ImageView>(R.id.report_thumbnail)
        draft.media.observe(this) { uri ->
            thumbnail.visibility = View.GONE
            thumbnail.setImageDrawable(null)
            if (uri != null && android.os.Build.VERSION.SDK_INT >= 29) lifecycleScope.launch {
                val image = withContext(Dispatchers.IO) {
                    runCatching { contentResolver.loadThumbnail(uri, android.util.Size(192, 192), null) }.getOrNull()
                }
                if (draft.media.value == uri && image != null) {
                    thumbnail.setImageBitmap(image)
                    thumbnail.visibility = View.VISIBLE
                }
            }
        }
        bindFile(media, draft.media)
        bindFile(bug, draft.bug)
        draft.result.observe(this) { result ->
            if (result.busy || result.reference != null || result.error != null) {
                WindowCompat.getInsetsController(window, toolbar).hide(WindowInsetsCompat.Type.ime())
                toolbar.visibility = View.GONE
                showProgress(result)
            } else if (material != null) {
                material?.dispose()
                material = null
                val progress = findViewById<View>(R.id.report_confirmation)
                (progress.parent as ViewGroup).removeView(progress)
                toolbar.visibility = View.VISIBLE
                toolbar.requestApplyInsets()
                title = getString(R.string.report_problem)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        material?.resumeMotion()
    }

    override fun onPause() {
        material?.pauseMotion()
        super.onPause()
    }

    override fun onDestroy() {
        material?.dispose()
        super.onDestroy()
    }

    private fun showProgress(result: ReportResult) {
        val animate = material != null
        if (!animate) {
            val root = layoutInflater.inflate(R.layout.activity_report_submitted,
                findViewById(android.R.id.content), false) as AdaptiveCoordinatorLayout
            addContentView(root, root.layoutParams)
            val content = root.findViewById<View>(R.id.report_content)
            applyFooterScreenInsets(content, root.findViewById(R.id.report_footer))
            root.configureAdaptiveMargin(AdaptiveCoordinatorLayout.MARGIN_PROVIDER_ADP_DEFAULT, setOf(content))
            val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val page = getColor(R.color.oneui_bg)
            fun blue(amount: Float) = ColorUtils.blendARGB(page, 0xFF397EFF.toInt(), amount)
            val palette = BriefFlowBackground.Palette(
                mesh = listOf(page, page, blue(.28f), blue(.12f), blue(.2f)),
                success = if (night) 0xFF17C965.toInt() else 0xFF52D985.toInt(),
                failure = if (night) 0xFFF03636.toInt() else 0xFFFF6565.toInt(),
            )
            material = BriefFlowBackground(resources, BriefBlueTheme.current(), night,
                phaseOffset = .18f, palette = palette).also {
                root.background = it
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) it.resumeMotion()
            }
            root.findViewById<View>(R.id.report_edit).setOnClickListener { draft.edit() }
            root.findViewById<View>(R.id.report_try_again).setOnClickListener { draft.retry(applicationContext) }
            root.findViewById<View>(R.id.report_done).setOnClickListener { finish() }
        }
        val loading = findViewById<View>(R.id.report_step_loading)
        val success = findViewById<View>(R.id.report_step_success)
        val failure = findViewById<View>(R.id.report_step_failure)
        val (page, state, label) = when {
            result.reference != null -> {
                draft.receipt.value = result.reference
                setResult(RESULT_OK)
                back.remove()
                findViewById<TextView>(R.id.report_sent_message).setText(
                    if (result.reference.startsWith("REVIEW-")) R.string.report_in_review else R.string.report_sent_message
                )
                bindTrackingLink(result.reference)
                Triple(success, BriefFlowBackground.State.SUCCESS, R.string.report_sent)
            }
            result.error != null -> {
                findViewById<TextView>(R.id.report_error_reason).setText(result.error)
                Triple(failure, BriefFlowBackground.State.FAILURE, R.string.report_failed)
            }
            else -> Triple(loading, BriefFlowBackground.State.LOADING, R.string.report_sending)
        }
        title = getString(label)
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(page, title)
        findViewById<View>(R.id.report_edit).visibility = if (page == failure) View.VISIBLE else View.GONE
        findViewById<View>(R.id.report_try_again).visibility = if (page == failure) View.VISIBLE else View.GONE
        findViewById<View>(R.id.report_done).visibility = if (page == success) View.VISIBLE else View.GONE
        switchStep(listOf(loading, success, failure), page, animate, back = false)
        material?.show(state, animate)
    }

    private fun bindTrackingLink(reference: String) {
        val track = findViewById<Button>(R.id.report_track)
        val number = githubIssueNumber(reference)
        if (number == null) {
            track.visibility = View.GONE
            return
        }
        val url = Uri.parse(getString(R.string.link_app_repo)).buildUpon()
            .appendPath("issues").appendPath(number).build()
        track.text = getString(R.string.report_track, number)
        track.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, url))
            } catch (_: ActivityNotFoundException) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(track.text, url.toString()))
                Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun bindLogConsent(card: CardItemView) {
        // Put the indicator inside the native row so one ripple covers both text and checkmark.
        val slot = card.findViewById<ViewStub>(DesignR.id.viewstub_end_view)
        slot.layoutResource = R.layout.report_log_checkmark
        slot.inflatedId = slot.id // Keep the title and summary constrained to this slot.
        val checkmark = slot.inflate() as AppCompatCheckBox
        checkmark.isChecked = draft.sendLogs.value == true
        card.setOnClickListener {
            checkmark.toggle()
            draft.sendLogs.value = checkmark.isChecked
        }
        val target = card.findViewById<View>(DesignR.id.cardview_container)
        target.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = CheckBox::class.java.name
                info.isCheckable = true
                info.isChecked = checkmark.isChecked
            }
        }
    }

    private fun bindChoice(row: View, label: Int, options: List<String>, selected: MutableLiveData<Int>) {
        row.findViewById<TextView>(R.id.report_label).setText(label)
        selected.observe(this) { index ->
            row.findViewById<TextView>(R.id.report_value).text =
                options.getOrNull(index) ?: getString(R.string.report_choose_frequency)
        }
        row.setOnClickListener {
            showSettingsDropdown(row, options, selected.value ?: -1) { selected.value = it }
        }
    }

    private fun chooseAttachment() {
        AlertDialog.Builder(this).setTitle(R.string.report_limits)
            .setItems(arrayOf(getString(R.string.report_media), getString(R.string.report_bug))) { _, index ->
                if (index == 0) pickMedia.launch(arrayOf("image/png", "image/jpeg", "image/gif", "image/webp", "video/mp4", "video/webm"))
                else pickBug.launch(arrayOf("text/plain", "application/zip", "application/x-zip-compressed"))
            }.show()
    }

    private fun confirmReport() {
        val frequency = frequencies.getOrNull(draft.frequency.value ?: -1)
        if (frequency == null) {
            form.scrollTo(0, 0)
            form.findViewById<View>(R.id.report_frequency).performClick()
            return
        }
        val title = form.findViewById<EditText>(R.id.report_title)
        val body = form.findViewById<EditText>(R.id.report_body)
        val empty = listOf(title, body).firstOrNull { it.text.isBlank() }
        if (empty != null) {
            empty.error = getString(R.string.report_required)
            empty.requestFocus()
            return
        }
        val logs = selectedDiagnostics()
        val report = ProblemReport(draft.id, title.text.toString().trim(), body.text.toString().trim(),
            ReportArea.entries[requireNotNull(draft.category.value)].wireName, frequency, draft.media.value, draft.bug.value, logs)
        val disclosure = if (BuildConfig.DEBUG) getString(R.string.report_debug_disclosure) else buildList {
            add(getString(if (logs == null) R.string.report_disclosure else R.string.report_public_disclosure))
            if (report.media != null) add(getString(R.string.report_media_disclosure))
            if (report.bug != null) add(getString(R.string.report_bug_disclosure))
        }.joinToString("\n\n")
        AlertDialog.Builder(this).setTitle(R.string.report_send)
            .setMessage(disclosure)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.report_send) { _, _ -> draft.submit(applicationContext, report) }.show()
    }

    internal fun selectedDiagnostics(): String? {
        if (draft.sendLogs.value != true) return null
        return draft.diagnostics.value ?: reportDiagnostics(
            this, intent.getStringExtra("origin"), intent.getStringExtra("crash"),
        ).also { draft.diagnostics.value = it }
    }

    private fun bindFile(button: Button, file: MutableLiveData<Uri?>) {
        button.setOnClickListener { file.value = null }
        file.observe(this) { uri ->
            form.findViewById<View>(R.id.report_files).visibility = if (draft.media.value != null || draft.bug.value != null) View.VISIBLE else View.GONE
            button.visibility = if (uri != null) View.VISIBLE else View.GONE
            if (uri != null) showRemoval(button, uri) { file.value }
        }
    }

    // Show the selected file locally. The multipart request uses generic filenames.
    private fun showRemoval(button: Button, uri: Uri, selected: () -> Uri?) {
        button.text = getString(R.string.report_remove, "…")
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0)?.take(80) else null
                    }
                }.getOrNull()
            }
            if (selected() == uri) button.text = getString(R.string.report_remove, name ?: "…")
        }
    }
}
