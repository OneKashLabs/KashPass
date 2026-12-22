package org.onekash.kashpass.vault.generate

/**
 * The words [PasswordGenerator] draws from: the Electronic Frontier Foundation's long word list,
 * one word a line, credited in NOTICE. [WordListTest] checks it against EFF's file.
 */
internal object WordList {

    /** The number of words, for [GeneratorOptions.bits] without reading the list. */
    const val SIZE = 7_776

    // A path from the root: R8 can rename the package, which a relative path would follow.
    private const val PATH = "org/onekash/kashpass/vault/generate/eff_large_wordlist.txt"

    val words: List<String> by lazy {
        val stream = checkNotNull(WordList::class.java.classLoader?.getResourceAsStream(PATH)) { "no word list" }
        stream.bufferedReader(Charsets.US_ASCII).useLines { it.toList() }.also { check(it.size == SIZE) { "word list has ${it.size} words" } }
    }
}
