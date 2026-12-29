package com.tjg.twidget.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.tjg.twidget.R
import com.tjg.twidget.core.resourceCacheVersion
import com.tjg.twidget.data.TwidgetStore
import dev.oneuiproject.oneui.utils.getBoldFont
import dev.oneuiproject.oneui.utils.getLightFont
import dev.oneuiproject.oneui.utils.getRegularFont
import dev.oneuiproject.oneui.utils.getSemiBoldFont

/** Shared font families, with an independent selection for the app interface. */
object TwidgetFonts {
    /** Samsung exposes this framework field only on its One UI builds. */
    val hasSystemOneUiSans: Boolean by lazy {
        runCatching {
            Build.VERSION::class.java.getField("SEM_PLATFORM_INT").getInt(null) > 0
        }.getOrDefault(false)
    }

    private var baseTypeface: Typeface? = null
    private val weightedTypefaces = mutableMapOf<Pair<Int, Boolean>, Typeface>()
    private val flexFaces = mutableMapOf<Int, Typeface>()
    private data class FlexAxes(
        val resource: Int, val weight: Int, val italic: Boolean, val width: Int, val roundness: Int,
        val opticalSize: Int,
    ) {
        val variations: String get() = if (resource == R.font.one_ui_sans_flex) {
            "'wght' $weight, 'wdth' $width, 'ital' ${if (italic) 1 else 0}, 'opsz' $opticalSize"
        } else {
            "'wght' $weight, 'wdth' $width, 'ROND' $roundness, 'slnt' ${if (italic) -10 else 0}"
        }
    }

    internal val oneUiFlexWidths = 60..151

    private fun flexAxes(family: String, weight: Int, italic: Boolean, width: Int, roundness: Int,
        opticalSize: Int = 18): FlexAxes {
        val oneUi = family == TwidgetStore.FONT_ONE_UI_SANS_FLEX
        return FlexAxes(if (oneUi) R.font.one_ui_sans_flex else R.font.google_sans_flex,
            weight.coerceIn(if (oneUi) 100..900 else 1..1000), italic,
            // Width is already a percentage. Keep it until the selected font reaches its limit.
            width.coerceIn(if (oneUi) oneUiFlexWidths else 25..151),
            if (oneUi) 0 else roundness, opticalSize)
    }

    internal fun isFlexFamily(family: String) =
        family == TwidgetStore.FONT_GOOGLE_SANS_FLEX || family == TwidgetStore.FONT_ONE_UI_SANS_FLEX

    private val fontBuffers = mutableMapOf<Int, java.nio.ByteBuffer>()
    private val flexTypefaces = mutableMapOf<FlexAxes, Typeface>()
    private val oneUiAxes = java.util.IdentityHashMap<Typeface, FlexAxes>()

    internal fun prewarmFontBuffer(context: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        val resId = R.font.one_ui_sans_flex
        val alreadyLoaded = synchronized(fontBuffers) { fontBuffers.containsKey(resId) }
        if (alreadyLoaded) return
        val loaded = runCatching {
            android.graphics.fonts.Font.Builder(context.resources, resId).build().buffer
        }.getOrNull() ?: return
        synchronized(fontBuffers) { fontBuffers.putIfAbsent(resId, loaded) }
    }

    @android.annotation.SuppressLint("ResourceType") // Raw font stream on API 26–28.
    @Synchronized
    private fun flexTypeface(context: Context, family: String, weight: Int, italic: Boolean, width: Int = 100,
        roundness: Int = if (weight >= 700) 100 else 0, opticalSize: Int = 18): Typeface {
        val axes = flexAxes(family, weight, italic, width, roundness, opticalSize)
        return flexTypefaces.getOrPut(axes) {
            val variations = axes.variations
            val result = if (Build.VERSION.SDK_INT >= 29) {
                // Set outlines AND font metadata together, so Android neither loses
                // the weight on rebinding nor adds synthetic bold to variable bold.
                val slant = if (italic) android.graphics.fonts.FontStyle.FONT_SLANT_ITALIC
                    else android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT
                // Share one decompressed font across all the widths tried during card fitting.
                val buffer = synchronized(fontBuffers) {
                    fontBuffers.getOrPut(axes.resource) {
                        android.graphics.fonts.Font.Builder(context.resources, axes.resource).build().buffer
                    }
                }
                val face = android.graphics.fonts.Font.Builder(buffer.duplicate())
                    .setFontVariationSettings(variations).setWeight(axes.weight).setSlant(slant).build()
                Typeface.CustomFallbackBuilder(android.graphics.fonts.FontFamily.Builder(face).build())
                    .setStyle(android.graphics.fonts.FontStyle(axes.weight, slant))
                    .setSystemFallback("sans-serif").build()
            } else {
                // Android 8–9 lack the public resource Font builder. Use a cached
                // copy of the bundled face with the same explicit axes and metadata.
                val file = java.io.File(context.cacheDir, "twidget-$family-${context.resourceCacheVersion()}.ttf")
                if (!file.exists()) context.resources.openRawResource(axes.resource).use { source ->
                    file.outputStream().use { source.copyTo(it) }
                }
                Typeface.Builder(file).setFontVariationSettings(variations)
                    .setWeight(axes.weight).setItalic(italic).build()
            }
            if (axes.resource == R.font.one_ui_sans_flex) oneUiAxes[result] = axes
            result
        }
    }

    internal fun cardValueTypeface(context: Context, width: Int, font: AppAppearance.Font = AppAppearance.font(context)): Typeface =
        flexTypeface(context, font.displayFamily, 400, false, width, 100)

    internal fun editorialTypeface(context: Context, weight: Int, width: Int, italic: Boolean = false,
        roundness: Int = 0): Typeface = flexTypeface(context, AppAppearance.font(context).displayFamily, weight, italic, width, roundness)

    enum class Role { NATURAL_WIDTH, BOLD, DASHBOARD_HEADING, LABEL, SUMMARY, DASHBOARD_VALUE, INTERACTION_VALUE, DASHBOARD_EDITORIAL, STREAK_VALUE, CHART_VALUE, CHART_DELTA, CODE }
    // Keep display axes attached through window refreshes. Other fonts use the view's original style.
    internal enum class FlexStyle(val weight: Int, val width: Int, val opticalSize: Int) {
        HEADLINE(700, 110, 60),
        HEADING(700, 110, 36),
        FIGURE(650, 116, 32),
        STAT(550, 110, 36),
        COMPACT_FIGURE(650, 90, 32),
        COMPACT_SUPPORTING(400, 80, 18),
        PRIMARY_ACTION(700, 110, 24),
        BUTTON(700, 100, 18),
        SUPPORTING(400, 100, 18);

        fun face(context: Context, fittedWidth: Int = width, italic: Boolean = false) =
            flexTypeface(context, TwidgetStore.FONT_ONE_UI_SANS_FLEX, weight, italic, fittedWidth,
                opticalSize = opticalSize)

        fun applyTo(view: TextView) {
            if (AppAppearance.font(view.context) != AppAppearance.Font.ONE_UI_SANS_FLEX) return
            view.setTag(R.id.app_font_role, this)
            if (view is CardValueTextView) view.requestLayout() else TwidgetFonts.applyTo(view)
        }
    }

    private var codeTypeface: Typeface? = null

    fun setRole(view: TextView, role: Role) {
        view.setTag(R.id.app_font_role, role)
        applyTo(view)
    }

    fun dashboardHeading(view: TextView) {
        setRole(view, Role.DASHBOARD_HEADING)
        view.paint.isFakeBoldText = false
    }

    /** Search the actual outlines, since wdth is not a linear text scale. */
    private inline fun fittingWidth(preferred: Int, minimum: Int = oneUiFlexWidths.first, fits: (Int) -> Boolean): Int {
        if (fits(preferred)) return preferred
        var low = minimum
        var high = preferred - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (fits(mid)) low = mid else high = mid - 1
        }
        return low
    }

    internal fun fitStatHeading(view: TextView, available: Int) {
        view.setTag(R.id.app_font_role, Role.DASHBOARD_HEADING)
        fitToWidth(view, available)
    }

    // Card layouts know their line budget before the first draw.
    internal fun fitToWidth(view: TextView, available: Int) =
        applyTo(view, AppAppearance.font(view.context), available)

    private data class FitKey(
        val text: CharSequence, val width: Int, val lines: Int, val spacing: Float, val parentWidth: Int?,
    )

    private fun fitText(view: TextView, baseline: TextBaseline, available: Int?) {
        if (baseline.binding?.role == Role.NATURAL_WIDTH) return
        if (view is android.widget.EditText || view.ellipsize == TextUtils.TruncateAt.MARQUEE) return
        val natural = baseline.naturalFace ?: return
        val layout = view.layout
        val width = (available ?: view.width) - view.compoundPaddingLeft - view.compoundPaddingRight
        if (width <= 0) return
        if (available != null) {
            baseline.measuredByParent = true
        } else {
            // A measuring parent has a more accurate constraint than a wrap-content child's width.
            if (baseline.measuredByParent || layout == null || layout.lineCount == 0 || view.isLayoutRequested) return
            // Only a measuring parent may opt multiline copy into fitting. Excerpts
            // should wrap and ellipsize naturally, even after recycling a one-line row.
            if (view.maxLines != 1) {
                if (baseline.fit != null) {
                    view.typeface = natural
                    view.paint.typeface = natural
                    baseline.appliedFace = natural
                    baseline.fit = null
                }
                return
            }
            if (baseline.fit == null && layout.lineCount == 1 &&
                layout.getLineEnd(0) == layout.text.length && layout.getLineWidth(0) <= width &&
                layout.getEllipsisCount(0) == 0) return
        }
        val text = view.transformationMethod?.getTransformation(view.text, view) ?: view.text
        val lines = view.maxLines.takeIf { it in 1 until Int.MAX_VALUE } ?: layout?.lineCount ?: return
        val wrapContent = available == null && view.layoutParams?.width == ViewGroup.LayoutParams.WRAP_CONTENT
        val parentWidth = if (wrapContent) (view.parent as? View)?.width else null
        val key = FitKey(text, width, lines, view.letterSpacing, parentWidth)
        val previous = baseline.fit
        if (previous == key) return
        // A wrap-content view's current width reflects the fitted glyphs. Remeasure the
        // original face when recycled or resized so the old text cannot constrain the new.
        if (wrapContent && previous != null) {
            if (previous.text != text || previous.parentWidth != parentWidth) {
                view.typeface = natural
                view.paint.typeface = natural
                baseline.appliedFace = natural
                baseline.fit = null
                return
            }
            // Shrinking to the fitted glyphs is the result of the previous pass, not a
            // tighter constraint. Fitting that width again would narrow on every layout.
            if (previous.lines == lines && previous.spacing == view.letterSpacing &&
                width <= previous.width && layout != null && layout.lineCount <= lines &&
                (0 until layout.lineCount).none { layout.getEllipsisCount(it) > 0 }) return
        }
        val axes = synchronized(this) { oneUiAxes[natural] } ?: return
        fun face(w: Int) = flexTypeface(view.context, TwidgetStore.FONT_ONE_UI_SANS_FLEX,
            axes.weight, axes.italic, w, opticalSize = axes.opticalSize)
        val probe = TextPaint().apply { set(view.paint) }
        val fitted = fittingWidth(axes.width) { w ->
            probe.typeface = face(w)
            if (lines == 1) {
                Layout.getDesiredWidth(text, probe) <= width - 1
            } else {
                val candidate = StaticLayout.Builder.obtain(text, 0, text.length, probe, width)
                    .setBreakStrategy(view.breakStrategy)
                    .setHyphenationFrequency(view.hyphenationFrequency)
                    .setMaxLines(lines + 1)
                    .build()
                candidate.lineCount <= lines
            }
        }
        val desired = face(fitted)
        if (view.typeface !== desired) {
            view.typeface = desired
            view.paint.typeface = desired
            baseline.appliedFace = desired
        }
        baseline.fit = key.takeIf { available != null || fitted != axes.width }
    }

    private data class TextBaseline(
        val weight: Int, val italic: Boolean, val size: Float,
        var appliedFace: Typeface? = null, var appliedSize: Float = size,
        var binding: FontBinding? = null,
        var naturalFace: Typeface? = null, var fit: FitKey? = null, var measuredByParent: Boolean = false,
    )

    private data class FontBinding(val font: AppAppearance.Font, val role: Any?, val tag: Any?, val id: Int, val toolbar: Boolean)

    fun forApp(context: Context, weight: Int = 400, italic: Boolean = false): Typeface =
        forApp(context, AppAppearance.font(context), weight, italic)

    internal fun screenTitle(context: Context, font: AppAppearance.Font = AppAppearance.font(context), italic: Boolean = false): Typeface =
        if (font == AppAppearance.Font.ONE_UI_SANS_FLEX) flexTypeface(context, font.value, 700, italic, width = 110, opticalSize = 48)
        else forApp(context, font, 700, italic)

    private fun forApp(context: Context, font: AppAppearance.Font, weight: Int, italic: Boolean): Typeface =
        when (font) {
            AppAppearance.Font.DEFAULT -> oneUiSans(context, weight, italic)
            AppAppearance.Font.SYSTEM -> system(weight, italic)
            AppAppearance.Font.ONE_UI_SANS_FLEX, AppAppearance.Font.GOOGLE_SANS_FLEX ->
                flexTypeface(context, font.value, weight, italic)
        }

    /** Uses the device's default UI family while retaining the requested text styling. */
    fun system(weight: Int = 400, italic: Boolean = false): Typeface {
        val safeWeight = weight.coerceIn(1, 1_000)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, safeWeight, italic)
        } else {
            val style = when {
                safeWeight >= 600 && italic -> Typeface.BOLD_ITALIC
                safeWeight >= 600 -> Typeface.BOLD
                italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            Typeface.create(Typeface.DEFAULT, style)
        }
    }

    @Synchronized
    fun oneUiSans(context: Context, weight: Int = 400, italic: Boolean = false): Typeface {
        val key = weight.coerceIn(1, 1_000) to italic
        return weightedTypefaces.getOrPut(key) {
            if (hasSystemOneUiSans) {
                val seslTypeface = when {
                    key.first >= 700 -> getBoldFont()
                    key.first >= 600 -> getSemiBoldFont()
                    key.first >= 400 -> getRegularFont()
                    else -> getLightFont()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Typeface.create(seslTypeface, key.first, italic)
                } else if (italic) {
                    Typeface.create(seslTypeface, Typeface.ITALIC)
                } else {
                    seslTypeface
                }
            } else {
                val base = baseTypeface ?: (ResourcesCompat.getFont(context, R.font.one_ui_sans)
                    ?: Typeface.DEFAULT).also { baseTypeface = it }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Typeface.create(base, key.first, italic)
                } else {
                    val style = when {
                        key.first >= 700 && italic -> Typeface.BOLD_ITALIC
                        key.first >= 700 -> Typeface.BOLD
                        italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    Typeface.create(base, style)
                }
            }
        }
    }

    /**
     * Returns the untouched variable face for Canvas artwork. Widget renderers apply `wght` once on Paint;
     * creating a weighted Typeface first can make some Android renderers embolden the same axis twice.
     */
    @Synchronized
    fun oneUiSansVariable(context: Context): Typeface =
        baseTypeface ?: (ResourcesCompat.getFont(context, R.font.one_ui_sans)
            ?: Typeface.DEFAULT).also { baseTypeface = it }

    @Synchronized
    private fun variableFace(context: Context, resource: Int): Typeface =
        flexFaces.getOrPut(resource) { ResourcesCompat.getFont(context, resource) ?: Typeface.DEFAULT }

    fun googleSansFlex(context: Context): Typeface = variableFace(context, R.font.google_sans_flex)

    internal fun applyWidgetFont(context: Context, paint: android.graphics.Paint, family: String, weight: Int,
        width: Int = 100, roundness: Int = 0, italic: Boolean = false, opticalSize: Int = 18) {
        when {
            isFlexFamily(family) -> {
                val axes = flexAxes(family, weight, italic, width, roundness, opticalSize)
                val variations = axes.variations
                // Paint skips identical variation settings. Resetting the face first would
                // discard the fitted outlines when the last probe is already the winner.
                if (paint.fontVariationSettings == variations) return
                paint.typeface = variableFace(context, axes.resource)
                paint.setFontVariationSettings(variations)
            }
            family == TwidgetStore.FONT_SYSTEM -> paint.typeface = system(weight)
            else -> {
                paint.typeface = oneUiSansVariable(context)
                paint.setFontVariationSettings("'wght' $weight")
            }
        }
    }

    /** A widget may have room to wrap before it needs a narrower face. */
    internal fun fitWidgetDisplay(context: Context, paint: android.graphics.Paint, family: String,
        text: String, available: Float, weight: Int, style: FlexStyle? = null,
        fits: () -> Boolean = { paint.measureText(text) <= available }) {
        if (family != TwidgetStore.FONT_ONE_UI_SANS_FLEX || text.isBlank()) return
        fun apply(width: Int) =
            applyWidgetFont(context, paint, family, weight, width, opticalSize = style?.opticalSize ?: 18)
        val fitted = fittingWidth(style?.width ?: oneUiFlexWidths.last) { width ->
            apply(width)
            fits()
        }
        apply(fitted)
    }

    /** Watch each window once, including dialog and popup windows inflated by AppCompat. */
    fun observeWindow(root: View) {
        if (root.getTag(R.id.app_font_observer) != null) return
        var scheduled = false
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            if (!scheduled) {
                scheduled = true
                root.postOnAnimation {
                    scheduled = false
                    if (root.isAttachedToWindow && root.getTag(R.id.app_font_observer) != null) {
                        applyTo(root)
                        SeslSurfaceHighlight.applyTo(root)
                    }
                }
            }
        }
        root.setTag(R.id.app_font_observer, listener)
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                view.setTag(R.id.app_font_observer, null)
                view.removeOnAttachStateChangeListener(this)
            }
        })
        applyTo(root)
        SeslSurfaceHighlight.applyTo(root)
    }

    // SESL can show identical title and subtitle strings when the display name is missing.
    @android.annotation.SuppressLint("VisibleForTests")
    private fun isToolbarSubtitle(view: TextView) =
        (view.parent as? androidx.appcompat.widget.Toolbar)?.subtitleTextView === view

    // XML text can be measured before the first global layout, including during the Brief reveal.
    private fun flexStyle(binding: FontBinding): FlexStyle? = when (binding.id) {
        R.id.brief_onboarding_title -> FlexStyle.HEADLINE
        R.id.brief_dashboard_title, R.id.brief_provider_required_title, R.id.brief_refresh_error_title -> FlexStyle.HEADING
        R.id.brief_dashboard_message, R.id.brief_dashboard_status, R.id.brief_onboarding_subtitle,
        R.id.brief_loading_status, R.id.brief_refresh_error_body, R.id.brief_provider_required_body,
        R.id.stat_detail -> FlexStyle.SUPPORTING
        R.id.brief_onboarding_continue -> FlexStyle.BUTTON
        R.id.dashboard_add_card -> FlexStyle.PRIMARY_ACTION
        else -> when (binding.role) {
            Role.DASHBOARD_HEADING -> FlexStyle.HEADING
            Role.CHART_VALUE -> FlexStyle.FIGURE
            is FlexStyle -> binding.role
            else -> null
        }
    }

    fun applyTo(view: View) = applyTo(view, AppAppearance.font(view.context))

    private fun applyTo(view: View, font: AppAppearance.Font, available: Int? = null) {
        // Card values own their width fitting; global font refreshes must not reset their axes.
        if (view is CardValueTextView) return
        if (view is TextView) {
            val current = view.typeface ?: Typeface.DEFAULT
            val stored = view.getTag(R.id.app_font_baseline) as? TextBaseline
            val binding = FontBinding(font, view.getTag(R.id.app_font_role), view.tag, view.id,
                view.parent is androidx.appcompat.widget.Toolbar)
            if (binding.role == Role.DASHBOARD_HEADING || binding.role == Role.BOLD || binding.role is FlexStyle)
                view.paint.isFakeBoldText = false
            // Discovery still sees dynamically added rows, but unchanged text needs no lookup or font work.
            if (stored != null && stored.binding == binding && current === stored.appliedFace && view.textSize == stored.appliedSize) {
                if (font == AppAppearance.Font.ONE_UI_SANS_FLEX) fitText(view, stored, available)
                return
            }
            val name = if (view.id == View.NO_ID) "" else runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("")
            val isExpandedHeader = name == "collapsing_appbar_extended_title"
            val baseline = if (stored != null && current === stored.appliedFace && view.textSize == stored.appliedSize) stored
            else TextBaseline(
                if (isExpandedHeader && !hasSystemOneUiSans) 700
                else if (Build.VERSION.SDK_INT >= 28) current.weight else if (current.isBold) 700 else 400,
                current.isItalic, view.textSize,
            ).also { view.setTag(R.id.app_font_baseline, it) }
            val section = view.tag == "preferencecategory" || view is dev.oneuiproject.oneui.widget.Separator
            val heading = isExpandedHeader || view.parent is androidx.appcompat.widget.Toolbar || name == "alertTitle"
            val label = view.getTag(R.id.app_font_role) == Role.LABEL || view.id == android.R.id.title || name in setOf("cardview_title", "titleView", "icon_title", "title", "opacity_label", "switch_card_title")
            val summary = view.getTag(R.id.app_font_role) == Role.SUMMARY || view.id == android.R.id.summary || name in setOf("cardview_summary", "sub_title")
            val oneUiFlex = font == AppAppearance.Font.ONE_UI_SANS_FLEX
            val regular = oneUiFlex && (label || summary || view.id == android.R.id.message || view.id == android.R.id.text1)
            val weight = if (!font.isFlex) baseline.weight else when {
                section || heading -> 700
                regular -> 400
                label -> 500
                summary -> 400
                else -> baseline.weight
            }
            val style = if (oneUiFlex) flexStyle(binding) else null
            val desired = if (style != null) style.face(view.context, italic = baseline.italic)
                else if (binding.role == Role.DASHBOARD_HEADING || binding.role == Role.BOLD)
                forApp(view.context, font, 700, false)
                else if (view.getTag(R.id.app_font_role) == Role.CODE)
                codeTypeface ?: (ResourcesCompat.getFont(view.context, R.font.google_sans_code)
                    ?: Typeface.MONOSPACE).also { codeTypeface = it }
                else if (view.getTag(R.id.app_font_role) == Role.DASHBOARD_EDITORIAL)
                forApp(view.context, font, 400, false)
                else if (view.getTag(R.id.app_font_role) == Role.CHART_DELTA)
                forApp(view.context, font, 400, baseline.italic)
                else if (view.getTag(R.id.app_font_role) == Role.INTERACTION_VALUE)
                flexTypeface(view.context, font.displayFamily, 700, false, (view.getTag(R.id.dashboard_card_span) as? Int) ?: 140, 0)
                else if (view.getTag(R.id.app_font_role) == Role.CHART_VALUE)
                forApp(view.context, font, 700, false)
                else if (view.getTag(R.id.app_font_role) in setOf(Role.DASHBOARD_VALUE, Role.STREAK_VALUE))
                flexTypeface(view.context, font.displayFamily, 400, false, if (view.getTag(R.id.app_font_role) == Role.STREAK_VALUE) 130 else 124, 100)
                else if (font.isFlex && section)
                flexTypeface(view.context, font.value, 700, baseline.italic, width = if (oneUiFlex) 96 else 60)
                else if (oneUiFlex && heading && view !is android.widget.Button && !isToolbarSubtitle(view))
                screenTitle(view.context, font, baseline.italic)
                else forApp(view.context, font, weight, baseline.italic)
            // Retain the size already resolved by TextView/SESL. Recomputing it
            // from scaledDensity overrides per-view sizes and Android's nonlinear
            // accessibility font scaling when the font family changes.
            if (current !== desired) {
                view.typeface = desired
                // Preserve the configured variable face after TextView resolves its inherited style.
                // In particular, a 500/600 face must not be replaced by a normal/bold cut.
                view.paint.typeface = desired
            }
            if (oneUiFlex || binding.role == Role.CHART_VALUE || binding.role == Role.DASHBOARD_HEADING || binding.role == Role.BOLD)
                view.paint.isFakeBoldText = false
            baseline.appliedFace = view.typeface
            baseline.appliedSize = view.textSize
            baseline.binding = binding
            baseline.naturalFace = desired
            baseline.fit = null
            baseline.measuredByParent = available != null
            if (oneUiFlex && available != null) fitText(view, baseline, available)
        }
        if (view is androidx.recyclerview.widget.RecyclerView) {
            if (view.getTag(R.id.app_font_observer) == null) {
                view.setTag(R.id.app_font_observer, true)
                view.addOnChildAttachStateChangeListener(object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
                    override fun onChildViewAttachedToWindow(child: View) {
                        applyTo(child)
                        SeslSurfaceHighlight.applyAttachedChild(child)
                    }
                    override fun onChildViewDetachedFromWindow(child: View) = Unit
                })
                for (index in 0 until view.childCount) applyTo(view.getChildAt(index), font)
            }
            return
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyTo(view.getChildAt(index), font)
        }
    }
}
