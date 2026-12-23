package org.onekash.kashpass.vault.edit

import java.time.Instant
import java.util.UUID
import org.onekash.kashpass.vault.doc.BinaryPool
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.GroupView
import org.onekash.kashpass.vault.doc.KdbxTime
import org.onekash.kashpass.vault.doc.Uuids
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.xml.XmlElement

/**
 * How [EntryDelete.delete] treats an entry; the app reads it before a delete to confirm a permanent
 * one.
 */
enum class DeleteKind {
    /** Moved to the recycle bin. */
    TO_RECYCLE_BIN,

    /** Removed with its history; irreversible. */
    PERMANENT,
}

/** Outcome of [EntryDelete.delete]. */
class Deleted(val document: VaultDocument, val kind: DeleteKind)

/**
 * Deletes entries: to the recycle bin when it is enabled and the entry is outside it, permanently
 * otherwise. Works on a copy; the input document is never changed. [DeleteEntryTest] pins each
 * rule.
 */
object EntryDelete {

    private const val ICON_TRASH_BIN = 43

    /** Returns how [delete] deletes [entryId], or null when the entry is unknown. */
    fun kindOf(document: VaultDocument, entryId: String): DeleteKind? {
        val entry = DocumentIds.entries(document)[entryId] ?: return null
        val meta = document.meta
        if (!meta.recycleBinEnabled) return DeleteKind.PERMANENT
        return if (EntryEdits.inRecycleBin(document, entry.parent!!)) DeleteKind.PERMANENT else DeleteKind.TO_RECYCLE_BIN
    }

    /**
     * Deletes [entryId]. To the bin: the entry moves to the end of the recycle bin (created under
     * the top level when the vault has none, or its group is gone), LocationChanged becomes [now],
     * PreviousParentGroup records its old group when the save writes KDBX 4.1
     * ([VaultDocument.savedMinor]), and the entry's and every ancestor group's LastAccessTime
     * becomes [now] and their UsageCount goes up by one; no history snapshot, LastModificationTime
     * unchanged.
     * Permanently: the entry and its history go and one DeletedObject is added; a save drops the
     * attachments left without a reference ([BinaryPool.rebuild]). Returns null for an unknown
     * entry.
     */
    fun delete(document: VaultDocument, entryId: String, now: Instant): Deleted? {
        val kind = kindOf(document, entryId) ?: return null
        val copy = document.copy()
        val entry = DocumentIds.entries(copy).getValue(entryId)
        val parent = entry.parent!!
        if (kind == DeleteKind.PERMANENT) {
            val uuid = entry.child("UUID")?.text()
            HistoryTrim.removeSubtree(copy, parent, entry)
            // DeletedObjects goes in Root, beside the root group.
            val root = copy.rootGroup.element.parent!!
            val deleted = root.child("DeletedObjects") ?: XmlElement("DeletedObjects").also { root.append(it) }
            deleted.append(element("DeletedObject", leaf("UUID", uuid.orEmpty()), leaf("DeletionTime", KdbxTime.format(now))))
            return Deleted(copy, kind)
        }
        val bin = recycleBin(copy, now)
        relocate(copy, entry, bin, now)
        touch(entry, now, modified = false)
        var group: XmlElement? = bin
        while (group != null && group.name == "Group") {
            touch(group, now, modified = false)
            group = group.parent
        }
        return Deleted(copy, kind)
    }

    // The enabled recycle bin, created when it is missing.
    private fun recycleBin(document: VaultDocument, now: Instant): XmlElement {
        val root = document.rootGroup.element
        val uuid = document.meta.recycleBinUuid
        DocumentIds.groups(document).values.firstOrNull { it !== root && uuid != null && GroupView(it, document).uuid == uuid }?.let { return it }
        val id = UUID.randomUUID()
        val bin = newGroup(id, "Recycle Bin", ICON_TRASH_BIN, now, usageCount = 0, allows = "False")
        root.append(bin)
        val meta = document.xml.root.child("Meta") ?: XmlElement("Meta").also { document.xml.root.insert(0, it) }
        setLeaf(meta, "RecycleBinUUID", Uuids.format(id))
        return bin
    }
}
