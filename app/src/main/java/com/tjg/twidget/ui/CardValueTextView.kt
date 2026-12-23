package com.tjg.twidget.ui

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.widget.TextViewCompat
import com.tjg.twidget.R

/** Keeps the numeral height while narrowing the selected variable font to the card's available width. */
class CardValueTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle,
) : AppCompatTextView(context, attrs, defStyleAttr) {
    private var preferredSizeSp = 60f
    private var preferredWidth = 124
    private var minimumWidthAxis = 25
    private var designScale = 1f
    private val probe = android.graphics.Paint()
    private var fittedWidth: Int = preferredWidth
    private var lastFitWidth = -1
    private var lastFitHeight = -1
    private var lastFitText: String? = null
    private var lastFitSizeSp = Float.NaN
    private var lastFitPrefWidth = -1
    private var lastFitMinWidth = -1
    private var lastFitScale = Float.NaN
    private var lastFitFont: AppAppearance.Font? = null
    private var lastAppliedTextSize = Float.NaN

    init {
        TextViewCompat.setAutoSizeTextTypeWithDefaults(this, TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE)
        maxLines = 1
        includeFontPadding = false
    }

    fun configure(sizeSp: Float, width: Int, minimumWidth: Int = 25) {
        if (preferredSizeSp == sizeSp && preferredWidth == width && minimumWidthAxis == minimumWidth) return
        preferredSizeSp = sizeSp
        preferredWidth = width
        minimumWidthAxis = minimumWidth.coerceIn(25, width)
        requestLayout()
    }

    internal fun applyDesignScale(scale: Float) { designScale = scale }

    private fun flexStyle(font: AppAppearance.Font): TwidgetFonts.FlexStyle? {
        if (font != AppAppearance.Font.ONE_UI_SANS_FLEX) return null
        if (id == R.id.followers_value) return TwidgetFonts.FlexStyle.STAT
        return getTag(R.id.app_font_role) as? TwidgetFonts.FlexStyle
    }

    /** Intrinsic width at the preferred axes, including the fitting inset used below. */
    internal fun preferredContentWidth(): Int {
        val preferred = android.graphics.Paint(paint).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, preferredSizeSp * designScale, resources.displayMetrics)
            val font = AppAppearance.font(context)
            typeface = flexStyle(font)?.face(context) ?: TwidgetFonts.cardValueTypeface(context, preferredWidth, font)
        }
        return kotlin.math.ceil(preferred.measureText(text.toString()) / 0.95f).toInt() + compoundPaddingLeft + compoundPaddingRight
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        // TextView can otherwise just invalidate when its fixed bounds do not change.
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (fit(measuredWidth - compoundPaddingLeft - compoundPaddingRight,
                measuredHeight - compoundPaddingTop - compoundPaddingBottom)) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun fit(availableWidth: Int, availableHeight: Int): Boolean {
        if (availableWidth <= 0 || availableHeight <= 0) return false
        val value = text.toString()
        val font = AppAppearance.font(context)
        if (lastFitWidth == availableWidth && lastFitHeight == availableHeight &&
            lastFitText == value && lastFitSizeSp == preferredSizeSp &&
            lastFitPrefWidth == preferredWidth && lastFitMinWidth == minimumWidthAxis &&
            lastFitScale == designScale && lastFitFont == font) {
            return false
        }
        textScaleX = 1f
        // Probe candidate axes off-view so each measurement only installs the final face and size.
        probe.set(paint)
        probe.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, preferredSizeSp * designScale, resources.displayMetrics)
        // Preserve the normal width unless the value crowds the card's edges.
        val widthLimit = availableWidth * 0.95f
        // Width axes are discrete to share cached typefaces and avoid per-frame font allocations.
        val style = flexStyle(font)
        fun face(width: Int) = style?.face(context, width) ?: TwidgetFonts.cardValueTypeface(context, width, font)
        var low = if (font == AppAppearance.Font.ONE_UI_SANS_FLEX)
            minimumWidthAxis.coerceAtLeast(TwidgetFonts.oneUiFlexWidths.first) else minimumWidthAxis
        val high = style?.width ?: preferredWidth
        // Fast path: most values fit at the preferred width without probing intermediate axes.
        probe.typeface = face(high)
        val best = if (probe.measureText(value) <= widthLimit) {
            high
        } else {
            var currentLow = low
            var currentHigh = (high - 1).coerceAtLeast(low)
            var currentBest = low
            while (currentLow <= currentHigh) {
                val middle = (currentLow + currentHigh) / 2
                probe.typeface = face(middle)
                if (probe.measureText(value) <= widthLimit) {
                    currentBest = middle
                    currentLow = middle + 1
                } else currentHigh = middle - 1
            }
            probe.typeface = face(currentBest)
            currentBest
        }
        fittedWidth = best
        val faceChanged = typeface !== probe.typeface
        if (faceChanged) typeface = probe.typeface
        // Extreme values and large accessibility text may exhaust the width axis.
        // Only then reduce height; retain the complete value even for unusually long numbers.
        val bounds = probe.fontMetrics
        val height = bounds.descent - bounds.ascent
        val width = probe.measureText(value)
        val scale = minOf(1f, widthLimit / width.coerceAtLeast(1f),
            availableHeight / height.coerceAtLeast(1f))
        val targetSize = probe.textSize * scale
        val sizeChanged = kotlin.math.abs(targetSize - lastAppliedTextSize) > 0.1f || kotlin.math.abs(textSize - targetSize) > 0.1f
        if (sizeChanged) {
            lastAppliedTextSize = targetSize
            setTextSize(TypedValue.COMPLEX_UNIT_PX, targetSize)
        }
        lastFitWidth = availableWidth
        lastFitHeight = availableHeight
        lastFitText = value
        lastFitSizeSp = preferredSizeSp
        lastFitPrefWidth = preferredWidth
        lastFitMinWidth = minimumWidthAxis
        lastFitScale = designScale
        lastFitFont = font
        return faceChanged || sizeChanged
    }
}
