package com.example.vlocguide

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.widget.Toast
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.vlocguide.camera.FrameConverter
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.data.Case
import com.example.vlocguide.ui.Accent
import com.example.vlocguide.ui.Bg
import com.example.vlocguide.ui.Card
import com.example.vlocguide.ui.Danger
import com.example.vlocguide.ui.Mint
import com.example.vlocguide.ui.OnAccent
import com.example.vlocguide.ui.Panel
import com.example.vlocguide.ui.SubText
import com.example.vlocguide.ui.TechText
import com.example.vlocguide.ui.VlocTopBar
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private enum class MStage { REF, READY, RECORDING, REVIEW, UPLOADING, DONE, ERROR }

@Composable
fun MappingScreen(appVm: AppViewModel, onBack: () -> Unit, onOpenCases: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember { MappingController(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }
    val hasPermission = ContextCompat.checkSelfPermission(
        context, android.Manifest.permission.CAMERA
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val settings by appVm.settings.collectAsState()
    val config = LocalConfiguration.current
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val hudWidth = (config.smallestScreenWidthDp - 32).coerceAtLeast(280).coerceAtMost(520).dp
    val panelWidth = minOf(340.dp, (config.screenWidthDp * 0.46f).dp)
    val captureAspect = if (settings.captureAspect == "16:9") "16:9" else "4:3"
    val captureRatio = if (captureAspect == "16:9") 16f / 9f else 4f / 3f
    val canChangeAspect = controller.stage == MStage.REF || controller.stage == MStage.READY
    val changeAspect: (String) -> Unit = { next ->
        if (next != captureAspect) {
            if (controller.stage == MStage.READY) {
                controller.reset()
                Toast.makeText(context, "画幅已切换，请重新拍摄参考照", Toast.LENGTH_SHORT).show()
            }
            appVm.setCaptureAspect(next)
        }
    }

    DisposableEffect(lifecycleOwner, hasPermission, captureAspect) {
        var provider: ProcessCameraProvider? = null
        val executor = Executors.newSingleThreadExecutor()
        var displayManager: DisplayManager? = null
        var displayListener: DisplayManager.DisplayListener? = null
        if (hasPermission) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                provider = future.get()
                val strategy = if (captureAspect == "16:9") {
                    AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                } else {
                    AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                }
                val targetSize = if (captureAspect == "16:9") Size(1920, 1080) else Size(1920, 1440)
                val resolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(strategy)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            targetSize,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                    )
                    .build()
                val preview = Preview.Builder().setResolutionSelector(resolutionSelector).build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setResolutionSelector(resolutionSelector)
                    .build()
                analysis.setAnalyzer(executor) { image ->
                    try {
                        controller.onFrame(image)
                    } catch (t: Throwable) {
                        Log.w("VlocGuide", "mapping frame failed", t)
                    } finally {
                        image.close()
                    }
                }
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val dm = context.getSystemService(DisplayManager::class.java)
                displayManager = dm
                val listener = object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) {}
                    override fun onDisplayRemoved(displayId: Int) {}
                    override fun onDisplayChanged(displayId: Int) {
                        if (displayId == previewView.display?.displayId) {
                            preview.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                            analysis.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                            controller.setDisplayRotation(
                                FrameConverter.surfaceRotationToDegrees(
                                    previewView.display?.rotation ?: Surface.ROTATION_0
                                )
                            )
                        }
                    }
                }
                displayListener = listener
                dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
                preview.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                analysis.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                controller.setDisplayRotation(
                    FrameConverter.surfaceRotationToDegrees(
                        previewView.display?.rotation ?: Surface.ROTATION_0
                    )
                )
                val p = provider ?: return@addListener
                p.unbindAll()
                val selector = if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            provider?.unbindAll()
            executor.shutdown()
            displayListener?.let { displayManager?.unregisterDisplayListener(it) }
        }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(start = if (landscape) panelWidth else 0.dp),
            contentAlignment = Alignment.Center,
        ) {
            val landscape = maxWidth > maxHeight
            val mod = if (landscape) {
                Modifier.fillMaxHeight().aspectRatio(captureRatio)
            } else {
                Modifier.fillMaxWidth().aspectRatio(1f / captureRatio)
            }
            Box(mod) {
                if (hasPermission) {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                }
                if (controller.stage == MStage.REVIEW || controller.stage == MStage.UPLOADING) {
                    controller.refPreview?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "ref",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().background(Bg),
                        )
                    }
                }
            }
        }

        if (landscape) {
            Row(
                Modifier.align(Alignment.TopStart).width(panelWidth)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) { Text("←", color = Accent, fontSize = 22.sp) }
                Text("开始建图", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            VlocTopBar("开始建图", onBack)
        }

        val showInfo = !(landscape && controller.stage == MStage.REVIEW)
        if (showInfo) {
            val infoModifier = if (landscape) {
                Modifier.align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 56.dp, end = 12.dp)
                    .width(panelWidth - 24.dp)
            } else {
                Modifier.align(Alignment.TopCenter)
                    .padding(start = 16.dp, top = 64.dp, end = 16.dp)
                    .width(hudWidth)
            }
            Column(
                infoModifier
                    .background(Panel, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (landscape) {
                    Text(
                        controller.title,
                        color = Accent,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        controller.hint,
                        color = SubText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text("画幅", color = TechText, fontSize = 11.sp)
                        AspectChip("4:3", captureAspect == "4:3", canChangeAspect) { changeAspect("4:3") }
                        AspectChip("16:9", captureAspect == "16:9", canChangeAspect) { changeAspect("16:9") }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            controller.title,
                            color = Accent,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text("画幅", color = TechText, fontSize = 11.sp)
                            AspectChip("4:3", captureAspect == "4:3", canChangeAspect) { changeAspect("4:3") }
                            AspectChip("16:9", captureAspect == "16:9", canChangeAspect) { changeAspect("16:9") }
                        }
                    }
                    Text(
                        controller.hint,
                        color = SubText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (controller.stage == MStage.RECORDING) {
                    Text(
                        "已录 ${controller.frameCount} 帧 · ${controller.elapsedSec}s",
                        color = Mint, fontSize = 13.sp, maxLines = 1,
                    )
                }
                controller.error?.let {
                    Text(it, color = Danger, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                controller.resultCase?.let {
                    Text("案例: ${it.name}", color = Mint, fontSize = 12.sp, maxLines = 1)
                }
            }
        }

        if (controller.stage == MStage.REVIEW) {
            val reviewModifier = if (landscape) {
                Modifier.align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 56.dp, end = 12.dp)
                    .width(panelWidth - 24.dp)
            } else {
                Modifier.align(Alignment.BottomCenter).padding(16.dp).widthIn(max = 420.dp)
            }
            Column(
                reviewModifier
                    .background(Card, RoundedCornerShape(14.dp)).padding(12.dp),
            ) {
                Text("${controller.frameCount} 帧 · ${controller.refWidth}×${controller.refHeight}", color = SubText, fontSize = 12.sp)
                controller.error?.let { Text(it, color = Danger, fontSize = 12.sp) }
                OutlinedTextField(
                    value = controller.name,
                    onValueChange = { if (it.length <= 40) controller.name = it },
                    label = { Text("案例名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { controller.retryRecording() }) { Text("重录视频", color = SubText) }
                    TextButton(onClick = { controller.reset() }) { Text("重拍参考", color = SubText) }
                    Button(
                        onClick = { controller.upload(appVm) },
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
                    ) { Text("上传建图") }
                }
            }
        } else if (landscape) {
            MappingControls(
                controller, appVm, onOpenCases,
                Modifier.align(Alignment.BottomStart).padding(12.dp).width(panelWidth - 24.dp),
            )
        } else {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                MappingControls(controller, appVm, onOpenCases, Modifier.fillMaxWidth().padding(16.dp))
            }
        }

        if (controller.stage == MStage.UPLOADING) {
            Box(Modifier.fillMaxSize().background(Bg.copy(alpha = 0.86f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.height(12.dp))
                    Text("上传并建图中…", color = Color.White, fontSize = 16.sp)
                    Text("服务端 SfM 可能需要几十秒", color = TechText, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun MappingControls(
    controller: MappingController,
    appVm: AppViewModel,
    onOpenCases: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (controller.stage) {
            MStage.REF -> Button(
                onClick = { controller.captureRef() },
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
                modifier = Modifier.height(56.dp),
            ) { Text("拍摄参考照") }
            MStage.READY -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = { controller.reset() }) { Text("重拍参考", color = SubText) }
                Button(
                    onClick = { controller.startRecording() },
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
                    modifier = Modifier.height(56.dp),
                ) { Text("开始录制") }
            }
            MStage.RECORDING -> Button(
                onClick = { controller.stopRecording() },
                colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White),
                modifier = Modifier.height(64.dp),
            ) { Text("停止录制") }
            MStage.DONE -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onOpenCases) { Text("查看案例") }
                TextButton(onClick = { controller.reset() }) { Text("再建一个", color = Accent) }
            }
            MStage.ERROR -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { controller.retryRecording() }) { Text("重录视频") }
                TextButton(onClick = { controller.reset() }) { Text("重拍参考", color = SubText) }
                TextButton(onClick = onOpenCases) { Text("返回案例", color = Accent) }
            }
            else -> Unit
        }
    }
}

@Composable
private fun AspectChip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Accent else Card,
            contentColor = if (selected) OnAccent else Color.White,
            disabledContainerColor = if (selected) Accent.copy(alpha = 0.6f) else Card.copy(alpha = 0.6f),
            disabledContentColor = if (selected) OnAccent.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.6f),
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 2.dp),
        modifier = Modifier.height(28.dp),
    ) { Text(text, fontSize = 11.sp) }
}

private class MappingController(private val context: Context) {
    var stage by mutableStateOf(MStage.REF)
        private set
    var lastBitmap by mutableStateOf<Bitmap?>(null)
        private set
    var refPreview by mutableStateOf<Bitmap?>(null)
        private set
    var refWidth by mutableStateOf(1280)
    var refHeight by mutableStateOf(960)
    var frameCount by mutableStateOf(0)
        private set
    var elapsedSec by mutableStateOf(0)
        private set
    var name by mutableStateOf("手机案例")
    var error by mutableStateOf<String?>(null)
        private set
    var resultCase by mutableStateOf<Case?>(null)
        private set

    private var refFile: File? = null
    private val framesDir = File(context.cacheDir, "map_frames").apply {
        deleteRecursively()
        mkdirs()
    }
    private val frames = ArrayList<File>()
    @Volatile private var recording = false
    private var startMs = 0L
    private var lastCaptureMs = 0L
    private var lastBitmapMs = 0L
    @Volatile private var displayRotationDegrees = 0
    private var refRotation = 0
    private var recRotation = 0

    val title: String
        get() = when (stage) {
            MStage.REF -> "第 1 步：拍摄参考机位"
            MStage.READY -> "第 2 步：录制环境"
            MStage.RECORDING -> "录制中"
            MStage.REVIEW -> "第 3 步：确认并上传"
            MStage.UPLOADING -> "上传中"
            MStage.DONE -> "建图完成"
            MStage.ERROR -> "出错了"
        }

    val hint: String
        get() = when (stage) {
            MStage.REF -> "对准目标机位，保持与指导时相同的取景方向"
            MStage.READY -> "从参考机位出发缓慢移动，覆盖多角度"
            MStage.RECORDING -> "保持方向不变，5fps，≤120s，≥20 帧"
            MStage.REVIEW -> "确认参考照、帧数和名称"
            MStage.UPLOADING -> "正在上传并等待服务端 SfM"
            MStage.DONE -> "可以到已下载/素材库查看新案例"
            MStage.ERROR -> error ?: "请重试"
        }

    private fun clearFrames() {
        recording = false
        frames.clear()
        framesDir.deleteRecursively()
        framesDir.mkdirs()
        frameCount = 0
        elapsedSec = 0
    }

    fun setDisplayRotation(degrees: Int) {
        if (degrees == displayRotationDegrees) return
        displayRotationDegrees = degrees
        if (recording && degrees != recRotation) {
            clearFrames()
            error = "录制中不能转动手机；已保留参考照，请重新录制"
            stage = MStage.READY
        }
    }

    fun onFrame(image: ImageProxy) {
        if (stage == MStage.REF || stage == MStage.READY) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBitmapMs >= 500L) {
                lastBitmapMs = now
                lastBitmap = FrameConverter.imageProxyToBitmap(image)
            }
            return
        }
        if (!recording) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastCaptureMs < 200) return
        lastCaptureMs = now
        val bmp = FrameConverter.imageProxyToBitmap(image)
        val file = File(framesDir, "frame_${"%06d".format(frames.size)}.jpg")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        frames.add(file)
        frameCount = frames.size
        elapsedSec = ((now - startMs) / 1000).toInt()
        bmp.recycle()
        if (elapsedSec >= 120) stopRecording()
    }

    fun captureRef() {
        val bmp = lastBitmap ?: run {
            error = "相机画面未就绪"
            return
        }
        val file = File(context.cacheDir, "ref.jpg")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        refFile = file
        refPreview = BitmapFactory.decodeFile(file.path)
        refWidth = bmp.width
        refHeight = bmp.height
        refRotation = displayRotationDegrees
        error = null
        stage = MStage.READY
    }

    fun startRecording() {
        recRotation = displayRotationDegrees
        if (refFile == null) return
        if (refRotation != recRotation) {
            error = "参考照与当前持机方向不一致；请恢复方向后重新录制"
            stage = MStage.READY
            return
        }
        frames.clear()
        framesDir.deleteRecursively()
        framesDir.mkdirs()
        startMs = SystemClock.elapsedRealtime()
        lastCaptureMs = 0
        frameCount = 0
        elapsedSec = 0
        error = null
        recording = true
        stage = MStage.RECORDING
    }

    fun stopRecording() {
        recording = false
        if (frames.size < 20) {
            clearFrames()
            error = "录制太短：至少 20 帧；已保留参考照，请重新录制"
            stage = MStage.READY
        } else {
            error = null
            stage = MStage.REVIEW
        }
    }

    fun retryRecording() {
        clearFrames()
        if (refFile == null) {
            error = "没有参考照，请先拍摄参考照"
            stage = MStage.REF
        } else {
            error = "已保留参考照，请重新录制"
            stage = MStage.READY
        }
    }

    fun reset() {
        recording = false
        frames.clear()
        framesDir.deleteRecursively()
        framesDir.mkdirs()
        refFile = null
        refPreview = null
        lastBitmap = null
        frameCount = 0
        elapsedSec = 0
        error = null
        resultCase = null
        refRotation = 0
        recRotation = 0
        stage = MStage.REF
    }

    fun upload(appVm: AppViewModel) {
        val ref = refFile ?: return
        if (frames.size < 20) {
            error = "帧数不足，请重新录制"
            stage = MStage.REVIEW
            return
        }
        val zip = File(context.cacheDir, "frames.zip")
        runCatching {
            ZipOutputStream(FileOutputStream(zip)).use { zos ->
                frames.forEachIndexed { i, f ->
                    zos.putNextEntry(ZipEntry("frame_${"%06d".format(i)}.jpg"))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }.onFailure {
            error = "打包失败: ${it.message}"
            stage = MStage.REVIEW
            return
        }
        stage = MStage.UPLOADING
        appVm.uploadCase(
            name = name.ifBlank { "手机案例" },
            rotation = recRotation,
            width = refWidth,
            height = refHeight,
            ref = ref,
            framesZip = zip,
        ) { case, err ->
            if (case != null) {
                resultCase = case
                stage = MStage.DONE
            } else {
                error = err ?: "上传失败"
                stage = MStage.REVIEW
            }
        }
    }
}
