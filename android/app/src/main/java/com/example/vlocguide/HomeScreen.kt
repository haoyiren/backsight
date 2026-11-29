package com.example.vlocguide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.ui.Accent
import com.example.vlocguide.ui.Bg
import com.example.vlocguide.ui.BigButton
import com.example.vlocguide.ui.StatusLine
import com.example.vlocguide.ui.SubText

@Composable
fun HomeScreen(
    appVm: AppViewModel,
    onMapping: () -> Unit,
    onCases: () -> Unit,
    onSettings: () -> Unit,
) {
    val serverOk by appVm.serverOk.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val landscape = maxWidth > maxHeight
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(if (landscape) 16.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Backsight", color = Color.White, fontSize = if (landscape) 22.sp else 32.sp, fontWeight = FontWeight.Bold)
            Text("用视觉回到那个机位", color = SubText, fontSize = 14.sp)
            Spacer(Modifier.height(if (landscape) 10.dp else 20.dp))
            if (landscape) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigButton("开始建图", "拍摄参考照 + 环绕录制", onMapping, Modifier.weight(1f).height(68.dp))
                    BigButton("机位指导", "下载案例并实时引导", onCases, Modifier.weight(1f).height(68.dp))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    BigButton("开始建图", "拍摄参考照 + 环绕录制", onMapping, Modifier.fillMaxWidth())
                    BigButton("机位指导", "下载案例并实时引导", onCases, Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(if (landscape) 10.dp else 20.dp))
            StatusLine(if (serverOk) "服务器已连接" else "未连接，可用已下载案例", serverOk)
        }
        TextButton(
            onClick = onSettings,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) {
            Text("⚙ 设置", color = Accent, fontSize = 14.sp)
        }
    }
}
