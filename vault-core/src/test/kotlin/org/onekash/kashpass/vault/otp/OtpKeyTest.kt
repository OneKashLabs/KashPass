package org.onekash.kashpass.vault.otp

import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.ProtectedText

class OtpKeyTest {

    private val keyBase32 = "JBSWY3DPEHPK3PXP"
    private val keyBytes = "48656c6c6f21deadbeef".hexToByteArray()
    private val time = 1_766_000_017L

    private fun read(vararg fields: Pair<String, String>) =
        OtpKey.read(fields.associate { (k, v) -> k to (FieldText.Plain(v) as FieldText) })

    private fun code(vararg fields: Pair<String, String>): OtpReading.Code {
        val r = read(*fields)
        assertTrue(r is OtpReading.Code, "expected a code, got $r")
        return r as OtpReading.Code
    }

    private fun reason(vararg fields: Pair<String, String>): NoCodeReason {
        val r = read(*fields)
        assertTrue(r is OtpReading.NoCode, "expected no code, got $r")
        return (r as OtpReading.NoCode).reason
    }

    private fun expected(key: ByteArray, digits: Int = 6, period: Long = 30, algorithm: OtpAlgorithm = OtpAlgorithm.SHA1, at: Long = time) =
        Totp.code(key, Totp.counter(at, period), digits, algorithm)

    @Test
    fun `an entry without one-time code fields has none`() {
        assertNull(read("Title" to "x", "otp" to "key=JBSWY3DPEHPK3PXP&step=30"))
    }

    @Test
    fun `a Base32 key with defaults gives a 6-digit, 30-second SHA-1 code`() {
        val c = code("TimeOtp-Secret-Base32" to keyBase32)
        assertEquals(6, c.spec.digits)
        assertEquals(30L, c.spec.period)
        assertEquals(OtpAlgorithm.SHA1, c.spec.algorithm)
        assertEquals(expected(keyBytes), c.spec.code(time))
        assertEquals("TimeOtp-Secret-Base32", c.keyField)
        assertEquals(keyBase32, c.keyText.reveal())
        assertEquals(setOf("TimeOtp-Secret-Base32"), c.foldedFields)
    }

    @Test
    fun `a protected key field is read`() {
        val r = OtpKey.read(mapOf("TimeOtp-Secret-Base32" to FieldText.Protected(ProtectedText.of(keyBase32))))
        assertEquals(expected(keyBytes), (r as OtpReading.Code).spec.code(time))
    }

    @Test
    fun `secret fields are tried as text, hex, Base32, then Base64`() {
        assertEquals(expected("abc".encodeToByteArray()), code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Secret" to "abc").spec.code(time))
        assertEquals(expected("0102".hexToByteArray()), code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Secret-Hex" to "0102").spec.code(time))
        assertEquals(expected("A".encodeToByteArray()), code("TimeOtp-Secret-Base64" to "QQ==").spec.code(time))
        assertEquals(expected(byteArrayOf(0x10)), code("TimeOtp-Secret-Hex" to "1z").spec.code(time))
    }

    @Test
    fun `an empty secret field is skipped but an invalid one stops the search`() {
        assertEquals(expected(keyBytes), code("TimeOtp-Secret-Hex" to "", "TimeOtp-Secret-Base32" to keyBase32).spec.code(time))
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Hex" to "abc", "TimeOtp-Secret-Base32" to keyBase32))
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Base32" to "JBSW Y3DP"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Base64" to "QQ"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Base32" to "A"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Base64" to "  "))
    }

    @Test
    fun `length is read as KeePass 2 reads it`() {
        assertEquals(8, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to " 8").spec.digits)
        assertEquals(8, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "+8").spec.digits)
        assertEquals(1, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "1").spec.digits)
        assertEquals(6, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "0").spec.digits)
        assertEquals(6, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "-0").spec.digits)
        assertEquals(6, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "8\u00A0").spec.digits)
        assertEquals(6, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "\u0668").spec.digits)
        assertEquals(6, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "4294967296").spec.digits)
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "9"))
    }

    @Test
    fun `period 0 or unreadable means 30`() {
        assertEquals(60L, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Period" to "60").spec.period)
        assertEquals(30L, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Period" to "0").spec.period)
        assertEquals(30L, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Period" to "x").spec.period)
        val c = code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Period" to "60")
        assertEquals(expected(keyBytes, period = 60), c.spec.code(time))
    }

    @Test
    fun `the algorithm name must match exactly`() {
        assertEquals(OtpAlgorithm.SHA1, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to "").spec.algorithm)
        assertEquals(OtpAlgorithm.SHA1, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to "HMAC-SHA-1").spec.algorithm)
        assertEquals(OtpAlgorithm.SHA256, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to "HMAC-SHA-256").spec.algorithm)
        assertEquals(OtpAlgorithm.SHA512, code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to "HMAC-SHA-512").spec.algorithm)
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to "hmac-sha-1"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to " HMAC-SHA-1"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Algorithm" to "SHA1"))
    }

    @Test
    fun `an invalid key is reported before unsupported settings`() {
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Hex" to "abc", "TimeOtp-Length" to "9"))
    }

    @Test
    fun `settings fields fold with the key`() {
        val c = code("TimeOtp-Secret-Base32" to keyBase32, "TimeOtp-Length" to "8", "TimeOtp-Period" to "60", "TimeOtp-Algorithm" to "HMAC-SHA-256", "TimeOtp-Secret-Hex" to "")
        assertEquals(setOf("TimeOtp-Secret-Base32", "TimeOtp-Length", "TimeOtp-Period", "TimeOtp-Algorithm"), c.foldedFields)
    }

    @Test
    fun `an otp link gives the code with its settings`() {
        val c = code("otp" to "otpauth://totp/Example:me%40example.com?secret=$keyBase32&issuer=Example&digits=8&period=60&algorithm=sha256")
        assertEquals(8, c.spec.digits)
        assertEquals(60L, c.spec.period)
        assertEquals(OtpAlgorithm.SHA256, c.spec.algorithm)
        assertEquals(expected(keyBytes, 8, 60, OtpAlgorithm.SHA256), c.spec.code(time))
        assertEquals("otp", c.keyField)
        assertEquals(keyBase32, c.keyText.reveal())
        assertEquals(setOf("otp"), c.foldedFields)
    }

    @Test
    fun `otp link scheme and type are case-insensitive and the defaults apply`() {
        val c = code("otp" to " OTPAUTH://TOTP/x?secret=jbswy3dpehpk3pxp ")
        assertEquals(6, c.spec.digits)
        assertEquals(30L, c.spec.period)
        assertEquals(OtpAlgorithm.SHA1, c.spec.algorithm)
        assertEquals(expected(keyBytes), c.spec.code(time))
    }

    @Test
    fun `otp link secret can hold spaces and padding, and a repeated parameter takes its last value`() {
        assertEquals(expected(keyBytes), code("otp" to "otpauth://totp/x?secret=JBSW%20Y3DP%20EHPK%203PXP").spec.code(time))
        assertEquals(expected("foobar".encodeToByteArray()), code("otp" to "otpauth://totp/x?secret=MZXW6YTBOI======").spec.code(time))
        assertEquals(expected(keyBytes), code("otp" to "otpauth://totp/x?secret=MZXW6YTBOI&secret=$keyBase32").spec.code(time))
        assertEquals(30L, code("otp" to "otpauth://totp/x?secret=$keyBase32&period=0").spec.period)
        assertEquals(30L, code("otp" to "otpauth://totp/x?secret=$keyBase32&period=").spec.period)
    }

    @Test
    fun `otp link values KashPass can't use give a reason`() {
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&period=-5"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&period=x"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&period=99999999999999999999"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&digits=0"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&digits=9"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&digits=x"))
        assertEquals(NoCodeReason.UNSUPPORTED_SETTINGS, reason("otp" to "otpauth://totp/x?secret=$keyBase32&algorithm=MD5"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("otp" to "otpauth://totp/x?issuer=x"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("otp" to "otpauth://totp/x?secret="))
        assertEquals(NoCodeReason.INVALID_KEY, reason("otp" to "otpauth://totp/x?secret=JBSW!3DP"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("otp" to "otpauth://totp/x?secret=$keyBase32&issuer=%zz"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("otp" to "otpauth://"))
        assertEquals(NoCodeReason.INVALID_KEY, reason("otp" to "otpauth://other/x?secret=$keyBase32"))
        assertEquals(NoCodeReason.HOTP, reason("otp" to "otpauth://hotp/x?secret=$keyBase32&counter=1"))
        assertEquals(NoCodeReason.STEAM, reason("otp" to "otpauth://totp/Steam:me?secret=$keyBase32&encoder=steam"))
    }

    @Test
    fun `counter-based fields alone give the HOTP reason`() {
        assertEquals(NoCodeReason.HOTP, reason("HmacOtp-Secret-Base32" to keyBase32, "HmacOtp-Counter" to "3"))
    }

    @Test
    fun `TimeOtp fields win over an otp link and a different link is flagged`() {
        val same = code("TimeOtp-Secret-Base32" to keyBase32, "otp" to "otpauth://totp/x?secret=$keyBase32")
        assertFalse(same.otherKeyDiffers)
        assertEquals(setOf("TimeOtp-Secret-Base32"), same.foldedFields)
        val other = code("TimeOtp-Secret-Base32" to keyBase32, "otp" to "otpauth://totp/x?secret=MZXW6YTBOI")
        assertTrue(other.otherKeyDiffers)
        assertEquals(expected(keyBytes), other.spec.code(time))
        val otherSettings = code("TimeOtp-Secret-Base32" to keyBase32, "otp" to "otpauth://totp/x?secret=$keyBase32&digits=8")
        assertTrue(otherSettings.otherKeyDiffers)
        assertEquals(NoCodeReason.INVALID_KEY, reason("TimeOtp-Secret-Base32" to "!", "otp" to "otpauth://totp/x?secret=$keyBase32"))
    }

    @Test
    fun `nothing about the key appears in toString`() {
        val c = code("TimeOtp-Secret-Base32" to keyBase32)
        for (text in listOf(c.toString(), c.spec.toString(), c.keyText.toString())) {
            assertFalse(text.contains(keyBase32), text)
            assertFalse(text.contains("48656c"), text)
        }
    }

    @Test
    fun `reading never throws`() {
        val random = Random(7)
        val alphabet = "otpauth:/?&=%secrtdigsperiodalgorithmhHOTP0123456789ABCDEFxyz-+ \u00A0\u0668"
        val keys = listOf("otp", "TimeOtp-Secret", "TimeOtp-Secret-Hex", "TimeOtp-Secret-Base32", "TimeOtp-Secret-Base64", "TimeOtp-Length", "TimeOtp-Period", "TimeOtp-Algorithm")
        repeat(5000) {
            val fields = keys.filter { random.nextBoolean() }.associateWith { k ->
                val body = String(CharArray(random.nextInt(0, 40)) { alphabet[random.nextInt(alphabet.length)] })
                if (k == "otp" && random.nextBoolean()) "otpauth://totp/$body" else body
            }
            read(*fields.toList().toTypedArray())?.let { if (it is OtpReading.Code) it.spec.code(time) }
        }
    }
}
