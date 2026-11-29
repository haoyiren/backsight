package com.example.vlocguide.vloc

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.vlocguide.data.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

data class GuideUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val ready: Boolean = false,
    val status: String = "初始化",
    val tips: String = "",
    val mode: String = "",
    val matches: Int = 0,
    val inliers: Int = 0,
    val reproj: Float = 0f,
    val dist: Float = 0f,
    val angle: Float = 0f,
    val score: Float = 0f,
    val arrived: Boolean = false,
    val refQuad: FloatArray? = null,
    val ghostBitmap: Bitmap? = null,
    val ghostAlpha: Int = 110,
    val frameW: Int = 0,
    val frameH: Int = 0,
    val mapName: String = "",
    val mapAspect: Float = 4f / 3f,
    val testMode: Boolean = false,
    val testBitmap: Bitmap? = null,
    val refBitmap: Bitmap? = null,
    val processing: Boolean = false,
    val savedPath: String? = null,
)

class GuideViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(GuideUiState())
    val state: StateFlow<GuideUiState> = _state.asStateFlow()

    private var map: MapData? = null
    private var xfeat: XFeat? = null
    private var localizer: Localizer? = null
    private var tracker: Tracker? = null
    private var settings = AppSettings.load(app)
    private var loadKey = ""
    private var testBitmap: Bitmap? = null
    private val busy = AtomicBoolean(false)

    private var lastGray: GrayImage? = null
    private var lastColor: Bitmap? = null
    private var seedsKps = FloatArray(0)
    private var seedsPts = FloatArray(0)
    private var poseR: FloatArray? = null
    private var poseT: FloatArray? = null
    private var frameSeq = 0L
    private var lastRelocFrame = 0L
    private var lostStreak = 0
    private var scoreEma = 0f
    private var forceReloc = false

    @Volatile
    var testMode: Boolean = false
        private set

    fun load(mapFile: File?, caseName: String, newSettings: AppSettings) {
        val key = "${mapFile?.absolutePath}|${newSettings.revision}|$caseName"
        if (key == loadKey && _state.value.ready) return
        loadKey = key
        settings = newSettings
        closeEngines()
        resetTracking()
        _state.value = GuideUiState(
            loading = true,
            status = "加载地图与模型…",
            mapName = caseName,
            testBitmap = testBitmap,
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val bytes = if (mapFile != null && mapFile.exists()) {
                    mapFile.readBytes()
                } else {
                    app.assets.open("demo_map.bin").use { it.readBytes() }
                }
                val loaded = MapData.load(bytes)
                val feat = XFeat(
                    app, "xfeat.onnx", settings.threads, settings.maxSide,
                    nnapi = settings.nnapi,
                )
                val loc = Localizer(
                    app, loaded, "nn_match.onnx", settings.threads,
                    nnapi = settings.nnapi,
                )
                val bitmap = testBitmap
                    ?: app.assets.open("demo_query.jpg").use { BitmapFactory.decodeStream(it) }
                testBitmap = bitmap
                map = loaded
                xfeat = feat
                localizer = loc
                tracker = Tracker(loaded)
                Log.i("VlocGuide", "loaded map ${loaded.name} points=${loaded.numPoints} d=${loaded.descDim}")
                _state.value = GuideUiState(
                    loading = false,
                    ready = true,
                    status = "对准参考场景",
                    tips = "缓慢移动，等待重定位",
                    mode = "reloc",
                    mapName = caseName.ifBlank { loaded.name },
                    mapAspect = loaded.width.toFloat() / loaded.height,
                    testBitmap = bitmap,
                    refBitmap = loaded.refImage,
                )
            } catch (t: Throwable) {
                Log.e("VlocGuide", "load failed", t)
                _state.update {
                    it.copy(loading = false, error = "加载失败: ${t.message}")
                }
            }
        }
    }

    fun processFrame(gray: GrayImage, color: Bitmap?, displayRotation: Int = 0) {
        val m = map ?: return
        if (!_state.value.ready || testMode) return
        val mapRot = m.rotation
        if (mapRot != null && displayRotation != mapRot) {
            val hint = if (m.width > m.height) "请把手机横过来" else "请把手机竖起来"
            _state.update {
                it.copy(
                    status = hint, tips = "请保持与建图相同的持机方向", mode = "lost",
                    refQuad = null, ghostBitmap = null, inliers = 0, matches = 0,
                )
            }
            return
        }
        if (mapRot == null) {
            val mapAspect = m.width.toFloat() / m.height
            val qAspect = gray.width.toFloat() / gray.height
            if (abs(mapAspect - qAspect) > 0.01f) {
                val hint = if (m.width > m.height) "请把手机横过来" else "请把手机竖起来"
                _state.update {
                    it.copy(
                        status = hint, tips = "画面方向与地图不一致", mode = "lost",
                        refQuad = null, ghostBitmap = null, inliers = 0, matches = 0,
                    )
                }
                return
            }
        }
        frameSeq++
        if (frameSeq % max(1, settings.stride) != 0L) return
        if (!busy.compareAndSet(false, true)) return
        val isRelocDue = settings.relocEvery > 0 && (frameSeq - lastRelocFrame) >= settings.relocEvery
        val canTrack = !forceReloc && !isRelocDue && lastGray != null && seedsKps.size >= 50 &&
            poseR != null && poseT != null
        viewModelScope.launch(Dispatchers.Default) {
            try {
                var result: LocalizeResult? = null
                var mode = "reloc"
                if (canTrack) {
                    result = tracker?.track(
                        lastGray!!, gray, seedsKps, seedsPts, poseR!!, poseT!!,
                        gray.width, gray.height,
                    )
                    if (result != null) mode = "track"
                }
                if (result == null) {
                    val feats = xfeat?.extract(gray, maxKeypoints()) ?: return@launch
                    result = localizer?.locate(feats, gray.width, gray.height)
                    mode = "reloc"
                }
                if (result == null) {
                    lostStreak++
                    val lostMode = if (lostStreak <= 3) "hold" else "lost"
                    if (lostStreak > 3) {
                        seedsKps = FloatArray(0)
                        seedsPts = FloatArray(0)
                        lastGray = null
                    }
                    _state.update {
                        it.copy(
                            status = if (lostMode == "hold") "跟踪保持" else "目标丢失",
                            tips = if (lostMode == "hold") "请缓慢移动" else "请对准参考场景重新定位",
                            mode = lostMode, inliers = 0, matches = 0, ghostBitmap = null,
                            processing = false,
                        )
                    }
                    return@launch
                }
                lostStreak = 0
                if (mode == "track") {
                    poseR = smooth(poseR!!, result.R)
                    poseT = smoothT(poseT!!, result.t, 0.45f)
                    if (result.inliers < 50) forceReloc = true
                } else {
                    val fused = if (poseR != null && closeEnough(poseR!!, poseT!!, result.R, result.t, m)) {
                        fuse(poseR!!, poseT!!, result.R, result.t, 0.35f)
                    } else {
                        result.R to result.t
                    }
                    poseR = fused.first
                    poseT = fused.second
                    lastRelocFrame = frameSeq
                    forceReloc = false
                }
                val vk = result.verifiedKeypoints
                seedsKps = if (vk.isNotEmpty()) vk else result.inlierKeypoints
                val vp = result.verifiedPoints
                seedsPts = if (vp.isNotEmpty()) vp else result.inlierPoints
                lastGray = gray
                lastColor = color
                val guidance = computeGuidance(poseR!!, poseT!!, m, gray.width, gray.height)
                scoreEma = if (scoreEma <= 0f) guidance.score else 0.7f * scoreEma + 0.3f * guidance.score
                val ghost = if (settings.ghostEnabled && guidance.refQuad != null) {
                    m.refImage?.let { ref ->
                        runCatching { Ghost.warp(ref, guidance.refQuad!!, gray.width, gray.height) }.getOrNull()
                    }
                } else {
                    null
                }
                if (testMode) return@launch
                _state.update {
                    it.copy(
                        status = if (guidance.arrived) "已到达参考机位" else if (mode == "track") "跟踪中" else "已定位",
                        tips = guidance.tips.joinToString(" / "),
                        mode = mode,
                        matches = result.matches,
                        inliers = result.inliers,
                        reproj = result.reproj,
                        dist = guidance.dist,
                        angle = guidance.angle,
                        score = scoreEma,
                        arrived = guidance.arrived,
                        refQuad = guidance.refQuad,
                        ghostBitmap = ghost,
                        ghostAlpha = if (guidance.arrived) 45 else 110,
                        frameW = gray.width,
                        frameH = gray.height,
                        processing = false,
                    )
                }
            } catch (t: Throwable) {
                Log.e("VlocGuide", "frame failed", t)
                _state.update { it.copy(status = "定位异常", tips = t.message ?: "", processing = false) }
            } finally {
                busy.set(false)
            }
        }
    }

    fun runTestImage() {
        val bitmap = testBitmap ?: return
        testMode = true
        _state.update { it.copy(testMode = true, status = "测试图定位中", tips = "", refQuad = null, ghostBitmap = null) }
        viewModelScope.launch(Dispatchers.Default) {
            var waited = 0
            while (busy.get() && waited < 5000) {
                delay(10)
                waited += 10
            }
            if (!busy.compareAndSet(false, true)) return@launch
            try {
                val gray = bitmapToGray(bitmap)
                val feats = xfeat?.extract(gray, maxKeypoints()) ?: return@launch
                val result = localizer?.locate(feats, gray.width, gray.height)
                if (result == null) {
                    _state.update {
                        it.copy(status = "测试图未匹配", tips = "请检查地图与模型", mode = "lost", frameW = gray.width, frameH = gray.height)
                    }
                    return@launch
                }
                val m = map!!
                poseR = result.R
                poseT = result.t
                lastColor = bitmap
                val g = computeGuidance(result.R, result.t, m, gray.width, gray.height)
                val ghost = if (settings.ghostEnabled && g.refQuad != null) {
                    m.refImage?.let { ref -> runCatching { Ghost.warp(ref, g.refQuad!!, gray.width, gray.height) }.getOrNull() }
                } else null
                _state.update {
                    it.copy(
                        status = if (g.arrived) "已到达参考机位" else "测试图已定位",
                        tips = g.tips.joinToString(" / "),
                        mode = "reloc",
                        matches = result.matches,
                        inliers = result.inliers,
                        reproj = result.reproj,
                        dist = g.dist,
                        angle = g.angle,
                        score = g.score,
                        arrived = g.arrived,
                        refQuad = g.refQuad,
                        ghostBitmap = ghost,
                        ghostAlpha = if (g.arrived) 45 else 110,
                        frameW = gray.width,
                        frameH = gray.height,
                        testMode = true,
                        processing = false,
                    )
                }
            } catch (t: Throwable) {
                Log.e("VlocGuide", "test image failed", t)
                _state.update { it.copy(status = "测试图异常", tips = t.message ?: "", processing = false) }
            } finally {
                busy.set(false)
            }
        }
    }

    fun runTestTracking() {
        val bitmap = testBitmap ?: return
        testMode = true
        _state.update { it.copy(testMode = true, status = "测试跟踪中", tips = "", refQuad = null, ghostBitmap = null) }
        viewModelScope.launch(Dispatchers.Default) {
            var waited = 0
            while (busy.get() && waited < 5000) {
                delay(10)
                waited += 10
            }
            if (!busy.compareAndSet(false, true)) return@launch
            try {
                val gray = bitmapToGray(bitmap)
                val feats = xfeat?.extract(gray, maxKeypoints()) ?: return@launch
                val base = localizer?.locate(feats, gray.width, gray.height) ?: run {
                    _state.update { it.copy(status = "测试跟踪失败：初始重定位失败", processing = false) }
                    return@launch
                }
                poseR = base.R
                poseT = base.t
                seedsKps = if (base.verifiedKeypoints.isNotEmpty()) base.verifiedKeypoints else base.inlierKeypoints
                seedsPts = if (base.verifiedPoints.isNotEmpty()) base.verifiedPoints else base.inlierPoints
                lastGray = gray
                val shifted = shiftBitmap(bitmap, 8, 0)
                val gray2 = bitmapToGray(shifted)
                val track = tracker?.track(gray, gray2, seedsKps, seedsPts, poseR!!, poseT!!, gray2.width, gray2.height)
                if (track == null) {
                    _state.update {
                        it.copy(status = "测试跟踪失败", tips = "KLT/PnP 未通过", mode = "lost", processing = false)
                    }
                    return@launch
                }
                poseR = track.R
                poseT = track.t
                seedsKps = if (track.verifiedKeypoints.isNotEmpty()) track.verifiedKeypoints else track.inlierKeypoints
                seedsPts = if (track.verifiedPoints.isNotEmpty()) track.verifiedPoints else track.inlierPoints
                lastGray = gray2
                lastColor = shifted
                val m = map!!
                val g = computeGuidance(track.R, track.t, m, gray2.width, gray2.height)
                val ghost = if (settings.ghostEnabled && g.refQuad != null) {
                    m.refImage?.let { ref -> runCatching { Ghost.warp(ref, g.refQuad!!, gray2.width, gray2.height) }.getOrNull() }
                } else null
                _state.update {
                    it.copy(
                        status = "测试跟踪已定位",
                        tips = g.tips.joinToString(" / "),
                        mode = "track",
                        matches = track.matches,
                        inliers = track.inliers,
                        reproj = track.reproj,
                        dist = g.dist,
                        angle = g.angle,
                        score = g.score,
                        arrived = g.arrived,
                        refQuad = g.refQuad,
                        ghostBitmap = ghost,
                        ghostAlpha = if (g.arrived) 45 else 110,
                        frameW = gray2.width,
                        frameH = gray2.height,
                        testMode = true,
                        processing = false,
                    )
                }
                logTrackTest(track)
            } catch (t: Throwable) {
                Log.e("VlocGuide", "test tracking failed", t)
                _state.update { it.copy(status = "测试跟踪异常", tips = t.message ?: "", processing = false) }
            } finally {
                busy.set(false)
            }
        }
    }

    private fun logTrackTest(track: LocalizeResult) {
        Log.i("VlocGuide", "TEST_TRACK matches=${track.matches} inliers=${track.inliers} reproj=${track.reproj}")
    }

    private fun shiftBitmap(src: Bitmap, dx: Int, dy: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(src, dx.toFloat(), dy.toFloat(), null)
        return out
    }

    fun setCameraMode() {
        testMode = false
        resetTracking()
        _state.update {
            it.copy(testMode = false, status = "对准参考场景", tips = "缓慢移动，等待重定位", refQuad = null, ghostBitmap = null, inliers = 0, mode = "reloc")
        }
    }

    fun reset() {
        resetTracking()
        _state.update {
            it.copy(
                status = if (testMode) "测试图模式" else "对准参考场景",
                tips = "", refQuad = null, ghostBitmap = null, inliers = 0, matches = 0,
                arrived = false, mode = "reloc", dist = 0f, angle = 0f, score = 0f,
            )
        }
    }

    fun capturePhoto() {
        val bitmap = (if (testMode) testBitmap else lastColor) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(
                getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                "VlocGuide",
            )
            dir.mkdirs()
            val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            MediaScannerConnection.scanFile(
                getApplication(), arrayOf(file.absolutePath), arrayOf("image/jpeg"), null
            )
            _state.update { it.copy(savedPath = file.absolutePath) }
        }
    }

    fun consumeSavedPath() {
        _state.update { it.copy(savedPath = null) }
    }

    private fun maxKeypoints(): Int =
        if (settings.maxKeypoints > 0) settings.maxKeypoints else 1024

    private fun resetTracking() {
        lastGray = null
        seedsKps = FloatArray(0)
        seedsPts = FloatArray(0)
        poseR = null
        poseT = null
        frameSeq = 0
        lastRelocFrame = 0
        lostStreak = 0
        scoreEma = 0f
        forceReloc = false
    }

    private fun closeEngines() {
        xfeat?.close()
        localizer?.close()
        xfeat = null
        localizer = null
        tracker = null
    }

    private fun smooth(old: FloatArray, new: FloatArray): FloatArray {
        val a = 0.45f
        val r = FloatArray(9) { old[it] * (1f - a) + new[it] * a }
        return orthonormalize(r)
    }

    private fun smoothT(old: FloatArray, new: FloatArray, alpha: Float): FloatArray =
        FloatArray(3) { old[it] * (1f - alpha) + new[it] * alpha }

    private fun fuse(
        r0: FloatArray, t0: FloatArray, r1: FloatArray, t1: FloatArray, alpha: Float,
    ): Pair<FloatArray, FloatArray> {
        val r = FloatArray(9) { r0[it] * (1f - alpha) + r1[it] * alpha }
        val t = FloatArray(3) { t0[it] * (1f - alpha) + t1[it] * alpha }
        return orthonormalize(r) to t
    }

    private fun orthonormalize(r: FloatArray): FloatArray {
        var x0 = r[0]; var x1 = r[3]; var x2 = r[6]
        var n = sqrt(x0 * x0 + x1 * x1 + x2 * x2).coerceAtLeast(1e-6f)
        x0 /= n; x1 /= n; x2 /= n
        var y0 = r[1]; var y1 = r[4]; var y2 = r[7]
        val d = x0 * y0 + x1 * y1 + x2 * y2
        y0 -= d * x0; y1 -= d * x1; y2 -= d * x2
        n = sqrt(y0 * y0 + y1 * y1 + y2 * y2).coerceAtLeast(1e-6f)
        y0 /= n; y1 /= n; y2 /= n
        val z0 = x1 * y2 - x2 * y1
        val z1 = x2 * y0 - x0 * y2
        val z2 = x0 * y1 - x1 * y0
        return floatArrayOf(x0, y0, z0, x1, y1, z1, x2, y2, z2)
    }

    private fun closeEnough(r0: FloatArray, t0: FloatArray, r1: FloatArray, t1: FloatArray, m: MapData): Boolean {
        val c0 = center(r0, t0)
        val c1 = center(r1, t1)
        val dt = sqrt(
            (c0[0] - c1[0]) * (c0[0] - c1[0]) +
                (c0[1] - c1[1]) * (c0[1] - c1[1]) +
                (c0[2] - c1[2]) * (c0[2] - c1[2])
        ) / max(m.refDepth, 1e-4f)
        var trace = 0f
        for (i in 0..2) for (j in 0..2) {
            var s = 0f
            for (k in 0..2) s += r0[i * 3 + k] * r1[j * 3 + k]
            if (i == j) trace += s
        }
        val dr = Math.toDegrees(acos(((trace - 1f) / 2f).coerceIn(-1f, 1f)).toDouble())
        return dt < 2.0f && dr < 30.0
    }

    private fun center(r: FloatArray, t: FloatArray): FloatArray = floatArrayOf(
        -(r[0] * t[0] + r[3] * t[1] + r[6] * t[2]),
        -(r[1] * t[0] + r[4] * t[1] + r[7] * t[2]),
        -(r[2] * t[0] + r[5] * t[1] + r[8] * t[2]),
    )

    private fun bitmapToGray(bitmap: Bitmap): GrayImage {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            out[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
        return GrayImage(w, h, out)
    }

    override fun onCleared() {
        closeEngines()
        super.onCleared()
    }
}
