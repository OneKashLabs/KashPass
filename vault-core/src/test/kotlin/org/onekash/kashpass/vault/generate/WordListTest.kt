package org.onekash.kashpass.vault.generate

import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class WordListTest {

    private val words = WordList.words

    @Test
    fun `the list is EFF's long list without its dice numbers`() {
        // EFF's file numbers the words 11111 to 66666 with the digits 1 to 6, as five dice.
        val numbered = words.withIndex().joinToString("") { (i, word) ->
            val dice = i.toString(6).padStart(5, '0').map { it + 1 }.joinToString("")
            "$dice\t$word\n"
        }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(numbered.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }
        assertEquals("addd35536511597a02fa0a9ff1e5284677b8883b83e986e43f15a3db996b903e", sha256)
    }

    @Test
    fun `the words are unique and use lower case letters and hyphens`() {
        assertEquals(7_776, words.toSet().size)
        assertTrue(words.all { it.matches(Regex("[a-z-]+")) })
    }

    @Test
    fun `no hyphenated word splits into listed words, so two draws never read the same`() {
        val all = words.toSet()
        assertEquals(emptyList(), words.filter { '-' in it && it.split('-').all(all::contains) })
    }
}
