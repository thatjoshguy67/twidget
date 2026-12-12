package com.tjg.twidget.main

import com.tjg.twidget.core.HttpTransport
import com.tjg.twidget.data.ProfileStats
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
}
