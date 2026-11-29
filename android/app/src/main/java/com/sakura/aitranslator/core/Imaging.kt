package com.sakura.aitranslator.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object Imaging {
    const val VISION_MAX_DIM = 2000
    const val VISION_JPEG_QUALITY = 85
    private const val PASSTHROUGH_BYTES = 256 * 1024

    fun sniffImageMime(data: ByteArray): String {
        if (data.size >= 8 &&
            data[0] == 0x89.toByte() &&
            data[1] == 0x50.toByte() &&
            data[2] == 0x4E.toByte() &&
            data[3] == 0x47.toByte() &&
            data[4] == 0x0D.toByte() &&
            data[5] == 0x0A.toByte() &&
            data[6] == 0x1A.toByte() &&
            data[7] == 0x0A.toByte()
        ) {
            return "image/png"
        }
        if (data.size >= 2 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte()) {
            return "image/jpeg"
        }
        if (data.size >= 6) {
            val head = String(data, 0, 6, Charsets.US_ASCII)
            if (head == "GIF87a" || head == "GIF89a") {
                return "image/gif"
            }
        }
        if (data.size >= 2 && data[0] == 0x42.toByte() && data[1] == 0x4D.toByte()) {
            return "image/bmp"
        }
        if (data.size >= 12 &&
            data[0] == 0x52.toByte() &&
            data[1] == 0x49.toByte() &&
            data[2] == 0x46.toByte() &&
            data[3] == 0x46.toByte() &&
            data[8] == 0x57.toByte() &&
            data[9] == 0x45.toByte() &&
            data[10] == 0x42.toByte() &&
            data[11] == 0x50.toByte()
        ) {
            return "image/webp"
        }
        return "application/octet-stream"
    }

    fun downscaleForVision(
        rawBytes: ByteArray,
        maxDim: Int = VISION_MAX_DIM,
        jpegQuality: Int = VISION_JPEG_QUALITY,
    ): ByteArray {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) {
            return rawBytes
        }

        val longest = max(origW, origH)
        val oversized = longest > maxDim
        if (!oversized && rawBytes.size <= PASSTHROUGH_BYTES) {
            return rawBytes
        }

        var sampleSize = 1
        while ((origW / sampleSize) > maxDim * 2 || (origH / sampleSize) > maxDim * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: return rawBytes

        val decodedLongest = max(decoded.width, decoded.height)
        val working = if (decodedLongest > maxDim) {
            val scale = maxDim.toDouble() / decodedLongest.toDouble()
            val nw = (decoded.width * scale).roundToInt().coerceAtLeast(1)
            val nh = (decoded.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, nw, nh, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val out = ByteArrayOutputStream()
        val ok = if (working.hasAlpha()) {
            working.compress(Bitmap.CompressFormat.PNG, 100, out)
        } else {
            working.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(1, 100), out)
        }
        working.recycle()
        if (!ok) {
            return rawBytes
        }
        val encoded = out.toByteArray()
        return if (oversized || encoded.size < rawBytes.size) encoded else rawBytes
    }
}
