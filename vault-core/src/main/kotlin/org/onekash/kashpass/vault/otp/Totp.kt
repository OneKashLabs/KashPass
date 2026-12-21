package org.onekash.kashpass.vault.otp

import java.security.MessageDigest

/** The HMAC hash of a one-time code, with the names KeePass 2 fields and otpauth links use. */
enum class OtpAlgorithm(internal val fieldName: String, internal val linkName: String, internal val digest: String, internal val block: Int) {
    SHA1("HMAC-SHA-1", "SHA1", "SHA-1", 64),
    SHA256("HMAC-SHA-256", "SHA256", "SHA-256", 64),
    SHA512("HMAC-SHA-512", "SHA512", "SHA-512", 128),
}

/** Time-based one-time codes (RFC 6238) over HOTP's dynamic truncation (RFC 4226). */
internal object Totp {

    private val powers = LongArray(9).also { p -> p[0] = 1; for (i in 1..8) p[i] = p[i - 1] * 10 }

    /** Returns the time step of [unixSeconds]: the time divided by [period], rounded down. */
    fun counter(unixSeconds: Long, period: Long): Long = Math.floorDiv(unixSeconds, period)

    /** Returns the [digits]-digit code (1 to 8) for [counter], zero-padded. */
    fun code(key: ByteArray, counter: Long, digits: Int, algorithm: OtpAlgorithm): String {
        require(digits in 1..8) { "digits $digits" }
        val message = ByteArray(8) { (counter ushr (56 - 8 * it)).toByte() }
        val hash = OtpHmac.mac(algorithm, key, message)
        try {
            val offset = hash[hash.size - 1].toInt() and 0xF
            val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)
            return (binary.toLong() % powers[digits]).toString().padStart(digits, '0')
        } finally {
            hash.fill(0)
        }
    }
}

/**
 * HMAC (RFC 2104) over the default provider's SHA-1, SHA-256 or SHA-512. KashPass computes it
 * itself instead of using javax.crypto.Mac, which keeps the key in a SecretKeySpec and in provider
 * state that cannot be cleared; here the padded keys, a hashed long key and the inner hash are
 * zero-filled before [mac] returns.
 */
internal object OtpHmac {

    /** Returns the MAC of [message] under [key]; the caller wipes [key] and the result. */
    fun mac(algorithm: OtpAlgorithm, key: ByteArray, message: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance(algorithm.digest)
        val block = algorithm.block
        val hashed = if (key.size > block) digest.digest(key) else null
        val k = hashed ?: key
        val ipad = ByteArray(block)
        val opad = ByteArray(block)
        var inner: ByteArray? = null
        try {
            for (i in 0 until block) {
                val b = if (i < k.size) k[i].toInt() else 0
                ipad[i] = (b xor 0x36).toByte()
                opad[i] = (b xor 0x5c).toByte()
            }
            digest.reset()
            digest.update(ipad)
            digest.update(message)
            inner = digest.digest()
            digest.update(opad)
            digest.update(inner)
            return digest.digest()
        } finally {
            hashed?.fill(0)
            ipad.fill(0)
            opad.fill(0)
            inner?.fill(0)
            digest.reset()
        }
    }
}
