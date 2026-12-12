package com.tjg.twidget.brief

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefLaunchGenerationTest {
    @Test
    fun continueUsesSpinnerWhileGenerationIsRunning() {
        assertEquals(
            BriefContinueDestination.SPINNER,
            briefContinueDestination(generationComplete = false),
        )
    }

    @Test
    fun continueOpensBriefWhenGenerationIsComplete() {
        assertEquals(
            BriefContinueDestination.BRIEF,
            briefContinueDestination(generationComplete = true),
        )
    }

    @Test
    fun unavailableNanoWithoutCloudKeyRequiresApiKey() {
        assertTrue(briefRequiresApiKey(BriefLocalStatus.UNAVAILABLE, false))
    }

    @Test
    fun unavailableNanoWithCloudKeyCanUseCloud() {
        assertFalse(briefRequiresApiKey(BriefLocalStatus.UNAVAILABLE, true))
    }

    @Test
    fun supportedNanoStatesDoNotRequireCloudKey() {
        assertFalse(briefRequiresApiKey(BriefLocalStatus.AVAILABLE, false))
        assertFalse(briefRequiresApiKey(BriefLocalStatus.DOWNLOADABLE, false))
        assertFalse(briefRequiresApiKey(BriefLocalStatus.DOWNLOADING, false))
    }
}
