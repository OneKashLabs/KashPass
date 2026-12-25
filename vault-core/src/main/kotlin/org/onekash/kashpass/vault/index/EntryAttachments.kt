package org.onekash.kashpass.vault.index

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.IdentityHashMap
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.EntryView
import org.onekash.kashpass.vault.doc.VaultDocument

/** What an attachment holds, as far as showing it goes. */
enum class AttachmentKind {
    /** Text that [EntryAttachments.text] returns. */
    TEXT,

    /** Not text by the rules of [EntryAttachments]. */
    NOT_TEXT,

    /** Over [EntryAttachments.MAX_BYTES]; its content is not looked at. */
    TOO_LARGE,

    /** The entry's `Ref` for it is absent or names no item of the file's list. */
    MISSING,
}

/**
 * Reads the text attachments of an entry from the decrypted vault, without changing it.
 *
 * An attachment is text by its content, not its name. A leading byte order mark selects UTF-8 or
 * UTF-16 and is left out of the text; without one only UTF-8 is tried, since a guessed encoding
 * can show wrong characters. Decoding is strict (RFC 3629 section 3, RFC 2781 section 2.2): one
 * invalid sequence makes the attachment not text. So does one control character whose code is a
 * binary data byte of the WHATWG MIME Sniffing standard. [EntryAttachmentsTest] pins each rule.
 */
object EntryAttachments {

    /** The largest attachment read as text. */
    const val MAX_BYTES = 1 shl 20

    /**
     * Returns the kind of each attachment of [entryId] by name, in file order; empty for an
     * unknown entry. An entry holds one attachment per name, the last `Binary` with it. Decodes
     * each attachment up to [MAX_BYTES] once, however many names share it, and keeps no text. Calls
     * [checkCancelled] before each decode; an exception it throws ends the scan.
     */
    fun kinds(document: VaultDocument, entryId: String, checkCancelled: () -> Unit = {}): Map<String, AttachmentKind> {
        val decoded = IdentityHashMap<ByteArray, AttachmentKind>()
        return attachments(document, entryId).mapValues { (_, data) ->
            when {
                data == null -> AttachmentKind.MISSING
                data.size > MAX_BYTES -> AttachmentKind.TOO_LARGE
                else -> decoded.getOrPut(data) {
                    checkCancelled()
                    if (decode(data) == null) AttachmentKind.NOT_TEXT else AttachmentKind.TEXT
                }
            }
        }
    }

    /**
     * Returns the text of [entryId]'s attachment [name], or null unless it is
     * [AttachmentKind.TEXT].
     */
    fun text(document: VaultDocument, entryId: String, name: String): String? =
        attachments(document, entryId)[name]?.takeIf { it.size <= MAX_BYTES }?.let(::decode)

    private fun attachments(document: VaultDocument, entryId: String): Map<String, ByteArray?> =
        DocumentIds.entries(document)[entryId]?.let { EntryView(it, document).attachments() }.orEmpty()

    private fun decode(data: ByteArray): String? {
        val mark = Mark.entries.firstOrNull { it.starts(data) }
        val skip = mark?.bytes?.size ?: 0
        val text = try {
            (mark?.charset ?: Charsets.UTF_8).newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data, skip, data.size - skip))
                .toString()
        } catch (e: CharacterCodingException) {
            return null
        }
        return text.takeIf { it.none(::isBinary) }
    }

    // The WHATWG binary data bytes. Tab, line feed, form feed, carriage return and escape are not
    // among them.
    private fun isBinary(c: Char): Boolean = when (c.code) {
        in 0x00..0x08, 0x0B, in 0x0E..0x1A, in 0x1C..0x1F -> true
        else -> false
    }

    // UTF_16LE and UTF_16BE keep a U+FEFF after the mark as a character; UTF_16 would read a mark
    // itself.
    private enum class Mark(val charset: Charset, vararg codes: Int) {
        UTF_8(Charsets.UTF_8, 0xEF, 0xBB, 0xBF),
        UTF_16_LE(Charsets.UTF_16LE, 0xFF, 0xFE),
        UTF_16_BE(Charsets.UTF_16BE, 0xFE, 0xFF);

        val bytes = ByteArray(codes.size) { codes[it].toByte() }

        fun starts(data: ByteArray) = data.size >= bytes.size && bytes.indices.all { data[it] == bytes[it] }
    }
}
