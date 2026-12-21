package org.onekash.kashpass.vault.otp

import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class OtpEncodingsTest {

    private fun base32(s: String) = OtpEncodings.base32(s.toCharArray())
    private fun hex(s: String) = OtpEncodings.hex(s.toCharArray())
    private fun base64(s: String) = OtpEncodings.base64(s.toCharArray())

    @Test
    fun `Base32 decodes RFC 4648 text, padded or not, in either case`() {
        assertContentEquals("foobar".encodeToByteArray(), base32("MZXW6YTBOI======"))
        assertContentEquals("foobar".encodeToByteArray(), base32("MZXW6YTBOI"))
        assertContentEquals("foobar".encodeToByteArray(), base32("mzxw6ytboi"))
        assertContentEquals("48656c6c6f21deadbeef".hexToByteArray(), base32("JBSWY3DPEHPK3PXP"))
    }

    @Test
    fun `Base32 padding ends only its own block`() {
        // The first block is "MZ" (one byte); the characters after its '=' are skipped unread.
        assertContentEquals("ffoob".encodeToByteArray(), base32("MZ=!!!!!MZXW6YQ="))
    }

    @Test
    fun `Base32 rejects any other character before padding`() {
        assertNull(base32("JBSW Y3DP"))
        assertNull(base32("JBSWY3D0"))
        assertNull(base32("JBSWY3D-"))
    }

    @Test
    fun `Base32 of one character is no bytes`() {
        assertEquals(0, base32("A")!!.size)
    }

    @Test
    fun `hex needs an even length and counts any other character as nibble 0`() {
        assertContentEquals("00ff1a".hexToByteArray(), hex("00Ff1a"))
        assertNull(hex("abc"))
        assertContentEquals(byteArrayOf(0x10), hex("1z"))
        assertContentEquals(byteArrayOf(0x01), hex("z1"))
    }

    @Test
    fun `Base64 skips white space and needs padding`() {
        assertContentEquals("A".encodeToByteArray(), base64("QQ=="))
        assertContentEquals("A".encodeToByteArray(), base64(" Q Q\t=\r\n= "))
        assertContentEquals("foobar".encodeToByteArray(), base64("Zm9vYmFy"))
        assertContentEquals("fo".encodeToByteArray(), base64("Zm8="))
        assertNull(base64("QQ"))
        assertNull(base64("Q==="))
        assertNull(base64("QQ=A"))
        assertNull(base64("Zm9v!mFy"))
        assertEquals(0, base64("   ")!!.size)
    }

    @Test
    fun `numbers parse as an unsigned 32-bit integer with white space and a sign`() {
        assertEquals(8L, OtpEncodings.unsigned(" 8"))
        assertEquals(8L, OtpEncodings.unsigned("+8"))
        assertEquals(8L, OtpEncodings.unsigned("\t8\r\n"))
        assertEquals(0L, OtpEncodings.unsigned("-0"))
        assertEquals(4294967295L, OtpEncodings.unsigned("4294967295"))
        assertNull(OtpEncodings.unsigned("-1"))
        assertNull(OtpEncodings.unsigned("4294967296"))
        assertNull(OtpEncodings.unsigned("8\u00A0"))
        assertNull(OtpEncodings.unsigned("\u0668"))
        assertNull(OtpEncodings.unsigned(""))
        assertNull(OtpEncodings.unsigned("+"))
        assertNull(OtpEncodings.unsigned("8 8"))
    }
}
