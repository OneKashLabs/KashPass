package org.onekash.kashpass.vault.property

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.fuzz.ContentTargets
import org.onekash.kashpass.vault.fuzz.FuzzSeeds
import org.onekash.kashpass.vault.testing.PropertyRuns

/** Attachments of random text, damaged text and random bytes, read as text by the checks. */
class AttachmentTextProperties {

    private val contents: Arb<ByteArray> = arbitrary { rs ->
        val r = rs.random
        val seed = FuzzSeeds.attachments.random(r)
        when (r.nextInt(4)) {
            0 -> r.nextBytes(r.nextInt(0, 64))
            1 -> seed + r.nextBytes(r.nextInt(0, 4))
            2 -> seed.copyOf().also { if (it.isNotEmpty()) it[r.nextInt(it.size)] = r.nextInt().toByte() }
            else -> {
                // Any code points, surrogates and controls included, in one of the encodings.
                val text = buildString { repeat(r.nextInt(0, 40)) { appendCodePoint(if (r.nextInt(20) == 0) r.nextInt(0x110000) else r.nextInt(0x20, 0x3000)) } }
                listOf(text.toByteArray(), "\uFEFF$text".toByteArray(), "\uFEFF$text".toByteArray(Charsets.UTF_16LE), "\uFEFF$text".toByteArray(Charsets.UTF_16BE)).random(r)
            }
        }
    }

    @Test
    fun `an attachment is text exactly when it is valid in its encoding and holds no binary character`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(5_000), contents) { ContentTargets.attachment(it) }
    }
}
