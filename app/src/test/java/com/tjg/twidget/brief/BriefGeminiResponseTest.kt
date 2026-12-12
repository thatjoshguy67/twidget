package com.tjg.twidget.brief

import com.tjg.twidget.core.HttpTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefGeminiResponseTest {
    @Test fun visibleTextIncludesEveryNonThoughtPart() {
        val response = HttpTransport.Response(200, """
            {"candidates":[{"finishReason":"STOP","content":{"parts":[
                {"thought":true,"text":"Internal reasoning"},
                {"text":"["},{"text":null},{"text":"]"}
            ]}}]}
        """.trimIndent())
        assertEquals("[]", geminiResponseText(response))
    }

    @Test fun blockedPromptsAndTruncatedCandidatesAreReportedBeforeCopyValidation() {
        for (candidates in listOf("", ""","candidates":[]""")) {
            val response = HttpTransport.Response(200, """{"promptFeedback":{"blockReason":"SAFETY"}$candidates}""")
            assertFailure(BriefReviewFailure.BLOCKED, response)
        }
        for ((reason, failure) in listOf("MAX_TOKENS" to BriefReviewFailure.OUTPUT_LIMIT,
            "SAFETY" to BriefReviewFailure.BLOCKED, "RECITATION" to BriefReviewFailure.BLOCKED)) {
            assertFailure(failure, HttpTransport.Response(200, """{"candidates":[{"finishReason":"$reason"}]}"""))
        }
        assertNull(geminiResponseText(HttpTransport.Response(200, """{"candidates":[]}""")))
    }

    @Test fun invalidAndExpiredKeysAreAuthenticationFailures() {
        for (reason in listOf("API_KEY_INVALID", "API_KEY_EXPIRED")) {
            val response = HttpTransport.Response(400, """{"error":{"details":[{"reason":"$reason"}]}}""")
            assertFailure(BriefReviewFailure.AUTHENTICATION, response)
        }
        assertFailure(BriefReviewFailure.INVALID_REQUEST, HttpTransport.Response(400, "{}"))
    }

    @Test fun onlyGeminiThreeReceivesTheThinkingLevel() {
        val current = geminiCoachGenerationConfig("gemini-3.5-flash-lite")
        assertEquals("MEDIUM", current.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertTrue(current.getInt("maxOutputTokens") >= 8192)
        assertFalse(geminiCoachGenerationConfig("gemini-2.5-flash").has("thinkingConfig"))
    }

    private fun assertFailure(expected: BriefReviewFailure, response: HttpTransport.Response) {
        val error = assertThrows(BriefReviewException::class.java) { geminiResponseText(response) }
        assertEquals(expected, error.reason)
    }
}
