package com.tjg.twidget.settings

import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ViewHolder
import androidx.recyclerview.widget.SeslSwipeListAnimator
import com.tjg.twidget.R
import kotlin.math.abs

internal data class SwipeAccount(val username: String, val isDefault: Boolean)

internal fun attachAccountSwipes(list: RecyclerView, perform: (String, AccountPopupAction) -> Unit) {
    val context = list.context
    fun icon(id: Int) = requireNotNull(context.getDrawable(id)).mutate().apply {
        setTint(Color.WHITE)
        setBounds(0, 0, intrinsicWidth, intrinsicHeight)
    }
    val swipe = SeslSwipeListAnimator.SwipeConfiguration().apply {
        drawableLeftToRight = icon(R.drawable.ic_settings_star)
        colorLeftToRight = 0xFFFFB800.toInt()
        textLeftToRight = ""
        drawableRightToLeft = icon(R.drawable.ic_settings_delete)
        colorRightToLeft = 0xFFE53935.toInt()
        textRightToLeft = ""
    }
    val animator = SeslSwipeListAnimator(list, context).apply {
        setSwipeConfiguration(swipe)
    }
    fun ViewHolder.account() = itemView.findViewById<View>(R.id.swipe_account)
        ?.getTag(R.id.swipe_account) as? SwipeAccount

    ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, 0) {
        override fun getSwipeDirs(recyclerView: RecyclerView, viewHolder: ViewHolder): Int {
            val account = viewHolder.account() ?: return 0
            return if (account.isDefault) ItemTouchHelper.LEFT else ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        }

        override fun onMove(recyclerView: RecyclerView, viewHolder: ViewHolder, target: ViewHolder) = false

        override fun onChildDraw(c: Canvas, recyclerView: RecyclerView, viewHolder: ViewHolder,
            dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean) {
            val row = viewHolder.itemView
            val width = abs(dX).coerceAtMost(row.width.toFloat())
            val start = if (dX > 0) row.left.toFloat() else row.right - width
            val icon = if (dX > 0) swipe.drawableLeftToRight else swipe.drawableRightToLeft
            swipe.drawablePadding = ((width - requireNotNull(icon).bounds.width()) / 2).toInt()
            // SESL normally fades the entire row over a full-width action background.
            val checkpoint = c.save()
            try {
                c.clipRect(start, row.top.toFloat(), start + width, row.bottom.toFloat())
                animator.doMoveAction(c, row, dX, isCurrentlyActive)
            } finally {
                c.restoreToCount(checkpoint)
            }
            row.alpha = 1f
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            animator.clearSwipeAnimation(viewHolder.itemView)
        }

        override fun onSwiped(viewHolder: ViewHolder, direction: Int) {
            animator.onSwiped(viewHolder.itemView)
            val position = viewHolder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) return
            // Rebind even if the confirmation is cancelled or removal is blocked.
            list.adapter?.notifyItemChanged(position)
            val account = viewHolder.account() ?: return
            perform(account.username, if (direction == ItemTouchHelper.LEFT) AccountPopupAction.DELETE
                else AccountPopupAction.SET_DEFAULT)
        }
    }).attachToRecyclerView(list)
}
