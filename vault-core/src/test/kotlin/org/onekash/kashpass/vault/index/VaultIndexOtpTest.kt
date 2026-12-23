package org.onekash.kashpass.vault.index

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.edit.EditFixtures
import org.onekash.kashpass.vault.otp.NoCodeReason
import org.onekash.kashpass.vault.otp.OtpReading

class VaultIndexOtpTest {

    private val key = "JBSWY3DPEHPK3PXP"

    private fun details(vararg strings: String): EntryDetails {
        val entry = EditFixtures.entry(1, "Site", strings.joinToString("") + EditFixtures.string("URL", "https://example.com"))
        val index = VaultIndex.from(EditFixtures.doc(EditFixtures.group(10, "G", entry)))
        return index.details(index.rows(VaultView.All, "").single().id)!!
    }

    private fun s(k: String, v: String, protected: Boolean = false) = EditFixtures.string(k, v.replace("&", "&amp;"), protected)

    @Test
    fun `TimeOtp key and settings fold into one key line after the other fields`() {
        val d = details(s("Note", "n"), s("TimeOtp-Secret-Base32", key, protected = true), s("TimeOtp-Period", "60"), s("TimeOtp-Length", "8"))
        assertEquals(
            listOf("UserName" to FieldKind.USER_NAME, "Password" to FieldKind.PASSWORD, "URL" to FieldKind.URL, "Note" to FieldKind.CUSTOM, "TimeOtp-Secret-Base32" to FieldKind.OTP_KEY),
            d.fields.map { it.name to it.kind },
        )
        assertEquals(key, d.fields.last().value.reveal())
        assertTrue(d.fields.last().isProtected)
        val code = assertIs<OtpReading.Code>(d.oneTimeCode)
        assertEquals(60L, code.spec.period)
        assertEquals(8, code.spec.digits)
        assertEquals(listOf("Note", "TimeOtp-Secret-Base32", "TimeOtp-Period", "TimeOtp-Length"), d.customNames)
    }

    @Test
    fun `the key line comes after the notes`() {
        val d = details(s("Notes", "n"), s("TimeOtp-Secret-Base32", key))
        assertEquals(listOf(FieldKind.NOTES, FieldKind.OTP_KEY), d.fields.takeLast(2).map { it.kind })
    }

    @Test
    fun `a row knows whether its entry has a code`() {
        fun row(vararg strings: String): EntryRow {
            val entry = EditFixtures.entry(1, "Site", strings.joinToString(""))
            return VaultIndex.from(EditFixtures.doc(EditFixtures.group(10, "G", entry))).rows(VaultView.All, "").single()
        }
        assertTrue(row(s("TimeOtp-Secret-Base32", key)).hasCode)
        assertFalse(row(s("TimeOtp-Secret-Base32", "JBSW Y3DP")).hasCode)
        assertFalse(row(s("Note", "n")).hasCode)
    }

    @Test
    fun `a key stored in clear is masked on its key line`() {
        val d = details(s("TimeOtp-Secret-Base32", key))
        assertTrue(d.fields.single { it.kind == FieldKind.OTP_KEY }.isProtected)
    }

    @Test
    fun `an otp link folds into a key line showing its secret`() {
        val d = details(s("otp", "otpauth://totp/Site:me?secret=$key&issuer=Site", protected = true))
        val keyLine = d.fields.single { it.kind == FieldKind.OTP_KEY }
        assertEquals("otp", keyLine.name)
        assertEquals(key, keyLine.value.reveal())
        assertFalse(d.fields.any { it.kind == FieldKind.CUSTOM })
    }

    @Test
    fun `fields that give no code stay listed with the reason`() {
        val d = details(s("otp", "otpauth://hotp/Site?secret=$key&counter=1"))
        assertEquals(listOf("otp" to FieldKind.CUSTOM), d.fields.filter { it.kind == FieldKind.CUSTOM || it.kind == FieldKind.OTP_KEY }.map { it.name to it.kind })
        assertEquals(NoCodeReason.HOTP, assertIs<OtpReading.NoCode>(d.oneTimeCode).reason)
        val bad = details(s("TimeOtp-Secret-Base32", "JBSW Y3DP"), s("TimeOtp-Length", "8"))
        assertEquals(listOf("TimeOtp-Secret-Base32", "TimeOtp-Length"), bad.fields.filter { it.kind == FieldKind.CUSTOM }.map { it.name })
        assertEquals(NoCodeReason.INVALID_KEY, assertIs<OtpReading.NoCode>(bad.oneTimeCode).reason)
    }

    @Test
    fun `a different otp link stays listed beside the TimeOtp key line`() {
        val d = details(s("TimeOtp-Secret-Base32", key), s("otp", "otpauth://totp/x?secret=MZXW6YTBOI"))
        assertEquals(listOf("otp" to FieldKind.CUSTOM, "TimeOtp-Secret-Base32" to FieldKind.OTP_KEY), d.fields.filter { it.kind == FieldKind.CUSTOM || it.kind == FieldKind.OTP_KEY }.map { it.name to it.kind })
        assertTrue(assertIs<OtpReading.Code>(d.oneTimeCode).otherKeyDiffers)
    }

    @Test
    fun `a secret variant that is not used stays listed`() {
        val d = details(s("TimeOtp-Secret-Hex", "0102"), s("TimeOtp-Secret-Base32", key))
        assertEquals(listOf("TimeOtp-Secret-Base32" to FieldKind.CUSTOM, "TimeOtp-Secret-Hex" to FieldKind.OTP_KEY), d.fields.filter { it.kind == FieldKind.CUSTOM || it.kind == FieldKind.OTP_KEY }.map { it.name to it.kind })
    }

    @Test
    fun `an entry without one-time code fields has none, and a malformed link indexes`() {
        assertNull(details(s("Note", "n")).oneTimeCode)
        val d = details(s("otp", "otpauth://totp/%zz?secret=$key"))
        assertEquals(NoCodeReason.INVALID_KEY, assertIs<OtpReading.NoCode>(d.oneTimeCode).reason)
    }

    @Test
    fun `folded fields stay searchable by name`() {
        val entry = EditFixtures.entry(1, "Site", s("TimeOtp-Secret-Base32", key, protected = true))
        val index = VaultIndex.from(EditFixtures.doc(EditFixtures.group(10, "G", entry)))
        assertEquals(1, index.rows(VaultView.All, "TimeOtp").size)
        assertEquals(0, index.rows(VaultView.All, key).size)
    }

    @Test
    fun `the one-time code fixture reads as each case says`() {
        val index = VaultIndex.from(documentOf(org.onekash.kashpass.vault.header.KdbxHeaderParserTest.fixture(org.onekash.kashpass.vault.fixtures.Fixtures.TOTP)))
        val byTitle = index.rows(VaultView.All, "").associate { it.title!! to index.details(it.id)!!.oneTimeCode }
        val noCode = mapOf(
            "Base32 one character" to NoCodeReason.INVALID_KEY,
            "Base32 with a space" to NoCodeReason.INVALID_KEY,
            "Hex odd length" to NoCodeReason.INVALID_KEY,
            "Base64 unpadded" to NoCodeReason.INVALID_KEY,
            "Length 9" to NoCodeReason.UNSUPPORTED_SETTINGS,
            "Algorithm lowercase" to NoCodeReason.UNSUPPORTED_SETTINGS,
            "Counter based" to NoCodeReason.HOTP,
        )
        for ((title, reason) in noCode) assertEquals(reason, assertIs<OtpReading.NoCode>(byTitle[title], title).reason, title)
        assertNull(byTitle.getValue("No one-time code"))
        val codes = byTitle.filterKeys { it !in noCode && it != "No one-time code" }
        assertEquals(21, codes.size)
        for ((title, reading) in codes) assertIs<OtpReading.Code>(reading, title)
        assertTrue(assertIs<OtpReading.Code>(byTitle["Two different keys"]).otherKeyDiffers)
        assertEquals(8, assertIs<OtpReading.Code>(byTitle["Length space 8"]).spec.digits)
        assertEquals(6, assertIs<OtpReading.Code>(byTitle["Length no-break space"]).spec.digits)
    }
}
