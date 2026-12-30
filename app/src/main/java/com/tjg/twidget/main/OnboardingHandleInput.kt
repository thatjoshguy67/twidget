package com.tjg.twidget.main

import java.util.Locale

/** X handles are case-insensitive identities; misspellings must not resolve to a different account. */
internal object OnboardingHandleInput {
    const val MAX_INPUT_LENGTH = 64
    private val handle = Regex("[a-z0-9_]{1,15}")

    fun normalize(input: String): String = input.trim().trimStart('@').trim().lowercase(Locale.ROOT)

    fun isValid(input: String): Boolean = handle.matches(normalize(input))

    fun sameAccount(first: String, second: String): Boolean {
        val normalized = normalize(first)
        return handle.matches(normalized) && normalized == normalize(second)
    }

    // Only offer a unique, nearby spelling. Never use this for identity checks.
    fun suggestion(input: String, candidates: Sequence<String>, saved: List<String>): String? {
        val typed = normalize(input)
        if (!handle.matches(typed) || typed.length < 5) return null
        val existing = saved.map(::normalize).toSet()
        return candidates.map(::normalize)
            .filter { handle.matches(it) && it.length >= 5 && it !in existing }
            .distinct()
            .filter { oneEditApart(typed, it) }
            .singleOrNull()
    }

    private fun oneEditApart(a: String, b: String): Boolean {
        val i = a.commonPrefixWith(b).length
        return when (a.length - b.length) {
            1 -> a.removeRange(i, i + 1) == b
            -1 -> b.removeRange(i, i + 1) == a
            0 -> i < a.length && (a.substring(i + 1) == b.substring(i + 1) ||
                (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] &&
                    a.substring(i + 2) == b.substring(i + 2)))
            else -> false
        }
    }
}
