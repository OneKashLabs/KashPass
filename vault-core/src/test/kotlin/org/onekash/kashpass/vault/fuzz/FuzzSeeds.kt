package org.onekash.kashpass.vault.fuzz

import kotlin.random.Random
import org.onekash.kashpass.vault.corpus.Corpus
import org.onekash.kashpass.vault.fixtures.Fixtures
import org.onekash.kashpass.vault.kdbx.DecoderRig
import org.onekash.kashpass.vault.testing.Gzip
import org.onekash.kashpass.vault.testing.KdbxToolkit
import org.onekash.kashpass.vault.testing.RawKdbx

/**
 * The seed inputs of each fuzz target: derived from the corrupted corpus, and for the encode
 * targets from the fixtures' XML and fixed random choices.
 */
internal object FuzzSeeds {

    /** Every corpus file, whole. */
    val files: List<ByteArray> by lazy { Corpus.all.map { it.bytes } }

    // The payload of every corpus case whose MACs are valid for the toolkit's key, with its
    // compression.
    private val payloads: List<Pair<ByteArray, Boolean>> by lazy {
        Corpus.all.mapNotNull { c ->
            runCatching {
                val raw = RawKdbx.parse(c.bytes)
                val effective = KdbxToolkit.effective(raw)
                KdbxToolkit.payload(c.bytes, DecoderRig.key(c.file())) to effective.gzip
            }.getOrNull()
        }.distinctBy { it.first.contentHashCode() to it.second }
    }

    /** Inputs for the body and cross-decode targets. */
    val bodies: List<ByteArray> by lazy { payloads.map { (p, gzip) -> FuzzTargets.bodyInput(p, gzip) } }

    /**
     * The XML of every fixture and of every corpus case about the XML layer, dates and
     * Meta/Binaries.
     */
    val xml: List<ByteArray> by lazy {
        val fixtures = Fixtures.kdbx4Opening.map { Fixtures.file(it) }
        val cases = Corpus.all.filter { c -> listOf("xml-", "spec-date-", "spec-meta-binary-", "spec-inner-", "attachment-").any { c.name.startsWith(it) } }.map { it.file() }
        (fixtures + cases).mapNotNull { f -> runCatching { KdbxToolkit.open(f.bytes, DecoderRig.key(f)).layers.xml }.getOrNull() }
            .distinctBy { it.contentHashCode() }
    }

    /** Inner headers followed by their XML. */
    val innerHeaders: List<ByteArray> by lazy {
        payloads.mapNotNull { (p, gzip) -> if (gzip) runCatching { Gzip.decompress(p) }.getOrNull()?.takeIf { it.size <= 4 * 1024 * 1024 } else p }
            .distinctBy { it.contentHashCode() }
    }

    /** The KDF parameters and public custom data of every corpus header that parses. */
    val dictionaries: List<ByteArray> by lazy {
        Corpus.all.flatMap { c ->
            runCatching { RawKdbx.parse(c.bytes).fields.filter { it.id == RawKdbx.KDF_PARAMETERS || it.id == RawKdbx.PUBLIC_CUSTOM_DATA }.map { it.data } }.getOrDefault(emptyList())
        }.distinctBy { it.contentHashCode() }
    }

    /**
     * Inputs for the round-trip target: every combination of the first byte's settings bits,
     * followed by fixed random choices of attachments, protected values and edits.
     */
    val roundTrips: List<ByteArray> by lazy {
        (0 until 64).map { i -> byteArrayOf(i.toByte()) + Random(i).nextBytes(48 + i * 11) }
    }

    /** Inputs for the cross-encode target: each XML seed after a byte choosing its settings. */
    val crossEncodes: List<ByteArray> by lazy { xml.mapIndexed { i, x -> byteArrayOf((i * 7 % 64).toByte()) + x } }

    /** Setup links, typed keys and one-time code field values, one per line. */
    val otps: List<ByteArray> by lazy {
        val key = "JBSWY3DPEHPK3PXP"
        listOf(
            key, "jbsw y3dp-ehpk 3pxp==", "J", "", "JBSWY3D1", "otpauth://totp/a?secret=$key",
            "otpauth://totp/Site:me@site.test?secret=$key&issuer=Site&algorithm=SHA256&digits=8&period=60",
            "OTPAUTH://TOTP/%E4%B8%AD%20x:y?SECRET=$key&Algorithm=sha512&digits=7&period=86400#f",
            "otpauth://totp/a?secret=JBSW%20Y3DP%3D&period=0", "otpauth://hotp/a?secret=$key&counter=1",
            "otpauth://totp/a?secret=$key&encoder=steam", "otpauth://totp/a%?secret=$key", "https://site.test/?secret=$key",
            "otpauth://totp/a?secret=$key&digits=4294967296", "otpauth://totp/a?secret=$key&secret=GEZDGNBV",
            "\nplain text\n\n\n\n8\n60\nHMAC-SHA-512", "\n\n48656c6c6f\n\n\n+7 \n-0\n", "\n\n\n$key\n\n0\n\nHMAC-SHA-256",
            "otpauth://totp/a?secret=$key\n\n\n\nSGVsbG8h3q2+7w==\n\n4294967295", "\n\n\n\n\n\n\n\ncounter key",
        ).map { it.toByteArray() }
    }

    /** Attachments with each byte order mark, valid and invalid text, and binary bytes. */
    val attachments: List<ByteArray> by lazy {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        val text = "1111-2222\r\n\u00E9\u4E2D\uD83D\uDD11\t\n"
        val marks = listOf(bytes() to Charsets.UTF_8, bytes(0xEF, 0xBB, 0xBF) to Charsets.UTF_8, bytes(0xFF, 0xFE) to Charsets.UTF_16LE, bytes(0xFE, 0xFF) to Charsets.UTF_16BE)
        marks.flatMap { (mark, charset) -> listOf(mark, mark + text.toByteArray(charset), mark + text.toByteArray(charset).let { it.copyOf(it.size - 1) }, mark + "a\u0000b".toByteArray(charset)) } +
            listOf(bytes(0xC0, 0x80), bytes(0xED, 0xA0, 0x80), bytes(0xF4, 0x90, 0x80, 0x80), bytes(0xE2, 0x82), bytes(0x1B, 0x0C), bytes(0x1A))
    }
}
