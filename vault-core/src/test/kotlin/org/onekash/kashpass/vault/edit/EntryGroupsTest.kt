package org.onekash.kashpass.vault.edit

import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.Uuids
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.edit.EditFixtures.NOW
import org.onekash.kashpass.vault.edit.EditFixtures.T0
import org.onekash.kashpass.vault.edit.EditFixtures.doc
import org.onekash.kashpass.vault.edit.EditFixtures.entry
import org.onekash.kashpass.vault.edit.EditFixtures.entryElement
import org.onekash.kashpass.vault.edit.EditFixtures.group
import org.onekash.kashpass.vault.edit.EditFixtures.id
import org.onekash.kashpass.vault.edit.EditFixtures.reopened
import org.onekash.kashpass.vault.edit.EditFixtures.time
import org.onekash.kashpass.vault.edit.EditFixtures.uuid
import org.onekash.kashpass.vault.edit.EditFixtures.xml

class EntryGroupsTest {

    private val binMeta = "<RecycleBinEnabled>True</RecycleBinEnabled><RecycleBinUUID>${uuid(30)}</RecycleBinUUID>"

    private fun vault(minor: Int = 0) = doc(
        group(10, "Email", entry(1, "Mail") + entry(2, "Other")) +
            group(11, "Work", entry(4, "Desk") + group(12, "Travel", "")) +
            group(30, "Recycle Bin", entry(3, "Gone") + group(31, "Old", ""), icon = 43),
        meta = binMeta,
        minor = minor,
    )

    private fun groupElement(document: VaultDocument, n: Int) = DocumentIds.groups(document).getValue(id(n))
    private fun root(document: VaultDocument) = document.rootGroup.element
    private val newId = UUID(0, 77)

    @Test
    fun `a new group goes last under the top level with its times, icon and element order`() {
        val document = vault()
        val before = xml(document)
        val added = EntryGroups.add(document, "  Holidays ", NOW, newId)
        assertEquals(newId.toString(), added.groupId)
        val g = root(reopened(added.document)).children("Group").last()
        assertEquals(
            listOf(
                "UUID", "Name", "Notes", "IconID", "Times", "IsExpanded", "DefaultAutoTypeSequence", "EnableAutoType", "EnableSearching", "LastTopVisibleEntry",
            ),
            g.elements().map { it.name },
        )
        fun text(name: String) = g.child(name)!!.text()
        assertEquals(listOf("Holidays", "", "48", "True", "", "Null", "Null", Uuids.format(Uuids.ZERO)), listOf("Name", "Notes", "IconID", "IsExpanded", "DefaultAutoTypeSequence", "EnableAutoType", "EnableSearching", "LastTopVisibleEntry").map(::text))
        for (name in listOf("CreationTime", "LastModificationTime", "LastAccessTime", "ExpiryTime", "LocationChanged")) assertEquals(NOW, time(g, name), name)
        assertEquals("False", g.child("Times")!!.child("Expires")!!.text())
        assertEquals("1", g.child("Times")!!.child("UsageCount")!!.text())
        assertEquals("True", root(added.document).child("IsExpanded")!!.text())
        assertEquals(root(document).child("Times")?.text(), root(added.document).child("Times")?.text(), "the top level keeps its times")
        assertEquals(before, xml(document), "the input document is unchanged")
        assertEquals(0, reopened(added.document).kdbxMinor)
    }

    @Test
    fun `the name of a group below the top level gives that group`() {
        val document = vault()
        for (name in listOf("Work", " work ", "WORK\u0001")) {
            val added = EntryGroups.add(document, name, NOW)
            assertSame(document, added.document, name)
            assertEquals(id(11), added.groupId)
        }
    }

    @Test
    fun `a nested group's name and the recycle bin's name make a new group`() {
        for (name in listOf("Travel", "Work / Travel", "Recycle Bin", "Root")) {
            val added = EntryGroups.add(vault(), name, NOW, newId)
            assertEquals(newId.toString(), added.groupId, name)
            assertEquals(4, root(added.document).children("Group").size, name)
        }
    }

    @Test
    fun `a name is cleaned before it is trimmed, and one with nothing left is refused`() {
        assertEquals("Travel", EntryGroups.cleanName("\u0001 Travel "))
        assertEquals("A / B", EntryGroups.cleanName("A / B"))
        for (name in listOf("", "  ", "\u0001", "\u0001 \u0001")) {
            assertNull(EntryGroups.cleanName(name))
            assertFailsWith<IllegalArgumentException> { EntryGroups.add(vault(), name, NOW) }
        }
    }

    @Test
    fun `a move changes only the entry's group and its location time`() {
        val document = vault()
        val before = xml(document)
        val moved = EntryGroups.move(document, id(1), id(11), NOW)
        assertEquals(id(1), moved.entryId)
        assertEquals(before, xml(document), "the input document is unchanged")
        val back = reopened(moved.document)
        val work = groupElement(back, 11)
        assertEquals(listOf(uuid(4), uuid(1)), work.children("Entry").map { it.child("UUID")!!.text() })
        assertEquals(listOf("Entry", "Entry", "Group"), work.elements().map { it.name }.filter { it == "Entry" || it == "Group" })
        val e = entryElement(back, 1)
        assertEquals(NOW, time(e, "LocationChanged"))
        for (name in listOf("LastModificationTime", "LastAccessTime")) assertEquals(T0, time(e, name), name)
        assertEquals("3", e.child("Times")!!.child("UsageCount")!!.text())
        assertEquals(0, e.child("History")?.children("Entry").orEmpty().size)
        assertNull(e.child("PreviousParentGroup"), "a 4.0 save has no PreviousParentGroup")
        for (n in listOf(10, 11)) for (name in listOf("LastModificationTime", "LastAccessTime")) assertEquals(T0, time(groupElement(back, n), name), "$n $name")
    }

    @Test
    fun `a move in a 4_1 save records the group the entry left`() {
        val first = EntryGroups.move(vault(minor = 1), id(1), id(11), NOW).document
        assertEquals(uuid(10), entryElement(reopened(first), 1).child("PreviousParentGroup")!!.text())
        val second = EntryGroups.move(first, id(1), null, NOW).document
        assertEquals(listOf(uuid(11)), entryElement(second, 1).children("PreviousParentGroup").map { it.text() })
        assertSame(root(second), entryElement(second, 1).parent)
    }

    @Test
    fun `a move to the entry's own group gives the same document`() {
        val document = vault()
        assertSame(document, EntryGroups.move(document, id(1), id(10), NOW).document)
        val top = EntryGroups.move(document, id(1), null, NOW).document
        assertSame(top, EntryGroups.move(top, id(1), null, NOW).document)
    }

    @Test
    fun `moves into and out of the recycle bin and unknown ids are refused`() {
        for (target in listOf(id(30), id(31), "no-such-group")) assertFailsWith<IllegalArgumentException>(target) { EntryGroups.move(vault(), id(1), target, NOW) }
        for (e in listOf(id(3), "no-such-entry")) assertFailsWith<IllegalArgumentException>(e) { EntryGroups.move(vault(), e, id(10), NOW) }
    }

    @Test
    fun `the id returned names the moved entry when another entry has its UUID`() {
        val document = doc(group(10, "A", entry(1, "first") + entry(1, "second")) + group(11, "B", ""))
        val moved = EntryGroups.move(document, id(1), id(11), NOW)
        assertEquals("first", EntryEdits.draftOf(moved.document, moved.entryId)!!.title)
    }

    @Test
    fun `an entry's place tells the top level from the recycle bin`() {
        val top = EntryGroups.move(vault(), id(1), null, NOW).document
        assertEquals(Place.InGroup(null), EntryGroups.placeOf(top, id(1)))
        assertEquals(Place.InGroup(id(10)), EntryGroups.placeOf(vault(), id(1)))
        assertEquals(Place.InRecycleBin, EntryGroups.placeOf(vault(), id(3)))
        assertNull(EntryGroups.placeOf(vault(), "no-such-entry"))
    }
}
