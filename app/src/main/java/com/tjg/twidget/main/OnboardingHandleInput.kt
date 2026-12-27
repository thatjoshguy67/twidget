package com.tjg.twidget.main

import java.util.Locale

/** X handles are case-insensitive identities; misspellings must not resolve to a different account. */
internal object OnboardingHandleInput {
    const val MAX_INPUT_LENGTH = 512
    private val handle = Regex("[a-z0-9_]{1,15}")

    private val post = Regex(
        """https://(?:(?:www|mobile)\.)?(?:x|twitter)\.com/([a-z0-9_]{1,15}|i/web)/status/([1-9][0-9]{0,19})/?(?:[?#]\S*)?""",
        RegexOption.IGNORE_CASE,
    )

    data class Lookup(val username: String, val postId: String? = null)

    // Only extract a handle and ID. Never fetch a user-supplied URL or forward share parameters.
    fun lookup(input: String): Lookup? {
        val value = input.trim()
        if (isValid(value)) return Lookup(normalize(value))
        val match = post.matchEntire(value) ?: return null
        val owner = normalize(match.groupValues[1])
        return Lookup(if (owner == "i" || owner == "i/web") "" else owner, match.groupValues[2])
    }

    fun normalize(input: String): String = input.trim().trimStart('@').trim().lowercase(Locale.ROOT)

    fun isValid(input: String): Boolean = handle.matches(normalize(input))

    fun sameAccount(first: String, second: String): Boolean {
        val normalized = normalize(first)
        return handle.matches(normalized) && normalized == normalize(second)
    }
}
