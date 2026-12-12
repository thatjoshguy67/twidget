package com.tjg.twidget.bridge

import com.tjg.twidget.BuildConfig
import com.tjg.twidget.data.TwidgetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrimaryProfileReporterTest {
    @Test fun oldBridgeReportsOnlySendCleanupToPermittedServers() {
        val debug = BuildConfig.BUILD_TYPE == "debug"
        assertEquals(debug, canClearRemoteProfile("https://twidget-bridge-staging.up.railway.app"))
        assertEquals(debug, canClearRemoteProfile("https://TWIDGET-BRIDGE-STAGING.up.railway.app.:443/bridge"))
        assertTrue(canClearRemoteProfile(TwidgetStore.DEFAULT_BRIDGE_URL))
        assertTrue(canClearRemoteProfile("https://example.org/bridge"))
        assertFalse(canClearRemoteProfile("http://example.org"))
        assertFalse(canClearRemoteProfile(""))
    }

    @Test fun onlyTheSelectedPublicProfileIsReported() {
        assertEquals("main", primaryProfileUsername(true, "@Main", "main", false))
        assertNull(primaryProfileUsername(true, "main", "tracked", false))
        assertNull(primaryProfileUsername(true, "main", "main", true))
        assertNull(primaryProfileUsername(true, "main", "main", null))
        assertNull(primaryProfileUsername(false, "main", "main", false))
        assertNull(primaryProfileUsername(true, "", "", false))
        assertNull(primaryProfileUsername(true, "invalid/name", "invalid/name", false))
    }
}
