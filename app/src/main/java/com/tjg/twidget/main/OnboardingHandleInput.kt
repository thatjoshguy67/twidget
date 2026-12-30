package com.tjg.twidget.main

import com.tjg.twidget.data.ProfileSuggestion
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

    // Use X's ordering for People results. Local matches have no ranking,
    // so require a unique spelling there. Neither source establishes identity.
    fun profileSuggestion(
        input: String,
        candidates: Sequence<ProfileSuggestion>,
        saved: List<String>,
        ranked: List<ProfileSuggestion>,
    ): ProfileSuggestion? {
        val typed = normalize(input)
        if (!handle.matches(typed) || typed.length < 5) return null
        val existing = saved.map(::normalize).toSet()
        fun close(profile: ProfileSuggestion): Boolean {
            val name = normalize(profile.username)
            return name.length >= 5 && handle.matches(name) && name !in existing && oneEditApart(typed, name)
        }
        return ranked.firstOrNull(::close)
            ?: candidates.filter(::close).distinctBy { normalize(it.username) }.singleOrNull()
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
