package org.onekash.kashpass.vault.otp

import org.onekash.kashpass.vault.doc.MaskedBytes
import org.onekash.kashpass.vault.doc.ProtectedText

/**
 * A one-time code setup to save: [secret] as it is written to `TimeOtp-Secret-Base32`, and the
 * settings. Never shows the key in `toString`.
 */
class OtpSetup(val secret: ProtectedText, val digits: Int, val period: Long, val algorithm: OtpAlgorithm) {

    init {
        require(digits in OtpInput.DIGITS && period in OtpInput.PERIOD)
    }

    /** Returns the codes this setup makes. */
    fun spec(): OtpSpec {
        val chars = secret.reveal().toCharArray()
        try {
            return OtpSpec(MaskedBytes.of(requireNotNull(OtpEncodings.base32(chars))), digits, period, algorithm)
        } finally {
            chars.fill('\u0000')
        }
    }

    /** Returns this setup with other settings. */
    fun with(digits: Int = this.digits, period: Long = this.period, algorithm: OtpAlgorithm = this.algorithm) =
        OtpSetup(secret, digits, period, algorithm)

    override fun toString() = "OtpSetup(digits=$digits, period=$period, algorithm=$algorithm)"
}

/** What an entry edit does to the one-time code fields. */
sealed interface OtpChange {
    /** The fields stay as they are. */
    data object Keep : OtpChange

    /** Writes [setup] and removes every other key field. */
    class Set(val setup: OtpSetup) : OtpChange {
        override fun toString() = "Set($setup)"
    }

    /** Removes every key and settings field. */
    data object Remove : OtpChange
}

/** A setup key or `otpauth://totp/` link as the user typed, pasted or scanned it. */
sealed interface OtpInput {

    /** Nothing but spaces, hyphens and '='; the editor keeps the entry as it is. */
    data object Blank : OtpInput

    /**
     * A usable setup; [fromLink] when it came from a link, whose label and parameters give
     * [issuer] and [account].
     */
    class Valid(val setup: OtpSetup, val issuer: String?, val account: String?, val fromLink: Boolean) : OtpInput {
        override fun toString() = "Valid($setup)"
    }

    /**
     * An unusable input. For [Problem.BAD_CHARACTER], [character] is the first character outside
     * Base32 and [likely] the letters it is often mistaken for.
     */
    class Invalid(val problem: Problem, val character: Char? = null, val likely: List<Char> = emptyList()) : OtpInput {
        override fun toString() = "Invalid($problem)"
    }

    /**
     * Why an input is unusable. [EMPTY_KEY]: a link with no secret. [TOO_SHORT]: a key too short
     * to decode to a single byte.
     */
    enum class Problem { BAD_CHARACTER, EMPTY_KEY, TOO_SHORT, NOT_A_LINK, HOTP, STEAM, UNSUPPORTED_ALGORITHM, UNSUPPORTED_DIGITS, BAD_PERIOD }

    companion object {
        /** Digit counts the editor offers and links may name. */
        val DIGITS = 6..8

        /** Periods in seconds the editor accepts, up to a day. */
        val PERIOD = 1L..86_400L

        private val LIKELY = mapOf('0' to listOf('O'), '1' to listOf('I', 'L'), '8' to listOf('B'))

        /**
         * Reads [text]. Text holding "://" is a link: `otpauth://totp/` with Key Uri Format
         * parameters (digits 6 to 8, period 1 to 86400 seconds, algorithm SHA1, SHA256 or SHA512 in
         * any case). A link's secret is kept as written when it decodes as Base32 the way KeePass 2
         * reads `TimeOtp-Secret-Base32`; otherwise, and for a typed key, spaces, hyphens and '='
         * are removed and the rest is upper-cased and must be Base32.
         */
        fun parse(text: CharSequence): OtpInput {
            val trimmed = text.toString().trim()
            if (trimmed.contains("://")) return link(trimmed)
            return typedKey(trimmed, OtpSpec.DEFAULT_DIGITS, OtpSpec.DEFAULT_PERIOD, OtpSpec.DEFAULT_ALGORITHM, null, null, fromLink = false)
        }

        /** True when [text], trimmed, starts with the otpauth scheme. */
        fun isLink(text: CharSequence): Boolean = OtpLink.looksLikeLink(text.toString())

        private fun link(text: String): OtpInput {
            val link = OtpLink.parse(text) ?: return Invalid(Problem.NOT_A_LINK)
            when (link.type) {
                "hotp" -> return Invalid(Problem.HOTP)
                "totp" -> Unit
                else -> return Invalid(Problem.NOT_A_LINK)
            }
            if (link["encoder"].equals("steam", ignoreCase = true)) return Invalid(Problem.STEAM)
            val algorithm = link.algorithm() ?: return Invalid(Problem.UNSUPPORTED_ALGORITHM)
            val digits = link.number("digits", OtpSpec.DEFAULT_DIGITS.toLong())?.takeIf { it in DIGITS }?.toInt()
                ?: return Invalid(Problem.UNSUPPORTED_DIGITS)
            val period = link.number("period", OtpSpec.DEFAULT_PERIOD)?.takeIf { it in PERIOD } ?: return Invalid(Problem.BAD_PERIOD)
            val label = link.label
            val labelIssuer = label.substringBefore(':', "").trim().ifEmpty { null }
            val account = label.substringAfter(':').trim().ifEmpty { null }
            val issuer = link["issuer"]?.trim()?.ifEmpty { null } ?: labelIssuer
            val secret = link["secret"].orEmpty()
            val asWritten = secret.toCharArray()
            try {
                val decoded = OtpEncodings.base32(asWritten)
                if (decoded != null && decoded.isNotEmpty()) {
                    decoded.fill(0)
                    return Valid(OtpSetup(ProtectedText.of(secret), digits, period, algorithm), issuer, account, fromLink = true)
                }
            } finally {
                asWritten.fill('\u0000')
            }
            return typedKey(secret, digits, period, algorithm, issuer, account, fromLink = true)
        }

        private fun typedKey(text: String, digits: Int, period: Long, algorithm: OtpAlgorithm, issuer: String?, account: String?, fromLink: Boolean): OtpInput {
            val chars = CharArray(text.length)
            var n = 0
            try {
                for (ch in text) {
                    if (ch == ' ' || ch == '-' || ch == '=') continue
                    val upper = if (ch in 'a'..'z') ch - 32 else ch
                    if (upper !in 'A'..'Z' && upper !in '2'..'7') return Invalid(Problem.BAD_CHARACTER, ch, LIKELY[ch].orEmpty())
                    chars[n++] = upper
                }
                if (n == 0) return if (fromLink) Invalid(Problem.EMPTY_KEY) else Blank
                val key = chars.copyOf(n)
                try {
                    val decoded = OtpEncodings.base32(key)
                    if (decoded == null || decoded.isEmpty()) return Invalid(Problem.TOO_SHORT)
                    decoded.fill(0)
                    return Valid(OtpSetup(ProtectedText.of(key), digits, period, algorithm), issuer, account, fromLink)
                } finally {
                    key.fill('\u0000')
                }
            } finally {
                chars.fill('\u0000')
            }
        }
    }
}
