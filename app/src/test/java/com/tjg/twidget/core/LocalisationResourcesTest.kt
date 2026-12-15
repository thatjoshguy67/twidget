package com.tjg.twidget.core

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class LocalisationResourcesTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    @Test fun packagedTranslationLanguagesAreRegistered() {
        val locales = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).getElementsByTagName("locale")
        val registered = (0 until locales.length).map {
            (locales.item(it) as Element).getAttribute("android:name").substringBefore('-')
        }.toSet()
        // A single accidental locale entry makes lint require the whole app in
        // that language, even when it is absent from the language pickers.
        res.listFiles { file -> file.isDirectory && file.name.matches(Regex("values-[a-z]{2,3}(?:-r[A-Z]{2})?")) }
            .orEmpty().forEach { folder ->
                val language = folder.name.removePrefix("values-").substringBefore('-')
                val hasTranslations = folder.listFiles { file -> file.extension == "xml" }.orEmpty().any { file ->
                    val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
                    root.getElementsByTagName("string").length > 0 || root.getElementsByTagName("plurals").length > 0
                }
                if (hasTranslations) assertTrue("Register $language before packaging translations", language in registered)
            }
    }
    private fun entries(language: String): Map<String, Element> = buildMap {
        val folder = File(res, if (language.isEmpty()) "values" else "values-$language")
        folder.listFiles { f -> f.extension == "xml" }.orEmpty().forEach { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
            for (index in 0 until nodes.length) {
                val item = nodes.item(index) as? Element ?: continue
                if (item.tagName in setOf("string", "plurals") && item.getAttribute("translatable") != "false") {
                    val key = item.getAttribute("name")
                    assertNull("Duplicate $language/$key", put(key, item))
                }
            }
        }
    }
    @Test fun sharedFeatureNamesAgreeAcrossEntryPoints() {
        val groups = listOf(
            listOf("interaction_likes", "likes", "compare_likes", "dashboard_likes", "media_likes"),
            listOf("interaction_replies", "review_replies", "brief_insight_replies", "dashboard_replies"),
            listOf("interaction_quotes", "brief_insight_quotes", "brief_metric_quote_tweets"),
            listOf("interaction_reposts", "compare_reposts", "brief_metric_retweets"),
            listOf("engagement_rate", "compare_engagement", "milestone_metric_engagement"),
            listOf("brief_setup_chatgpt", "brief_cloud_service_chatgpt"),
            listOf("brief_setup_openai", "brief_openai_api_key"),
            listOf("brief_title", "onboarding_ai_brief", "brief_summary_title_default"),
            listOf("review_title", "onboarding_ai_review"),
            listOf("top_followers", "top_followers_results_title", "top_followers_browser_title", "brief_content_top_followers"),
            listOf("daily_streak", "dashboard_tweet_streak", "brief_content_tweet_activity"),
            listOf("settings_analytics_import", "onboarding_import_title", "import_x_analytics"),
            listOf("open_post", "brief_action_open_tweet"),
        )
        val locales = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).getElementsByTagName("locale")
        for (i in 0 until locales.length) {
            val language = (locales.item(i) as Element).getAttribute("android:name")
            val strings = entries(if (language == "en") "" else language)
            for (group in groups) {
                val labels = group.map { strings.getValue(it).textContent.trim() }
                assertEquals("$language $group gave $labels", 1, labels.distinct().size)
            }
        }
    }

    @Test fun registeredLanguagesHaveValidResourcesAndMatchingFormatArguments() {
        val expected = entries("")
        val locales = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).getElementsByTagName("locale")
        for (i in 0 until locales.length) {
            val lang = (locales.item(i) as Element).getAttribute("android:name")
            if (lang == "en") continue
            val actual = entries(lang)
            assertEquals("$lang resources", expected.keys, actual.keys)
            val format = Regex("%(?:[0-9]+\\$)?[a-zA-Z]")
            for ((key, translated) in actual) {
                val original = expected.getValue(key)
                assertEquals("$lang/$key resource type", original.tagName, translated.tagName)
                assertEquals("$lang/$key arguments", format.findAll(original.textContent).map { it.value }.toSet(),
                    format.findAll(translated.textContent).map { it.value }.toSet())
                if (original.tagName == "plurals" && lang in setOf("ca", "es", "fr")) {
                    val items = translated.getElementsByTagName("item")
                    val quantities = (0 until items.length).map { (items.item(it) as Element).getAttribute("quantity") }
                    assertTrue("$lang/$key requires many and other", quantities.containsAll(listOf("many", "other")))
                }
            }
        }
    }
}
