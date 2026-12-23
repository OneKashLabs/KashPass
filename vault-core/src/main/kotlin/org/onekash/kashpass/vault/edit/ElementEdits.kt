package org.onekash.kashpass.vault.edit

import org.onekash.kashpass.vault.doc.KdbxTime
import org.onekash.kashpass.vault.doc.Uuids
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.xml.XmlChars
import org.onekash.kashpass.vault.xml.XmlElement
import org.onekash.kashpass.vault.xml.XmlText
import java.time.Instant
import java.util.UUID

// Building and moving vault elements, shared by the edits. Each changes the tree it is given, so
// callers pass elements of a copy they own.

internal fun leaf(name: String, value: String) = XmlElement(name).apply { if (value.isNotEmpty()) append(XmlText(value)) }

internal fun element(name: String, vararg children: XmlElement) = XmlElement(name).apply { children.forEach(::append) }

internal fun setLeaf(parent: XmlElement, name: String, value: String) {
    val element = parent.child(name) ?: XmlElement(name).also { parent.append(it) }
    element.setText(value)
}

/** Returns the Times of a new object: every time [now], not expiring. */
internal fun newTimes(now: Instant, usageCount: Int): XmlElement {
    val time = KdbxTime.format(now)
    return element(
        "Times",
        leaf("CreationTime", time), leaf("LastModificationTime", time), leaf("LastAccessTime", time),
        leaf("ExpiryTime", time), leaf("Expires", "False"), leaf("UsageCount", usageCount.toString()), leaf("LocationChanged", time),
    )
}

/**
 * Returns a new group: every time [now], not expiring, expanded, [allows] for auto-type and
 * search ("Null" inherits), in the KDBX element order.
 */
internal fun newGroup(uuid: UUID, name: String, icon: Int, now: Instant, usageCount: Int, allows: String) = element(
    "Group",
    leaf("UUID", Uuids.format(uuid)), leaf("Name", name), XmlElement("Notes"), leaf("IconID", icon.toString()),
    newTimes(now, usageCount), leaf("IsExpanded", "True"), XmlElement("DefaultAutoTypeSequence"), leaf("EnableAutoType", allows),
    leaf("EnableSearching", allows), leaf("LastTopVisibleEntry", Uuids.format(Uuids.ZERO)),
)

private fun timesOf(element: XmlElement) = element.child("Times") ?: XmlElement("Times").also { element.append(it) }

/**
 * Counts a use of [element] at [now]: LastAccessTime, a UsageCount one higher (a missing or
 * unreadable one counts as 0) and, when [modified], LastModificationTime.
 */
internal fun touch(element: XmlElement, now: Instant, modified: Boolean) {
    val times = timesOf(element)
    val time = KdbxTime.format(now)
    if (modified) setLeaf(times, "LastModificationTime", time)
    setLeaf(times, "LastAccessTime", time)
    val count = times.child("UsageCount")?.text()?.trim()?.toULongOrNull() ?: 0UL
    setLeaf(times, "UsageCount", (count + 1UL).toString())
}

/** Adds [entry] to [group] after its entries and before its child groups. */
internal fun appendEntry(group: XmlElement, entry: XmlElement) {
    val lastEntry = group.children.indexOfLast { it is XmlElement && it.name == "Entry" }
    val firstGroup = group.children.indexOfFirst { it is XmlElement && it.name == "Group" }
    group.insert(if (lastEntry >= 0) lastEntry + 1 else if (firstGroup >= 0) firstGroup else group.children.size, entry)
}

/**
 * Moves [entry] of [document] to the end of [group]'s entries: LocationChanged becomes [now], and
 * PreviousParentGroup records the group it left when the save writes KDBX 4.1
 * ([VaultDocument.savedMinor]).
 */
internal fun relocate(document: VaultDocument, entry: XmlElement, group: XmlElement, now: Instant) {
    val parent = entry.parent!!
    parent.remove(entry)
    appendEntry(group, entry)
    if (document.savedMinor() >= 1) {
        val old = parent.child("UUID")?.text().orEmpty()
        entry.child("PreviousParentGroup")?.setText(old) ?: insertBefore(entry, leaf("PreviousParentGroup", old), "Times")
    }
    setLeaf(timesOf(entry), "LocationChanged", KdbxTime.format(now))
}

/** Inserts [child] before the first child of [parent] named in [names], or at the end. */
internal fun insertBefore(parent: XmlElement, child: XmlElement, vararg names: String) {
    val at = parent.children.indexOfFirst { it is XmlElement && it.name in names }
    parent.insert(if (at >= 0) at else parent.children.size, child)
}

/** Returns [text] without the characters XML 1.0 forbids. */
internal fun withoutForbidden(text: String): String {
    if (XmlChars.allValid(text)) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (XmlChars.isChar(cp)) out.appendCodePoint(cp)
        i += Character.charCount(cp)
    }
    return out.toString()
}
