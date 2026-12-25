package org.onekash.kashpass.ui.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBlocksTest {

    private fun assertBounded(blocks: List<String>) = blocks.forEach {
        assertTrue(it.length <= TextBlocks.MAX_CHARS)
        assertTrue(it.count { c -> c == '\n' } < TextBlocks.MAX_LINES)
    }

    @Test
    fun `an empty text has no blocks`() = assertEquals(emptyList<String>(), TextBlocks.of(""))

    @Test
    fun `lines end at CRLF, CR and LF, and are joined with LF`() {
        assertEquals(listOf("a\nb\nc\nd"), TextBlocks.of("a\r\nb\rc\nd"))
        assertEquals(listOf("a\n\nb\n"), TextBlocks.of("a\r\rb\r"))
        assertEquals(listOf("a\n\nb"), TextBlocks.of("a\n\r\nb"))
        assertEquals(listOf("\n"), TextBlocks.of("\n"))
    }

    @Test
    fun `a block ends after 50 lines or before 2,000 characters are passed`() {
        val lines = List(120) { "line $it" }
        assertEquals(lines.chunked(50).map { it.joinToString("\n") }, TextBlocks.of(lines.joinToString("\r\n")))
        val long = List(5) { "$it".repeat(999) }
        assertEquals(listOf(long[0] + "\n" + long[1], long[2] + "\n" + long[3], long[4]), TextBlocks.of(long.joinToString("\n")))
    }

    @Test
    fun `a longer line is split, never inside a surrogate pair`() {
        assertEquals(listOf("a".repeat(2_000)), TextBlocks.of("a".repeat(2_000)))
        val key = "\uD83D\uDD11"
        val text = "a" + key.repeat(1_500)
        val blocks = TextBlocks.of(text)
        assertEquals(text, blocks.joinToString(""))
        assertEquals(listOf(1_999, 1_002), blocks.map { it.length })
        assertBounded(blocks)
    }

    @Test
    fun `a longer line is cut after a space, or before a whole character`() {
        val words = "word ".repeat(1_000).trimEnd()
        val blocks = TextBlocks.of("x$words")
        assertEquals("x$words", blocks.joinToString(""))
        assertTrue(blocks.dropLast(1).all { it.endsWith(" ") })
        assertBounded(blocks)
        // The combining accent stays with its letter.
        val accents = "a" + "e\u0301".repeat(1_500)
        val cut = TextBlocks.of(accents)
        assertEquals(accents, cut.joinToString(""))
        assertTrue(cut.none { it.startsWith("\u0301") })
        // More accents on one letter than a block holds.
        val stacked = "e" + "\u0301".repeat(5_000)
        assertEquals(stacked, TextBlocks.of(stacked).joinToString(""))
        assertBounded(TextBlocks.of(stacked))
    }

    @Test
    fun `the blocks hold every character but the line endings`() {
        val random = java.util.Random(1)
        repeat(200) {
            val text = buildString { repeat(random.nextInt(9_000)) { append(if (random.nextInt(40) == 0) "\r\n"[random.nextInt(2)] else 'a' + random.nextInt(26)) } }
            val blocks = TextBlocks.of(text)
            assertBounded(blocks)
            assertEquals(text.filter { it != '\r' && it != '\n' }, blocks.joinToString("").replace("\n", ""))
        }
    }
}
