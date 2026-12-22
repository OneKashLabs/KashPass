package org.onekash.kashpass.vault.generate

/** Remembers the options the last password was generated with; never a password. */
interface GeneratorOptionsStore {

    /** Returns the stored options, with the default for each one missing or unusable. */
    fun read(): GeneratorOptions

    fun write(options: GeneratorOptions)
}
