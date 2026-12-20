package com.tjg.twidget.main

import android.annotation.SuppressLint
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.picker.widget.SeslNumberPicker
import com.tjg.twidget.R
import com.tjg.twidget.settings.ReportSite
import com.tjg.twidget.settings.ReportableField
import com.tjg.twidget.analytics.AnalyticsClient
import com.tjg.twidget.analytics.ImportedAnalyticsStore
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.widget.TwidgetWidget
import java.text.NumberFormat
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

internal object MilestoneGoalDialog {
    @SuppressLint("RestrictedApi") // See the interval compatibility note below.
    fun show(
        activity: AppCompatActivity,
        username: String,
        metric: MilestoneMetric,
        onSaved: () -> Unit,
    ) {
        val account = username.trim().trimStart('@')
        if (account.isBlank()) return

        val existing = MilestoneGoalStore.readAll(activity, account)
            .firstOrNull { it.metric == metric }
        val current = currentValue(activity, account, metric)
        val options = goalOptions(metric, current, existing?.target)
        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_milestone_goal, null)
        val picker = content.findViewById<SeslNumberPicker>(R.id.milestone_number_picker).apply {
            val initialTarget = existing?.target
                ?: options.firstOrNull { it > current }
                ?: options.last()
            displayedValues = null
            minValue = 1
            maxValue = pickerMaximum(metric)
            wrapSelectorWheel = false
            setFormatter { value -> formatPickerValue(metric, value) }
            wheelStep(metric, current).takeIf { it > 1 }?.let { step ->
                // SESL9 restricts this setter, but its public setCustomInterval rejects
                // our 1..999,999,999 bounds. Retain the wheel-only step while allowing
                // arbitrary exact targets through text entry (including existing goals).
                setCustomIntervalValue(step)
                applyWheelCustomInterval(true)
            }
            value = targetToPickerValue(metric, initialTarget).coerceIn(minValue, maxValue)
            setEditTextModeEnabled(true)
            setOnEditTextModeChangedListener { numberPicker, editing ->
                if (editing) {
                    numberPicker.editText.apply {
                        setText(numberPicker.value.toString())
                        setSelection(text.length)
                    }
                }
            }
        }

        val field = ReportableField(content, ReportSite.MILESTONE)
        picker.setOnValueChangedListener { _, _, _ -> field.clearError() }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(
                if (existing == null) {
                    activity.getString(R.string.milestone_select_goal)
                } else {
                    activity.getString(R.string.milestone_edit_goal_title, metric.goalNoun(activity))
                },
            )
            .setView(field)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.milestone_select, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (picker.isEditTextMode) picker.setEditTextMode(false)
                val target = pickerValueToTarget(metric, picker.value)
                if (target <= current) {
                    field.showError(R.string.milestone_target_must_exceed)
                    return@setOnClickListener
                }
                val updated = MilestoneGoalStore.readAll(activity, account)
                    .filterNot { it.metric == metric } + AccountGoalSettings(
                    configured = true,
                    metric = metric,
                    target = target,
                    autoAdjust = MilestoneGoalStore.autoAdjust(activity, account),
                )
                MilestoneGoalStore.saveAll(activity, account, updated)
                TwidgetWidget.updateAll(activity)
                onSaved()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun currentValue(
        activity: AppCompatActivity,
        account: String,
        metric: MilestoneMetric,
    ): Double = MilestoneMetricResolver.resolve(
        context = activity,
        account = account,
        metric = metric,
        stats = TwidgetStore.currentStats(activity, account),
        history = TwidgetStore.fullHistory(activity, account),
        analytics = AnalyticsClient.cached(activity, account),
        imported = ImportedAnalyticsStore.all(activity, account),
    ).value ?: 0.0

    internal fun goalOptions(
        metric: MilestoneMetric,
        current: Double,
        saved: Double?,
    ): List<Double> {
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) {
            return ((1..100).map { it / 100.0 } + listOfNotNull(saved))
                .distinct()
                .sorted()
        }
        val safe = current.coerceAtLeast(0.0)
        val step = when {
            metric == MilestoneMetric.IMPRESSIONS && safe <= 0.0 -> 1_000.0
            safe < 100 -> 10.0
            safe < 1_000 -> 100.0
            else -> 10.0.pow(kotlin.math.log10(safe.coerceAtLeast(10.0)).toInt())
        }
        val first = (ceil(safe / step) * step - step * 4).coerceAtLeast(step)
        return ((0..30).map { first + step * it } + listOfNotNull(saved))
            .filter { it > 0.0 }
            .distinct()
            .sorted()
    }

    internal fun formatValue(metric: MilestoneMetric, value: Double): String =
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) {
            MilestonePolicy.rateLabel(value, com.tjg.twidget.core.AppLocales.applicationLocale())
        } else {
            NumberFormat.getIntegerInstance(com.tjg.twidget.core.AppLocales.applicationLocale()).format(value.toLong())
        }

    internal fun targetToPickerValue(metric: MilestoneMetric, target: Double): Int =
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) {
            (target * 100).roundToInt()
        } else {
            target.toLong().coerceAtMost(MilestonePolicy.MAX_TARGET).toInt()
        }

    internal fun pickerValueToTarget(metric: MilestoneMetric, value: Int): Double =
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) value / 100.0 else value.toDouble()

    internal fun formatPickerValue(metric: MilestoneMetric, value: Int): String =
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) {
            formatValue(metric, pickerValueToTarget(metric, value))
        } else {
            NumberFormat.getIntegerInstance(com.tjg.twidget.core.AppLocales.applicationLocale()).format(value)
        }

    private fun pickerMaximum(metric: MilestoneMetric): Int =
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) 100 else MilestonePolicy.MAX_TARGET.toInt()

    private fun wheelStep(metric: MilestoneMetric, current: Double): Int {
        if (metric == MilestoneMetric.ENGAGEMENT_RATE) return 1
        val options = goalOptions(metric, current, saved = null)
        return options.zipWithNext { first, second -> (second - first).toInt() }
            .firstOrNull { it > 0 }
            ?: 1
    }
}
