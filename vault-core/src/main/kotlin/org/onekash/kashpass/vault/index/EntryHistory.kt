package org.onekash.kashpass.vault.index

import java.time.Instant
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.EntryParts
import org.onekash.kashpass.vault.doc.EntryView
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.doc.VaultDocument

/**
 * A password an entry had, as stored: a field reference is not looked up. [until] is when it was
 * replaced, or null when the file has no readable time for that.
 */
class PreviousPassword(val password: ProtectedText, val until: Instant?) {
    override fun toString() = "PreviousPassword(until=$until)"
}

/** Reads what an entry held before, from its history. [EntryHistoryTest] pins each rule. */
object EntryHistory {

    /**
     * Returns the passwords [entryId] had before its current one, the last replaced first, each
     * once with its latest use. Empty passwords and the current one are left out. A password lasts
     * until the last modification of the version after it; versions follow each other by that time,
     * those without a readable one first, and the current version is the last. Empty for an
     * unknown entry.
     */
    fun previousPasswords(document: VaultDocument, entryId: String): List<PreviousPassword> {
        val entry = DocumentIds.entries(document)[entryId] ?: return emptyList()
        val versions = EntryParts.history(entry).map { EntryView(it, document) }.sortedBy { it.modified ?: Instant.MIN } + EntryView(entry, document)
        val passwords = versions.map(::passwordOf)
        val current = passwords.last()
        return (versions.size - 2 downTo 0)
            .filter { !passwords[it].isEmpty && passwords[it] != current }
            .map { PreviousPassword(passwords[it], versions[it + 1].modified) }
            .distinctBy { it.password }
    }

    private fun passwordOf(version: EntryView): ProtectedText = when (val value = version.fields().lastOrNull { it.key == "Password" }?.value) {
        is FieldText.Protected -> value.value
        is FieldText.Plain -> ProtectedText.of(value.text)
        null -> ProtectedText.of("")
    }
}
