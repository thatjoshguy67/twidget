package com.tjg.twidget.main

import com.tjg.twidget.data.ProfileSuggestion
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class OnboardingHandleInputTest {
    private fun suggest(input: String, local: Sequence<String>, saved: List<String>,
                        ranked: List<String> = emptyList()): String? {
        fun user(value: String) = ProfileSuggestion.from("123", value.trimStart('@'), "Name", "")
        return OnboardingHandleInput.profileSuggestion(input, local.mapNotNull(::user), saved,
            ranked.mapNotNull(::user))?.username
    }

    @Test fun optionalAndRepeatedPrefixesProduceTheSameLookup() {
        for (input in listOf("Example_Name", "@Example_Name", "@@Example_Name", "  @Example_Name  ")) {
            assertEquals("example_name", OnboardingHandleInput.normalize(input))
            assertTrue(OnboardingHandleInput.isValid(input))
        }
    }

    @Test fun fullLengthHandlesArePreservedWithTheirPrefix() {
        val name = "Abcdefghijklmno"
        assertEquals(15, name.length)
        assertTrue(("@" + name).length < OnboardingHandleInput.MAX_INPUT_LENGTH)
        assertEquals("abcdefghijklmno", OnboardingHandleInput.normalize("@$name"))
        assertTrue(OnboardingHandleInput.isValid("@$name"))
        assertFalse(OnboardingHandleInput.isValid(name + "p"))
    }

    @Test fun comparisonAcceptsCaseVariantsButNeverDifferentAccounts() {
        assertTrue(OnboardingHandleInput.sameAccount("@Example_Name", "example_name"))
        assertFalse(OnboardingHandleInput.sameAccount("example_name2", "example_name"))
        assertFalse(OnboardingHandleInput.sameAccount("", "@"))
        for (input in listOf("", "@", "first last", "name@example.com", "example-name", "éxample")) {
            assertFalse(input, OnboardingHandleInput.isValid(input))
        }
    }

    @Test fun oneNearbySpellingCanBeOfferedButNeverCountsAsTheSameAccount() {
        val known = sequenceOf("@example", "EXAMPLE", "other_name")
        for (typo in listOf("exampel", "exanple", "exampl", "exmple", "examplee", "eexample")) {
            assertEquals(typo, "example", suggest(typo, known, emptyList()))
            assertFalse(OnboardingHandleInput.sameAccount(typo, "example"))
        }
    }

    @Test fun skipAmbiguousSavedInvalidShortAndDistantSuggestions() {
        fun local(vararg names: String) = suggest("example", names.asSequence(), listOf("@ExampLe1"))
        assertNull(local("example1"))
        assertNull(local("example", "examp-e", "exmapel", "examples123"))
        assertNull(local("example2", "example3"))
        assertNull(suggest("user", sequenceOf("user1"), emptyList()))
        assertNull(suggest("user1", sequenceOf("user"), emptyList()))
        assertNull(local())
    }

    @Test fun peopleResultsWorkOnFirstSetupAndKeepSearchOrderAndCasing() {
        val ranked = listOf("unrelated", "wikipdeia", "Wikipedia", "wikipdeix")
        assertEquals("Wikipedia", suggest("wikipdeia", emptySequence(), emptyList(), ranked))
        assertEquals("wikipdeix", suggest("wikipdeia", sequenceOf("wikipdeiz"),
            listOf("@Wikipedia"), ranked))
        assertEquals("Example", suggest("exampel", sequenceOf("Example"), emptyList(),
            listOf("exampel", "x", "example?", "exampel!", "distant")))
        assertNull(suggest("user", emptySequence(), emptyList(), listOf("user1")))
    }

    @Test fun lookupNormalizationDoesNotDependOnThePhoneLocale() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("initial_i", OnboardingHandleInput.normalize("@INITIAL_I"))
        } finally { Locale.setDefault(original) }
    }
}
