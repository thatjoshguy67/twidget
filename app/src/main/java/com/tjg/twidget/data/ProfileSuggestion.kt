package com.tjg.twidget.data

/** A spelling hint, never a verified profile or a source of account stats. */
internal data class ProfileSuggestion(
    val id: String,
    val username: String,
    val name: String,
    val avatar: String,
) {
    companion object {
        private val idPattern = Regex("[1-9][0-9]{0,19}")
        private val handlePattern = Regex("[A-Za-z0-9_]{1,15}")

        fun from(id: String, username: String, name: String, avatar: String): ProfileSuggestion? {
            if (!idPattern.matches(id) || !handlePattern.matches(username)) return null
            return ProfileSuggestion(id, username, name.trim().take(100).ifBlank { username },
                avatar.takeIf { it.startsWith("https://pbs.twimg.com/") }.orEmpty())
        }
    }
}
