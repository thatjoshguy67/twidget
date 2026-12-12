package com.tjg.twidget.data

import com.tjg.twidget.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeEnvironmentTest {
    private fun selfHosted(url: String) = TwidgetSettings(
        username = "tester", bridgeUrl = url, apiKey = "private-token",
        xApiToken = "", xApiKey = "", xApiSecret = "", refreshOnLaunch = false,
        refreshIntervalMinutes = 60, widgetTapAction = TwidgetStore.TAP_APP,
        dataSource = TwidgetStore.DATA_SOURCE_SELF_HOSTED, shareHistory = false,
    )

    @Test fun stagingHostIsDebugOnlyEvenForSavedCustomUrls() {
        val debug = BuildConfig.BUILD_TYPE == "debug"
        listOf(
            "https://twidget-bridge-staging.up.railway.app",
            "https://TWIDGET-BRIDGE-STAGING.up.railway.app.:443/bridge",
        ).forEach { url ->
            assertEquals(!debug, TwidgetStore.isRestrictedBridgeUrl(url))
            val expected = if (debug) BridgeEndpoint(url, "private-token")
                else BridgeEndpoint(TwidgetStore.DEFAULT_BRIDGE_URL, "")
            assertEquals(expected, TwidgetStore.bridgeEndpoint(selfHosted(url)))
        }
    }

    @Test fun staleStagingPreferenceCannotSelectStagingOutsideDebug() {
        val settings = selfHosted("").copy(useStagingBridge = true)
        val expected = if (BuildConfig.BUILD_TYPE == "debug") {
            "https://twidget-bridge-staging.up.railway.app"
        } else TwidgetStore.DEFAULT_BRIDGE_URL
        assertEquals(BridgeEndpoint(expected, ""), TwidgetStore.bridgeEndpoint(settings))
        assertEquals(BridgeEndpoint(TwidgetStore.DEFAULT_BRIDGE_URL, ""),
            TwidgetStore.bridgeEndpoint(settings.copy(useStagingBridge = false)))
    }

    @Test fun unrelatedSelfHostedBridgeKeepsItsOwnToken() {
        val url = "https://example.org/twidget-bridge-staging.up.railway.app"
        assertEquals(BridgeEndpoint(url, "private-token"), TwidgetStore.bridgeEndpoint(selfHosted(url)))
    }
}
