package org.onekash.kashpass.vault.edit

import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.otp.OtpChange
import org.onekash.kashpass.vault.otp.OtpSpec

/**
 * The five standard fields of an entry as the editor holds them, what the edit does to its
 * one-time code fields ([otp]; [EntryEdits.edit] says which fields), and its [tags], null to leave
 * them as they are.
 */
class EntryDraft(
    val title: String,
    val userName: String,
    val password: ProtectedText,
    val url: String,
    val notes: String,
    val otp: OtpChange = OtpChange.Keep,
    val tags: List<String>? = null,
) {
    override fun toString() = "EntryDraft(****)"
}

/** Outcome of [EntryEdits.edit]. */
sealed interface EditResult {
    /** Nothing differs from the entry; nothing changes and nothing needs saving. */
    data object Unchanged : EditResult

    /** The entry is missing from the document (deleted in another app). */
    data object EntryNotFound : EditResult

    /** The edited document; the session's document is untouched. */
    class Changed(val document: org.onekash.kashpass.vault.doc.VaultDocument) : EditResult
}

/** Outcome of [EntryEdits.add]: the document with the new entry and the entry's id in the index. */
class Added(val document: org.onekash.kashpass.vault.doc.VaultDocument, val entryId: String)

/**
 * A group an entry can go into. [label] is the path below the top level, and [depth] counts its
 * groups: 0 for the top level, 1 for a group directly below it.
 */
data class GroupChoice(val id: String, val label: String, val depth: Int) {
    val isTopLevel: Boolean get() = depth == 0
}

/**
 * An entry's one-time code before an edit: [spec] is the code KashPass shows (null when the
 * entry has none or its fields give none), [replaces] the older key fields with a value that a
 * new key removes ([EntryEdits.edit]), and [hasKeyFields] true when any field that
 * [OtpChange.Remove] deletes exists.
 */
class OtpCurrent(val spec: OtpSpec?, val replaces: List<String>, val hasKeyFields: Boolean)
