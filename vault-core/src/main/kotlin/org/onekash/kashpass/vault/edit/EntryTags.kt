package org.onekash.kashpass.vault.edit

import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.GroupView
import org.onekash.kashpass.vault.doc.Tags
import org.onekash.kashpass.vault.doc.VaultDocument

/**
 * Reads and cleans entry tags. Two tags are the same only when every character is; tags sort
 * ignoring case. [EntryTagsTest] pins each rule.
 */
object EntryTags {

    /** The characters that separate tags, so no tag holds one. */
    const val SEPARATORS = Tags.SEPARATORS

    /**
     * Returns the tags in [text]: split at [SEPARATORS], without the characters XML 1.0 forbids,
     * trimmed, with no empty tags.
     */
    fun clean(text: String): List<String> = Tags.split(withoutForbidden(text))

    /** Returns the distinct tags of the entries outside the recycle bin, sorted. */
    fun of(document: VaultDocument): List<String> = sorted(
        DocumentIds.groups(document).values
            .filter { !EntryEdits.inRecycleBin(document, it) }
            .flatMap { GroupView(it, document).entries() }
            .flatMap { it.tags },
    )

    /** Returns [tags] without duplicates, sorted. */
    internal fun sorted(tags: List<String>): List<String> = tags.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER.thenBy { it })
}
