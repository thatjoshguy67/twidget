package com.tjg.twidget.brief

import com.tjg.twidget.analytics.PostSummary
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class BriefReviewMeasurementsTest {
    private val now = 1_800_000_000_000L
    private val post = PostSummary("https://x.com/example/status/123", "Pixel 9 looks promising.", 1200, 12, 3, 4, 2, 21,
        now - 36 * 3_600_000L, "", "Example", "example", "", fullText = "Pixel 9 looks promising.")
    private val past = post.copy(url = "https://x.com/example/status/122", views = 6000, likes = 45)
    private fun input(language: String = "en-US") = BriefCoachInput("published", post.text, true, 0,
        BriefCoachReport(emptyList(), emptyList(), emptyList(), emptyList(), measurements = listOf("Your tweet received 1,200 views.")),
        listOf(past), now, language, reviewEvidence = BriefReviewEvidence(post, listOf(past, past, past), emptyList(), now))
    private fun feedback(explanation: String, reason: String = "Your opening is brief.", ids: List<String> = listOf("subject")) =
        BriefCoachFeedback(explanation, listOf(BriefCoachSuggestion("Name the feature.", reason, post.text, null, false,
            input().packet().citations.filter { it.id in ids })), null)

    @Test fun unavailableQuotesAreNotAZeroOrACompleteRate() {
        fun subject(known: Boolean): BriefCoachInput {
            val partial = post.copy(quotes = 0, quotesKnown = known)
            return input().copy(history = listOf(partial), reviewEvidence = BriefReviewEvidence(partial, emptyList(), emptyList(), now))
        }
        val partial = subject(false)
        val facts = BriefReviewMeasurements.facts(partial)
        for (prefix in listOf("performance", "p0")) {
            assertFalse("$prefix:quotes" in facts)
            assertFalse("$prefix:interactions" in facts)
            assertFalse("$prefix:rate" in facts)
            assertTrue("$prefix:likes" in facts)
        }
        val evidence = requireNotNull(partial.reviewEvidence).json()
        assertTrue(evidence.isNull("quoteTweets"))
        assertTrue(evidence.isNull("publicInteractions"))
        val zero = BriefReviewMeasurements.facts(subject(true))
        assertEquals(0L, zero.getValue("performance:quotes").value.toLong())
        assertEquals(19L, zero.getValue("performance:interactions").value.toLong())
        assertTrue("performance:rate" in zero)
    }

    @Test fun allVisibleFieldsRejectUnverifiedMetricsAcrossLanguages() {
        val base = feedback("Explain the context.")
        for ((language, units) in mapOf(
            "en" to listOf("views", "replies", "quote tweets"),
            "nl" to listOf("weergaven", "reacties", "volgers", "uur", "interacties", "geciteerde tweets", "citaattweets", "openbare interacties"),
            "vi" to listOf("lượt xem", "lượt thích", "lượt đăng lại", "đăng lại", "người theo dõi", "lượt tương tác", "giờ", "tweet trích dẫn", "tương tác công khai"),
            "de" to listOf("Aufrufe", "Antworten"), "fr" to listOf("vues", "abonnés", "mentions J’aime", "citations"),
            "ca" to listOf("visualitzacions"), "es" to listOf("visualizaciones"))) {
            val packet = input(language).packet(cloud = true)
            for (unit in units) {
                val claim = "999999 $unit"
                assertFalse(claim, BriefReviewNumbers.accepts(feedback(claim), packet))
                assertFalse(claim, BriefReviewNumbers.accepts(feedback("Explain", "$unit: 999999"), packet))
                assertFalse(claim, BriefReviewNumbers.accepts(base.copy(question = claim), packet))
                assertFalse(claim, BriefReviewNumbers.accepts(base.copy(suggestions =
                    base.suggestions.map { it.copy(rewrite = claim.replace(" ", "\u00a0")) }), packet))
                assertFalse(claim, BriefReviewNumbers.accepts(base.copy(suggestions =
                    base.suggestions.map { it.copy(action = claim) }), packet))
            }
            assertTrue(BriefReviewNumbers.accepts(base.copy(question = "Pixel 9 or version 1.3.1?"), packet))
        }
    }

    @Test fun reviewCredentialsAreNotNeededToRestoreServiceAttribution() {
        for (service in listOf("key", "chatgpt", "gemini", null)) {
            val result = BriefCoachGeneration.Success(feedback("Explain the context."), true, service = service)
            val json = BriefCoachResultCodec.encode(result)
            assertEquals(result, BriefCoachResultCodec.decode(json, input()))
            json.remove("service")
            assertNull(BriefCoachResultCodec.decode(json, input()).service)
        }
    }

    @Test fun catalanMeasurementsCannotBypassValidation() {
        val strict = input("ca-ES").packet(cloud = true)
        for (claim in listOf("999 visualització", "999 interacció pública", "999 resposta", "999 visualitzacions", "999 seguidors", "999 respostes", "999 interaccions públiques",
            "999 m’agrada", "999 retuits", "999 tuits citats", "999 hores", "999 impressions")) {
            assertFalse(claim, BriefReviewNumbers.accepts(feedback(claim), strict))
        }
        assertTrue(BriefReviewNumbers.accepts(feedback("{{stat:performance:views}}"), strict))
    }

    @Test fun newResponsesUseTypedFactsInsteadOfSwappableLiteralCounts() {
        val packet = input().packet(cloud = true)
        assertTrue(BriefReviewNumbers.accepts(feedback("You received {{stat:performance:views}} and {{stat:performance:likes}}."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("You received 1200 likes and 12 views."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("You received {{stat:performance:followers}}."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("{{stat:missing:views}}"), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("{{stat:performance:views}"), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("Your wording is brief.", "You received 1200 likes."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("Your wording is brief.").let {
            it.copy(suggestions = it.suggestions.map { suggestion -> suggestion.copy(rewrite = "{{stat:performance:views}}") })
        }, packet))
    }

    @Test fun historicalFiguresRequireTheMatchingCitationAndRenderTheirSource() {
        val input = input()
        val claim = "Compare {{stat:p0:views}} with {{stat:performance:views}}."
        assertFalse(BriefReviewNumbers.accepts(feedback(claim), input.packet()))
        val supported = feedback(claim, ids = listOf("subject", "p0"))
        assertTrue(BriefReviewNumbers.accepts(supported, input.packet()))
        val displayed = BriefReviewCopy.clean(supported, input, TestBriefStrings()).possibleExplanation
        assertTrue(displayed.contains("6,000 views on your tweet from"))
        assertTrue(displayed.contains("1,200 views"))
        assertFalse(displayed.contains("{{"))
        assertFalse(displayed.contains("p0"))
        val compact = input.copy(history = listOf(past, past, past)).packet(compact = true)
        assertFalse(compact.data.getJSONObject("measurementReferences").has("{{stat:p2:views}}"))
    }

    @Test fun imageProductNamesAndVersionsAreContextNotEngagementCounts() {
        val packet = input().packet(attachedMediaIds = setOf("m0"), cloud = true)
        assertTrue(BriefReviewNumbers.accepts(feedback("The screenshot introduces Pixel 9 and version 1.3.1, so readers may understand your reaction."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("Pixel 9 received 6000 likes."), packet))
        assertTrue(BriefReviewNumbers.accepts(feedback("{{observation:e0}}"), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("{{observation:e9}}"), packet))
    }

    @Test fun legacyCachesCheckTheMetricAndSourceNotNumberMembership() {
        val packet = input().packet().copy(allowLegacyMeasurements = true)
        assertTrue(BriefReviewNumbers.accepts(feedback("You received 1,200 views and 12 likes."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("You received 12 views and 1,200 likes."), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("You received 6,000 views."), packet))
        assertTrue(BriefReviewNumbers.accepts(feedback("Your earlier tweet received 6,000 views.", ids = listOf("subject", "p0")), packet))
        assertFalse(BriefReviewNumbers.accepts(feedback("Your earlier tweet received 1,200 views.", ids = listOf("subject", "p0")), packet))
    }

    @Test fun typedFactsAndCodecRoundTripUseTheAppLocale() {
        for ((language, expected) in listOf("en-US" to "1,200 views", "fr-FR" to "1\u202f200 vues", "de-DE" to "1.200 Aufrufe")) {
            val input = input(language)
            val result = BriefCoachGeneration.Success(feedback("{{stat:performance:views}}; {{stat:performance:rate}}."), true)
            val restored = BriefCoachResultCodec.decode(BriefCoachResultCodec.encode(result), input)
            assertEquals(result, restored)
            val displayed = BriefReviewCopy.clean(restored.feedback, input, TestBriefStrings(Locale.forLanguageTag(language))).possibleExplanation
            assertTrue("$language: $displayed", displayed.contains(expected))
            assertFalse(displayed.contains("{{"))
            assertFalse(BriefReviewMeasurements.render("{{stat:history_comparison:views}}", input, TestBriefStrings(Locale.forLanguageTag(language))).contains("{{"))
        }
    }
    @Test fun spanishClaimsCannotBypassMeasurementOrSourceValidation() {
        val strict = input("es-ES").packet(cloud = true)
        for (claim in listOf("999 visualizaciones", "999 seguidores", "999 respuestas", "999 interacciones públicas",
            "999 me gusta", "999 retuits", "999 tuits citados", "999 horas", "visualizaciones: 999",
            "1 visualización", "1 seguidor", "1 respuesta", "1 interacción pública", "1 republicación", "1 cita", "1 impresión")) {
            assertFalse(claim, BriefReviewNumbers.accepts(feedback("Recibiste $claim."), strict))
        }
        assertTrue(BriefReviewNumbers.accepts(feedback("Recibiste {{stat:performance:views}}."), strict))
        val legacy = strict.copy(allowLegacyMeasurements = true)
        assertTrue(BriefReviewNumbers.accepts(feedback("Recibiste 1.200 visualizaciones y 12 me gusta."), legacy))
        assertFalse(BriefReviewNumbers.accepts(feedback("Recibiste 12 visualizaciones y 1.200 me gusta."), legacy))
        assertFalse(BriefReviewNumbers.accepts(feedback("Tu tuit anterior recibió 1.200 visualizaciones.", ids = listOf("subject", "p0")), legacy))
        assertTrue(BriefReviewNumbers.accepts(feedback("Tu tuit anterior recibió 6.000 visualizaciones.", ids = listOf("subject", "p0")), legacy))
    }
}
