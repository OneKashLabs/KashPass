package org.onekash.kashpass.vault.generate

import java.security.SecureRandom

/**
 * Generates passwords from [GeneratorOptions]. Keeps no state; the caller wipes the returned
 * array. Every draw is a [SecureRandom.nextInt], which rejects out-of-range draws instead of
 * taking a modulo, so every choice is equally likely. [PasswordGeneratorTest] pins the sets, the
 * words and the uniformity.
 */
object PasswordGenerator {

    fun generate(options: GeneratorOptions, random: SecureRandom = SecureRandom()): CharArray = when (options.kind) {
        GeneratorKind.CHARACTERS -> characters(options, random)
        GeneratorKind.WORDS -> words(options, random)
    }

    // A draw that misses a chosen set is thrown away whole. Putting a character of the missing set
    // into it would make some passwords likelier than others.
    private fun characters(options: GeneratorOptions, random: SecureRandom): CharArray {
        val alphabets = options.alphabets
        val all = alphabets.joinToString("")
        while (true) {
            val draw = CharArray(options.length) { all[random.nextInt(all.length)] }
            if (alphabets.all { set -> draw.any { it in set } }) return draw
            draw.fill('\u0000')
        }
    }

    private fun words(options: GeneratorOptions, random: SecureRandom): CharArray {
        val words = List(options.words) { WordList.words[random.nextInt(WordList.SIZE)] }
        val numbered = if (options.addNumber) random.nextInt(words.size) else -1
        val password = CharArray(words.sumOf { it.length } + words.size - 1 + if (options.addNumber) 1 else 0)
        var at = 0
        words.forEachIndexed { i, word ->
            if (i > 0) password[at++] = options.separator.character
            val start = at
            for (c in word) password[at++] = c
            if (options.capitalize) password[start] = password[start].uppercaseChar()
            if (i == numbered) password[at++] = '0' + random.nextInt(10)
        }
        return password
    }
}
