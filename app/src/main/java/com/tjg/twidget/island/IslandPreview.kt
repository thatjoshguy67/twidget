package com.tjg.twidget.island

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.IslandCardShape
import com.sameerasw.island.sdk.IslandPayload
import com.tjg.twidget.R
import com.tjg.twidget.ui.TwidgetFonts
import kotlin.math.roundToInt

/** A local rendering of just Twidget's slots. The host may reorder or resize them. */
internal class IslandPreview(context: Context) : LinearLayout(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val tray = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = surface(if (dark) 0xff07080a.toInt() else 0xffe8ebf2.toInt(), 30)
    }
    private var data: Pair<IslandState?, IslandPayload>? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(tray, LayoutParams(-1, -2))
        tray.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) post { drawCards() }
        }
    }

    fun bind(state: IslandState?, payload: IslandPayload) {
        val next = state to payload
        if (next == data) return
        data = next
        if (tray.width > 0) drawCards()
    }

    private fun drawCards() {
        val (state, payload) = data ?: return
        val width = minOf(tray.width - dp(24), dp(360))
        if (width <= 0) return
        tray.removeAllViews()
        fun row(view: View, w: Int = width, h: Int = -2) {
            tray.addView(view, LayoutParams(w, h).apply { if (tray.childCount > 0) topMargin = dp(8) })
        }
        if (state == null || payload.briefCards.isEmpty()) {
            row(TextView(context).apply {
                setText(R.string.island_empty)
                gravity = Gravity.CENTER
                setTextColor(context.getColor(R.color.oneui_text_secondary))
                textSize = 14f
                setPadding(dp(10), dp(14), dp(10), dp(14))
            })
            return
        }
        val pill = payload.items.firstOrNull { it.key == "followers" && it.compactVisible }
        if (pill != null) row(TextView(context).apply {
            text = pill.compact.last().text
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = TwidgetFonts.forApp(context, 600)
            setPadding(dp(14), 0, dp(14), 0)
            background = surface(Color.BLACK, 20)
            val icon = context.getDrawable(R.drawable.ic_settings_accounts)?.mutate()
            icon?.setBounds(0, 0, dp(18), dp(18))
            icon?.setTint(0xff91b5ff.toInt())
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesRelative(icon, null, null, null)
        }, -2, dp(34))

        fun cardView(card: BriefCardPayload, shape: String, w: Int, h: Int): View {
            val scale = cardScale(context, card.key, shape, h)
            val designWidth = (w / scale).roundToInt()
            val designHeight = (h / scale).roundToInt()
            val cardView = islandCardView(context, state, card, shape, designWidth, designHeight, dark)
            return FrameLayout(context).apply {
                contentDescription = listOfNotNull(card.title, card.subtitle).joinToString(". ")
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                cardView.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                cardView.pivotX = 0f
                cardView.pivotY = 0f
                cardView.scaleX = scale
                cardView.scaleY = scale
                addView(cardView, FrameLayout.LayoutParams(designWidth, designHeight, Gravity.LEFT))
            }
        }
        val squares = payload.briefCards.filter { it.shape == IslandCardShape.SQUARE }
        if (squares.size == 2) {
            val side = (width - dp(8)) / 2
            row(LinearLayout(context).apply {
                squares.forEachIndexed { index, card ->
                    addView(cardView(card, card.shape, side, side), LayoutParams(side, side).apply {
                        if (index > 0) marginStart = dp(8)
                    })
                }
            })
        }
        payload.briefCards.filter { squares.size != 2 || it !in squares }.forEach {
            row(cardView(it, IslandCardShape.WIDE, width, dp(64)), width, dp(64))
        }
    }
}

internal fun cardScale(context: Context, key: String, shape: String, height: Int): Float =
    if (shape == IslandCardShape.WIDE && key != "followers")
        (height / (84f * context.resources.displayMetrics.density)).coerceIn(.4f, 1f) else 1f
