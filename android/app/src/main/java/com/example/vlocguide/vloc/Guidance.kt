package com.example.vlocguide.vloc

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val POS_TOL = 0.08f
private const val ANG_TOL = 5.0f
private const val ARRIVE_DIST = 0.12f
private const val PRIORITY_TRANSLATION = 0.15f
private const val MAX_TIPS = 2

data class GuidanceResult(
    val dist: Float,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    val angle: Float,
    val arrived: Boolean,
    val tips: List<String>,
    val score: Float,
    val displacement: FloatArray,
    val refQuad: FloatArray?, // 4 * 2 in query pixels
)

fun computeGuidance(
    poseR: FloatArray,
    poseT: FloatArray,
    map: MapData,
    frameW: Int,
    frameH: Int,
): GuidanceResult {
    val refDepth = if (map.refDepth.isFinite() && map.refDepth > 0f) map.refDepth else 1f
    val cCur = cameraCenter(poseR, poseT)
    val cRef = cameraCenter(map.refR, map.refT)

    val disp = FloatArray(3)
    val dx = cRef[0] - cCur[0]
    val dy = cRef[1] - cCur[1]
    val dz = cRef[2] - cCur[2]
    for (i in 0..2) {
        disp[i] = (poseR[i * 3] * dx + poseR[i * 3 + 1] * dy + poseR[i * 3 + 2] * dz) / refDepth
    }
    val dist = sqrt(disp[0] * disp[0] + disp[1] * disp[1] + disp[2] * disp[2])

    // R_cr = R_cur * R_ref^T
    val rcr = FloatArray(9)
    for (i in 0..2) for (j in 0..2) {
        var sum = 0f
        for (k in 0..2) sum += poseR[i * 3 + k] * map.refR[j * 3 + k]
        rcr[i * 3 + j] = sum
    }
    val a0 = rcr[2]
    val a1 = rcr[5]
    val a2 = rcr[8]
    val b0 = rcr[0]
    val b1 = rcr[3]
    val yaw = Math.toDegrees(atan2(a0, a2).toDouble()).toFloat()
    val pitch = Math.toDegrees(atan2(-a1, hypot(a0, a2)).toDouble()).toFloat()
    val roll = Math.toDegrees(atan2(b1, b0).toDouble()).toFloat()
    val angle = Math.toDegrees(acos(a2.coerceIn(-1f, 1f)).toDouble()).toFloat()
    val arrived = dist < ARRIVE_DIST && angle < ANG_TOL

    val tips = buildTips(disp, yaw, pitch, roll, arrived)
    val score = if (arrived) 1f else {
        ((1f - min(dist, 1f)) * (1f - min(angle, 45f) / 45f)).coerceIn(0f, 1f)
    }
    return GuidanceResult(
        dist = dist,
        yaw = yaw,
        pitch = pitch,
        roll = roll,
        angle = angle,
        arrived = arrived,
        tips = tips,
        score = score,
        displacement = disp,
        refQuad = referenceQuad(poseR, poseT, map, frameW, frameH, refDepth),
    )
}

private fun cameraCenter(R: FloatArray, t: FloatArray): FloatArray {
    // c = -R^T t
    return floatArrayOf(
        -(R[0] * t[0] + R[3] * t[1] + R[6] * t[2]),
        -(R[1] * t[0] + R[4] * t[1] + R[7] * t[2]),
        -(R[2] * t[0] + R[5] * t[1] + R[8] * t[2]),
    )
}

private fun buildTips(
    disp: FloatArray, yaw: Float, pitch: Float, roll: Float, arrived: Boolean,
): List<String> {
    if (arrived) return listOf("已到达参考机位，可以拍摄")
    val trans = ArrayList<Pair<Float, String>>()
    if (disp[0] > POS_TOL) trans.add(abs(disp[0]) to "向右移动")
    else if (disp[0] < -POS_TOL) trans.add(abs(disp[0]) to "向左移动")
    if (disp[1] > POS_TOL) trans.add(abs(disp[1]) to "向下移动")
    else if (disp[1] < -POS_TOL) trans.add(abs(disp[1]) to "向上移动")
    if (disp[2] > POS_TOL) trans.add(abs(disp[2]) to "向前移动")
    else if (disp[2] < -POS_TOL) trans.add(abs(disp[2]) to "向后移动")

    val rot = ArrayList<Pair<Float, String>>()
    if (abs(yaw) > ANG_TOL) rot.add(abs(yaw) to if (yaw > 0) "向右转" else "向左转")
    if (abs(pitch) > ANG_TOL) rot.add(abs(pitch) to if (pitch > 0) "抬头" else "低头")
    if (abs(roll) > ANG_TOL) rot.add(abs(roll) to if (roll > 0) "顺时针旋转" else "逆时针旋转")

    trans.sortByDescending { it.first }
    rot.sortByDescending { it.first }
    val maxTrans = trans.firstOrNull()?.first ?: 0f
    val ordered = if (maxTrans > PRIORITY_TRANSLATION) {
        trans.map { it.second } + rot.map { it.second }
    } else {
        rot.map { it.second } + trans.map { it.second }
    }
    return ordered.distinct().take(MAX_TIPS).ifEmpty { listOf("微调对齐") }
}

private fun referenceQuad(
    poseR: FloatArray, poseT: FloatArray, map: MapData,
    frameW: Int, frameH: Int, depth: Float,
): FloatArray? {
    val refW = if (map.refImageWidth > 0) map.refImageWidth else map.width
    val refH = if (map.refImageHeight > 0) map.refImageHeight else map.height
    if (refW <= 1 || refH <= 1) return null

    val sRef = refW.toFloat() / map.width
    val fxRef = map.fx * sRef
    val fyRef = map.fy * sRef
    val cxRef = map.cx * sRef
    val cyRef = map.cy * sRef
    if (fxRef <= 0f || fyRef <= 0f) return null

    val sCurW = frameW.toFloat() / map.width
    val sCurH = frameH.toFloat() / map.height
    val fxCur = map.fx * sCurW
    val fyCur = map.fy * sCurH
    val cxCur = map.cx * sCurW
    val cyCur = map.cy * sCurH

    // R_cr and t_cr: X_cur = R_cur * X_world + t_cur
    val rcr = FloatArray(9)
    for (i in 0..2) for (j in 0..2) {
        var sum = 0f
        for (k in 0..2) sum += poseR[i * 3 + k] * map.refR[j * 3 + k]
        rcr[i * 3 + j] = sum
    }
    val tcr = FloatArray(3)
    for (i in 0..2) {
        tcr[i] = poseT[i] - (rcr[i * 3] * map.refT[0] + rcr[i * 3 + 1] * map.refT[1] + rcr[i * 3 + 2] * map.refT[2])
    }

    val corners = arrayOf(
        floatArrayOf(0f, 0f),
        floatArrayOf(refW - 1f, 0f),
        floatArrayOf(refW - 1f, refH - 1f),
        floatArrayOf(0f, refH - 1f),
    )
    val out = FloatArray(8)
    for ((i, corner) in corners.withIndex()) {
        val xr = (corner[0] - cxRef) / fxRef * depth
        val yr = (corner[1] - cyRef) / fyRef * depth
        val zr = depth
        val xc = rcr[0] * xr + rcr[1] * yr + rcr[2] * zr + tcr[0]
        val yc = rcr[3] * xr + rcr[4] * yr + rcr[5] * zr + tcr[1]
        val zc = rcr[6] * xr + rcr[7] * yr + rcr[8] * zr + tcr[2]
        if (zc <= 1e-6f) return null
        out[i * 2] = fxCur * xc / zc + cxCur
        out[i * 2 + 1] = fyCur * yc / zc + cyCur
    }
    return out
}
