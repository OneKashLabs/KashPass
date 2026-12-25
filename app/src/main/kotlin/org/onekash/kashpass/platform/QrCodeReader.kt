package org.onekash.kashpass.platform

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.IOException

/** What a chosen image held. */
sealed interface ImageScan {
    class Found(val text: String) : ImageScan {
        override fun toString() = "Found"
    }

    data object NoQrCode : ImageScan

    data object Unreadable : ImageScan
}

/**
 * Decodes QR codes in memory: camera frames (their luma plane) and images the user chose. Each
 * frame or image is tried as it is and inverted, for light codes on dark screens: first with a
 * black level per area, for uneven light, then with one for the whole image, for a screen's pixel
 * grid and low contrast. ZXing misses a few clear codes one way up and reads them the other way, so
 * an image is also tried upside down; for the camera the next frame is another try. An image with
 * transparent pixels is tried over white, then over black.
 * Nothing is written to storage. [QrCodeReaderTest] covers frames, inverted frames, a pixel grid,
 * noise and images; [QrCodeReaderProperties] covers random setup links.
 */
object QrCodeReader {

    /** The longest side an image is decoded at; larger images are scaled down while decoding. */
    const val MAX_IMAGE_SIDE = 2048

    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    /**
     * Returns the text of a QR code in [luma], one byte per pixel, [width] by [height] pixels with
     * [rowStride] bytes per row; null when there is none.
     */
    fun decodeLuma(luma: ByteArray, width: Int, height: Int, rowStride: Int = width): String? =
        decode(PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false))

    /** Returns the text of a QR code in [bitmap], or null. */
    fun decodeBitmap(bitmap: Bitmap): String? {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        try {
            if (pixels.all { it ushr 24 == 0xFF }) return decodePixels(pixels, bitmap)
            val blended = IntArray(pixels.size)
            try {
                return over(pixels, blended, 0xFF, bitmap) ?: over(pixels, blended, 0x00, bitmap)
            } finally {
                blended.fill(0)
            }
        } finally {
            pixels.fill(0)
        }
    }

    // Decodes [pixels] blended over the grey level [background], written into [out].
    private fun over(pixels: IntArray, out: IntArray, background: Int, bitmap: Bitmap): String? {
        for (i in pixels.indices) out[i] = blend(pixels[i], background)
        return decodePixels(out, bitmap)
    }

    // Decodes opaque [pixels] of [bitmap]'s size as they are, then upside down; reverses them in
    // place for that.
    private fun decodePixels(pixels: IntArray, bitmap: Bitmap): String? {
        decode(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))?.let { return it }
        pixels.reverse()
        return decode(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))
    }

    /**
     * Reads the image at [uri] into memory, scaled down to at most [MAX_IMAGE_SIDE] pixels on its
     * longest side, and decodes a QR code in it. Runs on the caller's thread; call it off the main
     * thread.
     */
    fun decodeImage(resolver: ContentResolver, uri: Uri): ImageScan {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > MAX_IMAGE_SIDE) {
                    val scale = MAX_IMAGE_SIDE.toDouble() / longest
                    decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
                }
            }
        } catch (e: IOException) {
            return ImageScan.Unreadable
        } catch (e: IllegalArgumentException) {
            return ImageScan.Unreadable
        } catch (e: SecurityException) {
            return ImageScan.Unreadable
        } catch (e: OutOfMemoryError) {
            return ImageScan.Unreadable
        }
        return try {
            decodeBitmap(bitmap)?.let(ImageScan::Found) ?: ImageScan.NoQrCode
        } finally {
            bitmap.recycle()
        }
    }

    // Blends an unpremultiplied ARGB pixel over the grey level [background] and returns it opaque.
    private fun blend(pixel: Int, background: Int): Int {
        val alpha = pixel ushr 24
        if (alpha == 0xFF) return pixel
        fun channel(shift: Int) = (((pixel shr shift) and 0xFF) * alpha + background * (0xFF - alpha)) / 0xFF
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun decode(source: LuminanceSource): String? {
        val inverted = source.invert()
        return attempt(HybridBinarizer(source))
            ?: attempt(HybridBinarizer(inverted))
            ?: attempt(GlobalHistogramBinarizer(source))
            ?: attempt(GlobalHistogramBinarizer(inverted))
    }

    private fun attempt(binarizer: Binarizer): String? = try {
        QRCodeReader().decode(BinaryBitmap(binarizer), hints).text
    } catch (e: ReaderException) {
        null
    } catch (e: RuntimeException) {
        // A malformed frame or image is no code, never a crash.
        null
    }
}
