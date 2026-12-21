package org.onekash.kashpass.vault.otp

/**
 * Decodes one-time code keys and numbers by the rules KeePass 2 applies to its `TimeOtp-*`
 * fields, so KashPass makes a code exactly when KeePass 2 does. Each decoder returns null for
 * text the rule refuses and never throws; it reads char arrays so the caller can wipe them.
 */
internal object OtpEncodings {

    /**
     * Decodes RFC 4648 Base32 in either case. Text whose length is not a multiple of 8 is padded
     * with '='. Each 8-character block is read up to its first '=', and the rest of that block is
     * skipped; a character outside A-Z, a-z and 2-7 before that returns null. Bits that don't
     * fill a byte at the end of a block are dropped.
     */
    fun base32(text: CharArray): ByteArray? {
        val padded = (text.size + 7) / 8 * 8
        val out = ByteArray(padded / 8 * 5)
        var n = 0
        var block = 0
        while (block < padded) {
            var bits = 0L
            var count = 0
            for (j in 0 until 8) {
                val i = block + j
                val ch = if (i < text.size) text[i] else '='
                if (ch == '=') break
                val v = when (ch) {
                    in 'A'..'Z' -> ch - 'A'
                    in 'a'..'z' -> ch - 'a'
                    in '2'..'7' -> ch - '2' + 26
                    else -> {
                        out.fill(0)
                        return null
                    }
                }
                bits = (bits shl 5) or v.toLong()
                count += 5
            }
            val extra = count % 8
            bits = bits ushr extra
            val bytes = (count - extra) / 8
            for (b in 0 until bytes) out[n + b] = (bits ushr (8 * (bytes - 1 - b))).toByte()
            n += bytes
            block += 8
        }
        return out.copyOf(n).also { out.fill(0) }
    }

    /**
     * Decodes hex in either case. An odd length returns null; a character that is not a hex
     * digit counts as 0.
     */
    fun hex(text: CharArray): ByteArray? {
        if (text.size % 2 != 0) return null
        return ByteArray(text.size / 2) { ((nibble(text[2 * it]) shl 4) or nibble(text[2 * it + 1])).toByte() }
    }

    private fun nibble(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> 0
    }

    /**
     * Decodes Base64 (RFC 4648 section 4) as .NET's Convert.FromBase64String does: space, tab,
     * CR and LF are skipped; the rest must be a multiple of 4 characters, with at most two '='
     * and only at the end. Anything else returns null.
     */
    fun base64(text: CharArray): ByteArray? {
        val chars = CharArray(text.size)
        try {
            var len = 0
            for (ch in text) if (ch != ' ' && ch != '\t' && ch != '\r' && ch != '\n') chars[len++] = ch
            if (len % 4 != 0) return null
            var pad = 0
            while (pad < 2 && len - pad > 0 && chars[len - pad - 1] == '=') pad++
            val out = ByteArray(len / 4 * 3 - pad)
            var n = 0
            var i = 0
            while (i < len) {
                var group = 0
                for (j in 0 until 4) {
                    val ch = chars[i + j]
                    val v = when {
                        i + j >= len - pad -> 0
                        ch in 'A'..'Z' -> ch - 'A'
                        ch in 'a'..'z' -> ch - 'a' + 26
                        ch in '0'..'9' -> ch - '0' + 52
                        ch == '+' -> 62
                        ch == '/' -> 63
                        else -> {
                            out.fill(0)
                            return null
                        }
                    }
                    group = (group shl 6) or v
                }
                for (b in 0 until 3) if (n < out.size) out[n++] = (group ushr (16 - 8 * b)).toByte()
                i += 4
            }
            return out
        } finally {
            chars.fill('\u0000')
        }
    }

    /**
     * Parses an unsigned 32-bit integer as .NET's uint.TryParse does: leading and trailing
     * U+0009 to U+000D and spaces are allowed, then one optional '+' or '-', then ASCII digits.
     * A negative value other than 0, a value above 4294967295 or any other text returns null.
     */
    fun unsigned(text: String): Long? {
        fun white(ch: Char) = ch == ' ' || ch in '\u0009'..'\u000D'
        var start = 0
        var end = text.length
        while (start < end && white(text[start])) start++
        while (end > start && white(text[end - 1])) end--
        var negative = false
        if (start < end && (text[start] == '+' || text[start] == '-')) {
            negative = text[start] == '-'
            start++
        }
        if (start == end) return null
        var value = 0L
        for (i in start until end) {
            val ch = text[i]
            if (ch !in '0'..'9') return null
            value = value * 10 + (ch - '0')
            if (value > 0xFFFF_FFFFL) return null
        }
        return if (negative && value != 0L) null else value
    }
}
