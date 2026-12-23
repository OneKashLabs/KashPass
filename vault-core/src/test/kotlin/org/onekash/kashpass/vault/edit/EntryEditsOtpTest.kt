package org.onekash.kashpass.vault.edit

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.doc.EntryView
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.edit.EditFixtures.NOW
import org.onekash.kashpass.vault.edit.EditFixtures.doc
import org.onekash.kashpass.vault.edit.EditFixtures.entry
import org.onekash.kashpass.vault.edit.EditFixtures.entryElement
import org.onekash.kashpass.vault.edit.EditFixtures.group
import org.onekash.kashpass.vault.edit.EditFixtures.id
import org.onekash.kashpass.vault.edit.EditFixtures.reopened
import org.onekash.kashpass.vault.edit.EditFixtures.string
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.otp.OtpAlgorithm
import org.onekash.kashpass.vault.otp.OtpChange
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.otp.OtpReading

class EntryEditsOtpTest {

    private val key = "JBSWY3DPEHPK3PXP"
    private val link = "otpauth://totp/x?secret=MZXW6YTBOI&amp;digits=8"

    private fun vault(extra: String) = doc(group(10, "G", entry(1, "Site", extra)))

    private fun setup(text: String) = assertIs<OtpInput.Valid>(OtpInput.parse(text)).setup

    private fun draft(document: VaultDocument, otp: OtpChange): EntryDraft {
        val d = EntryEdits.draftOf(document, id(1))!!
        return EntryDraft(d.title, d.userName, d.password, d.url, d.notes, otp)
    }

    // Key to (value, protected) for the entry's current fields.
    private fun fields(document: VaultDocument): Map<String, Pair<String, Boolean>> =
        EntryView(entryElement(document, 1), document).fields().associate { f ->
            f.key to when (val v = f.value) {
                is FieldText.Plain -> v.text to false
                is FieldText.Protected -> v.value.reveal() to true
            }
        }

    private fun historyCount(document: VaultDocument) = entryElement(document, 1).children("History").sumOf { it.children("Entry").size }

    private fun changed(document: VaultDocument, otp: OtpChange) =
        assertIs<EditResult.Changed>(EntryEdits.edit(document, id(1), draft(document, otp), NOW)).document

    @Test
    fun `set rewrites protected settings fields in clear and the file reopens`() {
        // KeePass 2's field dialog can protect any field; the settings are written in clear.
        val before = vault(
            string("TimeOtp-Secret-Base32", key, protected = true) + string("TimeOtp-Length", "8", protected = true) +
                string("TimeOtp-Period", "3600", protected = true) + string("Later", "after-secret", protected = true),
        )
        val after = changed(before, OtpChange.Set(setup(key).with(8, 3600, OtpAlgorithm.SHA1)))
        val reread = fields(reopened(after))
        assertEquals("8" to false, reread["TimeOtp-Length"])
        assertEquals("3600" to false, reread["TimeOtp-Period"])
        assertEquals("after-secret" to true, reread["Later"])
        assertEquals("pass1" to true, reread["Password"])
    }

    @Test
    fun `set writes the Base32 key protected and removes the older key fields`() {
        val before = vault(
            string("otp", link, protected = true) + string("TOTP Seed", "MZXW6YTBOI") + string("TOTP Settings", "30;6") +
                string("TimeOtp-Secret-Hex", "0102") + string("TimeOtp-Length", "8") + string("Other", "keep"),
        )
        val after = changed(before, OtpChange.Set(setup(key)))
        val f = fields(after)
        assertEquals(key to true, f["TimeOtp-Secret-Base32"])
        for (gone in listOf("otp", "TOTP Seed", "TOTP Settings", "TimeOtp-Secret-Hex", "TimeOtp-Length", "TimeOtp-Period", "TimeOtp-Algorithm")) assertNull(f[gone], gone)
        assertEquals("keep" to false, f["Other"])
        assertEquals(historyCount(before) + 1, historyCount(after))
        // The saved file reads back with the new code.
        val reread = reopened(after)
        val details = EditFixtures.index(reread).let { it.details(it.rows(VaultView.All, "").single().id)!! }
        assertEquals(setup(key).spec().code(1_766_000_000), assertIs<OtpReading.Code>(details.oneTimeCode).spec.code(1_766_000_000))
    }

    @Test
    fun `settings fields are written only when not the defaults, unprotected, with KeePass 2's names`() {
        val after = changed(vault(""), OtpChange.Set(setup(key).with(digits = 8, period = 60, algorithm = OtpAlgorithm.SHA512)))
        val f = fields(after)
        assertEquals("8" to false, f["TimeOtp-Length"])
        assertEquals("60" to false, f["TimeOtp-Period"])
        assertEquals("HMAC-SHA-512" to false, f["TimeOtp-Algorithm"])
        val defaults = changed(after, OtpChange.Set(setup(key)))
        val g = fields(defaults)
        assertNull(g["TimeOtp-Length"])
        assertNull(g["TimeOtp-Period"])
        assertNull(g["TimeOtp-Algorithm"])
    }

    @Test
    fun `a link's secret is written as the link gives it`() {
        val after = changed(vault(""), OtpChange.Set(setup("otpauth://totp/x?secret=jbswy3dpehpk3pxp====")))
        assertEquals("jbswy3dpehpk3pxp====" to true, fields(after)["TimeOtp-Secret-Base32"])
    }

    @Test
    fun `setting what the entry already holds changes nothing`() {
        val before = vault(string("TimeOtp-Secret-Base32", key, protected = true) + string("TimeOtp-Period", "60"))
        assertSame(EditResult.Unchanged, EntryEdits.edit(before, id(1), draft(before, OtpChange.Set(setup(key).with(period = 60))), NOW))
        assertSame(EditResult.Unchanged, EntryEdits.edit(before, id(1), draft(before, OtpChange.Keep), NOW))
    }

    @Test
    fun `remove deletes every key and settings field and leaves counter-based fields`() {
        val before = vault(
            string("TimeOtp-Secret-Base32", key, protected = true) + string("TimeOtp-Period", "60") + string("otp", "key=MZXW6YTBOI&amp;step=30") +
                string("HmacOtp-Secret-Base32", key) + string("HmacOtp-Counter", "3"),
        )
        val after = changed(before, OtpChange.Remove)
        assertEquals(setOf("Title", "UserName", "Password", "HmacOtp-Secret-Base32", "HmacOtp-Counter"), fields(after).keys)
        assertSame(EditResult.Unchanged, EntryEdits.edit(after, id(1), draft(after, OtpChange.Remove), NOW))
        // Every removed protected value leaves the document's protected values.
        val reread = reopened(after)
        assertEquals(fields(after), fields(reread))
    }

    @Test
    fun `an otp field that holds neither a link nor a KeeOtp value is kept`() {
        val after = changed(vault(string("otp", "my notes")), OtpChange.Set(setup(key)))
        assertEquals("my notes" to false, fields(after)["otp"])
    }

    @Test
    fun `otpOf reports the current setup and the fields a set replaces`() {
        val none = EntryEdits.otpOf(vault(string("Other", "x")), id(1))!!
        assertNull(none.spec)
        assertFalse(none.hasKeyFields)
        assertEquals(emptyList(), none.replaces)

        val withLink = EntryEdits.otpOf(vault(string("otp", link) + string("TOTP Seed", "MZXW6YTBOI")), id(1))!!
        assertEquals(8, assertNotNull(withLink.spec).digits)
        assertEquals(listOf("otp", "TOTP Seed"), withLink.replaces)
        assertTrue(withLink.hasKeyFields)

        val broken = EntryEdits.otpOf(vault(string("TimeOtp-Secret-Base32", "JBSW Y3DP")), id(1))!!
        assertNull(broken.spec)
        assertTrue(broken.hasKeyFields)
        assertEquals(emptyList(), broken.replaces)

        assertNull(EntryEdits.otpOf(vault(""), id(9)))
    }

    @Test
    fun `add writes the key fields with the new entry`() {
        val document = vault("")
        val draft = EntryDraft("New", "me", org.onekash.kashpass.vault.doc.ProtectedText.of("pw"), "", "", OtpChange.Set(setup(key).with(digits = 8)))
        val added = EntryEdits.add(document, null, draft, NOW, java.util.UUID(0, 99))
        val entry = org.onekash.kashpass.vault.doc.DocumentIds.entries(added.document).getValue(added.entryId)
        val f = EntryView(entry, added.document).fields().associate { it.key to it.value }
        assertIs<FieldText.Protected>(f["TimeOtp-Secret-Base32"])
        assertEquals("8", (f["TimeOtp-Length"] as FieldText.Plain).text)
        val keys = entry.children("String").map { it.child("Key")!!.text() }
        assertEquals(keys.sorted(), keys)
    }
}
