package com.example.vlocguide.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.Surface
import androidx.camera.core.ImageProxy
import com.example.vlocguide.vloc.GrayImage

object FrameConverter {
    fun surfaceRotationToDegrees(rotation: Int): Int = when (rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    /** RGBA_8888 ImageProxy -> upright grayscale image. */
    fun imageProxyToGray(image: ImageProxy): GrayImage {
        val w = image.width
        val h = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val gray = ByteArray(w * h)
        val limit = buffer.limit()
        for (y in 0 until h) {
            val row = y * rowStride
            val outRow = y * w
            for (x in 0 until w) {
                val i = row + x * pixelStride
                if (i + 2 >= limit) {
                    gray[outRow + x] = 0
                } else {
                    val r = buffer.get(i).toInt() and 0xff
                    val g = buffer.get(i + 1).toInt() and 0xff
                    val b = buffer.get(i + 2).toInt() and 0xff
                    gray[outRow + x] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
                }
            }
        }
        return rotateGray(GrayImage(w, h, gray), image.imageInfo.rotationDegrees)
    }

    /** RGBA_8888 ImageProxy -> upright ARGB bitmap (for shutter). */
    fun imageProxyToBitmap(image: ImageProxy): Bitmap {
        val w = image.width
        val h = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val limit = buffer.limit()
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * rowStride
            val outRow = y * w
            for (x in 0 until w) {
                val i = row + x * pixelStride
                pixels[outRow + x] = if (i + 2 >= limit) {
                    0xff000000.toInt()
                } else {
                    val r = buffer.get(i).toInt() and 0xff
                    val g = buffer.get(i + 1).toInt() and 0xff
                    val b = buffer.get(i + 2).toInt() and 0xff
                    (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
        var bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val rotation = image.imageInfo.rotationDegrees
        if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, w, h, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }

    fun rotateGray(src: GrayImage, degrees: Int): GrayImage {
        val d = ((degrees % 360) + 360) % 360
        if (d == 0) return src
        val w = src.width
        val h = src.height
        return when (d) {
            90 -> {
                val nw = h
                val nh = w
                val out = ByteArray(w * h)
                for (y in 0 until h) for (x in 0 until w) {
                    out[x * nw + (h - 1 - y)] = src.data[y * w + x]
                }
                GrayImage(nw, nh, out)
            }
            180 -> {
                val out = ByteArray(w * h)
                for (y in 0 until h) for (x in 0 until w) {
                    out[(h - 1 - y) * w + (w - 1 - x)] = src.data[y * w + x]
                }
                GrayImage(w, h, out)
            }
            270 -> {
                val nw = h
                val nh = w
                val out = ByteArray(w * h)
                for (y in 0 until h) for (x in 0 until w) {
                    out[(w - 1 - x) * nw + y] = src.data[y * w + x]
                }
                GrayImage(nw, nh, out)
            }
            else -> src
        }
    }
}
