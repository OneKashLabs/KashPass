package org.onekash.kashpass.vault.otp

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class OtpInputTest {

    private val key = "JBSWY3DPEHPK3PXP"

    private fun valid(text: String) = assertIs<OtpInput.Valid>(OtpInput.parse(text), text)
    private fun invalid(text: String) = assertIs<OtpInput.Invalid>(OtpInput.parse(text), text)

    @Test
    fun `a typed key in any case, with spaces, hyphens and padding, becomes upper-case Base32`() {
        val v = valid(" jbsw y3dp-ehpk 3pxp== ")
        assertEquals(key, v.setup.secret.reveal())
        assertEquals(6, v.setup.digits)
        assertEquals(30L, v.setup.period)
        assertEquals(OtpAlgorithm.SHA1, v.setup.algorithm)
        assertNull(v.issuer)
        assertNull(v.account)
    }

    @Test
    fun `blank input means no change`() {
        assertEquals(OtpInput.Blank, OtpInput.parse(""))
        assertEquals(OtpInput.Blank, OtpInput.parse("  - = "))
    }

    @Test
    fun `a character outside Base32 names itself and the likely letter`() {
        val zero = invalid("JBSWY3D0")
        assertEquals(OtpInput.Problem.BAD_CHARACTER, zero.problem)
        assertEquals('0', zero.character)
        assertEquals(listOf('O'), zero.likely)
        assertEquals(listOf('I', 'L'), invalid("JBSW1").likely)
        assertEquals(listOf('B'), invalid("JBSW8").likely)
        val other = invalid("JBSW!")
        assertEquals('!', other.character)
        assertEquals(emptyList(), other.likely)
        assertEquals(OtpInput.Problem.TOO_SHORT, invalid("A").problem)
        assertEquals(OtpInput.Problem.TOO_SHORT, invalid("otpauth://totp/x?secret=A").problem)
    }

    @Test
    fun `a link gives its settings, issuer and account`() {
        val v = valid("otpauth://totp/Example%20Co:me%40example.com?secret=$key&issuer=Example%20Co&digits=8&period=60&algorithm=SHA256")
        assertEquals(key, v.setup.secret.reveal())
        assertEquals(8, v.setup.digits)
        assertEquals(60L, v.setup.period)
        assertEquals(OtpAlgorithm.SHA256, v.setup.algorithm)
        assertEquals("Example Co", v.issuer)
        assertEquals("me@example.com", v.account)
        val noIssuer = valid("otpauth://totp/Shop:bob?secret=$key")
        assertEquals("Shop", noIssuer.issuer)
        assertEquals("bob", noIssuer.account)
        val labelOnly = valid("otpauth://totp/bob?secret=$key")
        assertNull(labelOnly.issuer)
        assertEquals("bob", labelOnly.account)
    }

    @Test
    fun `a link's secret is kept as written when it decodes, and cleaned when it doesn't`() {
        assertEquals("jbswy3dpehpk3pxp====", valid("otpauth://totp/x?secret=jbswy3dpehpk3pxp====").setup.secret.reveal())
        assertEquals(key, valid("otpauth://totp/x?secret=JBSW%20Y3DP%20EHPK%203PXP").setup.secret.reveal())
    }

    @Test
    fun `link problems each have a reason`() {
        assertEquals(OtpInput.Problem.HOTP, invalid("otpauth://hotp/x?secret=$key&counter=0").problem)
        assertEquals(OtpInput.Problem.STEAM, invalid("otpauth://totp/x?secret=$key&encoder=steam").problem)
        assertEquals(OtpInput.Problem.UNSUPPORTED_ALGORITHM, invalid("otpauth://totp/x?secret=$key&algorithm=MD5").problem)
        assertEquals(OtpInput.Problem.UNSUPPORTED_DIGITS, invalid("otpauth://totp/x?secret=$key&digits=5").problem)
        assertEquals(OtpInput.Problem.UNSUPPORTED_DIGITS, invalid("otpauth://totp/x?secret=$key&digits=9").problem)
        assertEquals(OtpInput.Problem.UNSUPPORTED_DIGITS, invalid("otpauth://totp/x?secret=$key&digits=six").problem)
        assertEquals(OtpInput.Problem.BAD_PERIOD, invalid("otpauth://totp/x?secret=$key&period=0").problem)
        assertEquals(OtpInput.Problem.BAD_PERIOD, invalid("otpauth://totp/x?secret=$key&period=86401").problem)
        assertEquals(OtpInput.Problem.BAD_PERIOD, invalid("otpauth://totp/x?secret=$key&period=x").problem)
        assertEquals(OtpInput.Problem.EMPTY_KEY, invalid("otpauth://totp/x?secret=").problem)
        assertEquals(OtpInput.Problem.EMPTY_KEY, invalid("otpauth://totp/x?issuer=x").problem)
        assertEquals(OtpInput.Problem.BAD_CHARACTER, invalid("otpauth://totp/x?secret=JBSW0").problem)
        assertEquals(OtpInput.Problem.NOT_A_LINK, invalid("otpauth://totp/x?secret=%zz").problem)
        assertEquals(OtpInput.Problem.NOT_A_LINK, invalid("otpauth://other/x?secret=$key").problem)
        assertEquals(OtpInput.Problem.NOT_A_LINK, invalid("https://example.com/?secret=$key").problem)
    }

    @Test
    fun `the setup makes the same codes as the key it names`() {
        val v = valid(key)
        val reading = OtpKey.read(mapOf("TimeOtp-Secret-Base32" to org.onekash.kashpass.vault.doc.FieldText.Plain(key)))
        assertEquals((reading as OtpReading.Code).spec.code(1_766_000_000), v.setup.spec().code(1_766_000_000))
    }

    @Test
    fun `nothing about the key appears in toString`() {
        val v = valid("otpauth://totp/x:y?secret=$key")
        for (text in listOf(v.toString(), v.setup.toString(), OtpChange.Set(v.setup).toString())) assertFalse(text.contains(key), text)
    }
}
