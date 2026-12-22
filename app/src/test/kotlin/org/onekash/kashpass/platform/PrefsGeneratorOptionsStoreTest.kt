package org.onekash.kashpass.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.vault.generate.CharacterSet
import org.onekash.kashpass.vault.generate.GeneratorKind
import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.generate.WordSeparator
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsGeneratorOptionsStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences(PrefsGeneratorOptionsStore.FILE, Context.MODE_PRIVATE)
    private val store = PrefsGeneratorOptionsStore(context)

    @Test
    fun `a fresh install has the default options`() {
        assertEquals(GeneratorOptions(), store.read())
    }

    @Test
    fun `every choice reads back as written`() {
        val sets = (1 until 16).map { mask -> CharacterSet.entries.filterIndexed { i, _ -> mask shr i and 1 == 1 }.toSet() }
        val written = sets.map { GeneratorOptions(length = 33, sets = it, avoidLookAlikes = true) } +
            WordSeparator.entries.map { GeneratorOptions(GeneratorKind.WORDS, words = 9, separator = it, capitalize = false, addNumber = true) }
        for (options in written) {
            store.write(options)
            assertEquals(options, PrefsGeneratorOptionsStore(context).read())
        }
    }

    @Test
    fun `the file holds these keys and nothing else`() {
        store.write(GeneratorOptions(GeneratorKind.WORDS, words = 6, separator = WordSeparator.SPACE))
        assertEquals(
            mapOf(
                "kind" to "words", "length" to 20, "sets" to "upper,lower,digits", "avoid_look_alikes" to false,
                "words" to 6, "separator" to "space", "capitalize" to true, "add_number" to false,
            ),
            prefs.all,
        )
    }

    @Test
    fun `a value that can't be used falls back to that option's default, and the others are kept`() {
        store.write(GeneratorOptions(GeneratorKind.WORDS, length = 40, words = 8))
        prefs.edit().putString("kind", "sentences").putInt("length", 7).putString("sets", "").putString("separator", "tab").putString("words", "8").commit()
        assertEquals(GeneratorOptions(), store.read())
        prefs.edit().putInt("words", 8).putString("sets", "digits,runes").commit()
        assertEquals(GeneratorOptions(words = 8, sets = setOf(CharacterSet.DIGITS)), store.read())
    }
}
