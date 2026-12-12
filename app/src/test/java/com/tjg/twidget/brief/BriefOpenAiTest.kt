package com.tjg.twidget.brief

import com.tjg.twidget.core.HttpTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefOpenAiTest {
    @Test fun acceptsOnlyCompletedStreams() {
        assertEquals("Hello", BriefOpenAi.parseStream("data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hello\"}\r\n\r\ndata: {\"type\":\"response.completed\"}\r\n\r\n"))
    }
    @Test(expected = BriefReviewException::class) fun interruptedStreamCannotBecomeVisibleCopy() {
        BriefOpenAi.parseStream("data: {\"type\":\"response.output_text.delta\",\"delta\":\"Partial\"}\n\n")
    }
    @Test(expected = BriefReviewException::class) fun usageFailureAfterTextInvalidatesTheGeneration() {
        BriefOpenAi.parseStream("data: {\"type\":\"response.output_text.delta\",\"delta\":\"Partial\"}\n\ndata: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"subscription_sharing_usage_limit_exceeded\"}}}\n\n")
    }
    @Test(expected = BriefReviewException::class) fun incompleteResponseCannotBecomeVisibleCopy() {
        BriefOpenAi.parseStream("data: {\"type\":\"response.incomplete\"}\n\n")
    }

    @Test fun completedTextIsUsedOnlyWhenDeltasAreAbsent() {
        val done = """{"type":"response.output_text.done","text":"Final"}"""
        val complete = """{"type":"response.completed"}"""
        val delta = """{"type":"response.output_text.delta","delta":"Streamed"}"""
        assertEquals("Final", BriefOpenAi.parseStream(events(done, complete)))
        assertEquals("Streamed", BriefOpenAi.parseStream(events(delta, done, complete)))
    }

    @Test fun streamFailuresKeepTheirProviderMeaning() {
        val cases = mapOf(
            """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"content_filter"}}}""" to BriefReviewFailure.BLOCKED,
            """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}""" to BriefReviewFailure.OUTPUT_LIMIT,
            """{"type":"response.failed","response":{"error":{"code":"usage_unavailable"}}}""" to BriefReviewFailure.SERVICE,
            """{"type":"error","response":{"error":{"code":null}},"error":{"code":"rate_limit_exceeded"}}""" to BriefReviewFailure.QUOTA,
            """{"type":"error","error":{"code":null},"code":"invalid_user"}""" to BriefReviewFailure.AUTHENTICATION,
        )
        for ((event, failure) in cases) {
            val error = assertThrows(BriefReviewException::class.java) { BriefOpenAi.parseStream(events(event)) }
            assertEquals(failure, error.reason)
        }
    }

    @Test fun onlyRejectedRefreshCredentialsInvalidateLocalSession() {
        assertTrue(BriefOpenAi.rejectedRefresh(HttpTransport.Response(400, """{"error":"invalid_grant"}""")))
        assertTrue(BriefOpenAi.rejectedRefresh(HttpTransport.Response(400, """{"error":{"code":"invalid_grant"}}""")))
        assertTrue(BriefOpenAi.rejectedRefresh(HttpTransport.Response(401, "")))
        assertFalse(BriefOpenAi.rejectedRefresh(HttpTransport.Response(400, """{"error":"invalid_request"}""")))
        assertFalse(BriefOpenAi.rejectedRefresh(HttpTransport.Response(503, "")))
    }

    private fun events(vararg events: String): String = events.joinToString("\n\n") { "data: $it" }
}
