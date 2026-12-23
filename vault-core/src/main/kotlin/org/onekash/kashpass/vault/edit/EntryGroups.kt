package org.onekash.kashpass.vault.edit

import java.time.Instant
import java.util.UUID
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.xml.XmlElement

/** Where an entry is. */
sealed interface Place {
    /** In the group [id], or at the top level when null. */
    data class InGroup(val id: String?) : Place

    data object InRecycleBin : Place
}

/** Outcome of [EntryGroups.add]: the document, and the id of the new or existing group. */
class GroupAdded(val document: VaultDocument, val groupId: String)

/** Outcome of [EntryGroups.move]: the document, and the entry's id in it. */
class Moved(val document: VaultDocument, val entryId: String)

/**
 * Returns the group directly below the top level named [name], ignoring case and surrounding
 * spaces, or null. The one rule for a name that is taken: [EntryGroups.add] and the editor use it.
 */
fun List<GroupChoice>.named(name: String): GroupChoice? =
    EntryGroups.cleanName(name)?.let { clean -> firstOrNull { it.depth == 1 && it.label.trim().equals(clean, ignoreCase = true) } }

/**
 * Creates top-level groups and moves entries between groups, on a copy of the document; the input
 * document is never changed. [EntryGroupsTest] pins each rule.
 */
object EntryGroups {

    private const val ICON_FOLDER = 48

    /** Returns [text] as a group name, or null when nothing is left of it. */
    fun cleanName(text: String): String? = withoutForbidden(text).trim().ifEmpty { null }

    /** Returns where [entryId] is, or null when it is unknown. */
    fun placeOf(document: VaultDocument, entryId: String): Place? {
        val group = DocumentIds.entries(document)[entryId]?.parent ?: return null
        return when {
            EntryEdits.inRecycleBin(document, group) -> Place.InRecycleBin
            group === document.rootGroup.element -> Place.InGroup(null)
            else -> Place.InGroup(DocumentIds.groups(document).entries.first { it.value === group }.key)
        }
    }

    /**
     * Adds a group named [name] ([cleanName]) as the last one below the top level: a new [uuid], a
     * folder icon, every time [now], not expiring, a usage count of 1, auto-type and search
     * settings inherited; the top level shows expanded and keeps its times. When a group there has
     * the name ([named]), nothing changes and that group's id is returned. Refuses a name with
     * nothing left after cleaning.
     */
    fun add(document: VaultDocument, name: String, now: Instant, uuid: UUID = UUID.randomUUID()): GroupAdded {
        val clean = requireNotNull(cleanName(name)) { "a group needs a name" }
        EntryEdits.groups(document).named(clean)?.let { return GroupAdded(document, it.id) }
        val copy = document.copy()
        val group = newGroup(uuid, clean, ICON_FOLDER, now, usageCount = 1, allows = "Null")
        val root = copy.rootGroup.element
        root.append(group)
        setLeaf(root, "IsExpanded", "True")
        return GroupAdded(copy, DocumentIds.groups(copy).entries.first { it.value === group }.key)
    }

    /**
     * Moves [entryId] to the end of the group [groupId] (the top level when null). Only the
     * entry's place, its LocationChanged and, in a KDBX 4.1 save, its PreviousParentGroup change:
     * no history item, no other time and no usage count. An entry already there gives [document]
     * itself. Refuses the recycle bin on either side.
     */
    fun move(document: VaultDocument, entryId: String, groupId: String?, now: Instant): Moved {
        requireNotNull(DocumentIds.entries(document)[entryId]) { "unknown entry" }.let {
            require(!EntryEdits.inRecycleBin(document, it.parent!!)) { "the entry is in the recycle bin" }
            if (it.parent === groupElement(document, groupId)) return Moved(document, entryId)
        }
        val copy = document.copy()
        val entry = DocumentIds.entries(copy).getValue(entryId)
        relocate(copy, entry, groupElement(copy, groupId), now)
        return Moved(copy, DocumentIds.entries(copy).entries.first { it.value === entry }.key)
    }

    // The group [id] names, the top level when null; refuses an unknown one and the recycle bin.
    private fun groupElement(document: VaultDocument, id: String?): XmlElement {
        if (id == null) return document.rootGroup.element
        val group = requireNotNull(DocumentIds.groups(document)[id]) { "unknown group" }
        require(!EntryEdits.inRecycleBin(document, group)) { "the group is in the recycle bin" }
        return group
    }
}
