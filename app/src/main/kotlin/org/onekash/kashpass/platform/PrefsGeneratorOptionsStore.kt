package org.onekash.kashpass.platform

import android.content.Context
import androidx.core.content.edit
import org.onekash.kashpass.vault.generate.CharacterSet
import org.onekash.kashpass.vault.generate.GeneratorKind
import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.generate.GeneratorOptionsStore
import org.onekash.kashpass.vault.generate.WordSeparator

/**
 * Keeps the generator options in their own private preferences file, one key each, choices by
 * their id. [PrefsGeneratorOptionsStoreTest] pins the keys and values.
 */
class PrefsGeneratorOptionsStore(context: Context) : GeneratorOptionsStore {

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // Reads the values untyped: a typed read throws on a value of another type.
    override fun read(): GeneratorOptions {
        val stored = prefs.all
        val default = GeneratorOptions()
        val sets = (stored[SETS] as? String)?.split(',').orEmpty()
        return GeneratorOptions(
            kind = GeneratorKind.entries.firstOrNull { it.id == stored[KIND] } ?: default.kind,
            length = (stored[LENGTH] as? Int)?.takeIf { it in GeneratorOptions.LENGTHS } ?: default.length,
            sets = CharacterSet.entries.filter { it.id in sets }.toSet().ifEmpty { default.sets },
            avoidLookAlikes = stored[AVOID_LOOK_ALIKES] as? Boolean ?: default.avoidLookAlikes,
            words = (stored[WORDS] as? Int)?.takeIf { it in GeneratorOptions.WORD_COUNTS } ?: default.words,
            separator = WordSeparator.entries.firstOrNull { it.id == stored[SEPARATOR] } ?: default.separator,
            capitalize = stored[CAPITALIZE] as? Boolean ?: default.capitalize,
            addNumber = stored[ADD_NUMBER] as? Boolean ?: default.addNumber,
        )
    }

    override fun write(options: GeneratorOptions) = prefs.edit {
        putString(KIND, options.kind.id)
        putInt(LENGTH, options.length)
        putString(SETS, CharacterSet.entries.filter { it in options.sets }.joinToString(",") { it.id })
        putBoolean(AVOID_LOOK_ALIKES, options.avoidLookAlikes)
        putInt(WORDS, options.words)
        putString(SEPARATOR, options.separator.id)
        putBoolean(CAPITALIZE, options.capitalize)
        putBoolean(ADD_NUMBER, options.addNumber)
    }

    companion object {
        const val FILE = "kashpass_generator"
        private const val KIND = "kind"
        private const val LENGTH = "length"
        private const val SETS = "sets"
        private const val AVOID_LOOK_ALIKES = "avoid_look_alikes"
        private const val WORDS = "words"
        private const val SEPARATOR = "separator"
        private const val CAPITALIZE = "capitalize"
        private const val ADD_NUMBER = "add_number"

        /** Every key stored, for tests. */
        internal val KEYS = setOf(KIND, LENGTH, SETS, AVOID_LOOK_ALIKES, WORDS, SEPARATOR, CAPITALIZE, ADD_NUMBER)
    }
}
