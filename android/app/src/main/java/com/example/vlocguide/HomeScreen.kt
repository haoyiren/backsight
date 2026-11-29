package com.example.vlocguide

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.ui.Accent
import com.example.vlocguide.ui.Bg
import com.example.vlocguide.ui.BgElevated
import com.example.vlocguide.ui.Line
import com.example.vlocguide.ui.Mint
import com.example.vlocguide.ui.Panel
import com.example.vlocguide.ui.StatusLine
import com.example.vlocguide.ui.SubText
import com.example.vlocguide.ui.TechText
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private data class Particle(
    val x: Float,
    val y: Float,
    val speed: Float,
    val radius: Float,
    val alpha: Float,
)

@Composable
fun HomeScreen(
    appVm: AppViewModel,
    onMapping: () -> Unit,
    onCases: () -> Unit,
    onSettings: () -> Unit,
) {
    val serverOk by appVm.serverOk.collectAsState()
    val transition = rememberInfiniteTransition(label = "home_background")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val landscape = maxWidth > maxHeight
        HomeBackdrop(phase, Modifier.fillMaxSize())

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(
                    horizontal = if (landscape) 32.dp else 24.dp,
                    vertical = if (landscape) 16.dp else 28.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            HudMark(phase, Modifier.size(if (landscape) 66.dp else 104.dp))
            Spacer(Modifier.height(if (landscape) 8.dp else 14.dp))
            Text(
                "BACKSIGHT",
                color = Color.White,
                fontSize = if (landscape) 25.sp else 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp,
            )
            Text(
                "VISUAL RETURN SYSTEM",
                color = Accent,
                fontSize = 10.sp,
                letterSpacing = 2.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                "用视觉回到那个机位",
                color = SubText,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp),
            )

            Spacer(Modifier.height(if (landscape) 16.dp else 24.dp))

            if (landscape) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HomeActionCard(
                        "01", "开始建图", "拍摄参考照 + 环绕录制", onMapping,
                        Modifier.weight(1f).height(70.dp),
                    )
                    HomeActionCard(
                        "02", "机位指导", "下载案例并实时引导", onCases,
                        Modifier.weight(1f).height(70.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HomeActionCard("01", "开始建图", "拍摄参考照 + 环绕录制", onMapping, Modifier.fillMaxWidth())
                    HomeActionCard("02", "机位指导", "下载案例并实时引导", onCases, Modifier.fillMaxWidth())
                }
            }

            Spacer(Modifier.height(if (landscape) 12.dp else 20.dp))
            StatusLine(
                if (serverOk) "服务器已连接" else "未连接，可用已下载案例",
                serverOk,
            )
        }

        TextButton(
            onClick = onSettings,
            modifier = Modifier.align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
                .background(Panel, RoundedCornerShape(50))
                .border(1.dp, Line, RoundedCornerShape(50)),
        ) {
            Text("⚙  设置", color = Accent, fontSize = 13.sp)
        }
    }
}

@Composable
private fun HomeBackdrop(phase: Float, modifier: Modifier = Modifier) {
    val particles = remember {
        val random = Random(7)
        List(34) {
            Particle(
                x = random.nextFloat(),
                y = random.nextFloat(),
                speed = 0.45f + random.nextFloat(),
                radius = 0.7f + random.nextFloat() * 1.5f,
                alpha = 0.12f + random.nextFloat() * 0.35f,
            )
        }
    }
    Canvas(modifier) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Bg, BgElevated, Bg),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
            size = size,
        )

        val grid = Line.copy(alpha = 0.16f)
        for (i in 0..14) {
            val x = ((i / 14f + phase * 0.03f) % 1f) * size.width
            drawLine(grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        }
        for (i in 0..22) {
            val y = ((i / 22f + phase * 0.02f) % 1f) * size.height
            drawLine(grid.copy(alpha = 0.09f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }

        val center = Offset(size.width * 0.5f, size.height * 0.36f)
        val maxRadius = minOf(size.width, size.height) * 0.46f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Accent.copy(alpha = 0.16f), Color.Transparent),
                center = center,
                radius = maxRadius,
            ),
            radius = maxRadius,
            center = center,
        )
        for (ring in listOf(0.36f, 0.58f, 0.82f)) {
            drawCircle(
                color = Line.copy(alpha = 0.38f),
                radius = maxRadius * ring,
                center = center,
                style = Stroke(width = 1f),
            )
        }
        drawArc(
            color = Accent.copy(alpha = 0.45f),
            startAngle = phase * 360f,
            sweepAngle = 68f,
            useCenter = false,
            topLeft = Offset(center.x - maxRadius, center.y - maxRadius),
            size = Size(maxRadius * 2f, maxRadius * 2f),
            style = Stroke(width = 2f),
        )

        val scanY = (phase * 1.35f - 0.18f) * size.height
        if (scanY in 0f..size.height) {
            drawLine(
                color = Accent.copy(alpha = 0.30f),
                start = Offset(0f, scanY),
                end = Offset(size.width, scanY),
                strokeWidth = 1f,
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Accent.copy(alpha = 0.08f), Color.Transparent),
                    startY = scanY - 24f,
                    endY = scanY + 24f,
                ),
                topLeft = Offset(0f, scanY - 24f),
                size = Size(size.width, 48f),
            )
        }

        particles.forEach { p ->
            val y = ((p.y + phase * 0.045f * p.speed) % 1f) * size.height
            val x = p.x * size.width + sin(phase * 2f * PI.toFloat() * p.speed + p.x * 8f) * 10f
            drawCircle(
                color = if (p.alpha > 0.30f) Mint.copy(alpha = p.alpha) else Accent.copy(alpha = p.alpha),
                radius = p.radius,
                center = Offset(x, y),
            )
        }
    }
}

@Composable
private fun HudMark(phase: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension * 0.38f
        drawCircle(
            color = Accent.copy(alpha = 0.10f),
            radius = size.minDimension * 0.48f,
            center = center,
        )
        drawCircle(
            color = Accent.copy(alpha = 0.65f),
            radius = radius,
            center = center,
            style = Stroke(width = 1.5f),
        )
        drawCircle(
            color = Mint.copy(alpha = 0.55f),
            radius = radius * 0.72f,
            center = center,
            style = Stroke(width = 1f),
        )
        drawArc(
            color = Accent,
            startAngle = phase * 360f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = 2.dp.toPx()),
        )
        drawArc(
            color = Mint.copy(alpha = 0.8f),
            startAngle = -phase * 300f + 120f,
            sweepAngle = 42f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 0.72f, center.y - radius * 0.72f),
            size = Size(radius * 1.44f, radius * 1.44f),
            style = Stroke(width = 1.5.dp.toPx()),
        )
        drawCircle(color = Accent, radius = 3.5.dp.toPx(), center = center)
        drawCircle(color = Color.White, radius = 1.2.dp.toPx(), center = center)
    }
}

@Composable
private fun HomeActionCard(
    index: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(78.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Accent.copy(alpha = 0.28f)),
        colors = ButtonDefaults.buttonColors(
            containerColor = BgElevated.copy(alpha = 0.92f),
            contentColor = Color.White,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(index, color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = SubText, fontSize = 11.sp, maxLines = 1)
            }
            Text("→", color = Accent, fontSize = 20.sp)
        }
    }
}
