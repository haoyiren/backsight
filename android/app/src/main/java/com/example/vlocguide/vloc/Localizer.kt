package com.example.vlocguide.vloc

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

data class LocalizeResult(
    val R: FloatArray,           // 9, world -> camera
    val t: FloatArray,           // 3
    val matches: Int,
    val inliers: Int,
    val reproj: Float,
    val inlierKeypoints: FloatArray, // n*2
    val inlierPoints: FloatArray,    // n*3
    val verifiedKeypoints: FloatArray, // all ratio-passing matches, n*2
    val verifiedPoints: FloatArray,    // all ratio-passing matches, n*3
)

class Localizer(
    context: Context,
    private val map: MapData,
    assetName: String = "nn_match.onnx",
    threads: Int = 4,
    nnapi: Boolean = false,
) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val mTensor: OnnxTensor

    init {
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(threads)
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        if (nnapi) runCatching { options.addNnapi() }
        session = env.createSession(context.assets.open(assetName).use { it.readBytes() }, options)

        val m = map.numPoints
        val d = map.descDim
        val mT = FloatArray(d * m)
        for (i in 0 until m) {
            for (k in 0 until d) {
                mT[k * m + i] = map.descriptors[i * d + k]
            }
        }
        mTensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(mT), longArrayOf(d.toLong(), m.toLong())
        )
    }

    fun locate(features: XFeatResult, frameW: Int, frameH: Int): LocalizeResult? {
        val t0 = SystemClock.elapsedRealtime()
        val n = features.count
        if (n < 20) return null
        val d = map.descDim
        val q = FloatArray(n * d)
        System.arraycopy(features.descriptors, 0, q, 0, n * d)

        val qTensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(q), longArrayOf(n.toLong(), d.toLong())
        )
        val outputs = session.run(
            mapOf("q" to qTensor, "mT" to mTensor),
            setOf("top_vals", "top_idx"),
        )
        val valsTensor = outputs.get("top_vals").get() as OnnxTensor
        val idxTensor = outputs.get("top_idx").get() as OnnxTensor
        val vals = FloatArray(n * 2)
        valsTensor.floatBuffer.get(vals)
        val idx = LongArray(n * 2)
        idxTensor.longBuffer.get(idx)
        outputs.close()
        qTensor.close()

        val minCos = 0.70f
        val ratio = 0.90f
        val obj = ArrayList<Point3>(n)
        val img = ArrayList<Point>(n)
        val kpIdx = ArrayList<Int>(n)

        for (i in 0 until n) {
            val m1 = idx[i * 2].toInt()
            val m2 = idx[i * 2 + 1].toInt()
            if (m1 < 0 || m1 >= map.numPoints) continue
            val v1 = vals[i * 2]
            val v2 = vals[i * 2 + 1]
            if (v1 < minCos) continue
            val samePoint = m2 in 0 until map.numPoints && map.pointIds[m1] == map.pointIds[m2]
            val d1 = sqrt(max(0f, 2f - 2f * v1))
            val d2 = sqrt(max(0f, 2f - 2f * v2))
            val ratioOk = d2 > 1e-6f && d1 < ratio * d2
            if (!samePoint && !ratioOk) continue

            obj.add(
                Point3(
                    map.points[m1 * 3].toDouble(),
                    map.points[m1 * 3 + 1].toDouble(),
                    map.points[m1 * 3 + 2].toDouble(),
                )
            )
            img.add(Point(features.keypoints[i * 2].toDouble(), features.keypoints[i * 2 + 1].toDouble()))
            kpIdx.add(i)
        }
        Log.i("VlocGuide", "nn_match q=$n map=${map.numPoints} matches=${obj.size} in ${SystemClock.elapsedRealtime() - t0}ms")
        if (obj.size < 30) return null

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
            false, 1000, 6.0f * pxScale, 0.999, inliers, Calib3d.SOLVEPNP_EPNP,
        )
        if (!ok || inliers.empty() || inliers.rows() < 30) return null

        val inlierIdx = IntArray(inliers.rows() * inliers.cols())
        inliers.get(0, 0, inlierIdx)
        val inObj = ArrayList<Point3>(inlierIdx.size)
        val inImg = ArrayList<Point>(inlierIdx.size)
        for (id in inlierIdx) {
            if (id < 0 || id >= obj.size) continue
            inObj.add(obj[id])
            inImg.add(img[id])
        }
        if (inObj.size < 30) return null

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

        var inliersFinal = 0
        var errSum = 0.0
        val kpOut = ArrayList<Float>()
        val ptOut = ArrayList<Float>()
        for (i in obj.indices) {
            val X = doubleArrayOf(
                obj[i].x.toDouble(), obj[i].y.toDouble(), obj[i].z.toDouble()
            )
            val xc = doubleArrayOf(
                R[0] * X[0] + R[1] * X[1] + R[2] * X[2] + T[0],
                R[3] * X[0] + R[4] * X[1] + R[5] * X[2] + T[1],
                R[6] * X[0] + R[7] * X[1] + R[8] * X[2] + T[2],
            )
            if (xc[2] <= 1e-6) continue
            val u = fx * xc[0] / xc[2] + cx
            val v = fy * xc[1] / xc[2] + cy
            val err = hypot(u - img[i].x, v - img[i].y)
            if (err < 6.0 * pxScale) {
                inliersFinal++
                errSum += err
                kpOut.add(features.keypoints[kpIdx[i] * 2])
                kpOut.add(features.keypoints[kpIdx[i] * 2 + 1])
                ptOut.add(obj[i].x.toFloat())
                ptOut.add(obj[i].y.toFloat())
                ptOut.add(obj[i].z.toFloat())
            }
        }
        Log.i("VlocGuide", "PnP matches=${obj.size} inliers=$inliersFinal reproj=${(errSum / max(1, inliersFinal)).toFloat()} in ${SystemClock.elapsedRealtime() - t0}ms")
        if (inliersFinal < 30) return null

        val vKp = FloatArray(obj.size * 2)
        val vPt = FloatArray(obj.size * 3)
        for (i in obj.indices) {
            vKp[i * 2] = features.keypoints[kpIdx[i] * 2]
            vKp[i * 2 + 1] = features.keypoints[kpIdx[i] * 2 + 1]
            vPt[i * 3] = obj[i].x.toFloat()
            vPt[i * 3 + 1] = obj[i].y.toFloat()
            vPt[i * 3 + 2] = obj[i].z.toFloat()
        }
        return LocalizeResult(
            R = R,
            t = T,
            matches = obj.size,
            inliers = inliersFinal,
            reproj = (errSum / inliersFinal).toFloat(),
            inlierKeypoints = kpOut.toFloatArray(),
            inlierPoints = ptOut.toFloatArray(),
            verifiedKeypoints = vKp,
            verifiedPoints = vPt,
        )
    }

    override fun close() {
        mTensor.close()
        session.close()
    }
}
