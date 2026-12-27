package com.tjg.twidget.brief

import com.tjg.twidget.core.HttpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BriefCloudRecoveryTest {
    private val input = BriefCoachInput("published", "I shipped a comparison tool.", true, 0,
        BriefCoachReport(emptyList(), emptyList(), emptyList(), emptyList()), emptyList(), 1, "en")
    private val response = """{"possibleExplanation":"The purpose is clear.","suggestions":[{"action":"Ask about a specific use case.","reason":"That gives readers a focused question.","quoteId":"q0","evidenceIds":["subject"]}]}"""

    @Test fun transientServerFailureRetriesTheIdenticalRequestAndStillValidatesTheAnswer() = runBlocking {
        val requests = mutableListOf<String>()
        val statuses = mutableListOf<Int>()
        var waits = 0
        val result = BriefCoachAiRunner.generateWith(input, true, onTransientFailure = statuses::add,
            retryDelay = { waits++ }) { prompt, _ ->
            requests += prompt
            if (requests.size == 1) throw HttpTransport.HttpException(503, "fixture")
            response
        }
        assertTrue(result is BriefCoachGeneration.Success)
        assertEquals(2, requests.size)
        assertEquals(requests.first(), requests.last())
        assertEquals(listOf(503), statuses)
        assertEquals(1, waits)
    }

    @Test fun serviceRetryBudgetIsSharedAcrossValidationAttempts() = runBlocking {
        var calls = 0
        try {
            BriefCoachAiRunner.generateWith(input, true, retryDelay = {}) { _, _ ->
                calls++
                when (calls) {
                    1, 3 -> throw HttpTransport.HttpException(500, "fixture")
                    else -> response.replace("The purpose is clear.", "You received 99999 views.")
                }
            }
            fail("Repeated service failure must remain a service failure")
        } catch (error: HttpTransport.HttpException) {
            assertEquals(500, error.code)
            assertEquals(3, calls)
        }
    }

    @Test fun authenticationQuotaAndLocalRequestsDoNotRetry() = runBlocking {
        for ((cloud, code) in listOf(true to 400, true to 401, true to 403, true to 429, false to 503)) {
            var calls = 0
            try {
                BriefCoachAiRunner.generateWith(input, cloud, retryDelay = { fail("Unexpected delay") }) { _, _ ->
                    calls++
                    throw HttpTransport.HttpException(code, "fixture")
                }
                fail("Provider error must propagate")
            } catch (error: HttpTransport.HttpException) {
                assertEquals(code, error.code)
                assertEquals(1, calls)
            }
        }
    }

    @Test fun numericalValidationRetryAsksForQualitativeAdviceWithoutWeakeningValidation() = runBlocking {
        var calls = 0
        val result = BriefCoachAiRunner.generateWith(input, true) { prompt, _ ->
            calls++
            if (calls == 1) response.replace("The purpose is clear.", "You received 99999 views.")
            else {
                assertTrue(prompt.contains("do not include counts, rates, percentages, durations"))
                assertTrue(prompt.contains("Keep evidenceIds"))
                response
            }
        }
        assertEquals(2, calls)
        assertTrue(result is BriefCoachGeneration.Success)
        assertEquals(BriefCoachGeneration.Unavailable, BriefCoachAiRunner.generateWith(input, true) { _, _ ->
            response.replace("The purpose is clear.", "You received 99999 views.")
        })
    }

    @Test fun cancellingTheDelayPreventsAnotherRequest() = runBlocking {
        var calls = 0
        try {
            BriefCoachAiRunner.generateWith(input, true, retryDelay = { throw CancellationException() }) { _, _ ->
                calls++
                throw HttpTransport.HttpException(503, "fixture")
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(1, calls)
        }
    }

    private val route = BriefProviderConfig(BriefProviderMode.CLOUD, "key", null, 1, 1, "model", false)

    @Test fun quotaHonoursRetryAfterAcrossBriefAndReviewWithoutBlockingNewCredentials() {
        var time = 0L
        val gate = BriefCloudCooldown { time }
        val limited = HttpTransport.Response(429, "", mapOf("retry-after" to listOf("90")))
        assertThrows(HttpTransport.HttpException::class.java) {
            gate.request(route) { HttpTransport.requireSuccess(limited, "fixture") }
        }
        assertEquals(90L, gate.remainingSeconds(route))
        time = 89_999
        assertEquals(1L, gate.remainingSeconds(route))
        assertEquals("ok", gate.request(route.copy(revision = 2)) { "ok" })
        assertEquals("ok", gate.request(route.copy(model = "other")) { "ok" })
        val error = assertThrows(BriefReviewException::class.java) {
            gate.request(route.copy(review = true)) { fail("Provider called while rate limited") }
        }
        assertEquals(BriefReviewFailure.QUOTA, error.reason)
        time++
        assertEquals(0L, gate.remainingSeconds(route))
        assertEquals("ok", gate.request(route) { "ok" })
    }

    @Test fun streamedQuotaUsesDefaultCooldownAndDoesNotRetryAsServiceFailure() {
        var time = 0L
        val gate = BriefCloudCooldown { time }
        val error = assertThrows(BriefReviewException::class.java) {
            BriefCloudRetry { fail("Unexpected retry") }.request {
                gate.request(route) {
                    BriefOpenAi.parseStream("""data: {"type":"error","code":"insufficient_quota"}""")
                }
            }
        }
        assertEquals(BriefReviewFailure.QUOTA, error.reason)
        assertThrows(BriefReviewException::class.java) { gate.request(route) { fail("Unexpected request") } }
        time = 60_000
        assertTrue(gate.request(route) { true })
    }

    @Test fun serviceRetryRespectsLongProviderDelays() {
        val error = HttpTransport.HttpException(503, "unavailable", 30)
        assertSame(error, assertThrows(HttpTransport.HttpException::class.java) {
            BriefCloudRetry { fail("Unexpected retry") }.request { throw error }
        })
    }
}
