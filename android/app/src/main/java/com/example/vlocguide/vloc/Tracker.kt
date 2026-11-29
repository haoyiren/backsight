package com.example.vlocguide.vloc

import android.util.Log
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** KLT tracking + PnP, mirroring the PC tracking path. */
class Tracker(private val map: MapData) {

    fun track(
        prev: GrayImage,
        cur: GrayImage,
        prevKeypoints: FloatArray,
        prevPoints: FloatArray,
        prevR: FloatArray,
        prevT: FloatArray,
        frameW: Int,
        frameH: Int,
    ): LocalizeResult? {
        if (prevKeypoints.size < 50 || prevPoints.size < 75) return null
        val n = prevKeypoints.size / 2
        val src = Mat(prev.height, prev.width, CvType.CV_8UC1)
        src.put(0, 0, prev.data)
        val dst = Mat(cur.height, cur.width, CvType.CV_8UC1)
        dst.put(0, 0, cur.data)
        val p0 = MatOfPoint2f()
        p0.fromArray(*Array(n) { Point(prevKeypoints[it * 2].toDouble(), prevKeypoints[it * 2 + 1].toDouble()) })
        val p1 = MatOfPoint2f()
        val status = MatOfByte()
        val err = MatOfFloat()
        Video.calcOpticalFlowPyrLK(
            src, dst, p0, p1, status, err,
            Size(21.0, 21.0), 3,
            TermCriteria(TermCriteria.EPS + TermCriteria.COUNT, 30, 0.01),
            0, 0.001,
        )
        if (p1.empty()) return null
        val back = MatOfPoint2f()
        val status2 = MatOfByte()
        val err2 = MatOfFloat()
        Video.calcOpticalFlowPyrLK(
            dst, src, p1, back, status2, err2,
            Size(21.0, 21.0), 3,
            TermCriteria(TermCriteria.EPS + TermCriteria.COUNT, 30, 0.01),
            0, 0.001,
        )
        if (back.empty()) return null

        val s1 = status.toArray()
        val s2 = status2.toArray()
        val next = p1.toArray()
        val backPts = back.toArray()
        val obj = ArrayList<Point3>(n)
        val img = ArrayList<Point>(n)
        val seedKps = ArrayList<Float>(n * 2)
        val seedPts = ArrayList<Float>(n * 3)
        for (i in 0 until n) {
            if (s1.getOrNull(i)?.toInt() != 1 || s2.getOrNull(i)?.toInt() != 1) continue
            val bx = backPts[i].x - prevKeypoints[i * 2]
            val by = backPts[i].y - prevKeypoints[i * 2 + 1]
            if (hypot(bx, by) > 1.0) continue
            obj.add(Point3(prevPoints[i * 3].toDouble(), prevPoints[i * 3 + 1].toDouble(), prevPoints[i * 3 + 2].toDouble()))
            img.add(next[i])
            if (seedKps.size < 800 * 2) {
                seedKps.add(next[i].x.toFloat()); seedKps.add(next[i].y.toFloat())
                seedPts.add(prevPoints[i * 3]); seedPts.add(prevPoints[i * 3 + 1]); seedPts.add(prevPoints[i * 3 + 2])
            }
        }
        if (obj.size < 25) return null

        val s = frameW.toFloat() / map.width
        val fx = map.fx * s
        val fy = map.fy * s
        val cx = map.cx * s
        val cy = map.cy * s
        val pxScale = frameW / 1280f
        val K = Mat(3, 3, CvType.CV_64F)
        K.put(0, 0, fx.toDouble(), 0.0, cx.toDouble(), 0.0, fy.toDouble(), cy.toDouble(), 0.0, 0.0, 1.0)
        val dist = MatOfDouble(map.k1.toDouble(), 0.0, 0.0, 0.0, 0.0)
        val objMat = MatOfPoint3f().apply { fromList(obj) }
        val imgMat = MatOfPoint2f().apply { fromList(img) }
        val rvec = Mat()
        val tvec = Mat()
        val inliers = Mat()
        val ok = Calib3d.solvePnPRansac(
            objMat, imgMat, K, dist, rvec, tvec,
            false, 100, 4.0f * pxScale, 0.99, inliers, Calib3d.SOLVEPNP_EPNP,
        )
        if (!ok || inliers.empty() || inliers.rows() < 25) return null
        val idx = IntArray(inliers.rows() * inliers.cols())
        inliers.get(0, 0, idx)
        val inObj = ArrayList<Point3>()
        val inImg = ArrayList<Point>()
        for (id in idx) {
            if (id in obj.indices) {
                inObj.add(obj[id])
                inImg.add(img[id])
            }
        }
        if (inObj.size < 25) return null
        Calib3d.solvePnPRefineLM(
            MatOfPoint3f().apply { fromList(inObj) },
            MatOfPoint2f().apply { fromList(inImg) },
            K, dist, rvec, tvec,
        )
        val rMat = Mat()
        Calib3d.Rodrigues(rvec, rMat)
        val r = DoubleArray(9)
        rMat.get(0, 0, r)
        val t = DoubleArray(3)
        tvec.get(0, 0, t)
        val R = FloatArray(9) { r[it].toFloat() }
        val T = FloatArray(3) { t[it].toFloat() }

        // sanity: reject implausible jumps
        val cPrev = center(prevR, prevT)
        val cCur = center(R, T)
        val dt = sqrt(
            (cCur[0] - cPrev[0]) * (cCur[0] - cPrev[0]) +
                (cCur[1] - cPrev[1]) * (cCur[1] - cPrev[1]) +
                (cCur[2] - cPrev[2]) * (cCur[2] - cPrev[2])
        ) / max(map.refDepth, 1e-4f)
        var cos = 0f
        for (i in 0..2) for (j in 0..2) {
            var sum = 0f
            for (k in 0..2) sum += R[i * 3 + k] * prevR[j * 3 + k]
            if (i == j) cos += sum
        }
        val dr = Math.toDegrees(acos((((cos - 1f) / 2f).coerceIn(-1f, 1f))).toDouble())
        if (dt > 2.0f || dr > 45.0) {
            Log.d("VlocGuide", "track rejected dt=$dt dr=$dr")
            return null
        }

        var inliersFinal = 0
        var errSum = 0.0
        val kpOut = ArrayList<Float>()
        val ptOut = ArrayList<Float>()
        for (i in obj.indices) {
            val X = obj[i]
            val xc0 = R[0] * X.x.toFloat() + R[1] * X.y.toFloat() + R[2] * X.z.toFloat() + T[0]
            val xc1 = R[3] * X.x.toFloat() + R[4] * X.y.toFloat() + R[5] * X.z.toFloat() + T[1]
            val xc2 = R[6] * X.x.toFloat() + R[7] * X.y.toFloat() + R[8] * X.z.toFloat() + T[2]
            if (xc2 <= 1e-6f) continue
            val u = fx * xc0 / xc2 + cx
            val v = fy * xc1 / xc2 + cy
            val e = hypot((u - img[i].x).toDouble(), (v - img[i].y).toDouble())
            if (e < 4.0 * pxScale) {
                inliersFinal++
                errSum += e
                kpOut.add(img[i].x.toFloat()); kpOut.add(img[i].y.toFloat())
                ptOut.add(X.x.toFloat()); ptOut.add(X.y.toFloat()); ptOut.add(X.z.toFloat())
            }
        }
        if (inliersFinal < 25) return null
        Log.i("VlocGuide", "track valid=${obj.size} inliers=$inliersFinal dt=$dt dr=$dr")
        return LocalizeResult(
            R = R,
            t = T,
            matches = obj.size,
            inliers = inliersFinal,
            reproj = (errSum / inliersFinal).toFloat(),
            inlierKeypoints = kpOut.toFloatArray(),
            inlierPoints = ptOut.toFloatArray(),
            verifiedKeypoints = seedKps.toFloatArray(),
            verifiedPoints = seedPts.toFloatArray(),
        )
    }

    private fun center(R: FloatArray, t: FloatArray): FloatArray = floatArrayOf(
        -(R[0] * t[0] + R[3] * t[1] + R[6] * t[2]),
        -(R[1] * t[0] + R[4] * t[1] + R[7] * t[2]),
        -(R[2] * t[0] + R[5] * t[1] + R[8] * t[2]),
    )
}
