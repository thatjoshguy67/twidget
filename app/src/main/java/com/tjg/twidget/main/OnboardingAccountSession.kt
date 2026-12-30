package com.tjg.twidget.main

import androidx.lifecycle.ViewModel
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.ProfileSuggestion

/** An unconfirmed lookup is never written to the user's account list. Survives rotation. */
internal class OnboardingAccountSession : ViewModel() {
    var selectedSuggestion: ProfileSuggestion? = null
    var candidate: ProfileStats? = null
        set(value) { field = value; confirmed = false }
    var confirmed = false
        private set

    fun confirm(persist: (ProfileStats) -> Unit): ProfileStats? {
        val profile = candidate ?: return null
        if (!confirmed) {
            persist(profile)
            confirmed = true
        }
        return profile
    }
}
