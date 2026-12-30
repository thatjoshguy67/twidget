package com.tjg.twidget.settings

import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ViewHolder
import androidx.recyclerview.widget.SeslSwipeListAnimator
import com.tjg.twidget.R

internal data class SwipeAccount(val username: String, val isDefault: Boolean)

internal fun attachAccountSwipes(list: RecyclerView, perform: (String, AccountPopupAction) -> Unit) {
    val context = list.context
    fun icon(id: Int) = requireNotNull(context.getDrawable(id)).mutate().apply {
        setTint(Color.WHITE)
        setBounds(0, 0, intrinsicWidth, intrinsicHeight)
    }
    val animator = SeslSwipeListAnimator(list, context).apply {
        setSwipeConfiguration(SeslSwipeListAnimator.SwipeConfiguration().apply {
            drawableLeftToRight = icon(R.drawable.ic_settings_star)
            colorLeftToRight = 0xFFFFB800.toInt()
            textLeftToRight = context.getString(R.string.set_as_default)
            drawableRightToLeft = icon(R.drawable.ic_settings_delete)
            colorRightToLeft = 0xFFE53935.toInt()
            textRightToLeft = context.getString(R.string.delete)
        })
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
            animator.doMoveAction(c, viewHolder.itemView, dX, isCurrentlyActive)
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
