package org.onekash.kashpass.vault.fuzz

import java.nio.charset.Charset
import java.util.UUID
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.index.AttachmentKind
import org.onekash.kashpass.vault.index.EntryAttachments
import org.onekash.kashpass.vault.index.documentOf
import org.onekash.kashpass.vault.kdbx.Attachment
import org.onekash.kashpass.vault.otp.OtpAlgorithm
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.otp.OtpKey
import org.onekash.kashpass.vault.otp.OtpReading
import org.onekash.kashpass.vault.otp.OtpSetup
import org.onekash.kashpass.vault.otp.OtpSpec
import org.onekash.kashpass.vault.testing.TestVaults

/**
 * Checks for the text KashPass reads from an entry or a scanned code. Each throws
 * [AssertionError] when a rule is broken; the property tests and [FuzzTargets] share them.
 */
internal object ContentTargets {

    private val OTP_FIELDS = listOf(OtpKey.OTP) + OtpKey.SECRETS + OtpKey.SETTINGS + "HmacOtp-Secret"
    private val TIMES = listOf(Long.MIN_VALUE, -1L, 0L, 59L, 1_766_000_017L, Long.MAX_VALUE)

    /** Returns the fields a save of [setup] writes. */
    fun savedFields(setup: OtpSetup): Map<String, FieldText> = buildMap {
        put(OtpKey.SECRET_BASE32, FieldText.Protected(setup.secret))
        put(OtpKey.LENGTH, FieldText.Plain(setup.digits.toString()))
        put(OtpKey.PERIOD, FieldText.Plain(setup.period.toString()))
        put(OtpKey.ALGORITHM, FieldText.Plain(if (setup.algorithm == OtpAlgorithm.SHA1) "" else "HMAC-SHA-" + setup.algorithm.name.removePrefix("SHA")))
    }

    /**
     * Reads [text] as a typed or scanned setup, as an entry's `otp` field, and as the values of
     * the one-time code fields, one per line. A setup the editor accepts must make the same codes
     * once saved, and when it is a link with a plain Base32 secret, as the entry field too.
     */
    fun otp(text: String) {
        val input = OtpInput.parse(text)
        val link = OtpKey.read(mapOf(OtpKey.OTP to FieldText.Plain(text)))
        checkCodes(link)
        if (input is OtpInput.Valid) {
            val spec = input.setup.spec()
            checkCodes(spec)
            val saved = OtpKey.read(savedFields(input.setup))
            if (saved !is OtpReading.Code || !saved.spec.sameAs(spec)) throw AssertionError("a saved setup reads as $saved")
            if (input.fromLink && input.setup.secret.reveal().all { it in 'A'..'Z' || it in 'a'..'z' || it in '2'..'7' } && PLAIN_SECRET.containsMatchIn(text)) {
                if (link !is OtpReading.Code || !link.spec.sameAs(spec)) throw AssertionError("the link reads as $link in an entry")
            }
        }
        checkCodes(OtpKey.read(OTP_FIELDS.zip(text.split('\n')).associate { (k, v) -> k to FieldText.Plain(v) }))
    }

    // One secret parameter of Base32 characters alone.
    private val PLAIN_SECRET = Regex("^[^?]*\\?(?!.*secret=.*secret=)[^#]*\\bsecret=[A-Za-z2-7]+(&|#|\\s*$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    private fun checkCodes(reading: OtpReading?) {
        if (reading is OtpReading.Code) checkCodes(reading.spec)
    }

    private fun checkCodes(spec: OtpSpec) {
        for (time in TIMES) {
            val code = spec.code(time)
            if (code.length != spec.digits || code.any { it !in '0'..'9' }) throw AssertionError("$spec gives a code of ${code.length} characters")
        }
    }

    private val template: VaultDocument by lazy {
        val entry = "<Entry><UUID>AAAAAAAAAAAAAAAAAAAAAg==</UUID><Binary><Key>f</Key><Value Ref=\"0\" /></Binary></Entry>"
        documentOf(TestVaults.rawXmlVault(TestVaults.keePassXml(entry), listOf(ByteArray(1))))
    }
    private val entryId = UUID(0L, 2L).toString()

    /**
     * Reads [data] as an entry's attachment, which must be text exactly when [expectedText] gives
     * one, and the same text.
     */
    fun attachment(data: ByteArray) {
        val before = data.copyOf()
        val document = template.run { VaultDocument(xml, settings, listOf(Attachment(protected = false, data)), credentials, protectedValues, xmlBytes, saveability) }
        val kind = EntryAttachments.kinds(document, entryId)["f"]
        val text = EntryAttachments.text(document, entryId, "f")
        val expected = if (data.size > EntryAttachments.MAX_BYTES) null else expectedText(data)
        val expectedKind = when {
            data.size > EntryAttachments.MAX_BYTES -> AttachmentKind.TOO_LARGE
            expected == null -> AttachmentKind.NOT_TEXT
            else -> AttachmentKind.TEXT
        }
        if (kind != expectedKind) throw AssertionError("$kind, expected $expectedKind")
        if (text != expected) throw AssertionError("the text differs")
        if (!data.contentEquals(before)) throw AssertionError("the attachment changed")
    }

    /**
     * Returns [data] as text, or null: decoded leniently, it is valid when it encodes back to the
     * same bytes, and it holds no binary control character.
     */
    private fun expectedText(data: ByteArray): String? {
        fun starts(vararg mark: Int) = data.size >= mark.size && mark.indices.all { data[it] == mark[it].toByte() }
        val (charset, skip) = when {
            starts(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            starts(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            starts(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> Charsets.UTF_8 to 0
        }
        val body = data.copyOfRange(skip, data.size)
        val text = String(body, charset as Charset)
        return text.takeIf { it.toByteArray(charset).contentEquals(body) && it.none { c -> c < ' ' && c !in "\t\n\u000C\r\u001B" } }
    }
}
