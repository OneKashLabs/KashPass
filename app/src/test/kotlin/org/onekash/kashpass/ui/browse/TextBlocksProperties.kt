package org.onekash.kashpass.ui.browse

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.onekash.kashpass.vault.testing.PropertyRuns

/** Texts of long lines, line endings, accents, joined emoji and lone surrogates, cut in blocks. */
class TextBlocksProperties {

    private val UNITS = listOf("a", "word ", "\t", "\n", "\r", "\r\n", "e\u0301", "\u0301", "\u0301\uDB40\uDD00", "\uD83D\uDD11", "\uD83D\uDC69\u200D\uD83D\uDCBB", "\u0645", "\uD83D", "\uDD11", "\u4E2D")

    private val texts: Arb<String> = arbitrary { rs ->
        val r = rs.random
        buildString { repeat(r.nextInt(0, 12)) { append(UNITS.random(r).repeat(if (r.nextInt(3) == 0) r.nextInt(1, 3_000) else r.nextInt(1, 60))) } }
    }

    // Between two blocks a line either ended or was cut; the source text says which.
    @Test
    fun `the blocks hold every line in order, are bounded and split no character pair`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(1_000), texts) { text ->
            val blocks = TextBlocks.of(text)
            blocks.forEach {
                assertTrue(it.length <= TextBlocks.MAX_CHARS)
                assertTrue(it.count { c -> c == '\n' } < TextBlocks.MAX_LINES)
            }
            val source = text.replace("\r\n", "\n").replace('\r', '\n')
            var at = 0
            blocks.forEachIndexed { i, block ->
                assertTrue("block $i", source.startsWith(block, at))
                at += block.length
                if (i == blocks.lastIndex) return@forEachIndexed
                if (source[at] == '\n') at++ else assertFalse("block $i ends inside a pair", source[at - 1].isHighSurrogate() && source[at].isLowSurrogate())
            }
            assertEquals(source.length, at)
        }
    }
}
