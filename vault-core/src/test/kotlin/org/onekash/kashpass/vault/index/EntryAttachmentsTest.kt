package org.onekash.kashpass.vault.index

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.doc.ContainerRig
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.doc.VaultXmlCodec
import org.onekash.kashpass.vault.doc.open
import org.onekash.kashpass.vault.fixtures.Fixtures
import org.onekash.kashpass.vault.fixtures.TestFiles
import org.onekash.kashpass.vault.index.AttachmentKind.MISSING
import org.onekash.kashpass.vault.index.AttachmentKind.NOT_TEXT
import org.onekash.kashpass.vault.index.AttachmentKind.TEXT
import org.onekash.kashpass.vault.index.AttachmentKind.TOO_LARGE
import org.onekash.kashpass.vault.testing.TestVaults
import org.onekash.kashpass.vault.xml.XmlBytes

class EntryAttachmentsTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun binary(name: String, ref: Int) = "<Binary><Key>$name</Key><Value Ref=\"$ref\" /></Binary>"

    private fun document(binaries: String, vararg attachments: ByteArray): VaultDocument = documentOf(
        TestVaults.rawXmlVault(
            TestVaults.keePassXml("<Entry><UUID>AAAAAAAAAAAAAAAAAAAAAg==</UUID><String><Key>Title</Key><Value>Files</Value></String>$binaries</Entry>"),
            attachments.toList(),
        ),
    )

    private fun entryOf(document: VaultDocument, title: String = "Files"): String =
        VaultIndex.from(document).rows(VaultView.All, "").first { it.title == title }.id

    // Reads each of [contents] as one attachment of an entry.
    private fun read(contents: List<ByteArray>): List<Pair<AttachmentKind, String?>> {
        val document = document(contents.indices.joinToString("") { binary("f$it", it) }, *contents.toTypedArray())
        val id = entryOf(document)
        val kinds = EntryAttachments.kinds(document, id)
        return contents.indices.map { kinds.getValue("f$it") to EntryAttachments.text(document, id, "f$it") }
    }

    private fun assertTexts(vararg cases: Pair<ByteArray, String>) =
        assertEquals(cases.map { TEXT to it.second }, read(cases.map { it.first }))

    private fun assertNotText(vararg cases: ByteArray) =
        assertEquals(cases.map { NOT_TEXT to null }, read(cases.toList()))

    @Test
    fun `an item that several names share is decoded once, and a cancel ends the scan`() {
        val document = document((0 until 5).joinToString("") { binary("f$it", it / 4) }, "a".toByteArray(), "b".toByteArray())
        val id = entryOf(document)
        var decodes = 0
        assertEquals((0 until 5).associate { "f$it" to TEXT }, EntryAttachments.kinds(document, id) { decodes++ })
        assertEquals(2, decodes)
        assertFailsWith<CancellationException> { EntryAttachments.kinds(document, id) { throw CancellationException() } }
    }

    @Test
    fun `UTF-8 reads as text, with every line ending kept`() = assertTexts(
        "1111 2222".toByteArray() to "1111 2222",
        "ünïcödé € \uD83D\uDD11".toByteArray() to "ünïcödé € \uD83D\uDD11",
        "a\r\nb\rc\nd".toByteArray() to "a\r\nb\rc\nd",
        ByteArray(0) to "",
    )

    @Test
    fun `invalid UTF-8 is not text`() = assertNotText(
        bytes(0x61, 0xC0, 0x80),
        bytes(0xE0, 0x80, 0xAF),
        bytes(0xED, 0xA1, 0x8C, 0xED, 0xBE, 0xB4),
        bytes(0xF4, 0x90, 0x80, 0x80),
        bytes(0xF5, 0x80, 0x80, 0x80),
        bytes(0x61, 0xE2, 0x82),
        "caf\u00E9".toByteArray(Charsets.ISO_8859_1),
    )

    @Test
    fun `a leading byte order mark picks the encoding and is left out`() = assertTexts(
        bytes(0xEF, 0xBB, 0xBF) + "key é".toByteArray() to "key é",
        bytes(0xFF, 0xFE) + "key é \uD83D\uDD11".toByteArray(Charsets.UTF_16LE) to "key é \uD83D\uDD11",
        bytes(0xFE, 0xFF) + "key é \uD83D\uDD11".toByteArray(Charsets.UTF_16BE) to "key é \uD83D\uDD11",
        "a\uFEFFb".toByteArray() to "a\uFEFFb",
        bytes(0xFF, 0xFE) + "\uFEFFb".toByteArray(Charsets.UTF_16LE) to "\uFEFFb",
        bytes(0xFF, 0xFE) to "",
    )

    @Test
    fun `invalid or unmarked UTF-16 and UTF-32 are not text`() = assertNotText(
        bytes(0xFF, 0xFE, 0x61),
        bytes(0xFF, 0xFE, 0x3D, 0xD8, 0x61, 0x00),
        bytes(0xFE, 0xFF, 0xDD, 0x11),
        "plain".toByteArray(Charsets.UTF_16LE),
        bytes(0xFF, 0xFE, 0x00, 0x00, 0x61, 0x00, 0x00, 0x00),
    )

    @Test
    fun `each binary control character makes a file not text, and the others are text`() {
        val binary = (0x00..0x08) + 0x0B + (0x0E..0x1A) + (0x1C..0x1F)
        assertEquals((0x00..0x1F).map { if (it in binary) NOT_TEXT else TEXT }, read((0x00..0x1F).map { bytes(0x61, it, 0x62) }).map { it.first })
        assertNotText(bytes(0xFF, 0xFE, 0x01, 0x00))
    }

    @Test
    fun `exactly 1 MiB is read and one byte more is too large, whatever it holds`() {
        val full = ByteArray(1 shl 20) { 'a'.code.toByte() }
        val (atLimit, over, binaryOver) = read(listOf(full, full + bytes(0x61), ByteArray((1 shl 20) + 1)))
        assertEquals(TEXT, atLimit.first)
        assertEquals(1 shl 20, atLimit.second!!.length)
        assertEquals(TOO_LARGE to null, over)
        assertEquals(TOO_LARGE to null, binaryOver)
    }

    @Test
    fun `a value that names no attachment is missing, as are unknown entries and names`() {
        val document = document(binary("gone", 7) + "<Binary><Key>inline</Key><Value>YWJj</Value></Binary>" + binary("ok", 0), "x".toByteArray())
        val id = entryOf(document)
        assertEquals(listOf("gone" to MISSING, "inline" to MISSING, "ok" to TEXT), EntryAttachments.kinds(document, id).toList())
        for (name in listOf("gone", "inline", "unknown")) assertNull(EntryAttachments.text(document, id, name))
        assertEquals(emptyMap(), EntryAttachments.kinds(document, "unknown"))
        assertNull(EntryAttachments.text(document, "unknown", "ok"))
    }

    @Test
    fun `the last Binary of a name counts, by its last Key and last Value`() {
        val document = document(
            binary("a", 0) + binary("b", 1) + binary("a", 1) +
                "<Binary><Key>old</Key><Key>new</Key><Value Ref=\"0\" /><Value Ref=\"2\" /></Binary>",
            "first".toByteArray(), "second".toByteArray(), "third".toByteArray(),
        )
        val id = entryOf(document)
        assertEquals(listOf("a", "b", "new"), EntryAttachments.kinds(document, id).keys.toList())
        assertEquals("second", EntryAttachments.text(document, id, "a"))
        assertEquals("third", EntryAttachments.text(document, id, "new"))
    }

    @Test
    fun `the text attachment of every KeePass 2 sample vault reads, and the document is unchanged`() {
        val fixtures = Fixtures.kdbx4Opening.filter { it.sampleContent }
        for (fixture in fixtures) {
            val file = Fixtures.file(fixture)
            val document = VaultXmlCodec.open(file.bytes, TestFiles.credentials(file), ContainerRig.LIMITS)
            val before = XmlBytes.text(document.xml)
            val id = entryOf(document, "Example Bank")
            assertEquals(TEXT, EntryAttachments.kinds(document, id)["recovery-codes.txt"], fixture.name)
            assertEquals("1111-2222\n3333-4444\n", EntryAttachments.text(document, id, "recovery-codes.txt"), fixture.name)
            assertEquals(before, XmlBytes.text(document.xml), fixture.name)
        }
        assertTrue(fixtures.size > 5)
    }
}
