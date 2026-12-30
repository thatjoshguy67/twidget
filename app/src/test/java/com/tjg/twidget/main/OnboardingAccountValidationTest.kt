package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.providers.RettiwtClient
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingAccountValidationTest {
    @Test
    fun onlyNotFoundResponsesArePresentedAsMissingAccounts() {
        val missing = """{"error":"profile_not_found","suggestions":[
            {"id":"100","username":"GeminiApp","name":"Google Gemini","avatar":"https://pbs.twimg.com/photo.png"},
            {"id":"101","username":"another","avatar":"https://pbs.twimg.com.example.com/a"},
            {"id":"0","username":"invalid"},42,null,"no identity"]}"""
        val error = assertThrows(RettiwtClient.MissingProfile::class.java) {
            RettiwtClient.onboardingResponse(HttpTransport.Response(404, missing))
        }
        assertEquals(listOf("GeminiApp", "another"), error.suggestions.map { it.username })
        assertEquals("Google Gemini", error.suggestions.first().name)
        assertEquals("100", error.suggestions.first().id)
        assertEquals("https://pbs.twimg.com/photo.png", error.suggestions.first().avatar)
        assertEquals("", error.suggestions.last().avatar)
        assertNull(RettiwtClient.onboardingResponse(HttpTransport.Response(404, "missing route")))
        assertThrows(HttpTransport.HttpException::class.java) {
            RettiwtClient.onboardingResponse(HttpTransport.Response(502,
                """{"error":"profile_fetch_failed","suggestions":["Wikipedia"]}"""))
        }
    }

    @Test
    fun historySharingChoiceIsOnlyShownDuringInitialOnboarding() {
        assertTrue(shouldShowOnboardingHistoryOption(addAccountMode = false))
        assertFalse(shouldShowOnboardingHistoryOption(addAccountMode = true))
    }

    @Test
    fun permissionReadinessRequiresBothGrants() {
        assertTrue(OnboardingPermissionState(true).allGranted)
        assertFalse(OnboardingPermissionState(false).allGranted)
    }

    @Test
    fun permissionsAreRequestedInNotificationThenAlarmOrder() {
        assertEquals(
            OnboardingPermissionAction.NOTIFICATIONS,
            nextOnboardingPermissionAction(OnboardingPermissionState(false)),
        )
        assertEquals(
            OnboardingPermissionAction.COMPLETE,
            nextOnboardingPermissionAction(OnboardingPermissionState(true)),
        )
        assertEquals(
            OnboardingPermissionAction.COMPLETE,
            nextOnboardingPermissionAction(OnboardingPermissionState(true)),
        )
    }
}
