package com.example.vlocguide

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Log
import android.os.SystemClock
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vlocguide.camera.FrameConverter
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.data.CaseRepository
import com.example.vlocguide.ui.Accent
import com.example.vlocguide.ui.OnAccent
import com.example.vlocguide.ui.Bg
import com.example.vlocguide.ui.Card
import com.example.vlocguide.ui.Danger
import com.example.vlocguide.ui.Mint
import com.example.vlocguide.ui.Panel
import com.example.vlocguide.ui.SubText
import com.example.vlocguide.ui.TechText
import com.example.vlocguide.vloc.GuideUiState
import com.example.vlocguide.vloc.GuideViewModel
import java.util.concurrent.Executors

private const val TAG = "VlocGuide"

@Composable
fun GuideRoute(
    appVm: AppViewModel,
    caseId: String,
    onBack: () -> Unit,
    startWithTest: Boolean = false,
    startWithTrack: Boolean = false,
) {
    val settings by appVm.settings.collectAsState()
    val context = LocalContext.current
    val repo = remember { CaseRepository(context) }
    val caseName = remember(caseId) { appVm.caseById(caseId)?.name ?: "Demo case" }
    val vm: GuideViewModel = viewModel(key = "guide-$caseId-${settings.revision}")
    val mapFile = remember(caseId) { repo.mapFile(caseId) }
    if (caseId != "demo" && !mapFile.exists()) {
        Column(
            Modifier.fillMaxSize().background(Bg).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("案例未下载", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("请返回案例库下载后再进入指导", color = SubText, fontSize = 14.sp)
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
            ) { Text("返回案例") }
        }
        return
    }
    LaunchedEffect(caseId, settings.revision) {
        vm.load(if (mapFile.exists()) mapFile else null, caseName, settings)
    }
    val state by vm.state.collectAsState()
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { hasPermission = it }

    LaunchedEffect(Unit) {
        if (!hasPermission) launcher.launch(Manifest.permission.CAMERA)
    }
    LaunchedEffect(startWithTest, startWithTrack, state.ready) {
        if (state.ready && !state.testMode) {
            when {
                startWithTrack -> vm.runTestTracking()
                startWithTest -> vm.runTestImage()
            }
        }
    }
    LaunchedEffect(state.savedPath) {
        state.savedPath?.let {
            Toast.makeText(context, "已保存: $it", Toast.LENGTH_SHORT).show()
            vm.consumeSavedPath()
        }
    }

    GuideScreen(
        state = state,
        hasPermission = hasPermission,
        onRequestPermission = { launcher.launch(Manifest.permission.CAMERA) },
        onBack = onBack,
        vm = vm,
    )
}

@Composable
private fun GuideScreen(
    state: GuideUiState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onBack: () -> Unit,
    vm: GuideViewModel,
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val hudWidth = (config.smallestScreenWidthDp - 32).coerceAtLeast(280).coerceAtMost(520).dp
    val infoLeft = 48.dp
    val infoWidth = 128.dp
    val infoHeight = minOf(300.dp, (config.screenHeightDp * 0.62f).dp)
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }

    DisposableEffect(hasPermission, state.testMode, lifecycleOwner, state.mapAspect) {
        var provider: ProcessCameraProvider? = null
        val executor = Executors.newSingleThreadExecutor()
        var displayManager: DisplayManager? = null
        var displayListener: DisplayManager.DisplayListener? = null
        if (hasPermission && !state.testMode) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                provider = future.get()
                val aspect = state.mapAspect
                val selectorBuilder = ResolutionSelector.Builder()
                val targetW: Int
                val targetH: Int
                when {
                    aspect in 0.87f..1.15f -> {
                        targetW = 1280
                        targetH = 1280
                    }
                    aspect >= 1.45f || aspect <= 0.69f -> {
                        selectorBuilder.setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        targetW = 1280
                        targetH = 720
                    }
                    else -> {
                        selectorBuilder.setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        targetW = 1280
                        targetH = 960
                    }
                }
                selectorBuilder.setResolutionStrategy(
                    ResolutionStrategy(
                        Size(targetW, targetH),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    )
                )
                val resolutionSelector = selectorBuilder.build()
                val preview = Preview.Builder().setResolutionSelector(resolutionSelector).build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setResolutionSelector(resolutionSelector)
                    .build()
                var lastColorMs = 0L
                analysis.setAnalyzer(executor) { image ->
                    try {
                        if (!vm.testMode) {
                            val gray = FrameConverter.imageProxyToGray(image)
                            val now = SystemClock.elapsedRealtime()
                            val color = if (now - lastColorMs >= 500L) {
                                lastColorMs = now
                                runCatching { FrameConverter.imageProxyToBitmap(image) }.getOrNull()
                            } else null
                            vm.processFrame(
                                gray, color,
                                FrameConverter.surfaceRotationToDegrees(
                                    previewView.display?.rotation ?: Surface.ROTATION_0
                                ),
                            )
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "analyze failed", t)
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
                        }
                    }
                }
                displayListener = listener
                dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
                preview.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                analysis.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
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

    val orientationMismatch = state.status.contains("横过来") || state.status.contains("竖起来")
    LaunchedEffect(orientationMismatch) {
        previewView.scaleType = if (orientationMismatch) {
            PreviewView.ScaleType.FILL_CENTER
        } else {
            PreviewView.ScaleType.FIT_CENTER
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Bg)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val availableAspect = maxWidth / maxHeight
            val boxMod = when {
                orientationMismatch -> Modifier.fillMaxSize()
                availableAspect > state.mapAspect -> Modifier.fillMaxHeight().aspectRatio(state.mapAspect)
                else -> Modifier.fillMaxWidth().aspectRatio(state.mapAspect)
            }
            Box(boxMod) {
                when {
                    state.testMode && state.testBitmap != null -> Image(
                        bitmap = state.testBitmap.asImageBitmap(),
                        contentDescription = "test query",
                        contentScale = if (orientationMismatch) ContentScale.Crop else ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    hasPermission -> AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    !orientationMismatch -> PermissionPanel(onRequestPermission)
                }
                if (!orientationMismatch) {
                    state.ghostBitmap?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "ghost",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize().alpha(state.ghostAlpha / 255f),
                        )
                    }
                    GuideOverlay(state, Modifier.fillMaxSize())
                }
            }
        }

        if (!orientationMismatch) {
            Row(
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) { Text("← 返回", color = Accent) }
                Text(state.mapName.ifBlank { "Backsight" }, color = SubText, fontSize = 13.sp)
            }

            val infoModifier = if (landscape) {
                Modifier.align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = infoLeft, top = 64.dp, end = 12.dp)
                    .width(infoWidth)
                    .height(infoHeight)
            } else {
                Modifier.align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                    .width(hudWidth)
            }
            Column(infoModifier, horizontalAlignment = Alignment.CenterHorizontally) {
                InfoPanel(
                    state,
                    compact = landscape,
                    modifier = if (landscape) Modifier.fillMaxSize() else Modifier,
                )
            }

            if (landscape) {
                Box(
                    Modifier.align(Alignment.CenterEnd)
                        .padding(end = 16.dp)
                        .width(84.dp)
                        .height(240.dp),
                ) {
                    Shutter(state, vm, Modifier.align(Alignment.Center))
                    Controls(
                        state, vm,
                        Modifier.align(Alignment.Center).offset(y = 88.dp),
                    )
                }
                state.refBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "reference",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(top = 4.dp, end = 16.dp)
                            .size(84.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp)),
                    )
                }
            } else {
                Controls(
                    state, vm,
                    Modifier.align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(16.dp),
                )
                Shutter(
                    state, vm,
                    Modifier.align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 18.dp),
                )
                state.refBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "reference",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(16.dp)
                            .size(84.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp)),
                    )
                }
            }
            if (state.loading) LoadingOverlay()
            state.error?.let { ErrorOverlay(it) }
        }

        if (orientationMismatch) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    state.status,
                    color = Accent,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
    }
}

@Composable
private fun InfoPanel(
    state: GuideUiState,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth()
            .background(Panel, RoundedCornerShape(12.dp))
            .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 12.dp else 14.dp),
    ) {
        Text(
            state.status,
            color = if (state.arrived) Mint else Color.White,
            fontSize = if (compact) 18.sp else 22.sp,
            fontWeight = FontWeight.Bold,
        )
        if (state.tips.isNotBlank()) {
            Text(
                state.tips,
                color = if (state.arrived) Mint else Accent,
                fontSize = if (compact) 13.sp else 16.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { state.score },
            modifier = Modifier.fillMaxWidth().height(4.dp),
            color = if (state.arrived) Mint else Accent,
            trackColor = Color(0x33FFFFFF),
        )
        Spacer(Modifier.height(8.dp))
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "匹配 ${state.matches} · 内点 ${state.inliers} · 误差 ${"%.2f".format(state.reproj)} px",
                    color = TechText, fontSize = 9.sp, maxLines = 2,
                )
                Text(
                    "距离 ${"%.3f".format(state.dist)} · 夹角 ${"%.1f".format(state.angle)}° · ${state.mode}" +
                        if (state.testMode) " · 测图" else "",
                    color = TechText, fontSize = 9.sp, maxLines = 2,
                )
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "匹配 ${state.matches} · 内点 ${state.inliers} · 误差 ${"%.2f".format(state.reproj)} px",
                    color = TechText, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f),
                )
                Text(
                    "距离 ${"%.3f".format(state.dist)} · 夹角 ${"%.1f".format(state.angle)}° · ${state.mode}" +
                        if (state.testMode) " · 测图" else "",
                    color = TechText, fontSize = 11.sp, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun Controls(state: GuideUiState, vm: GuideViewModel, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        if (state.testMode) {
            Button(
                onClick = { vm.setCameraMode() },
                colors = ButtonDefaults.buttonColors(containerColor = Card, contentColor = Color.White),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) { Text("回到相机", fontSize = 12.sp) }
        }
        OutlinedButton(
            onClick = { vm.reset() },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) { Text("重置", color = Accent, fontSize = 12.sp) }
    }
}

@Composable
private fun Shutter(state: GuideUiState, vm: GuideViewModel, modifier: Modifier = Modifier) {
    val color = if (state.arrived) Mint else Accent
    Button(
        onClick = { vm.capturePhoto() },
        modifier = modifier.size(if (state.arrived) 84.dp else 76.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = Card, contentColor = color),
        border = androidx.compose.foundation.BorderStroke(4.dp, color),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Text("拍摄", fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PermissionPanel(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("需要相机权限", color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRequestPermission) { Text("授权相机") }
    }
}

@Composable
private fun GuideOverlay(state: GuideUiState, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val quad = state.refQuad ?: return@Canvas
        val fw = state.frameW
        val fh = state.frameH
        if (fw <= 0 || fh <= 0) return@Canvas
        val sx = size.width / fw.toFloat()
        val sy = size.height / fh.toFloat()
        val pts = List(4) { i -> Offset(quad[i * 2] * sx, quad[i * 2 + 1] * sy) }
        val color = if (state.arrived) Mint else Accent
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1..3) lineTo(pts[i].x, pts[i].y)
            close()
        }
        drawPath(path, color, style = Stroke(width = 4.dp.toPx()))
        val cx = pts.sumOf { it.x.toDouble() }.toFloat() / 4f
        val cy = pts.sumOf { it.y.toDouble() }.toFloat() / 4f
        for (p in pts) {
            drawLine(color.copy(alpha = 0.35f), Offset(cx, cy), p, strokeWidth = 1.5.dp.toPx())
        }
        drawCircle(color = color, radius = 6.dp.toPx(), center = Offset(cx, cy))
    }
}

@Composable
private fun LoadingOverlay() {
    Box(
        modifier = Modifier.fillMaxSize().background(Bg.copy(alpha = 0.86f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = Accent)
            Spacer(Modifier.height(12.dp))
            Text("加载地图与模型…", color = Color.White)
        }
    }
}

@Composable
private fun ErrorOverlay(message: String) {
    Box(
        modifier = Modifier.fillMaxSize().background(Bg.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center,
    ) { Text(message, color = Danger, fontSize = 16.sp) }
}
