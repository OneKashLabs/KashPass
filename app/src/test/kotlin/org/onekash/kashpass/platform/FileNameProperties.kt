package org.onekash.kashpass.platform

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.lang.Character.getType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.onekash.kashpass.vault.testing.PropertyRuns

/** File names of any whole characters, as [shownName] shows them. */
class FileNameProperties {

    private val HIDDEN = listOf(0x00, 0x0A, 0x200B, 0x200E, 0x202E, 0x2066, 0x2028, 0x3164, 0xFE0F, 0xFEFF, 0xE0061)
    private val SPACES = listOf(0x20, 0xA0, 0x2003, 0x2800, 0x3000)

    private val names: Arb<String> = arbitrary { rs ->
        val r = rs.random
        buildString {
            repeat(if (r.nextInt(3) == 0) r.nextInt(200, 400) else r.nextInt(0, 30)) {
                appendCodePoint(
                    when (r.nextInt(8)) {
                        0 -> HIDDEN.random(r)
                        1 -> SPACES.random(r)
                        2 -> r.nextInt(0x110000).let { if (it in 0xD800..0xDFFF) 0xFFFD else it }
                        3 -> 0x1F511
                        else -> r.nextInt('a'.code, 'z'.code + 1)
                    },
                )
            }
        }
    }

    @Test
    fun `a shown name is bounded, holds no hidden character or uneven space, and shows as itself`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(5_000), names) { name ->
            val shown = shownName(name)
            assertTrue(shown.length <= 255)
            assertEquals(shown, shownName(shown))
            assertEquals(shown.trim(), shown)
            assertFalse(shown.contains("  "))
            assertTrue("half a character", shown.codePoints().noneMatch { it in 0xD800..0xDFFF })
            val types = shown.codePoints().toArray().map { getType(it).toByte() }
            assertTrue(types.none { it == Character.CONTROL || it == Character.FORMAT || it == Character.LINE_SEPARATOR || it == Character.PARAGRAPH_SEPARATOR })
            assertTrue(shown.codePoints().toArray().none { it in HIDDEN || it in SPACES && it != 0x20 })
        }
    }

    @Test
    fun `hidden characters put anywhere in a name change nothing`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(2_000), names, arbitrary { it.random.nextInt() }) { name, seed ->
            val r = kotlin.random.Random(seed)
            val spread = buildString { name.codePoints().forEach { c -> if (r.nextInt(4) == 0) appendCodePoint(HIDDEN.random(r)); appendCodePoint(c) } }
            assertEquals(shownName(name), shownName(spread))
        }
    }
}
