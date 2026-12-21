package org.onekash.kashpass.vault.otp

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.jupiter.api.Test

class TotpTest {

    // RFC 6238 appendix B seeds: ASCII "1234567890" repeated to the hash size.
    private val seed20 = "3132333435363738393031323334353637383930".hexToByteArray()
    private val seed32 = ("3132333435363738393031323334353637383930" + "313233343536373839303132").hexToByteArray()
    private val seed64 = ("3132333435363738393031323334353637383930".repeat(3) + "31323334").hexToByteArray()

    private val table = listOf(
        59L to listOf("94287082", "46119246", "90693936"),
        1111111109L to listOf("07081804", "68084774", "25091201"),
        1111111111L to listOf("14050471", "67062674", "99943326"),
        1234567890L to listOf("89005924", "91819424", "93441116"),
        2000000000L to listOf("69279037", "90698825", "38618901"),
        20000000000L to listOf("65353130", "77737706", "47863826"),
    )

    @Test
    fun `every RFC 6238 appendix B vector matches`() {
        for ((time, codes) in table) {
            val counter = Totp.counter(time, 30)
            assertEquals(codes[0], Totp.code(seed20, counter, 8, OtpAlgorithm.SHA1), "SHA-1 at $time")
            assertEquals(codes[1], Totp.code(seed32, counter, 8, OtpAlgorithm.SHA256), "SHA-256 at $time")
            assertEquals(codes[2], Totp.code(seed64, counter, 8, OtpAlgorithm.SHA512), "SHA-512 at $time")
        }
    }

    @Test
    fun `a shorter code is the last digits of the 8-digit one`() {
        val counter = Totp.counter(59, 30)
        assertEquals("287082", Totp.code(seed20, counter, 6, OtpAlgorithm.SHA1))
        assertEquals("2", Totp.code(seed20, counter, 1, OtpAlgorithm.SHA1))
    }

    @Test
    fun `codes are zero-padded to the digit count`() {
        assertEquals("07081804", Totp.code(seed20, Totp.counter(1111111109, 30), 8, OtpAlgorithm.SHA1))
    }

    @Test
    fun `the counter is the time floored to the period`() {
        assertEquals(0L, Totp.counter(29, 30))
        assertEquals(1L, Totp.counter(30, 30))
        assertEquals(1L, Totp.counter(59, 30))
        assertEquals(2L, Totp.counter(120, 60))
        val last = Totp.code(seed20, Totp.counter(1111111109 / 30 * 30 + 29, 30), 6, OtpAlgorithm.SHA1)
        val next = Totp.code(seed20, Totp.counter(1111111109 / 30 * 30 + 30, 30), 6, OtpAlgorithm.SHA1)
        assertNotEquals(last, next)
    }

    @Test
    fun `HMAC matches RFC 2202 and RFC 4231 for each hash`() {
        val key = "0b".repeat(20).hexToByteArray()
        val data = "4869205468657265".hexToByteArray()
        assertEquals("b617318655057264e28bc0b6fb378c8ef146be00", OtpHmac.mac(OtpAlgorithm.SHA1, key, data).toHexString())
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", OtpHmac.mac(OtpAlgorithm.SHA256, key, data).toHexString())
        assertEquals(
            "87aa7cdea5ef619d4ff0b4241a1d6cb02379f4e2ce4ec2787ad0b30545e17cde" +
                "daa833b7d6b8a702038b274eaea3f4e4be9d914eeb61f1702e696c203a126854",
            OtpHmac.mac(OtpAlgorithm.SHA512, key, data).toHexString(),
        )
        // A key longer than the block is hashed first: RFC 2202 and RFC 4231 test case 6.
        val longData = "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray()
        assertEquals("aa4ae5e15272d00e95705637ce8a3b55ed402112", OtpHmac.mac(OtpAlgorithm.SHA1, "aa".repeat(80).hexToByteArray(), longData).toHexString())
        assertEquals(
            "80b24263c7c1a3ebb71493c1dd7be8b49b46d1f41b4aeec1121b013783f8f352" +
                "6b56d037e05f2598bd0fd2215d6a1e5295e64f73f63f0aec8b915a985d786598",
            OtpHmac.mac(OtpAlgorithm.SHA512, "aa".repeat(131).hexToByteArray(), longData).toHexString(),
        )
    }
}
