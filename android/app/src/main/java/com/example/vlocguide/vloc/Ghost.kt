package com.example.vlocguide.vloc

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

object Ghost {
    /** Warp the reference image into the current view using the projected quad. */
    fun warp(ref: Bitmap, quad: FloatArray, frameW: Int, frameH: Int): Bitmap? {
        if (frameW <= 1 || frameH <= 1) return null
        val maxSide = 480
        val w = ref.width
        val h = ref.height
        val scale = minOf(1f, maxSide.toFloat() / maxOf(w, h))
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                ref,
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            ref
        }
        val srcMat = Mat()
        Utils.bitmapToMat(small, srcMat)
        val src = MatOfPoint2f(
            Point(0.0, 0.0),
            Point(small.width - 1.0, 0.0),
            Point(small.width - 1.0, small.height - 1.0),
            Point(0.0, small.height - 1.0),
        )
        val dst = MatOfPoint2f(
            Point(quad[0].toDouble(), quad[1].toDouble()),
            Point(quad[2].toDouble(), quad[3].toDouble()),
            Point(quad[4].toDouble(), quad[5].toDouble()),
            Point(quad[6].toDouble(), quad[7].toDouble()),
        )
        val hMat = Imgproc.getPerspectiveTransform(src, dst)
        val out = Mat(frameH, frameW, CvType.CV_8UC4)
        Imgproc.warpPerspective(srcMat, out, hMat, Size(frameW.toDouble(), frameH.toDouble()))
        val bitmap = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(out, bitmap)
        srcMat.release()
        out.release()
        hMat.release()
        if (small !== ref) small.recycle()
        return bitmap
    }
}
