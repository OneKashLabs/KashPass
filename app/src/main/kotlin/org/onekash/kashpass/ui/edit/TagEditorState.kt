package org.onekash.kashpass.ui.edit

import org.onekash.kashpass.vault.edit.EntryTags

/**
 * The editor's tags: those [applied] to the entry, the vault's [known] ones, and the text of the
 * open tag field ([input], null while it is closed). The entry gets a tag the vault has in
 * the vault's spelling, and never a second one that differs only by case. [TagEditorStateTest]
 * pins each rule.
 */
data class TagEditorState(
    val applied: List<String> = emptyList(),
    val known: List<String> = emptyList(),
    val input: String? = null,
) {
    /**
     * The known tags the entry doesn't have that match [input]: those starting with it, then those
     * containing it.
     */
    val suggestions: List<String>
        get() {
            val typed = input?.trim() ?: return emptyList()
            val (first, rest) = known.filterNot(applied::has).partition { it.startsWith(typed, ignoreCase = true) }
            return first + rest.filter { it.contains(typed, ignoreCase = true) }
        }

    /** The tag [input] would create, or null when it is blank or the tag exists. */
    val creates: String?
        get() = input?.let(EntryTags::clean)?.firstOrNull()?.takeIf { !known.has(it) && !applied.has(it) }

    /** Opens the field, empty. */
    fun open() = copy(input = input ?: "")

    /**
     * Takes the field's text: each tag a separator ends is added, and the rest stays. Does nothing
     * while the field is closed ([EditorViewModel.typeGroupName] has the reason).
     */
    fun typed(text: String): TagEditorState {
        if (input == null) return this
        val parts = text.split(*EntryTags.SEPARATORS.toCharArray())
        val added = parts.dropLast(1).fold(this) { state, part -> state.add(part) }
        return added.copy(input = if (parts.size == 1) text else parts.last().trimStart())
    }

    /** Adds the tags in [text]; the field stays as it is. */
    fun add(text: String): TagEditorState = EntryTags.clean(text).fold(this) { state, tag ->
        if (state.applied.has(tag)) return@fold state
        val spelling = state.known.firstOrNull { it == tag } ?: state.known.firstOrNull { it.equals(tag, ignoreCase = true) } ?: tag
        state.copy(applied = state.applied + spelling)
    }

    fun remove(tag: String) = copy(applied = applied - tag)

    /** Adds what the field holds and closes it. */
    fun commit(): TagEditorState = add(input.orEmpty()).cancel()

    /** Closes the field and drops its text. */
    fun cancel() = copy(input = null)

    // Leaves the tags and the typed text out, so a log or crash message holds none.
    override fun toString() = "TagEditorState(applied=${applied.size}, open=${input != null})"
}

private fun List<String>.has(tag: String) = any { it.equals(tag, ignoreCase = true) }
