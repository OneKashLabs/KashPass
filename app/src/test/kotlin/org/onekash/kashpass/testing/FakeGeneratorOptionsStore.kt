package org.onekash.kashpass.testing

import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.generate.GeneratorOptionsStore

/** Shared fake of [GeneratorOptionsStore]: holds the options and lists each write in [writes]. */
class FakeGeneratorOptionsStore(var stored: GeneratorOptions = GeneratorOptions()) : GeneratorOptionsStore {
    val writes = mutableListOf<GeneratorOptions>()

    override fun read() = stored

    override fun write(options: GeneratorOptions) {
        writes += options
        stored = options
    }
}
