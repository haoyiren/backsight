package com.example.vlocguide.vloc

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class XFeatResult(
    val keypoints: FloatArray,   // N * 2, original upright image pixels
    val scores: FloatArray,      // N
    val descriptors: FloatArray, // N * 64, L2-normalised
    val width: Int,
    val height: Int,
) {
    val count: Int get() = scores.size
}

/**
 * XFeat ONNX inference + the exact sparse post-processing used on PC:
 * softmax(65) -> drop dustbin -> 8x8 unfold -> 5x5 NMS -> top-k ->
 * bicubic descriptor sampling -> L2 normalise.
 */
class XFeat(
    context: Context,
    assetName: String = "xfeat.onnx",
    private val threads: Int = 4,
    private val maxSide: Int = 640,
    private val detectionThreshold: Float = 0.05f,
    nnapi: Boolean = false,
) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String

    init {
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(threads)
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        if (nnapi) runCatching { options.addNnapi() }
        val bytes = context.assets.open(assetName).use { it.readBytes() }
        session = env.createSession(bytes, options)
        inputName = session.inputNames.first()
    }

    fun extract(image: GrayImage, maxKeypoints: Int = 1024): XFeatResult {
        val t0 = SystemClock.elapsedRealtime()
        val w = image.width
        val h = image.height
        val longSide = max(w, h)
        val scale = if (longSide > maxSide) maxSide.toFloat() / longSide else 1f
        val rw0 = max(1, (w * scale).roundToInt())
        val rh0 = max(1, (h * scale).roundToInt())

        val src = Mat(h, w, CvType.CV_8UC1)
        src.put(0, 0, image.data)
        val resized = Mat()
        Imgproc.resize(
            src, resized, Size(rw0.toDouble(), rh0.toDouble()), 0.0, 0.0,
            if (scale < 1f) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR,
        )
        val alignedW = max(32, (rw0 / 32) * 32)
        val alignedH = max(32, (rh0 / 32) * 32)
        val aligned = if (alignedW != rw0 || alignedH != rh0) {
            Mat().also {
                Imgproc.resize(
                    resized, it, Size(alignedW.toDouble(), alignedH.toDouble()),
                    0.0, 0.0, Imgproc.INTER_LINEAR,
                )
            }
        } else {
            resized
        }

        val gray = ByteArray(alignedW * alignedH)
        aligned.get(0, 0, gray)
        val input = FloatArray(gray.size) { (gray[it].toInt() and 0xff) / 255f }

        val outputs = session.run(
            mapOf(
                inputName to OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(input),
                    longArrayOf(1, 1, alignedH.toLong(), alignedW.toLong()),
                )
            ),
            setOf("descriptors", "keypoint_logits", "heatmap"),
        )

        val descTensor = outputs.get("descriptors").get() as OnnxTensor
        val logitsTensor = outputs.get("keypoint_logits").get() as OnnxTensor
        val heatTensor = outputs.get("heatmap").get() as OnnxTensor
        val shape = descTensor.info.shape
        val ch = shape[2].toInt()
        val cw = shape[3].toInt()
        val plane = ch * cw

        val desc = FloatArray(64 * plane)
        descTensor.floatBuffer.get(desc)
        val logits = FloatArray(65 * plane)
        logitsTensor.floatBuffer.get(logits)
        val heat = FloatArray(plane)
        heatTensor.floatBuffer.get(heat)
        outputs.close()

        src.release()
        resized.release()
        if (aligned !== resized) aligned.release()

        val H2 = ch * 8
        val W2 = cw * 8
        val heatFull = FloatArray(H2 * W2)
        val exps = FloatArray(65)

        // softmax over 65 channels (including dustbin), keep the first 64
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                val base = y * cw + x
                var mx = -Float.MAX_VALUE
                for (k in 0 until 65) {
                    val v = logits[k * plane + base]
                    if (v > mx) mx = v
                }
                var sum = 0f
                for (k in 0 until 65) {
                    val e = exp((logits[k * plane + base] - mx).toDouble()).toFloat()
                    exps[k] = e
                    sum += e
                }
                val inv = 1f / sum
                for (k in 0 until 64) {
                    val dy = k shr 3
                    val dx = k and 7
                    heatFull[(y * 8 + dy) * W2 + (x * 8 + dx)] = exps[k] * inv
                }
            }
        }

        val candidates = ArrayList<Int>(4096)
        val candidateScores = ArrayList<Float>(4096)
        val kernel = 2
        for (y in 0 until H2) {
            for (x in 0 until W2) {
                val v = heatFull[y * W2 + x]
                if (v <= detectionThreshold) continue
                var isMax = true
                var dy = -kernel
                while (dy <= kernel && isMax) {
                    val yy = y + dy
                    if (yy in 0 until H2) {
                        var dx = -kernel
                        while (dx <= kernel) {
                            val xx = x + dx
                            if (xx in 0 until W2 && heatFull[yy * W2 + xx] > v) {
                                isMax = false
                                break
                            }
                            dx++
                        }
                    }
                    dy++
                }
                if (!isMax) continue
                val reliability = bilinear(heat, cw, ch, x.toFloat(), y.toFloat(), W2, H2)
                val score = v * reliability
                if (score > 0f) {
                    candidates.add(y * W2 + x)
                    candidateScores.add(score)
                }
            }
        }
        val order = candidates.indices.sortedByDescending { candidateScores[it] }

        // normalise dense descriptors over the channel dimension once
        val descNorm = FloatArray(desc.size)
        for (cell in 0 until plane) {
            var sum = 0f
            for (d in 0 until 64) {
                val v = desc[d * plane + cell]
                sum += v * v
            }
            val inv = 1f / sqrt(sum + 1e-12f)
            for (d in 0 until 64) {
                descNorm[cell * 64 + d] = desc[d * plane + cell] * inv
            }
        }

        val kx = w.toFloat() / alignedW
        val ky = h.toFloat() / alignedH
        val topK = min(maxKeypoints, order.size)
        val kpOut = FloatArray(topK * 2)
        val scoreOut = FloatArray(topK)
        val descOut = FloatArray(topK * 64)
        var n = 0
        for (oi in order) {
            if (n >= topK) break
            val idx = candidates[oi]
            val x = (idx % W2).toFloat()
            val y = (idx / W2).toFloat()
            val px = x * kx
            val py = y * ky
            if (px < 4f || py < 4f || px > w - 1 - 4f || py > h - 1 - 4f) continue
            val d = sampleDescriptor(descNorm, cw, ch, W2, H2, x, y)
            kpOut[n * 2] = px
            kpOut[n * 2 + 1] = py
            scoreOut[n] = candidateScores[oi]
            System.arraycopy(d, 0, descOut, n * 64, 64)
            n++
        }

        Log.i("VlocGuide", "XFeat ${w}x${h} -> $n kp in ${SystemClock.elapsedRealtime() - t0}ms")
        return XFeatResult(
            keypoints = kpOut.copyOf(n * 2),
            scores = scoreOut.copyOf(n),
            descriptors = descOut.copyOf(n * 64),
            width = w,
            height = h,
        )
    }

    private fun bilinear(
        src: FloatArray, sw: Int, sh: Int,
        x: Float, y: Float, fullW: Int, fullH: Int,
    ): Float {
        val ix = (x / (fullW - 1).toFloat()) * sw - 0.5f
        val iy = (y / (fullH - 1).toFloat()) * sh - 0.5f
        val x0 = floor(ix).toInt()
        val y0 = floor(iy).toInt()
        val fx = ix - x0
        val fy = iy - y0
        fun g(xx: Int, yy: Int): Float =
            if (xx in 0 until sw && yy in 0 until sh) src[yy * sw + xx] else 0f
        return (g(x0, y0) * (1f - fx) + g(x0 + 1, y0) * fx) * (1f - fy) +
            (g(x0, y0 + 1) * (1f - fx) + g(x0 + 1, y0 + 1) * fx) * fy
    }

    private fun sampleDescriptor(
        descNorm: FloatArray, cw: Int, ch: Int,
        fullW: Int, fullH: Int, x: Float, y: Float,
    ): FloatArray {
        val ix = (x / (fullW - 1).toFloat()) * cw - 0.5f
        val iy = (y / (fullH - 1).toFloat()) * ch - 0.5f
        val fx0 = floor(ix).toInt()
        val fy0 = floor(iy).toInt()
        val out = FloatArray(64)
        for (j in 0..3) {
            val cy = fy0 + j - 1
            val wy = cubic(iy - cy)
            if (wy == 0f) continue
            if (cy !in 0 until ch) continue
            for (i in 0..3) {
                val cx = fx0 + i - 1
                if (cx !in 0 until cw) continue
                val wx = cubic(ix - cx)
                if (wx == 0f) continue
                val weight = wx * wy
                val base = (cy * cw + cx) * 64
                for (d in 0 until 64) out[d] += descNorm[base + d] * weight
            }
        }
        var sum = 0f
        for (v in out) sum += v * v
        val inv = 1f / sqrt(sum + 1e-12f)
        for (d in out.indices) out[d] *= inv
        return out
    }

    /** PyTorch grid_sample bicubic kernel (a = -0.75). */
    private fun cubic(x: Float): Float {
        val a = -0.75f
        val ax = abs(x)
        return when {
            ax <= 1f -> ((a + 2f) * ax - (a + 3f)) * ax * ax + 1f
            ax < 2f -> (((a * ax - 5f * a) * ax + 8f * a) * ax - 4f * a)
            else -> 0f
        }
    }

    override fun close() {
        session.close()
    }
}
