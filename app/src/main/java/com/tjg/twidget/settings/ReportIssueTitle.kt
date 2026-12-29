package com.tjg.twidget.settings

private val sentenceEnd = Regex("""[.!?…](?=\s|$)|[。！？]""")
private val spaces = Regex("""\s+""")

/** Keep the symptom from each dashboard line and leave retry instructions in the body. */
internal fun reportIssueTitle(location: String?, message: String): String {
    val symptoms = message.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
        .map { line -> sentenceEnd.find(line)?.let { line.take(it.range.first) } ?: line }
        .filter { it.isNotBlank() }.distinct().joinToString(" / ")
    val title = listOfNotNull(location, symptoms.ifBlank { message }).joinToString(" — ")
        .replace(spaces, " ").trim()
    // Both the composer and the report service count UTF-16 code units.
    if (title.length <= 120) return title
    val prefix = title.take(119).dropLastWhile { it.isHighSurrogate() }
    val space = prefix.lastIndexOf(' ')
    return (if (space >= 90) prefix.take(space) else prefix).trimEnd() + "…"
}
