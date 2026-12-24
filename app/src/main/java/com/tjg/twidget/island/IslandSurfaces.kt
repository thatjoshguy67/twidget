package com.tjg.twidget.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.display.DisplayManager
import android.view.SurfaceControlViewHost
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import com.sameerasw.island.sdk.*
import kotlin.math.roundToInt

/** A card slot is owned by one approved host. Island handles clicks and clipping. */
@RequiresApi(30)
internal class IslandSurfaces(private val context: Context) {
    private data class Slot(
        val surface: SurfaceControlViewHost,
        val root: FrameLayout,
        val sender: IslandHostHandle,
        var width: Int,
        var height: Int,
    )
    private val slots = mutableMapOf<Pair<String, String>, Slot>()

    @Suppress("DEPRECATION")
    fun attach(pkg: String, key: String, request: SurfaceRequest, sender: IslandHostHandle): SurfaceControlViewHost.SurfacePackage? {
        if (!validSize(request.widthPx, request.heightPx)) return null
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(request.displayId) ?: return null
        val displayContext = context.createDisplayContext(display)
        release(pkg, key)
        val root = FrameLayout(displayContext)
        val surface = SurfaceControlViewHost(displayContext, display, request.hostToken)
        slots[pkg to key] = Slot(surface, root, sender, request.widthPx, request.heightPx)
        surface.setView(root, request.widthPx, request.heightPx)
        return surface.surfacePackage
    }

    fun resize(pkg: String, key: String, width: Int, height: Int) {
        val slot = slots[pkg to key] ?: return
        if (!validSize(width, height)) return
        slot.width = width
        slot.height = height
        slot.surface.relayout(width, height)
    }

    fun render(state: IslandState?, payload: IslandPayload?, info: HostInfo?, only: Pair<String, String>? = null) {
        (only?.let { listOf(it) } ?: slots.keys.toList()).forEach { (pkg, key) ->
            val slot = slots[pkg to key] ?: return@forEach
            val card = payload?.surfaceCard(key)
            if (state == null || card == null || !HostGrantStore(context).isAuthorized(pkg)) {
                slot.sender.snapshot(key, Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
                release(pkg, key)
                return@forEach
            }
            runCatching {
                val width = slot.width
                val height = slot.height
                val shape = IslandSurfaceKey.cardShape(key)
                val page = IslandSurfaceKey.isBrief(key)
                // Keep the dashboard's two-column week visible even on narrow displays.
                val density = slot.root.resources.displayMetrics.density
                val scale = if (page) minOf(1f, width / (360f * density),
                    height / (requireNotNull(card.pageHeightDp) * density))
                else cardScale(slot.root.context, card.key, shape, height)
                val w = (width / scale).roundToInt()
                val h = (height / scale).roundToInt()
                val radius = if (page) (info?.cornerPx?.toFloat() ?: 16f * density) / scale else null
                val view = islandCardView(slot.root.context, state, card, shape, w, h, info?.darkTheme != false, radius)
                fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
                view.measure(exact(w), exact(h))
                view.layout(0, 0, w, h)
                val ratio = minOf(1f, 440f / maxOf(width, height))
                val bitmap = Bitmap.createBitmap((width * ratio).roundToInt(), (height * ratio).roundToInt(),
                    Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap).apply { scale(bitmap.width.toFloat() / w, bitmap.height.toFloat() / h) })
                slot.root.removeAllViews()
                if (info?.powerSave == true) {
                    slot.root.addView(ImageView(slot.root.context).apply {
                        scaleType = ImageView.ScaleType.FIT_XY
                        setImageBitmap(bitmap)
                    }, width, height)
                } else {
                    view.pivotX = 0f
                    view.pivotY = 0f
                    view.scaleX = scale
                    view.scaleY = scale
                    slot.root.addView(view, w, h)
                }
                slot.sender.snapshot(key, bitmap)
            }.onFailure {
                android.util.Log.w("TwidgetIsland", "Card layout failed", it)
                release(pkg, key)
            }
        }
    }

    private fun validSize(w: Int, h: Int) = w in 32..4096 && h in 32..4096 && w.toLong() * h <= 4_000_000
    fun release(pkg: String, key: String) { slots.remove(pkg to key)?.surface?.release() }
    fun clear() {
        slots.values.forEach { it.surface.release() }
        slots.clear()
    }
}
