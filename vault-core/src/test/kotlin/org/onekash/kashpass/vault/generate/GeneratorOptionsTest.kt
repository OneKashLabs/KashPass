package org.onekash.kashpass.vault.generate

import kotlin.math.log2
import kotlin.math.pow
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class GeneratorOptionsTest {

    private val words = GeneratorOptions(kind = GeneratorKind.WORDS)

    @Test
    fun `the defaults are 20 characters of upper case, lower case and digits`() {
        val o = GeneratorOptions()
        assertEquals(GeneratorKind.CHARACTERS, o.kind)
        assertEquals(20, o.length)
        assertEquals(setOf(CharacterSet.UPPER, CharacterSet.LOWER, CharacterSet.DIGITS), o.sets)
        assertEquals(false, o.avoidLookAlikes)
        assertEquals(5, o.words)
        assertEquals(WordSeparator.HYPHEN, o.separator)
        assertEquals(true, o.capitalize)
        assertEquals(false, o.addNumber)
    }

    @Test
    fun `values out of range and an empty choice of sets are refused`() {
        for (n in listOf(-1, 0, 7, 65)) assertFailsWith<IllegalArgumentException> { GeneratorOptions(length = n) }
        for (n in listOf(-1, 0, 2, 11)) assertFailsWith<IllegalArgumentException> { GeneratorOptions(words = n) }
        assertFailsWith<IllegalArgumentException> { GeneratorOptions(sets = emptySet()) }
    }

    @Test
    fun `the changes the screen makes stay in range and keep one set`() {
        val o = GeneratorOptions()
        assertEquals(listOf(8, 12, 64), listOf(-1, 12, 100).map { o.withLength(it).length })
        assertEquals(listOf(3, 4, 10), listOf(-1, 4, 100).map { o.withWords(it).words })
        assertEquals(CharacterSet.entries.toSet(), o.toggling(CharacterSet.SYMBOLS).sets)
        val one = o.toggling(CharacterSet.UPPER).toggling(CharacterSet.LOWER)
        assertEquals(setOf(CharacterSet.DIGITS), one.sets)
        assertEquals(one, one.toggling(CharacterSet.DIGITS), "the last set stays on")
    }

    @Test
    fun `bits are log2 of the number of equally likely passwords`() {
        assertEquals(119.04, GeneratorOptions().bits, 0.01)
        assertEquals(64.62, words.bits, 0.01)
        assertEquals(70.27, words.copy(addNumber = true).bits, 0.01)
        assertEquals(words.bits, words.copy(capitalize = false, separator = WordSeparator.SPACE).bits, 0.0)
        assertEquals(20 * log2(26.0), GeneratorOptions(sets = setOf(CharacterSet.LOWER)).bits, 1e-9)
    }

    @Test
    fun `the character count equals a count of every password that has each set`() {
        for ((length, sizes) in listOf(4 to listOf(2, 3), 3 to listOf(1, 1, 1), 5 to listOf(1, 2, 1), 4 to listOf(3), 4 to listOf(1, 1, 1, 1))) {
            val setOfCharacter = sizes.flatMapIndexed { set, size -> List(size) { set } }
            val total = setOfCharacter.size.toDouble().pow(length).toInt()
            val counted = (0 until total).count { n ->
                var rest = n
                val seen = HashSet<Int>()
                repeat(length) {
                    seen += setOfCharacter[rest % setOfCharacter.size]
                    rest /= setOfCharacter.size
                }
                seen.size == sizes.size
            }
            assertEquals(log2(counted.toDouble()), characterBits(length, sizes), 1e-9, "length $length, sets $sizes")
        }
    }

    @Test
    fun `every choice of options has positive, finite bits`() {
        val setChoices = (1 until 16).map { mask -> CharacterSet.entries.filterIndexed { i, _ -> mask shr i and 1 == 1 }.toSet() }
        for (sets in setChoices) for (length in 8..64) for (avoid in listOf(true, false)) {
            val bits = GeneratorOptions(length = length, sets = sets, avoidLookAlikes = avoid).bits
            assertTrue(bits.isFinite() && bits > 0, "$sets $length $avoid: $bits")
        }
    }

    @Test
    fun `the strength follows the rounded bits`() {
        assertEquals(Strength.WEAK, Strength.of(63))
        assertEquals(Strength.STRONG, Strength.of(64))
        assertEquals(Strength.STRONG, Strength.of(99))
        assertEquals(Strength.VERY_STRONG, Strength.of(100))
        assertEquals(119, GeneratorOptions().roundedBits)
        assertEquals(65, words.roundedBits)
    }
}
