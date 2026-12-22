package org.onekash.kashpass.vault.generate

import java.security.SecureRandom
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PasswordGeneratorTest {

    private val lettersAndDigits = ('A'..'Z') + ('a'..'z') + ('0'..'9')
    private val everySet = CharacterSet.entries.toSet()
    private val inWords = GeneratorOptions(kind = GeneratorKind.WORDS)

    @Test
    fun `the default is 20 characters of upper case, lower case and digits`() {
        val password = PasswordGenerator.generate(GeneratorOptions())
        assertEquals(20, password.size)
        assertTrue(password.all { it in lettersAndDigits }, String(password))
    }

    @Test
    fun `the length and the sets are honored, and each set shows up in every password`() {
        for (length in listOf(8, 20, 64)) for (mask in 1 until 16) {
            val sets = CharacterSet.entries.filterIndexed { i, _ -> mask shr i and 1 == 1 }.toSet()
            repeat(200) {
                val password = PasswordGenerator.generate(GeneratorOptions(length = length, sets = sets))
                assertEquals(length, password.size)
                assertTrue(password.all { c -> sets.any { c in it.characters } }, String(password))
                assertTrue(sets.all { set -> password.any { it in set.characters } }, "$sets in ${String(password)}")
            }
        }
    }

    @Test
    fun `symbols are KeePass 2's special set`() {
        assertEquals("!\"#\$%&'*+,./:;=?@\\^`|~", CharacterSet.SYMBOLS.characters)
    }

    @Test
    fun `avoiding look-alikes leaves out exactly those characters`() {
        val seen = (1..2_000).flatMap { PasswordGenerator.generate(GeneratorOptions(length = 64, sets = everySet, avoidLookAlikes = true)).toList() }.toSet()
        assertEquals(everySet.flatMap { it.characters.toList() }.toSet() - "O0Il1|".toSet(), seen)
    }

    @Test
    fun `every allowed character is equally likely with a seeded source`() {
        val seeded = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) }
        // 99.9% critical value of chi-square for 25 degrees of freedom (26 characters - 1).
        assertTrue(chiSquare(seeded, setOf(CharacterSet.LOWER)) < 52.7)
    }

    @Test
    fun `every allowed character is equally likely with the real source`() {
        // A bound a fair source exceeds with probability below 1e-9 for 83 degrees of freedom, so
        // this test does not flake. At 64 characters fewer than one draw in 300 misses a set, which
        // moves the counts far less than the bound.
        assertTrue(chiSquare(SecureRandom(), everySet) < 190.0)
    }

    @Test
    fun `a draw that misses a set is drawn again whole`() {
        val seeded = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(7L) }
        val options = GeneratorOptions(length = 8, sets = everySet)
        val draws = 40_000
        val digits = (1..draws).sumOf { PasswordGenerator.generate(options, seeded).count(Char::isDigit) } / (8.0 * draws)
        // The digits' share over every password that has all four sets, from a full count by how
        // many characters each set gives. Filling in the missing sets instead gives about 0.161.
        val sizes = CharacterSet.entries.map { it.characters.length }
        var all = 0.0
        var digitCount = 0.0
        for (a in 1..5) for (b in 1..5) for (d in 1..5) {
            val s = 8 - a - b - d
            if (s < 1) continue
            val counts = listOf(a, b, d, s)
            val ways = factorial(8) / counts.fold(1.0) { p, n -> p * factorial(n) }
            val passwords = ways * counts.indices.fold(1.0) { p, i -> p * Math.pow(sizes[i].toDouble(), counts[i].toDouble()) }
            all += passwords
            digitCount += passwords * d
        }
        assertEquals(digitCount / all / 8, digits, 0.003)
    }

    private fun factorial(n: Int) = (1..n).fold(1.0) { p, i -> p * i }

    @Test
    fun `words come from the list, joined by the separator, with capitals`() {
        val list = WordList.words.toSet()
        for (separator in WordSeparator.entries.filter { it != WordSeparator.HYPHEN }) for (count in 3..10) {
            val password = String(PasswordGenerator.generate(inWords.copy(words = count, separator = separator)))
            val parts = password.split(separator.character)
            assertEquals(count, parts.size, password)
            assertTrue(parts.all { it[0].isUpperCase() && it.replaceFirstChar(Char::lowercase) in list }, password)
        }
    }

    @Test
    fun `without capitals the words are as listed`() {
        val password = String(PasswordGenerator.generate(inWords.copy(separator = WordSeparator.SPACE, capitalize = false)))
        assertTrue(password.split(' ').all { it in WordList.words }, password)
    }

    @Test
    fun `a number is one digit at the end of any one word`() {
        val places = HashSet<Int>()
        val digits = HashSet<Char>()
        repeat(500) {
            val password = String(PasswordGenerator.generate(inWords.copy(separator = WordSeparator.DOT, addNumber = true)))
            assertEquals(1, password.count { it.isDigit() }, password)
            val parts = password.split('.')
            places += parts.indexOfFirst { it.last().isDigit() }
            digits += password.first { it.isDigit() }
        }
        assertEquals((0..4).toSet(), places)
        assertEquals(('0'..'9').toSet(), digits)
    }

    @Test
    fun `the words are drawn from the whole list`() {
        val seen = HashSet<String>()
        repeat(12_000) { seen += String(PasswordGenerator.generate(inWords.copy(words = 10, separator = WordSeparator.SPACE, capitalize = false))).split(' ') }
        // 120,000 fair draws leave any of the 7,776 words out with probability below 0.002.
        assertTrue(seen.size >= WordList.words.size - 1, "${seen.size}")
    }

    private fun chiSquare(random: SecureRandom, sets: Set<CharacterSet>): Double {
        val alphabet = sets.flatMap { it.characters.toList() }
        val counts = HashMap<Char, Int>()
        repeat(4_000) {
            for (c in PasswordGenerator.generate(GeneratorOptions(length = 64, sets = sets), random)) counts.merge(c, 1, Int::plus)
        }
        assertEquals(alphabet.toSet(), counts.keys)
        val expected = 4_000 * 64.0 / alphabet.size
        return counts.values.sumOf { (it - expected) * (it - expected) / expected }
    }
}
