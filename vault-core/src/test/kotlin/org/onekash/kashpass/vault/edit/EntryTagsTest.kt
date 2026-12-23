package org.onekash.kashpass.vault.edit

import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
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

class EntryTagsTest {

    private fun tagged(tags: String, minor: Int = 0) = doc(group(10, "G", entry(1, "Bank", extra = "<Tags>$tags</Tags>")), minor = minor)

    private fun with(document: VaultDocument, tags: List<String>?, title: String? = null): EntryDraft {
        val d = EntryEdits.draftOf(document, id(1))!!
        return EntryDraft(title ?: d.title, d.userName, d.password, d.url, d.notes, tags = tags)
    }

    private fun stored(document: VaultDocument) = entryElement(document, 1).child("Tags")?.text()

    private fun edited(document: VaultDocument, tags: List<String>?, title: String? = null) =
        assertIs<EditResult.Changed>(EntryEdits.edit(document, id(1), with(document, tags, title), NOW)).document

    @Test
    fun `the draft holds the entry's tags without exact duplicates, sorted ignoring case`() {
        assertEquals(listOf("a", "B", "Work", "work"), EntryEdits.draftOf(tagged("work; B,,a ;Work;a"), id(1))!!.tags)
        assertEquals(emptyList(), EntryEdits.draftOf(doc(group(10, "G", entry(1, "Bank"))), id(1))!!.tags)
    }

    @Test
    fun `changed tags are saved like a changed field, with the old ones in the history`() {
        val document = tagged("old")
        val back = reopened(edited(document, listOf("travel", "Bank")))
        val e = entryElement(back, 1)
        assertEquals("Bank;travel", e.child("Tags")!!.text())
        assertEquals(NOW, time(e, "LastModificationTime"))
        assertEquals(NOW, time(e, "LastAccessTime"))
        assertEquals("4", e.child("Times")!!.child("UsageCount")!!.text())
        val item = e.child("History")!!.children("Entry").single()
        assertEquals("old", item.child("Tags")!!.text())
        assertEquals(T0, time(item, "LastModificationTime"))
        assertEquals("old", stored(document), "the input document is unchanged")
        assertEquals(0, back.kdbxMinor, "entry tags alone keep KDBX 4.0")
    }

    @Test
    fun `the same tags in another order, or none given, change nothing and keep the stored text`() {
        val document = tagged("work; Bank;Work")
        for (tags in listOf(null, listOf("Bank", "Work", "work"), listOf("work", "Bank", "Work", "work"))) {
            assertEquals(EditResult.Unchanged, EntryEdits.edit(document, id(1), with(document, tags), NOW))
            assertEquals("work; Bank;Work", stored(edited(document, tags, title = "New title")))
        }
        assertEquals("Bank;Work", stored(edited(document, listOf("Bank", "Work"))), "a spelling the user removed goes")
    }

    @Test
    fun `clearing the tags leaves the element empty`() {
        assertEquals("", stored(edited(tagged("old"), emptyList())))
    }

    @Test
    fun `an entry without a Tags element gets one before PreviousParentGroup and Times`() {
        val plain = edited(doc(group(10, "G", entry(1, "Bank"))), listOf("new"))
        val names = entryElement(plain, 1).elements().map { it.name }
        assertEquals("Times", names[names.indexOf("Tags") + 1])
        val moved = edited(doc(group(10, "G", entry(1, "Bank").replaceFirst("<Times>", "<PreviousParentGroup>${uuid(9)}</PreviousParentGroup><Times>")), minor = 1), listOf("new"))
        val movedNames = entryElement(moved, 1).elements().map { it.name }
        assertEquals("PreviousParentGroup", movedNames[movedNames.indexOf("Tags") + 1])
    }

    @Test
    fun `tag text is split and cleaned before it is trimmed`() {
        assertEquals(listOf("a", "b c", "d"), EntryTags.clean("a, b c;;d , "))
        assertEquals(listOf("Travel"), EntryTags.clean("\u0001 Travel"))
        assertEquals(emptyList(), EntryTags.clean("\u0001 \u0001"))
        assertEquals("a;b;c", stored(edited(tagged("x"), listOf("c", "a,b", "\u0001", " "))))
    }

    @Test
    fun `a new entry gets the draft's tags`() {
        val document = doc(group(10, "G", ""))
        val start = EntryEdits.newDraft(document, org.onekash.kashpass.vault.doc.ProtectedText.of(""))
        val added = EntryEdits.add(document, id(10), EntryDraft("T", start.userName, start.password, "", "", tags = listOf("b", "a")), NOW)
        assertEquals(listOf("a", "b"), EntryEdits.draftOf(reopened(added.document), added.entryId)!!.tags)
    }

    @Test
    fun `the vault's tags come from current entries outside the recycle bin`() {
        val old = entry(1, "older", extra = "<Tags>history</Tags>").replace("<History />", "")
        val document = doc(
            group(10, "G", entry(1, "A", history = old, extra = "<Tags>work;B</Tags>") + entry(2, "C", extra = "<Tags>Work;B</Tags>")).replaceFirst("<IconID>", "<Tags>group</Tags><IconID>") +
                group(30, "Recycle Bin", entry(3, "Gone", extra = "<Tags>gone</Tags>"), icon = 43),
            meta = "<RecycleBinEnabled>True</RecycleBinEnabled><RecycleBinUUID>${uuid(30)}</RecycleBinUUID>",
        )
        assertEquals(listOf("B", "Work", "work"), EntryTags.of(document))
    }

    @Test
    fun `the draft of an unknown entry is null`() = assertNull(EntryEdits.draftOf(tagged("a"), "no-such-entry"))
}
