package org.onekash.kashpass.vault.generate

import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** What a generated password is made of. [id] is the stored form and never changes. */
enum class GeneratorKind(val id: String) { CHARACTERS("characters"), WORDS("words") }

/** A set of characters a password can draw from. [id] is the stored form and never changes. */
enum class CharacterSet(val id: String, val characters: String) {
    UPPER("upper", "ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
    LOWER("lower", "abcdefghijklmnopqrstuvwxyz"),
    DIGITS("digits", "0123456789"),

    /** No brackets of any kind, '-', '_' or space. */
    SYMBOLS("symbols", "!\"#$%&'*+,./:;=?@\\^`|~"),
}

/** What stands between two words. [id] is the stored form and never changes. */
enum class WordSeparator(val id: String, val character: Char) {
    HYPHEN("hyphen", '-'),
    DOT("dot", '.'),
    UNDERSCORE("underscore", '_'),
    SPACE("space", ' '),
}

/** How hard a password is to guess, from its bits. */
enum class Strength {
    WEAK, STRONG, VERY_STRONG;

    companion object {
        /** Returns the strength for [bits]: strong from 64, very strong from 100. */
        fun of(bits: Int): Strength = when {
            bits < 64 -> WEAK
            bits < 100 -> STRONG
            else -> VERY_STRONG
        }
    }
}

/**
 * The choices [PasswordGenerator] works from. [length], [sets] and [avoidLookAlikes] apply to
 * [GeneratorKind.CHARACTERS], the rest to [GeneratorKind.WORDS]. Refuses a length outside
 * [LENGTHS], a word count outside [WORD_COUNTS] and an empty [sets].
 */
data class GeneratorOptions(
    val kind: GeneratorKind = GeneratorKind.CHARACTERS,
    val length: Int = 20,
    val sets: Set<CharacterSet> = setOf(CharacterSet.UPPER, CharacterSet.LOWER, CharacterSet.DIGITS),
    /** Leaves out the characters of [LOOK_ALIKES]. */
    val avoidLookAlikes: Boolean = false,
    val words: Int = 5,
    val separator: WordSeparator = WordSeparator.HYPHEN,
    /** Starts each word with a capital letter. */
    val capitalize: Boolean = true,
    /** Puts one digit at the end of one word. */
    val addNumber: Boolean = false,
) {
    init {
        require(length in LENGTHS) { "length must be in $LENGTHS" }
        require(words in WORD_COUNTS) { "words must be in $WORD_COUNTS" }
        require(sets.isNotEmpty()) { "no character set" }
    }

    /** Returns these options with the length nearest to [length] in [LENGTHS]. */
    fun withLength(length: Int) = copy(length = length.coerceIn(LENGTHS))

    /** Returns these options with the word count nearest to [words] in [WORD_COUNTS]. */
    fun withWords(words: Int) = copy(words = words.coerceIn(WORD_COUNTS))

    /** Returns these options with [set] switched; the last set stays on. */
    fun toggling(set: CharacterSet) = if (sets == setOf(set)) this else copy(sets = if (set in sets) sets - set else sets + set)

    /** The characters of each chosen set, without the look-alikes when they are avoided. */
    internal val alphabets: List<String>
        get() = sets.map { set -> if (avoidLookAlikes) set.characters.filterNot { it in LOOK_ALIKES } else set.characters }

    /**
     * The log2 of the number of passwords these options can give, each equally likely (RFC 4086,
     * section 8.1).
     */
    val bits: Double
        get() = when (kind) {
            GeneratorKind.CHARACTERS -> characterBits(length, alphabets.map { it.length })
            // A digit has ten values and as many places as there are words.
            GeneratorKind.WORDS -> words * log2(WordList.SIZE.toDouble()) + if (addNumber) log2(10.0 * words) else 0.0
        }

    val roundedBits: Int get() = bits.roundToInt()

    companion object {
        val LENGTHS = 8..64
        val WORD_COUNTS = 3..10
        const val LOOK_ALIKES = "O0Il1|"
    }
}

/**
 * Returns the log2 of the number of strings of [length] characters that hold at least one
 * character of each of the disjoint sets with [sizes] characters: all strings, less those missing
 * a set, by inclusion and exclusion.
 */
internal fun characterBits(length: Int, sizes: List<Int>): Double {
    val all = sizes.sum()
    var share = 0.0
    for (missing in 0 until (1 shl sizes.size)) {
        val left = all - sizes.filterIndexed { i, _ -> missing shr i and 1 == 1 }.sum()
        val sign = if (missing.countOneBits() % 2 == 0) 1 else -1
        share += sign * (left.toDouble() / all).pow(length)
    }
    return length * log2(all.toDouble()) + log2(share)
}
