package com.bhupendra.jarvis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build

/** Makes low-resolution free-service images look cleaner: bigger size plus a gentle sharpen (it cannot invent real detail). */
object ImageFix {
    fun enhance(src: ByteArray): ByteArray {
        var bmp = BitmapFactory.decodeByteArray(src, 0, src.size) ?: return src
        val m = maxOf(bmp.width, bmp.height)
        if (m < 1400) {
            val f = minOf(2f, 1400f / m)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt(), (bmp.height * f).toInt(), true)
        }
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val out = px.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                var r = 0; var g = 0; var b = 0
                for (dy in -1..1) for (dx in -1..1) { val p = px[i + dy * w + dx]; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 }
                val c = px[i]
                val cr = (c shr 16) and 255; val cg = (c shr 8) and 255; val cb = c and 255
                val nr = (cr + (cr - r / 9) * 11 / 10).coerceIn(0, 255)
                val ng = (cg + (cg - g / 9) * 11 / 10).coerceIn(0, 255)
                val nb = (cb + (cb - b / 9) * 11 / 10).coerceIn(0, 255)
                out[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        val res = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        val bo = java.io.ByteArrayOutputStream()
        res.compress(Bitmap.CompressFormat.JPEG, 93, bo)
        return bo.toByteArray()
    }

    /** Size for the free edit service: longest side about 576 px, both sides multiples of 64. */
    fun hordeSize(w: Int, h: Int): Pair<Int, Int> {
        val s = 576f / maxOf(w, h)
        val ww = (((w * s) / 64).toInt() * 64).coerceIn(256, 576)
        val hh = (((h * s) / 64).toInt() * 64).coerceIn(256, 576)
        return ww to hh
    }

    fun webpBase64(src: ByteArray, w: Int, h: Int): String {
        val bmp = BitmapFactory.decodeByteArray(src, 0, src.size) ?: throw Exception("Could not read the photo")
        val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
        val bo = java.io.ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        scaled.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 90, bo)
        return android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP)
    }
}
