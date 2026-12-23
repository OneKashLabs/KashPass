package org.onekash.kashpass.vault.index

import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.edit.EditFixtures.doc
import org.onekash.kashpass.vault.edit.EditFixtures.group
import org.onekash.kashpass.vault.edit.EditFixtures.id
import org.onekash.kashpass.vault.edit.EditFixtures.string
import org.onekash.kashpass.vault.edit.EditFixtures.times
import org.onekash.kashpass.vault.edit.EditFixtures.uuid

class EntryHistoryTest {

    private fun day(n: Int): Instant = Instant.parse("2026-01-%02dT00:00:00Z".format(n))

    private fun version(password: String?, modified: Instant?, protected: Boolean = true) =
        "<Entry><UUID>${uuid(1)}</UUID>${if (modified == null) "" else times(modified)}${string("Title", "t")}" +
            (password?.let { string("Password", it, protected) } ?: "") + "</Entry>"

    private fun vault(current: String, vararg history: String): VaultDocument =
        doc(group(10, "G", current.replace("</Entry>", "<History>${history.joinToString("")}</History></Entry>")))

    private fun passwords(document: VaultDocument) =
        EntryHistory.previousPasswords(document, id(1)).map { it.password.reveal() to it.until }

    @Test
    fun `passwords come newest first, each with the time it was replaced`() {
        val document = vault(version("now", day(9)), version("one", day(1)), version("two", day(3)), version("three", day(5)))
        assertEquals(listOf("three" to day(9), "two" to day(5), "one" to day(3)), passwords(document))
    }

    @Test
    fun `versions with one password give one row, replaced when the password changed`() {
        val document = vault(version("now", day(9)), version("a", day(1)), version("a", day(3)), version("now", day(5)))
        assertEquals(listOf("a" to day(5)), passwords(document))
    }

    @Test
    fun `a password used twice shows its latest use`() {
        val document = vault(version("now", day(9)), version("a", day(1)), version("b", day(3)), version("a", day(5)))
        assertEquals(listOf("a" to day(9), "b" to day(5)), passwords(document))
    }

    @Test
    fun `the current password and empty ones are left out`() {
        val document = vault(version("now", day(9)), version("now", day(1)), version("", day(3)), version(null, day(4)))
        assertEquals(emptyList(), passwords(document))
        assertEquals(listOf("old" to day(9)), passwords(vault(version("", day(9)), version("old", day(1)))))
    }

    @Test
    fun `history is read by time, not by place, with unreadable times first`() {
        val document = vault(version("now", day(9)), version("three", day(5)), version("x", null), version("one", day(1)))
        assertEquals(listOf("three" to day(9), "one" to day(5), "x" to day(1)), passwords(document))
    }

    @Test
    fun `every History block counts`() {
        val blocks = listOf(version("one", day(1)) + version("three", day(5)), version("two", day(3))).joinToString("") { "<History>$it</History>" }
        val document = doc(group(10, "G", version("now", day(9)).replace("</Entry>", "$blocks</Entry>")))
        assertEquals(listOf("three" to day(9), "two" to day(5), "one" to day(3)), passwords(document))
    }

    @Test
    fun `the current version is last whatever its time, and its unreadable time gives no date`() {
        assertEquals(listOf("late" to day(2)), passwords(vault(version("now", day(2)), version("late", day(8)))))
        assertEquals(listOf("old" to null), passwords(vault(version("now", null), version("old", day(1)))))
    }

    @Test
    fun `a password stored in clear or as a reference is listed as stored`() {
        val document = vault(version("now", day(9)), version("clear", day(1), protected = false), version("{REF:P@I:00}", day(2), protected = false))
        val found = EntryHistory.previousPasswords(document, id(1))
        assertEquals(listOf("{REF:P@I:00}", "clear"), found.map { it.password.reveal() })
        assertFalse(found.toString().contains("clear"))
    }

    @Test
    fun `an entry without history or an unknown entry has none`() {
        assertTrue(EntryHistory.previousPasswords(vault(version("now", day(1))), id(1)).isEmpty())
        assertTrue(EntryHistory.previousPasswords(vault(version("now", day(1))), "no-such-entry").isEmpty())
    }
}
