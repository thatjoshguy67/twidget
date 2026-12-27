package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.ProfileStats
import com.tjg.twidget.data.TwidgetSettings
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.providers.RettiwtClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OnboardingProfileLookupTest {
    private val live = ProfileStats("Example", "Example", 12, 3, 4, 5, userId = "123")
    private val missing = HttpTransport.HttpException(404, "User not found")
    private val header = """<meta property="profile:username" content="EXAMPLE"/>"""
    private fun record(handle: String, id: String, counts: Boolean = true): String {
        val user = JSONObject().put("__typename", "User").put("rest_id", id)
            .put("core", JSONObject().put("screen_name", handle).put("name", "An \"example\""))
            .put("privacy", JSONObject().put("protected", true))
            .put("verification", JSONObject().put("is_blue_verified", false))
            .put("profile_bio", JSONObject().put("description", "Hello 👋"))
        if (counts) user.put("relationship_counts", JSONObject().put("followers", 12).put("following", 3))
            .put("tweet_counts", JSONObject().put("tweets", 4))
        val json = """{"data":{"user_result_by_screen_name":{"result":$user}}}"""
        return "value:" + JSONObject.quote(json)
    }
    private val page = header + record("other", "999") + record("Example", "123", false) + record("Example", "123")

    @Test fun recoversFalseNotFoundUsingOnlyTheMatchingPublicProfile() {
        val result = OnboardingProfileLookup.resolve(" @Example ", "", { _, _ -> throw missing }, { name ->
            assertEquals("example", name)
            page
        })
        assertEquals("123", result.userId)
        assertEquals("Example", result.userName)
        assertEquals("An \"example\"", result.fullName)
        assertEquals(12L, result.followersCount)
        assertEquals(3L, result.followingsCount)
        assertEquals(4L, result.statusesCount)
        assertFalse(result.likesKnown)
        assertEquals(true, result.isPrivate)
        assertEquals(false, result.isVerified)
        assertEquals("Hello 👋", result.profileDetails.bio)
    }

    @Test fun directSuccessNeverRequestsThePage() {
        for (id in listOf("", "123")) {
            val result = OnboardingProfileLookup.resolve("example", id, { _, requested ->
                assertEquals(id, requested)
                live
            }, { error("Unexpected web request") })
            assertSame(live, result)
        }
    }

    @Test fun ignoresUnrelatedAccountsAndIncompleteResponses() {
        assertNull(OnboardingProfileLookup.parseProfile(page, "other"))
        assertNull(OnboardingProfileLookup.parseProfile(header + record("other", "999"), "example"))
        assertNull(OnboardingProfileLookup.parseProfile(header + record("example", "123", false), "example"))
        assertNull(OnboardingProfileLookup.parseProfile(header + record("example", "bad"), "example"))
        assertNull(OnboardingProfileLookup.parseProfile(page.take(130), "example"))
    }

    @Test fun onlyRetriesNotFound() {
        val limited = HttpTransport.HttpException(429, "slow down")
        assertSame(limited, runCatching {
            OnboardingProfileLookup.resolve("example", "", { _, _ -> throw limited }, { error("Unexpected lookup") })
        }.exceptionOrNull())
        assertSame(missing, runCatching {
            OnboardingProfileLookup.resolve("example", "", { _, _ -> throw missing }, { throw missing })
        }.exceptionOrNull())
    }

    @Test fun rejectsRenamesAndRecycledHandles() {
        assertThrows(IllegalStateException::class.java) {
            OnboardingProfileLookup.resolve("example", "456", { _, _ -> throw missing }, { page })
        }
        assertThrows(IllegalStateException::class.java) {
            OnboardingProfileLookup.resolve("example", "", { _, _ -> live.copy(userName = "other") }, { page })
        }
    }

    @Test fun webOutagesAreNotReportedAsBadHandles() {
        val failure = HttpTransport.HttpException(502, "Unavailable")
        val result = runCatching {
            OnboardingProfileLookup.resolve("example", "", { _, _ -> throw missing }, { throw failure })
        }
        assertSame(failure, result.exceptionOrNull())
        assertFalse(onboardingAccountIsMissing(result.exceptionOrNull()))
    }

    private val shell = "<html><title>X</title><noscript>JavaScript is not available.</noscript></html>"

    @Test fun emptyXPageRetriesOnceByHandleAndKeepsTheSavedIdCheck() {
        for (id in listOf("", "123", "456")) {
            val ids = mutableListOf<String>()
            val result = runCatching {
                OnboardingProfileLookup.resolve("Example", id, { name, requested ->
                    assertEquals("example", name)
                    ids.add(requested)
                    if (ids.size == 1) throw missing
                    live
                }, { shell }, { error("Unexpected bridge request") })
            }
            assertEquals(listOf(id, ""), ids)
            if (id == "456") assertTrue(result.isFailure) else assertSame(live, result.getOrThrow())
        }
    }

    @Test fun repeatedFalseNotFoundAcceptsOnlyMatchingCompleteBridgeProfiles() {
        for (candidate in listOf(live, live.copy(userId = ""), live.copy(userName = "other"),
            live.copy(userId = "999"), live.copy(postsKnown = false), null)) {
            var requests = 0
            val result = runCatching {
                OnboardingProfileLookup.resolve("example", "123", { _, _ -> requests++; throw missing },
                    { shell }, { candidate })
            }
            assertEquals(2, requests)
            if (candidate === live) assertSame(live, result.getOrThrow())
            else assertTrue(result.exceptionOrNull() is IllegalStateException)
        }
    }

    @Test fun optOutAndOtherSourcesDoNotCallTheSharedBridge() {
        val direct = TwidgetSettings("", "", "", "", "", "", false, 15, "",
            TwidgetStore.DATA_SOURCE_FXTWITTER, false)
        assertNull(RettiwtClient.onboardingProfile(direct, "example"))
        assertNull(RettiwtClient.onboardingProfile(direct.copy(shareHistory = true,
            dataSource = TwidgetStore.DATA_SOURCE_SELF_HOSTED), "example"))
    }

    @Test fun rejectsStaleBridgeDataAndDropsUnconfirmedHistory() {
        val body = """{"userId":"123","userName":"example","profileMetadata":{"stale":false},
            "historyUserId":"123","history":[{"ts":123,"followers":12}]}"""
        assertNull(RettiwtClient.parseOnboardingProfile(body.replace("false", "true")))
        val result = requireNotNull(RettiwtClient.parseOnboardingProfile(body))
        assertEquals("123", result.userId)
        assertEquals("", result.historyUserId)
        assertTrue(result.history.isEmpty())
    }

    @Test fun conflictingWebOwnerAndRateLimitNeverFallThroughToBridge() {
        for (html in listOf(page.replace("EXAMPLE", "OTHER"), shell)) {
            var calls = 0
            val failure = runCatching {
                OnboardingProfileLookup.resolve("example", "", { _, _ ->
                    if (++calls == 1) throw missing
                    throw HttpTransport.HttpException(429, "limited")
                }, { html }, { live })
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(if (html == shell) 2 else 1, calls)
        }
    }

    private val postBody = """{"tweet":{"id":"20","author":{"screen_name":"Example","id":"123"},
        "quote":{"author":{"screen_name":"Other","id":"999"}}}}"""

    @Test fun publicPostResolvesByAuthorIdWithoutForwardingShareParameters() {
        for (url in listOf("https://x.com/Example/status/20?s=46&t=secret",
            "https://twitter.com/example/status/20", "https://x.com/i/status/20",
            "https://mobile.twitter.com/i/web/status/20#media")) {
            val input = requireNotNull(OnboardingHandleInput.lookup(url))
            val result = OnboardingProfileLookup.resolvePost(input,
                { assertEquals("example", it); "123" },
                { assertEquals("20", it); postBody },
                { assertEquals("123", it); live })
            assertSame(live, result)
        }
    }

    @Test fun rejectsUntrustedLinksBeforeNetworkAccess() {
        for (url in listOf("http://x.com/example/status/20", "https://x.com.fake/example/status/20",
            "https://x.com@fake/example/status/20", "https://x.com/example/status/0",
            "https://x.com/example/status/2/other", "https://x.com/example/status/20%2F",
            "https://x.com/other%2Fexample/status/20", "https://t.co/abc")) {
            assertNull(url, OnboardingHandleInput.lookup(url))
        }
        assertEquals(OnboardingHandleInput.Lookup("example"), OnboardingHandleInput.lookup(" @Example "))
    }

    @Test fun rejectsWrongPostQuotedAuthorAndReusedHandle() {
        val input = requireNotNull(OnboardingHandleInput.lookup("https://x.com/example/status/20"))
        for (body in listOf(postBody.replace("20", "21"), postBody.replace("Example", "Other"),
            postBody.replace("123", "bad"))) {
            assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolvePost(input, { "" }, { body }, { throw AssertionError() })
            }
        }
        assertThrows(IllegalStateException::class.java) {
            OnboardingProfileLookup.resolvePost(input, { "999" }, { postBody }, { throw AssertionError() })
        }
        for (invalid in listOf(live.copy(userName = "other"), live.copy(userId = "999"),
            live.copy(postsKnown = false), live.copy(followersCount = -1))) {
            assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolvePost(input, { "" }, { postBody }, { invalid })
            }
        }
    }

    @Test fun selectedProviderIdRequiresAnIndependentOwnerCheck() {
        val result = OnboardingProfileLookup.resolve("example", "", { _, _ -> throw missing }, { shell }, fallbackProfile = {
            OnboardingProfileLookup.verifySelected(it, "", live.copy(postsKnown = false)) { id ->
                assertEquals("123", id)
                live
            }
        })
        assertSame(live, result)
        assertThrows(IllegalStateException::class.java) {
            OnboardingProfileLookup.verifySelected("example", "", live) { live.copy(userName = "other") }
        }
    }

    @Test fun handleOnlyDiscoveryVerifiesNumericOwnerBeforeWebOrBridge() {
        for (id in listOf("123", "1683696495198089217", "\"1683696495198089217\"")) {
            val expected = id.trim('"')
            val calls = mutableListOf<String>()
            val result = OnboardingProfileLookup.resolve(" @Example ", "", { name, requested ->
                assertEquals("example", name)
                calls += requested
                if (requested.isEmpty()) throw missing
                live.copy(userId = requested)
            }, { error("Unexpected web request") }, { error("Unexpected bridge request") }, readHint = {
                assertEquals("example", it)
                """{"screen_name":"EXAMPLE","id":$id,"followers_count":888}"""
            })
            assertEquals(listOf("", expected), calls)
            assertEquals(expected, result.userId)
            assertEquals(live.followersCount, result.followersCount)
        }
    }

    @Test fun unavailableOrUnrelatedHintsPreserveTheOriginalRecoveryPath() {
        for (body in listOf("bad", "{}", """{"screen_name":"another","id":123}""",
            """{"screen_name":"example","id":1.5}""", """{"screen_name":"example","id":"0"}""",
            """{"screen_name":"example","id":"12/34"}""", null)) {
            var hints = 0
            val result = OnboardingProfileLookup.resolve("example", "", { _, id ->
                assertEquals("", id)
                throw missing
            }, { page }, readHint = { hints++; body ?: throw java.io.IOException() })
            assertEquals("123", result.userId)
            assertEquals(1, hints)
        }
    }

    @Test fun discoveryNeverOverridesASavedOwnerOrUsesHintsOnSuccessOrRateLimit() {
        val unexpected: (String) -> String = { throw AssertionError("Unexpected hint request") }
        assertSame(live, OnboardingProfileLookup.resolve("example", "", { _, _ -> live }, readHint = unexpected))
        OnboardingProfileLookup.resolve("example", "123", { _, _ -> throw missing }, { page }, readHint = unexpected)
        assertThrows(HttpTransport.HttpException::class.java) {
            OnboardingProfileLookup.resolve("example", "", { _, _ -> throw HttpTransport.HttpException(429, "limited") },
                readHint = unexpected)
        }
        for (wrong in listOf(live.copy(userId = "999"), live.copy(userName = "other"), live.copy(postsKnown = false))) {
            assertThrows(IllegalStateException::class.java) {
                OnboardingProfileLookup.resolve("example", "", { _, id -> if (id.isEmpty()) throw missing else wrong },
                    { throw AssertionError() }, readHint = { """{"screen_name":"example","id":123}""" })
            }
        }
    }
}
