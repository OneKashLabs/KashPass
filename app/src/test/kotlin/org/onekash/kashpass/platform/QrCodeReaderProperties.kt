package org.onekash.kashpass.platform

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.vault.testing.PropertyRuns
import org.robolectric.RobolectricTestRunner

/** Camera frames and images holding random setup links, turned and inverted, and damaged frames. */
@RunWith(RobolectricTestRunner::class)
class QrCodeReaderProperties {

    private class Frame(val text: String, val luma: ByteArray, val size: Int, val stride: Int, val seed: Int) {
        override fun toString() = "Frame(${text.length} characters, $size, stride $stride, seed $seed)"
    }

    private val frames: Arb<Frame> = arbitrary { rs ->
        val r = rs.random
        fun word(from: Int, to: Int) = List(r.nextInt(from, to)) { "abcXYZ019%20.@-".random(r) }.joinToString("").replace("%", "%25")
        val key = List(r.nextInt(16, 65)) { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".random(r) }.joinToString("")
        val text = "otpauth://totp/${word(1, 20)}:${word(1, 20)}?secret=$key&issuer=${word(1, 20)}"
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.entries.random(r), EncodeHintType.CHARACTER_SET to "UTF-8")
        val size = r.nextInt(300, 500)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        repeat(r.nextInt(4)) { matrix.rotate90() }
        val stride = size + listOf(0, 1, 64).random(r)
        val dark = r.nextInt(0, 60)
        val light = r.nextInt(180, 256)
        val inverted = r.nextBoolean()
        val luma = ByteArray(stride * size) { i ->
            val x = i % stride
            if (x >= size) r.nextInt().toByte() else (if (matrix[x, i / stride] != inverted) dark else light).toByte()
        }
        Frame(text, luma, size, stride, r.nextInt())
    }

    /**
     * The QR library misses about 1 in 400 clean frames, where the code's own pattern resembles a
     * corner mark; the camera's next frame differs. More misses than 1 in 50 fail the test.
     */
    @Test
    fun `a frame holding a setup link gives that link, turned, inverted and with row padding`() = runBlocking<Unit> {
        var read = 0
        var missed = 0
        checkAll(PropertyRuns.config(400), frames) { f ->
            val text = QrCodeReader.decodeLuma(f.luma, f.size, f.size, f.stride)
            if (text == null) missed++ else assertEquals(f.text, text)
            read++
        }
        assertTrue("$missed of $read missed", missed * 50 <= read)
    }

    @Test
    fun `every image holding a setup link gives that link`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(400), frames) { f ->
            val pixels = IntArray(f.size * f.size) { i ->
                val grey = f.luma[i / f.size * f.stride + i % f.size].toInt() and 0xFF
                Color.rgb(grey, grey, grey)
            }
            val bitmap = Bitmap.createBitmap(pixels, f.size, f.size, Bitmap.Config.ARGB_8888)
            assertEquals(f.text, QrCodeReader.decodeBitmap(bitmap))
        }
    }

    @Test
    fun `a damaged frame gives the link or nothing`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(200), frames) { f ->
            val r = Random(f.seed)
            val from = r.nextInt(f.luma.size)
            for (i in from until minOf(f.luma.size, from + r.nextInt(f.luma.size / 2))) f.luma[i] = r.nextInt().toByte()
            QrCodeReader.decodeLuma(f.luma, f.size, f.size, f.stride)?.let { assertEquals(f.text, it) }
        }
    }
}
