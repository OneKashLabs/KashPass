package org.onekash.kashpass.vault.otp

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * An `otpauth://TYPE/LABEL?PARAMETERS` link (Key Uri Format), split by hand: the scheme and type
 * are compared ignoring case, the query is split on '&', each name and value is percent-decoded
 * (RFC 3986, '+' stays '+') as UTF-8, and a repeated parameter takes its last value. A fragment
 * is dropped. [parse] returns null for text that is not such a link or holds a bad percent
 * sequence.
 */
internal class OtpLink private constructor(val type: String, val label: String, private val parameters: Map<String, String>) {

    /** Returns the parameter [name] (compared ignoring case), or null when absent. */
    operator fun get(name: String): String? = parameters[name.lowercase()]

    /**
     * Returns the parameter [name] as ASCII digits up to 4294967295: [default] when absent or
     * empty, null when it is not such a number.
     */
    fun number(name: String, default: Long): Long? {
        val text = this[name]
        if (text.isNullOrEmpty()) return default
        if (text.length > 10 || text.any { it !in '0'..'9' }) return null
        return text.toLong().takeIf { it <= 0xFFFF_FFFFL }
    }

    /**
     * Returns the `algorithm` parameter, compared ignoring case: SHA1 when absent or empty, null
     * when unsupported.
     */
    fun algorithm(): OtpAlgorithm? {
        val a = this["algorithm"]
        if (a.isNullOrEmpty()) return OtpSpec.DEFAULT_ALGORITHM
        return OtpAlgorithm.entries.firstOrNull { it.linkName.equals(a, ignoreCase = true) }
    }

    override fun toString() = "OtpLink(type=$type)"

    companion object {
        private const val SCHEME = "otpauth://"

        /** True when [text], trimmed, starts with the otpauth scheme. */
        fun looksLikeLink(text: String): Boolean = text.trim().startsWith(SCHEME, ignoreCase = true)

        fun parse(text: String): OtpLink? {
            val s = text.trim()
            if (!s.startsWith(SCHEME, ignoreCase = true)) return null
            val rest = s.substring(SCHEME.length).substringBefore('#')
            val pathEnd = rest.indexOf('?').let { if (it < 0) rest.length else it }
            val path = rest.substring(0, pathEnd)
            val type = path.substringBefore('/').lowercase()
            if (type.isEmpty()) return null
            val label = decode(path.substringAfter('/', "")) ?: return null
            val parameters = HashMap<String, String>()
            if (pathEnd < rest.length) {
                for (part in rest.substring(pathEnd + 1).split('&')) {
                    if (part.isEmpty()) continue
                    val name = decode(part.substringBefore('=')) ?: return null
                    val value = decode(part.substringAfter('=', "")) ?: return null
                    parameters[name.lowercase()] = value
                }
            }
            return OtpLink(type, label, parameters)
        }

        // Percent-decodes [text] as UTF-8; null for a bad sequence or invalid UTF-8.
        private fun decode(text: String): String? {
            if ('%' !in text) return text
            val bytes = ByteArray(text.length * 3)
            var n = 0
            var i = 0
            try {
                while (i < text.length) {
                    if (text[i] == '%') {
                        if (i + 2 >= text.length) return null
                        val hi = hexDigit(text[i + 1])
                        val lo = hexDigit(text[i + 2])
                        if (hi < 0 || lo < 0) return null
                        bytes[n++] = ((hi shl 4) or lo).toByte()
                        i += 3
                    } else {
                        val next = text.indexOf('%', i).let { if (it < 0) text.length else it }
                        val encoded = text.substring(i, next).encodeToByteArray()
                        encoded.copyInto(bytes, n)
                        n += encoded.size
                        i = next
                    }
                }
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                return try {
                    decoder.decode(ByteBuffer.wrap(bytes, 0, n)).toString()
                } catch (e: CharacterCodingException) {
                    null
                }
            } finally {
                bytes.fill(0)
            }
        }

        private fun hexDigit(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }
    }
}
