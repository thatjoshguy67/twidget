package com.tjg.twidget.brief

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefProviderConfigTest {
    @Test fun signInTimeoutIsReportableAndCallerCancellationStillPropagates() = kotlinx.coroutines.runBlocking {
        val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
        val timeout = runCatching { BriefOAuthNetwork.awaitReturn(ready, 1L) }
        assertTrue(timeout.exceptionOrNull() is java.net.SocketTimeoutException)
        ready.cancel()
        val cancelled = runCatching { BriefOAuthNetwork.awaitReturn(ready) }
        assertTrue(cancelled.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun retriesRequireTheOriginalConnectionAndCloudPermission() {
        val route = BriefProviderConfig(BriefProviderMode.AUTO, "chatgpt", "account", 4, 1, "model", true)
        assertTrue(route.allows(route))
        val local = route.copy(mode = BriefProviderMode.LOCAL)
        assertFalse(local.allows(local))
        for (changed in listOf(local, route.copy(method = "gemini"), route.copy(account = "another"),
            route.copy(revision = 5), route.copy(modeRevision = 3), route.copy(model = "different"))) {
            assertFalse(route.allows(changed))
        }
    }
}
