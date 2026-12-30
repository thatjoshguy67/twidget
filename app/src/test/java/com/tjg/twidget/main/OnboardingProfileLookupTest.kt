package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.providers.RettiwtClient
import java.net.SocketTimeoutException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OnboardingProfileLookupTest {
    private val live = ProfileStats("Example", "Example", 12, 3, 4, 5, userId = "123")
    private val body = """{"userId":"123","userName":"Example","profileMetadata":{"stale":false,"source":"rettiwt"},
        "followersCount":12,"followingsCount":3,"statusesCount":0,
        "historyUserId":"123","history":[{"ts":123,"followers":12}]}"""

    @Test fun rankedFollowerMustStillOwnTheHandle() {
        assertEquals(live, OnboardingProfileLookup.resolve("example", "", { live }, followerId = "123"))
        assertThrows(IllegalStateException::class.java) {
            OnboardingProfileLookup.resolve("example", "", { live }, followerId = "456")
        }
    }

    @Test fun completeBridgeProfileNeedsNoSecondLookup() {
        for (source in listOf("rettiwt", "fxtwitter", "twitterapis")) {
            val result = OnboardingProfileLookup.resolve(" @Example ", "123", { handle ->
                assertEquals("example", handle)
                RettiwtClient.onboardingResponse(HttpTransport.Response(200, body.replace("rettiwt", source)))
            }, { _, _ -> error("Unexpected direct request") })
            assertEquals("123", result.userId)
            assertEquals(12L, result.followersCount)
            assertTrue(result.postsKnown)
            assertEquals(0L, result.statusesCount)
            assertFalse(result.likesKnown)
            assertTrue(result.history.isEmpty())
            assertEquals("", result.historyUserId)
            assertNull(result.followerContext)
        }
    }

    @Test fun rejectsMalformedAndStaleBridgeResponses() {
        for (bad in listOf(body.replace("false", "true"), body.replace("12,", "null,"),
            body.replace("12,", "\"unknown\","), body.replace("12,", "1.5,"), "{}",
            JSONObject(body).apply { remove("userName") }.toString())) {
            assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolve("example", "", {
                    RettiwtClient.onboardingResponse(HttpTransport.Response(200, bad))
                }, { _, _ -> live })
            }
        }
    }

    @Test fun neverConfirmsWrongOwnerMissingCountsOrInvalidId() {
        for (candidate in listOf(live.copy(userName = "other"), live.copy(userId = "999"),
            live.copy(userId = ""), live.copy(userId = "0"), live.copy(userId = "abc"),
            live.copy(postsKnown = false), live.copy(followersKnown = false),
            live.copy(followingKnown = false), live.copy(statusesCount = -1))) {
            assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolve("example", "123", { candidate }, { _, _ -> live })
            }
            assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolve("example", "", { null }, { _, _ -> candidate.copy(userName = "other") })
            }
        }
    }

    @Test fun missingRouteAndTransportFailuresCanRecoverWithDirectLookup() {
        for (response in listOf(null, HttpTransport.Response(404, """{"error":"not_found"}"""),
            HttpTransport.Response(502, "gateway unavailable"))) {
            val result = OnboardingProfileLookup.resolve("Example", "123", {
                if (response == null) throw SocketTimeoutException()
                RettiwtClient.onboardingResponse(response)
            }, { handle, id ->
                assertEquals("example", handle)
                assertEquals("123", id)
                live
            })
            assertSame(live, result)
        }
    }

    @Test fun directFalseNotFoundIsNotDefinitive() {
        val error = assertThrows(IllegalStateException::class.java) {
            OnboardingProfileLookup.resolve("example", "", { null },
                { _, _ -> throw HttpTransport.HttpException(404, "missing") })
        }
        assertFalse(error is RettiwtClient.MissingProfile)
    }

    @Test fun noRetriesAfterIdentityConflictRateLimitOrExhaustedChain() {
        for ((code, reason) in listOf(409 to "profile_identity_mismatch", 429 to "rate_limited",
            404 to "profile_not_found", 502 to "profile_fetch_failed")) {
            val error = assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolve("example", "", {
                    RettiwtClient.onboardingResponse(HttpTransport.Response(code, """{"error":"$reason"}"""))
                }, { _, _ -> live })
            }
            if (code == 404) assertTrue((error as RettiwtClient.MissingProfile).suggestions.isEmpty())
            else assertEquals(code, (error as HttpTransport.HttpException).code)
        }
    }

    @Test fun rejectInvalidInputsBeforeAnyRequest() {
        for (invalid in listOf("https://x.com/Example/status/20", "example?", "", "two words")) {
            assertThrows(IllegalArgumentException::class.java) {
                OnboardingProfileLookup.resolve(invalid, "", { error("Unexpected lookup") })
            }
        }
    }
}
