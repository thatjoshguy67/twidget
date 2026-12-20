package com.tjg.twidget.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.tjg.twidget.R
import com.tjg.twidget.ui.EdgeToEdgeActivity
import dev.oneuiproject.oneui.R as OneUiR
import dev.oneuiproject.oneui.layout.ToolbarLayout
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ReportDraft(state: SavedStateHandle) : ViewModel() {
    val id = state.getLiveData("id", UUID.randomUUID().toString()).value!!
    val media = state.getLiveData<Uri?>("media", null)
    val bug = state.getLiveData<Uri?>("bug", null)
    val diagnostics = state.getLiveData<String?>("diagnostics", null)
    val category = state.getLiveData("category", -1)
    val frequency = state.getLiveData("frequency", -1)
    val result = MutableLiveData(ReportResult())

    // ComponentActivity seeds the next SavedStateHandle from these intent extras.
    fun forReselection(title: String, body: String, logs: Boolean) = Intent().apply {
        putExtra("id", id)
        putExtra("title", title)
        putExtra("body", body)
        putExtra("logs", logs)
        putExtra("frequency", frequency.value ?: -1)
        putExtra("diagnostics", diagnostics.value)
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

    fun submit(context: Context, report: ProblemReport) {
        if (result.value?.busy == true) return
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

    private val areas = listOf("AI", "UI", "Widgets", "Dashboard", "Data Sources", "Bridge", "Accounts", "Other")
    private val frequencies = listOf("Once", "Often", "Sometimes")
    private lateinit var form: View
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (draft.result.value?.busy == true) return
            setResult(RESULT_CANCELED, draft.forReselection(
                form.findViewById<EditText>(R.id.report_title).text.toString(),
                form.findViewById<EditText>(R.id.report_body).text.toString(),
                form.findViewById<CheckBox>(R.id.report_logs).isChecked,
            ))
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preference_screen)
        val toolbar = findViewById<ToolbarLayout>(R.id.preference_toolbar_layout)
        toolbar.setTitle(getString(R.string.report_problem))
        toolbar.setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        val container = findViewById<ViewGroup>(R.id.preference_fragment_container)
        form = layoutInflater.inflate(R.layout.report_problem, container, false)
        container.addView(form)
        if (savedInstanceState == null) {
            form.findViewById<EditText>(R.id.report_title).setText(intent.getStringExtra("title"))
            form.findViewById<EditText>(R.id.report_body).setText(intent.getStringExtra("body"))
            form.findViewById<CheckBox>(R.id.report_logs).isChecked = intent.getBooleanExtra("logs", true)
        }
        applyEdgeToEdgeInsets(toolbar) { bottom -> form.setPadding(0, 0, 0, bottom) }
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
        form.findViewById<View>(R.id.report_preview).setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.report_log_preview).setMessage(diagnostics())
                .setPositiveButton(android.R.string.ok, null).show()
        }
        draft.result.observe(this) { result ->
            listOf(category, frequency, media, bug, form.findViewById<View>(R.id.report_title),
                form.findViewById<View>(R.id.report_body), form.findViewById<View>(R.id.report_logs)).forEach { it.isEnabled = !result.busy }
            toolbar.setTitle(getString(if (result.busy) R.string.report_sending else R.string.report_problem))
            invalidateOptionsMenu()
            result.error?.let {
                AlertDialog.Builder(this).setMessage(it).setPositiveButton(android.R.string.ok, null).show()
                draft.result.value = ReportResult()
            }
            result.reference?.let {
                Toast.makeText(this, getString(R.string.report_sent, it), Toast.LENGTH_LONG).show()
                setResult(RESULT_OK)
                finish()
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

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if ((draft.category.value ?: -1) < 0) return false
        fun action(label: Int, icon: Int, click: () -> Unit) {
            menu.add(Menu.NONE, label, Menu.NONE, label).apply {
                setIcon(icon)
                this.icon?.setTint(getColor(R.color.oneui_text_primary))
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                isEnabled = draft.result.value?.busy != true
                setOnMenuItemClickListener { click(); true }
            }
        }
        action(R.string.report_attach, OneUiR.drawable.ic_oui_attach) {
            AlertDialog.Builder(this).setTitle(R.string.report_limits)
                .setItems(arrayOf(getString(R.string.report_media), getString(R.string.report_bug))) { _, index ->
                    if (index == 0) pickMedia.launch(arrayOf("image/png", "image/jpeg", "image/gif", "image/webp", "video/mp4", "video/webm"))
                    else pickBug.launch(arrayOf("text/plain", "application/zip", "application/x-zip-compressed"))
                }.show()
        }
        action(R.string.report_send, R.drawable.ic_settings_send, ::confirmReport)
        return true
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
        val logs = if (form.findViewById<CheckBox>(R.id.report_logs).isChecked) diagnostics() else null
        val report = ProblemReport(draft.id, title.text.toString().trim(), body.text.toString().trim(),
            areas[requireNotNull(draft.category.value)], frequency, draft.media.value, draft.bug.value, logs)
        AlertDialog.Builder(this).setTitle(R.string.report_send).setMessage(R.string.report_disclosure)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.report_send) { _, _ -> draft.submit(applicationContext, report) }.show()
    }

    private fun diagnostics(): String = draft.diagnostics.value ?: reportDiagnostics(this).also { draft.diagnostics.value = it }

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
