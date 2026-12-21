package org.onekash.kashpass.vault.otp

import java.nio.CharBuffer
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.MaskedBytes
import org.onekash.kashpass.vault.doc.ProtectedText

/**
 * A time-based one-time code setup: the key, held masked, and its settings. Makes codes for any
 * time; never shows the key in `toString`.
 */
class OtpSpec internal constructor(private val key: MaskedBytes, val digits: Int, val period: Long, val algorithm: OtpAlgorithm) {

    init {
        require(digits in 1..8 && period >= 1)
    }

    /** Returns the code for [unixSeconds]. */
    fun code(unixSeconds: Long): String {
        val bytes = key.plain()
        try {
            return Totp.code(bytes, Totp.counter(unixSeconds, period), digits, algorithm)
        } finally {
            bytes.fill(0)
        }
    }

    /** True when [other] has the same key bytes and settings, so it makes the same codes. */
    fun sameAs(other: OtpSpec): Boolean =
        digits == other.digits && period == other.period && algorithm == other.algorithm && key.contentEquals(other.key)

    override fun toString() = "OtpSpec(digits=$digits, period=$period, algorithm=$algorithm)"

    companion object {
        /**
         * The settings a missing or empty field or link parameter stands for. A TimeOtp-Length or
         * -Period of 0, and an entry's link period of 0, also stand for them.
         */
        const val DEFAULT_DIGITS = 6
        const val DEFAULT_PERIOD = 30L
        val DEFAULT_ALGORITHM = OtpAlgorithm.SHA1
    }
}

/** Why an entry with one-time code fields shows no code. */
enum class NoCodeReason {
    /** The key does not decode, or decodes to no bytes. */
    INVALID_KEY,

    /** More than 8 digits, an unknown algorithm or a period KashPass can't use. */
    UNSUPPORTED_SETTINGS,

    /** Counter-based codes (an `otpauth://hotp/` link or `HmacOtp-*` fields). */
    HOTP,

    /** A Steam code (`encoder=steam`). */
    STEAM,
}

/** What an entry's one-time code fields give; [OtpKey.read] returns null for an entry with none. */
sealed interface OtpReading {

    /**
     * A code from [spec]. [keyField] is the field the key comes from and [keyText] the key as
     * stored there (for an `otp` link, its `secret` parameter). [foldedFields] are the fields the
     * code row stands for, so the entry sheet doesn't list them again. [otherKeyDiffers] is true
     * when the entry also holds an `otp` link that makes different codes.
     */
    class Code(
        val spec: OtpSpec,
        val keyField: String,
        val keyText: ProtectedText,
        val foldedFields: Set<String>,
        val otherKeyDiffers: Boolean,
    ) : OtpReading {
        override fun toString() = "Code($spec, keyField=$keyField, otherKeyDiffers=$otherKeyDiffers)"
    }

    /** One-time code fields that give no code, and why. */
    class NoCode(val reason: NoCodeReason) : OtpReading {
        override fun toString() = "NoCode($reason)"
    }
}

/**
 * Reads an entry's one-time code fields. KeePass 2's `TimeOtp-*` fields come first and are read
 * exactly as KeePass 2 reads them, so an entry shows a code exactly when KeePass 2's `{TIMEOTP}`
 * gives one, and the same code. Without a `TimeOtp-*` key, an `otp` field holding an
 * `otpauth://totp/` link is read with the Key Uri Format defaults. Never throws.
 */
internal object OtpKey {

    const val SECRET = "TimeOtp-Secret"
    const val SECRET_HEX = "TimeOtp-Secret-Hex"
    const val SECRET_BASE32 = "TimeOtp-Secret-Base32"
    const val SECRET_BASE64 = "TimeOtp-Secret-Base64"
    const val LENGTH = "TimeOtp-Length"
    const val PERIOD = "TimeOtp-Period"
    const val ALGORITHM = "TimeOtp-Algorithm"
    const val OTP = "otp"

    /** The secret fields in the order they are tried. */
    val SECRETS = listOf(SECRET, SECRET_HEX, SECRET_BASE32, SECRET_BASE64)
    val SETTINGS = listOf(LENGTH, PERIOD, ALGORITHM)

    private val HOTP_SECRETS = listOf("HmacOtp-Secret", "HmacOtp-Secret-Hex", "HmacOtp-Secret-Base32", "HmacOtp-Secret-Base64")

    fun read(fields: Map<String, FieldText>): OtpReading? {
        val link = fields[OTP]?.let { linkReading(it) }
        val time = timeOtp(fields)
        if (time != null) {
            val differs = time is OtpReading.Code && link is OtpReading.Code && !link.spec.sameAs(time.spec)
            return if (time is OtpReading.Code && differs) {
                OtpReading.Code(time.spec, time.keyField, time.keyText, time.foldedFields, otherKeyDiffers = true)
            } else {
                time
            }
        }
        if (link != null) return link
        if (HOTP_SECRETS.any { fields[it]?.isNotEmpty() == true }) return OtpReading.NoCode(NoCodeReason.HOTP)
        return null
    }

    // The TimeOtp-* reading, or null when every secret field is missing or empty. The first
    // non-empty secret field is the key even when it does not decode.
    private fun timeOtp(fields: Map<String, FieldText>): OtpReading? {
        val keyField = SECRETS.firstOrNull { fields[it]?.isNotEmpty() == true } ?: return null
        val stored = fields.getValue(keyField)
        val key = decodeSecret(keyField, stored)
        if (key == null || key.isEmpty()) return OtpReading.NoCode(NoCodeReason.INVALID_KEY)
        val digits = (fields[LENGTH]?.let { OtpEncodings.unsigned(text(it)) } ?: 0L).let { if (it == 0L) OtpSpec.DEFAULT_DIGITS.toLong() else it }
        val period = (fields[PERIOD]?.let { OtpEncodings.unsigned(text(it)) } ?: 0L).let { if (it == 0L) OtpSpec.DEFAULT_PERIOD else it }
        val algorithm = when (fields[ALGORITHM]?.let(::text).orEmpty()) {
            "" -> OtpSpec.DEFAULT_ALGORITHM
            OtpAlgorithm.SHA1.fieldName -> OtpAlgorithm.SHA1
            OtpAlgorithm.SHA256.fieldName -> OtpAlgorithm.SHA256
            OtpAlgorithm.SHA512.fieldName -> OtpAlgorithm.SHA512
            else -> null
        }
        if (digits > 8 || algorithm == null) {
            key.fill(0)
            return OtpReading.NoCode(NoCodeReason.UNSUPPORTED_SETTINGS)
        }
        val spec = OtpSpec(MaskedBytes.of(key), digits.toInt(), period, algorithm)
        val folded = setOf(keyField) + SETTINGS.filter { it in fields }
        return OtpReading.Code(spec, keyField, protectedCopy(stored), folded, otherKeyDiffers = false)
    }

    private fun decodeSecret(field: String, stored: FieldText): ByteArray? {
        if (field == SECRET) return utf8(stored)
        val chars = chars(stored)
        try {
            return when (field) {
                SECRET_HEX -> OtpEncodings.hex(chars)
                SECRET_BASE32 -> OtpEncodings.base32(chars)
                else -> OtpEncodings.base64(chars)
            }
        } finally {
            chars.fill('\u0000')
        }
    }

    // The reading of an `otp` field, or null when it is not an otpauth link.
    private fun linkReading(stored: FieldText): OtpReading? {
        val text = text(stored)
        if (!OtpLink.looksLikeLink(text)) return null
        val link = OtpLink.parse(text) ?: return OtpReading.NoCode(NoCodeReason.INVALID_KEY)
        return when (link.type) {
            "hotp" -> OtpReading.NoCode(NoCodeReason.HOTP)
            "totp" -> {
                if (link["encoder"].equals("steam", ignoreCase = true)) return OtpReading.NoCode(NoCodeReason.STEAM)
                when (val parsed = linkSpec(link)) {
                    is LinkSpec.Bad -> OtpReading.NoCode(parsed.reason)
                    is LinkSpec.Good -> OtpReading.Code(parsed.spec, OTP, parsed.secret, setOf(OTP), otherKeyDiffers = false)
                }
            }
            else -> OtpReading.NoCode(NoCodeReason.INVALID_KEY)
        }
    }

    private sealed interface LinkSpec {
        class Good(val spec: OtpSpec, val secret: ProtectedText) : LinkSpec
        class Bad(val reason: NoCodeReason) : LinkSpec
    }

    /**
     * Reads a totp link's settings: `secret` is Base32 with spaces removed, decoded by
     * [OtpEncodings.base32]; `digits` defaults to 6 and must be 1 to 8; `period` defaults to 30
     * (also when empty or 0) and must otherwise be a positive number; `algorithm` defaults to SHA1
     * and must be SHA1, SHA256 or SHA512 in any case. A missing or undecodable key comes first.
     */
    private fun linkSpec(link: OtpLink): LinkSpec {
        val secret = link["secret"].orEmpty()
        val chars = secret.filter { it != ' ' }.toCharArray()
        val key = try {
            OtpEncodings.base32(chars)
        } finally {
            chars.fill('\u0000')
        }
        if (key == null || key.isEmpty()) return LinkSpec.Bad(NoCodeReason.INVALID_KEY)
        val digits = link.number("digits", OtpSpec.DEFAULT_DIGITS.toLong())?.takeIf { it in 1..8 }?.toInt()
        val period = link.number("period", OtpSpec.DEFAULT_PERIOD)?.let { if (it == 0L) OtpSpec.DEFAULT_PERIOD else it }
        val algorithm = link.algorithm()
        if (digits == null || period == null || algorithm == null) {
            key.fill(0)
            return LinkSpec.Bad(NoCodeReason.UNSUPPORTED_SETTINGS)
        }
        return LinkSpec.Good(OtpSpec(MaskedBytes.of(key), digits, period, algorithm), ProtectedText.of(secret))
    }

    private fun FieldText.isNotEmpty(): Boolean = when (this) {
        is FieldText.Plain -> text.isNotEmpty()
        is FieldText.Protected -> !value.isEmpty
    }

    private fun text(value: FieldText): String = when (value) {
        is FieldText.Plain -> value.text
        is FieldText.Protected -> value.value.reveal()
    }

    private fun utf8(value: FieldText): ByteArray = when (value) {
        is FieldText.Plain -> value.text.encodeToByteArray()
        is FieldText.Protected -> value.value.utf8()
    }

    // The value as UTF-16 chars the caller wipes.
    private fun chars(value: FieldText): CharArray = when (value) {
        is FieldText.Plain -> value.text.toCharArray()
        is FieldText.Protected -> {
            val bytes = value.value.utf8()
            try {
                val buffer: CharBuffer = Charsets.UTF_8.decode(java.nio.ByteBuffer.wrap(bytes))
                CharArray(buffer.remaining()).also { buffer.get(it) }.also { buffer.array().fill('\u0000') }
            } finally {
                bytes.fill(0)
            }
        }
    }

    private fun protectedCopy(value: FieldText): ProtectedText = when (value) {
        is FieldText.Plain -> ProtectedText.of(value.text)
        is FieldText.Protected -> value.value
    }
}
