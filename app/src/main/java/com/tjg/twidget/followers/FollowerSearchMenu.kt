package com.tjg.twidget.followers

import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.ViewCompat
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.appcompat.widget.AppCompatTextView
import dev.oneuiproject.oneui.R as OneUiIconR
import com.tjg.twidget.R
import com.tjg.twidget.ui.Sesl95SearchView

/** The native search overflow slot owns all optional list refinements. */
internal class FollowerSearchMenu(
    private val search: Sesl95SearchView,
    initial: FollowerFilters,
    private val followers: () -> List<RankedTopFollower>,
    private val changed: (FollowerFilters) -> Unit,
) {
    var filters = initial; private set
    var dialog: AlertDialog? = null; private set
    init {
        search.seslSetOverflowMenuButtonIcon(search.context.getDrawable(OneUiIconR.drawable.ic_oui_list_filter))
        search.seslSetOverflowMenuButtonVisibility(View.VISIBLE)
        search.seslSetOnOverflowMenuButtonClickListener { show() }
        updateIndicator()
    }
    fun show() {
        if (dialog != null || !search.isAttachedToWindow) return
        if (!search.isFloatingExpanded) search.expand(showKeyboard = false, animate = false)
        val builder = AlertDialog.Builder(search.context)
        val context = builder.context
        fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            clipToPadding = false
            clipChildren = false
        }
        fun group(label: Int, options: List<Pair<Int, Int>>, selected: Int): RadioGroup {
            content.addFilterSectionTitle(label)
            return RadioGroup(context).apply {
                orientation = RadioGroup.VERTICAL
                options.forEach { (optionId, labelId) ->
                    addView(AppCompatRadioButton(context).apply {
                        id = optionId
                        setText(labelId)
                        minHeight = dp(48)
                    }, RadioGroup.LayoutParams(-1, -2))
                }
                check(selected)
                content.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        }
        val sort = group(R.string.floating_sort, listOf(
            R.id.follower_sort_count to R.string.floating_sort_count,
            R.id.follower_sort_name to R.string.floating_sort_name),
            if (filters.sort == FollowerSort.NAME) R.id.follower_sort_name else R.id.follower_sort_count)
        val minimum = FollowerThresholdControl(context, followers(), search.query.toString(), filters.minimum)
        content.addView(minimum, LinearLayout.LayoutParams(-1, -2))
        val window = builder.setTitle(R.string.floating_filters)
            .setView(ScrollView(context).apply { addView(content) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                filters = FollowerFilters(
                    if (sort.checkedRadioButtonId == R.id.follower_sort_name) FollowerSort.NAME else FollowerSort.FOLLOWERS,
                    minimum.minimum)
                updateIndicator()
                changed(filters)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.floating_reset, null)
            .create()
        window.setOnDismissListener {
            if (dialog === window) {
                dialog = null
                search.onSearchMenuVisibilityChanged(false)
            }
        }
        dialog = window
        // Dialog focus may hide the IME; keep the in-list search and its query alive.
        search.onSearchMenuVisibilityChanged(true)
        window.show()
        applySettingsFilterBlur(window)
        window.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            sort.check(R.id.follower_sort_count)
            minimum.reset()
        }
    }
    fun dismiss() {
        val current = dialog ?: return
        dialog = null
        search.onSearchMenuVisibilityChanged(false)
        current.dismiss()
    }
    private fun updateIndicator() {
        val context = search.context
        val description = if (filters.activeCount == 0) context.getString(R.string.floating_filters)
            else context.getString(R.string.floating_filters_active, filters.activeCount)
        search.seslGetOverflowMenuButton().apply {
            contentDescription = description
            androidx.appcompat.widget.TooltipCompat.setTooltipText(this, description)
            imageTintList = android.content.res.ColorStateList.valueOf(context.getColor(
                if (filters.activeCount > 0) R.color.oneui_accent else R.color.oneui_text_primary))
        }
        search.findViewById<ImageView>(androidx.appcompat.R.id.search_button).apply {
            imageTintList = android.content.res.ColorStateList.valueOf(context.getColor(
                if (filters.activeCount > 0) R.color.oneui_accent else R.color.oneui_text_primary))
            contentDescription = context.getString(R.string.top_followers_browser_search) +
                if (filters.activeCount > 0) ", $description" else ""
        }
    }
}

private fun Class<*>.blurMethod(name: String, fallback: String, vararg types: Class<*>): java.lang.reflect.Method =
    try {
        getMethod(name, *types)
    } catch (_: NoSuchMethodException) {
        getDeclaredMethod(fallback, *types).apply { isAccessible = true }
    }

/**
 * Sesl AlertDialog.applyBlurBGToBasicAlertDialog: window blur on the parent panel,
 * radius 300, with the light or dark color curve and a 0.18 dim.
 */
private fun applySettingsFilterBlur(dialog: AlertDialog) {
    val panel = dialog.findViewById<View>(androidx.appcompat.R.id.parentPanel) ?: return
    val night = panel.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val curve = if (night) floatArrayOf(0.7f, -15f, 0f, 235f, 36.7f, 87.7f)
        else floatArrayOf(0.75f, 25f, 15f, 235f, 214.6f, 252.8f)
    val radius = 26f * panel.resources.displayMetrics.density
    val applied = runCatching {
        val builderClass = Class.forName("android.view.SemBlurInfo\$Builder")
        val intType = Int::class.javaPrimitiveType!!
        val floatType = Float::class.javaPrimitiveType!!
        val builder = builderClass.getConstructor(intType).newInstance(0)
        builderClass.blurMethod("setRadius", "hidden_setRadius", intType).invoke(builder, 300)
        builderClass.blurMethod("setColorCurve", "setColorCurve", floatType, floatType, floatType, floatType, floatType, floatType)
            .invoke(builder, curve[0], curve[1], curve[2], curve[3], curve[4], curve[5])
        builderClass.blurMethod("setBackgroundCornerRadius", "hidden_setBackgroundCornerRadius", floatType).invoke(builder, radius)
        val build = builderClass.blurMethod("build", "hidden_build")
        val blurInfo = build.invoke(builder)
        val blurClass = Class.forName("android.view.SemBlurInfo")
        View::class.java.getMethod("semSetBlurInfo", blurClass).invoke(panel, blurInfo)
        true
    }.getOrDefault(false)
    if (applied) {
        panel.background = null
        dialog.window?.let { win ->
            val bg = win.decorView.background?.mutate()
            if (bg is android.graphics.drawable.InsetDrawable) {
                (bg.drawable as? android.graphics.drawable.GradientDrawable)?.setColor(android.graphics.Color.TRANSPARENT)
            } else {
                win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            }
            win.setDimAmount(0.18f)
        }
    }
}

/** SecSettings sec_filter_order_dialog section title: 13sp semibold label and a dotted rule. */
internal fun ViewGroup.addFilterSectionTitle(label: Int) {
    val context = context
    fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        minimumHeight = dp(36)
        clipChildren = false
    }
    row.addView(AppCompatTextView(context).apply {
        setText(label)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(context.getColor(R.color.oneui_text_secondary))
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (Build.VERSION.SDK_INT >= 28) typeface = Typeface.create(typeface, 600, false)
        ViewCompat.setAccessibilityHeading(this, true)
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        gravity = Gravity.CENTER_VERTICAL
    })
    val rule = LinearLayout(context).apply { clipChildren = false }
    rule.addView(ImageView(context).apply {
        setImageResource(R.drawable.filter_section_divider)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
        marginStart = dp(16)
        // Dialog content is padded 24dp. Samsung ends this rule 10dp from the dialog edge.
        marginEnd = dp(10) - dp(24)
    })
    row.addView(rule, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
}
