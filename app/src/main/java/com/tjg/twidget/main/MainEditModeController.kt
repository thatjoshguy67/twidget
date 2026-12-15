package com.tjg.twidget.main

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import com.tjg.twidget.R
import com.tjg.twidget.analytics.ImportedAnalyticsStore
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.ui.TwidgetHaptics
import com.tjg.twidget.ui.TwidgetSnackbar

/** Profile-scoped transactions. RecyclerView owns all provisional visual movement. */
internal class MainEditModeController(private val activity: MainActivity) {
    var editMode = false
        private set
    var draggedCardId: String? = null
        private set
    var dragPreviewOrder: List<String>? = null
        private set
    private var draggedCardSpan: Int? = null
    private data class LayoutState(val account: String, val order: List<String>, val expanded: Set<String>)
    private val snackbar by lazy { TwidgetSnackbar(activity) }
    private var pendingUndo: Pair<LayoutState, LayoutState>? = null
    private var dragInitialState: LayoutState? = null
    private var resizeInitialState: LayoutState? = null
    private var addCardDialog: MainAddCardDrawer? = null
    private val interacting get() = draggedCardId != null || resizeInitialState != null
    private val addCardButton by lazy { activity.findViewById<View>(R.id.dashboard_add_card) }

    private val editActions by lazy {
        activity.findViewById<View>(R.id.dashboard_edit_actions).apply {
            // The fade grows with the button, its navigation inset and the space above it.
            val surface = activity.getColor(R.color.oneui_bg)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
                surface and 0x00ffffff, androidx.core.graphics.ColorUtils.setAlphaComponent(surface, 184), surface,
            ))
        }
    }
    private val buttonEasing = PathInterpolator(.4f, 0f, .2f, 1f)

    private fun updateAddCardButton(animate: Boolean = true) {
        val show = editMode && draggedCardId == null
        val actions = editActions
        val container = activity.findViewById<View>(R.id.dashboard_add_card_motion)
        (actions.getTag(R.id.dashboard_mode_transition) as? ValueAnimator)?.cancel()
        actions.setTag(R.id.dashboard_mode_transition, null)
        addCardButton.isClickable = show
        val offset = activity.dp(18)
        fun applyProgress(progress: Float) {
            actions.alpha = progress
            container.translationY = (1f - progress) * offset
            container.scaleX = .9f + .1f * progress
            container.scaleY = container.scaleX
            // Keep the overlay measured so a drop never triggers a dashboard relayout.
            if (progress == 0f && !show) actions.visibility = View.INVISIBLE
        }
        // A pickup or release can reverse an unfinished transition.
        val start = if (actions.visibility == View.VISIBLE) actions.alpha else 0f
        val target = if (show) 1f else 0f
        if (show) actions.visibility = View.VISIBLE
        if (!animate || !actions.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || start == target) {
            applyProgress(target)
            return
        }
        val motion = ValueAnimator.ofFloat(start, target).apply {
            duration = if (show) 280L else 200L
            interpolator = buttonEasing
            addUpdateListener {
                applyProgress(it.animatedValue as Float)
                if (it.animatedFraction == 1f) actions.setTag(R.id.dashboard_mode_transition, null)
            }
        }
        actions.setTag(R.id.dashboard_mode_transition, motion)
        motion.start()
    }

    private fun layoutState(): LayoutState {
        val account = activity.selectedAccount
        return LayoutState(account, TwidgetStore.dashboardCards(activity, account),
            DashboardCardType.entries.filter { it.supportsSizeVariants &&
                TwidgetStore.isDashboardCardExpanded(activity, it.id, account) }.map { it.id }.toSet())
    }
    private fun forgetUndo() { pendingUndo = null; snackbar.dismiss() }
    private fun offerUndo(before: LayoutState, message: Int) {
        val after = layoutState()
        if (before == after || before.account != after.account) return
        val change = before to after
        pendingUndo = change
        snackbar.show(activity.getString(message), anchor = addCardButton, actionText = activity.getString(R.string.dashboard_undo)) {
            if (pendingUndo != change || interacting || layoutState() != after) return@show
            activity.dashboardBinder.dispose()
            TwidgetStore.saveDashboardCards(activity, before.order, before.account)
            DashboardCardType.entries.filter { it.supportsSizeVariants }.forEach {
                TwidgetStore.setDashboardCardExpanded(activity, it.id, it.id in before.expanded, before.account)
            }
            forgetUndo()
            activity.render(refreshRemote = false)
            TwidgetHaptics.confirm(activity.findViewById(R.id.dashboard_content))
        }
    }
    internal fun moveCard(card: DashboardCardType, offset: Int): Boolean {
        val order = activity.dashboardBinder.cardIds()
        val from = order.indexOf(card.id)
        val target = from + offset
        if (from < 0 || target !in order.indices) return false
        return moveCardTo(card, order[target], after = offset > 0)
    }
    private fun moveCardTo(card: DashboardCardType, target: String, after: Boolean): Boolean {
        if (!editMode || interacting) return false
        val before = layoutState()
        val order = reorderDashboardCards(before.order, card.id, target, after)
        if (order == before.order) return false
        forgetUndo()
        TwidgetStore.saveDashboardCards(activity, order, before.account)
        activity.render(refreshRemote = false)
        activity.dashboardBinder.scrollToCard(card.id)
        activity.findViewById<View>(R.id.dashboard_content).post {
            activity.findViewById<android.view.ViewGroup>(R.id.dashboard_content).findViewWithTag<View>(card.id)?.requestFocus()
        }
        TwidgetHaptics.selection(activity.findViewById(R.id.dashboard_content))
        offerUndo(before, R.string.dashboard_card_moved)
        return true
    }
    internal fun showMoveCardDialog(card: DashboardCardType): Boolean {
        if (!editMode || interacting) return false
        val account = activity.selectedAccount
        val peers = activity.dashboardBinder.cardIds().filter { it != card.id }.mapNotNull(DashboardCardType::fromId)
        if (peers.isEmpty()) return false
        val labels = peers.map { activity.getString(R.string.dashboard_before_card, activity.getString(it.labelRes)) } +
            activity.getString(R.string.dashboard_after_card, activity.getString(peers.last().labelRes))
        AlertDialog.Builder(activity).setTitle(R.string.dashboard_move_to).setItems(labels.toTypedArray()) { _, index ->
            if (activity.selectedAccount == account) {
                val target = peers.getOrNull(index) ?: peers.last()
                moveCardTo(card, target.id, after = index == peers.size)
            }
        }.setNegativeButton(R.string.cancel, null).show()
        return true
    }
    fun onDashboardBinding(account: String): Boolean {
        if (pendingUndo?.second?.account?.let { it != account } == true) forgetUndo()
        val original = dragInitialState ?: resizeInitialState ?: return true
        if (original.account == account && layoutState() == original) return false
        cancelInteractions()
        return true
    }
    fun beginDashboardDrag(card: DashboardCardType, source: View?, span: Int = card.span(activity, activity.selectedAccount)) {
        forgetUndo()
        dragInitialState = layoutState()
        draggedCardId = card.id
        updateAddCardButton()
        draggedCardSpan = span
        dragPreviewOrder = dragInitialState!!.order.let { if (card.id in it) it else it + card.id }
    }
    fun previewMoveDashboardCard(draggedId: String, targetId: String, after: Boolean): Boolean {
        if (draggedCardId != draggedId) return false
        val order = dragPreviewOrder ?: return false
        val next = reorderDashboardCards(order, draggedId, targetId, after)
        if (next == order) return false
        dragPreviewOrder = next
        activity.dashboardBinder.applyCardOrder(next)
        return true
    }
    fun finishDashboardDrag(commit: Boolean) {
        val id = draggedCardId ?: return
        val before = dragInitialState ?: return
        val valid = commit && layoutState() == before
        val order = if (valid) dragPreviewOrder ?: before.order else layoutState().order
        if (valid) {
            if (id !in before.order && DashboardCardType.fromId(id)?.supportsSizeVariants == true)
                TwidgetStore.setDashboardCardExpanded(activity, id, draggedCardSpan == 2, before.account)
            TwidgetStore.saveDashboardCards(activity, order, before.account)
        }
        draggedCardId = null
        updateAddCardButton()
        draggedCardSpan = null
        dragPreviewOrder = null
        dragInitialState = null
        activity.dashboardBinder.finishCardDrag(order)
        if (valid) {
            TwidgetHaptics.confirm(activity.findViewById(R.id.dashboard_content))
            offerUndo(before, if (id in before.order) R.string.dashboard_card_moved else R.string.dashboard_card_added)
        }
    }
    fun beginResize(): Boolean {
        if (!editMode || interacting) return false
        forgetUndo()
        resizeInitialState = layoutState()
        return true
    }
    fun finishResize(card: DashboardCardType, span: Int, order: List<String>, commit: Boolean) {
        val before = resizeInitialState ?: return
        val valid = commit && layoutState() == before
        resizeInitialState = null
        if (valid) {
            TwidgetStore.setDashboardCardExpanded(activity, card.id, span == 2, before.account)
            TwidgetStore.saveDashboardCards(activity, order, before.account)
        }
        activity.dashboardBinder.finishCardResize(card, if (valid) order else layoutState().order)
        if (valid) {
            TwidgetHaptics.confirm(activity.findViewById(R.id.dashboard_content))
            offerUndo(before, R.string.dashboard_card_resized)
        }
    }
    fun cancelInteractions() {
        addCardDialog?.dismiss()
        addCardDialog = null
        finishDashboardDrag(false)
        activity.dashboardBinder.dispose()
    }
    fun cardSpan(card: DashboardCardType): Int = activity.dashboardBinder.previewSpan(card)
    internal fun restoreState(enabled: Boolean) = applyEditMode(enabled, animate = false)

    private fun applyEditMode(enabled: Boolean, animate: Boolean) {
        editMode = enabled
        exitEditModeOnBack.isEnabled = enabled
        updateAddCardButton(animate)
    }
    val exitEditModeOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { if (!activity.dashboardBinder.dismissCardMenu()) setEditMode(false) }
    }
    fun setEditMode(enabled: Boolean) {
        if (editMode == enabled) return
        if (!enabled) cancelInteractions()
        applyEditMode(enabled, animate = true)
        activity.invalidateOptionsMenu()
        activity.dashboardBinder.animateEditModeChange(enabled, onTransitionStart = {
            TwidgetHaptics.editModePop(activity.findViewById(R.id.dashboard_content), entering = enabled)
        }) { activity.render(refreshRemote = false) }
    }
    fun confirmResetLayout() {
        AlertDialog.Builder(activity).setMessage(R.string.reset_layout_confirm)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.reset_layout) { _, _ ->
                cancelInteractions(); forgetUndo()
                TwidgetStore.resetDashboardCards(activity, activity.selectedAccount)
                TwidgetHaptics.confirm(activity.findViewById(R.id.dashboard_content))
                activity.render(refreshRemote = false)
            }.show()
    }
    fun removeDashboardCard(cardId: String) {
        if (interacting) return
        val before = layoutState()
        if (before.order.size <= 1) {
            TwidgetHaptics.reject(activity.findViewById(R.id.dashboard_content))
            Toast.makeText(activity, R.string.cannot_remove_last_card, Toast.LENGTH_SHORT).show()
            return
        }
        if (cardId !in before.order) return
        forgetUndo()
        TwidgetStore.saveDashboardCards(activity, before.order.filterNot { it == cardId }, before.account)
        TwidgetHaptics.confirm(activity.findViewById(R.id.dashboard_content))
        activity.render(refreshRemote = false)
        offerUndo(before, R.string.dashboard_card_removed)
    }
    fun showAddCardDialog() {
        addCardDialog?.dismiss()
        val dialog = MainAddCardDrawer(activity, this)
        addCardDialog = dialog
        dialog.show { if (addCardDialog === dialog) addCardDialog = null }
    }
    fun availableDashboardCards(): List<DashboardCardType> = TwidgetStore.AVAILABLE_DASHBOARD_CARDS
        .mapNotNull(DashboardCardType::fromId)
        .filter { !it.requiresAnalyticsImport() || hasAnalyticsImport() }
        .filter { it != DashboardCardType.MILESTONE || activity.selectedAccount.equals(TwidgetStore.settings(activity).username, ignoreCase = true) }
    fun startDrawerCardDrag(card: DashboardCardType, span: Int, rawY: Float, ready: (View?) -> Unit): Boolean {
        val current = TwidgetStore.dashboardCards(activity, activity.selectedAccount)
        if (interacting || card !in availableDashboardCards() || card.id in current) return false
        if (!editMode) setEditMode(true)
        beginDashboardDrag(card, null, span)
        activity.dashboardBinder.prepareAddedCard(card, span, dragPreviewOrder!!, rawY, ready)
        return true
    }
    fun addDashboardCard(card: DashboardCardType, span: Int = card.span(activity, activity.selectedAccount)) {
        if (interacting) return
        val before = layoutState()
        if (card !in availableDashboardCards() || card.id in before.order) return
        forgetUndo()
        if (card.supportsSizeVariants) TwidgetStore.setDashboardCardExpanded(activity, card.id, span == 2, before.account)
        TwidgetStore.saveDashboardCards(activity, before.order + card.id, before.account)
        TwidgetHaptics.confirm(activity.findViewById(R.id.dashboard_content))
        activity.render(refreshRemote = false)
        activity.dashboardBinder.scrollToCard(card.id)
        offerUndo(before, R.string.dashboard_card_added)
    }
    fun resizeDashboardCard(card: DashboardCardType) {
        if (!editMode || interacting || !card.supportsSizeVariants) return
        activity.dashboardBinder.resizeCard(card)
    }
    fun hasAnalyticsImport() = ImportedAnalyticsStore.all(activity, activity.selectedAccount).isNotEmpty()
}

internal fun reorderDashboardCards(cards: List<String>, draggedId: String, targetId: String, after: Boolean): List<String> {
    if (draggedId == targetId || draggedId !in cards || targetId !in cards) return cards
    return cards.toMutableList().apply { remove(draggedId); add(indexOf(targetId) + if (after) 1 else 0, draggedId) }
}
