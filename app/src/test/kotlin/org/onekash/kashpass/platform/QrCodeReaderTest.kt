package org.onekash.kashpass.platform

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QrCodeReaderTest {

    private val link = "otpauth://totp/Site:me@site.test?secret=JBSWY3DPEHPK3PXP&issuer=Site"

    // [text] as a QR code, dark modules 0 and light 255, with a quiet zone, [scale] pixels per
    // module, in a frame [pad] bytes wider than the image on each row.
    private fun luma(text: String, size: Int = 300, pad: Int = 0, invert: Boolean = false): Triple<ByteArray, Int, Int> {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val stride = size + pad
        val out = ByteArray(stride * size)
        for (y in 0 until size) for (x in 0 until size) {
            val dark = matrix[x, y] != invert
            out[y * stride + x] = if (dark) 0 else 255.toByte()
        }
        return Triple(out, size, stride)
    }

    @Test
    fun `a frame holding a QR code decodes, with or without row padding`() {
        val (bytes, size, stride) = luma(link)
        assertEquals(link, QrCodeReader.decodeLuma(bytes, size, size, stride))
        val (padded, s2, stride2) = luma(link, pad = 64)
        assertEquals(link, QrCodeReader.decodeLuma(padded, s2, s2, stride2))
    }

    @Test
    fun `an image of one pixel per module decodes, for short and long links`() {
        val links = listOf(
            "otpauth://totp/a?secret=JBSWY3DPEHPK3PXP",
            link,
            "$link&algorithm=SHA256&digits=8&period=60",
            "otpauth://totp/Long%20Site%20Name:someone.else@mail.site.test?secret=${"JBSWY3DPEHPK3PXP".repeat(4)}&issuer=Long%20Site%20Name",
        )
        val unread = links.filter { text ->
            // Asked for no size, the writer uses one pixel per module.
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
            val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            QrCodeReader.decodeBitmap(bitmap) != text
        }
        assertEquals(emptyList<String>(), unread)
    }

    @Test
    fun `an inverted code, light on dark, decodes`() {
        val (bytes, size, stride) = luma(link, invert = true)
        assertEquals(link, QrCodeReader.decodeLuma(bytes, size, size, stride))
    }

    @Test
    fun `a code behind a screen's pixel grid decodes, dark on light and light on dark`() {
        for (invert in listOf(false, true)) {
            val (bytes, size, stride) = luma(link, invert = invert)
            for (y in 0 until size) for (x in 0 until size) {
                val i = y * stride + x
                if (x % 4 == 0 || y % 4 == 0) bytes[i] = ((bytes[i].toInt() and 0xFF) * 2 / 5).toByte()
            }
            assertEquals(link, QrCodeReader.decodeLuma(bytes, size, size, stride))
        }
    }

    @Test
    fun `noise holds no code`() {
        val random = Random(7)
        val bytes = ByteArray(300 * 300).also(random::nextBytes)
        assertNull(QrCodeReader.decodeLuma(bytes, 300, 300))
        assertNull(QrCodeReader.decodeLuma(ByteArray(300 * 300), 300, 300))
    }

    @Test
    fun `a QR code on a transparent background decodes, dark or light`() {
        val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 300, 300)
        for (ink in listOf(Color.BLACK, Color.WHITE)) {
            val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
            for (y in 0 until 300) for (x in 0 until 300) bitmap.setPixel(x, y, if (matrix[x, y]) ink else Color.TRANSPARENT)
            assertEquals(link, QrCodeReader.decodeBitmap(bitmap))
        }
    }

    @Test
    fun `a bitmap holding a QR code decodes`() {
        val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 300, 300)
        val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        for (y in 0 until 300) for (x in 0 until 300) bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        assertEquals(link, QrCodeReader.decodeBitmap(bitmap))
    }
}
