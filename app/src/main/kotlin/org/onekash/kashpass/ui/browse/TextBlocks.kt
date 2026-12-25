package org.onekash.kashpass.ui.browse

import java.text.BreakIterator
import java.util.Locale

/**
 * Splits a file's text into the blocks the viewer lays out one at a time, so a long file or a long
 * line is never one text layout. A line ends at CRLF, CR or LF. A block holds at most [MAX_LINES]
 * lines and [MAX_CHARS] characters. Its lines are joined with LF, since a text layout starts no new
 * line at a CR. A longer line continues in the next block, cut after its last space there, or when
 * a run of [WORD] characters has none, before a whole character.
 */
internal object TextBlocks {

    const val MAX_LINES = 50
    const val MAX_CHARS = 2_000

    /** How far back a cut looks for a space. */
    const val WORD = 200

    /** Returns the blocks of [text] in order; none for an empty text. */
    fun of(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val blocks = ArrayList<String>()
        val block = StringBuilder()
        var lines = 0
        fun flush() {
            blocks += block.toString()
            block.clear()
            lines = 0
        }
        fun add(from: Int, to: Int) {
            if (lines == MAX_LINES || lines > 0 && block.length + 1 + (to - from) > MAX_CHARS) flush()
            if (lines > 0) block.append('\n')
            block.append(text, from, to)
            lines++
        }
        var start = 0
        while (true) {
            var end = start
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            while (end - start > MAX_CHARS) {
                val cut = cut(text, start + MAX_CHARS)
                add(start, cut)
                start = cut
            }
            add(start, end)
            if (end == text.length) break
            start = if (text.startsWith("\r\n", end)) end + 2 else end + 1
        }
        flush()
        return blocks
    }

    // Returns where to end a block at or before [limit].
    private fun cut(text: String, limit: Int): Int {
        for (i in limit downTo limit - WORD) if (text[i - 1] == ' ' || text[i - 1] == '\t') return i
        // The text around the cut is enough to find where a character starts. One longer than
        // that, as combining marks can make, is cut between two code points.
        val from = limit - WORD
        val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text.substring(from, minOf(limit + WORD, text.length))) }
        val before = if (characters.isBoundary(WORD)) WORD else characters.preceding(WORD)
        if (before > 0) return from + before
        return if (text[limit - 1].isHighSurrogate() && text[limit].isLowSurrogate()) limit - 1 else limit
    }
}
