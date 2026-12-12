package com.tjg.twidget.ui

import android.icu.text.BreakIterator
import android.text.StaticLayout

internal data class TitleSegment(
    val start: Int,
    val end: Int,
    val x: Float,
    val baseline: Float,
    val sequence: Int,
)

/** Keep contextual letter forms and bidi runs together. Both renderers draw each segment in one call. */
internal fun StaticLayout.titleSegments(title: String): List<TitleSegment> = buildList {
    val byLine = title.any { it.isLetter() && Character.UnicodeScript.of(it.code) !in independentScripts }
    if (byLine) {
        for (line in 0 until lineCount) {
            val start = getLineStart(line)
            val end = getLineVisibleEnd(line)
            if (end > start) add(TitleSegment(start, end, getLineLeft(line), getLineBaseline(line).toFloat(), size))
        }
    } else {
        val boundaries = BreakIterator.getCharacterInstance().apply { setText(title) }
        var offset = boundaries.first()
        while (offset < title.length) {
            val next = boundaries.next()
            if (!title.substring(offset, next).all(Char::isWhitespace)) {
                val line = getLineForOffset(offset)
                add(TitleSegment(offset, next, getPrimaryHorizontal(offset), getLineBaseline(line).toFloat(), size))
            }
            offset = next
        }
    }
}

private val independentScripts = setOf(
    Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC,
    Character.UnicodeScript.HANGUL, Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
)
