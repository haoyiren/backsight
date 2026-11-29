package com.example.vlocguide.vloc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parser for the PC-produced VLOCMAP1 map.
 *
 * Only `points` and `descriptors` are needed for localization; `point_ids`,
 * `colors` and the embedded reference JPEG are optional extras.
 */
class MapData private constructor(
    val name: String,
    val rotation: Int?,
    val width: Int,
    val height: Int,
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    val k1: Float,
    val points: FloatArray,        // M * 3
    val descriptors: FloatArray,   // M * D
    val pointIds: IntArray,        // M
    val colors: ByteArray?,        // M * 3 (optional)
    val refR: FloatArray,          // 9, world -> camera
    val refT: FloatArray,          // 3
    val refDepth: Float,
    val refImage: Bitmap?,
    val refImageWidth: Int,
    val refImageHeight: Int,
    val descDim: Int,
    val version: Int,
) {
    val numPoints: Int get() = points.size / 3
    val numUniquePoints: Int get() = if (pointIds.isEmpty()) 0 else (pointIds.maxOrNull() ?: 0) + 1

    companion object {
        fun load(file: File): MapData = load(file.readBytes())

        fun load(bytes: ByteArray): MapData {
            require(bytes.size >= 12) { "map.bin truncated" }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(8)
            buf.get(magic)
            require(String(magic, Charsets.US_ASCII) == "VLOCMAP1") { "bad map magic" }

            val headerLen = buf.int
            require(headerLen > 0 && 12 + headerLen <= bytes.size) { "bad header length" }
            val headerBytes = ByteArray(headerLen)
            buf.get(headerBytes)
            val header = JSONObject(String(headerBytes, Charsets.UTF_8))

            val n = header.getInt("num_points")
            val d = header.optInt("desc_dim", 64)
            val payload = (12 + headerLen + 3) / 4 * 4
            require(bytes.size >= payload + n * 12 + n * d * 2) { "map.bin truncated" }
            buf.position(payload)

            val points = FloatArray(n * 3)
            for (i in points.indices) points[i] = buf.float

            val desc = FloatArray(n * d)
            for (i in desc.indices) desc[i] = halfToFloat(buf.short)

            val pointIds = IntArray(n)
            if (buf.remaining() >= n * 4) {
                for (i in pointIds.indices) pointIds[i] = buf.int
            } else {
                for (i in pointIds.indices) pointIds[i] = i
            }

            val hasColors = header.optBoolean("has_colors", false)
            val colors = if (hasColors && buf.remaining() >= n * 3) {
                ByteArray(n * 3).also { buf.get(it) }
            } else {
                null
            }

            val imageBytes = header.optInt("ref_image_bytes", 0)
            val refImageBytes = if (imageBytes > 0 && buf.remaining() >= imageBytes) {
                ByteArray(imageBytes).also { buf.get(it) }
            } else {
                null
            }
            val refImage = refImageBytes?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size)
            }

            val cam = header.getJSONObject("camera")
            val model = cam.optString("model", "SIMPLE_RADIAL")
            val p = cam.getJSONArray("params")
            var fx = 0f
            var fy = 0f
            var cx = 0f
            var cy = 0f
            var k1 = 0f
            when (model) {
                "PINHOLE" -> {
                    fx = p.getDouble(0).toFloat()
                    fy = p.getDouble(1).toFloat()
                    cx = p.getDouble(2).toFloat()
                    cy = p.getDouble(3).toFloat()
                }
                "SIMPLE_PINHOLE" -> {
                    fx = p.getDouble(0).toFloat()
                    fy = fx
                    cx = p.getDouble(1).toFloat()
                    cy = p.getDouble(2).toFloat()
                }
                else -> {
                    fx = p.getDouble(0).toFloat()
                    fy = fx
                    cx = p.getDouble(1).toFloat()
                    cy = p.getDouble(2).toFloat()
                    if (p.length() > 3) k1 = p.getDouble(3).toFloat()
                }
            }

            val refPose = header.getJSONObject("ref_pose")
            val rJson = refPose.getJSONArray("R")
            val tJson = refPose.getJSONArray("t")
            val refR = FloatArray(9)
            if (rJson.length() == 9 && (rJson.length() == 0 || rJson.opt(0) !is org.json.JSONArray)) {
                for (i in 0 until 9) refR[i] = rJson.getDouble(i).toFloat()
            } else {
                var k = 0
                for (i in 0 until rJson.length()) {
                    val row = rJson.getJSONArray(i)
                    for (j in 0 until row.length()) {
                        if (k < 9) refR[k++] = row.getDouble(j).toFloat()
                    }
                }
            }
            val refT = FloatArray(3) { tJson.getDouble(it).toFloat() }

            val refSize = header.optJSONArray("ref_image_size")
            val refW = refSize?.optInt(0, 0) ?: 0
            val refH = refSize?.optInt(1, 0) ?: 0
            val rotation = if (header.isNull("rotation")) null else header.optInt("rotation")

            return MapData(
                name = header.optString("name", ""),
                rotation = rotation,
                width = cam.getInt("width"),
                height = cam.getInt("height"),
                fx = fx,
                fy = fy,
                cx = cx,
                cy = cy,
                k1 = k1,
                points = points,
                descriptors = desc,
                pointIds = pointIds,
                colors = colors,
                refR = refR,
                refT = refT,
                refDepth = header.getDouble("ref_depth").toFloat(),
                refImage = refImage,
                refImageWidth = refW,
                refImageHeight = refH,
                descDim = d,
                version = header.optInt("version", 1),
            )
        }

        private fun halfToFloat(bits: Short): Float {
            val h = bits.toInt() and 0xffff
            val sign = (h ushr 15) and 1
            val exp = (h ushr 10) and 0x1f
            val mant = h and 0x3ff
            val out = when {
                exp == 0 -> {
                    if (mant == 0) {
                        sign shl 31
                    } else {
                        var m = mant
                        var e = -1
                        while ((m and 0x400) == 0) {
                            m = m shl 1
                            e--
                        }
                        (sign shl 31) or ((e + 127) shl 23) or ((m and 0x3ff) shl 13)
                    }
                }
                exp == 31 -> (sign shl 31) or 0x7f800000.toInt() or (mant shl 13)
                else -> (sign shl 31) or ((exp - 15 + 127) shl 23) or (mant shl 13)
            }
            return Float.fromBits(out)
        }
    }
}
