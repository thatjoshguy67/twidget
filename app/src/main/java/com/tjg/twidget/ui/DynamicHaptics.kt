package com.tjg.twidget.ui

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** Ignore stationary samples and small pointer jitter while a dashboard card is held. */
internal class DragHapticMotion(private val minimumTravel: Float) {
    private var anchorX = Float.NaN
    private var anchorY = Float.NaN

    fun reset() {
        anchorX = Float.NaN
        anchorY = Float.NaN
    }

    fun moved(x: Float, y: Float): Boolean {
        val hasAnchor = !anchorX.isNaN()
        val dx = x - anchorX
        val dy = y - anchorY
        if (hasAnchor && dx * dx + dy * dy < minimumTravel * minimumTravel) return false
        anchorX = x
        anchorY = y
        return hasAnchor
    }
}

/** Haptic output for a slider, independent of its value mapping and visual snapping. */
internal class SliderHapticState(
    private val continuous: Boolean,
    private val bookendFraction: Float = 0.05f,
    private val tick: () -> Unit,
    private val texture: (Float) -> Unit,
) {
    private var previous = 0f
    private var lastPulse = 0f

    fun reset(progress: Float) {
        previous = progress
        lastPulse = progress
    }

    fun update(progress: Float) {
        if (progress == previous) return
        val upperBookend = 1f - bookendFraction
        val enteredBookend = (progress <= bookendFraction && previous > bookendFraction) ||
            (progress >= upperBookend && previous < upperBookend)
        previous = progress
        val travel = abs(progress - lastPulse)
        when {
            !continuous || enteredBookend -> {
                lastPulse = progress
                tick()
            }
            travel >= MIN_PULSE_TRAVEL -> {
                lastPulse = progress
                val speedContribution = (travel / FULL_SPEED_TRAVEL).coerceAtMost(1f) * 0.15f
                texture(compensatedScale(progress * 0.20f + speedContribution).coerceAtLeast(0.05f))
            }
        }
    }

    private companion object {
        const val MIN_PULSE_TRAVEL = 0.015f
        const val FULL_SPEED_TRAVEL = 0.10f
    }
}

/** Maps a damped spring's displacement and velocity to the strength of a drag pulse. */
internal fun springHapticScale(distanceDp: Float, velocityDpPerSecond: Float): Float {
    val metersPerDp = 0.0254f / 160f
    val stiffness = 900f
    val damping = 2f * 0.95f * sqrt(stiffness)
    val distance = abs(distanceDp)
    val speed = abs(velocityDpPerSecond).coerceAtMost(2_000f)
    val force = (stiffness * distance + damping * speed) * metersPerDp
    return compensatedScale((force * 0.05f).pow(1.5f))
}

private fun compensatedScale(scale: Float): Float =
    scale.pow(1f / 0.89f).coerceIn(0f, 1f)
