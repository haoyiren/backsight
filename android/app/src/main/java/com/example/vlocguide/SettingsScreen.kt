package com.example.vlocguide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.vlocguide.data.AppSettings
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.ui.Accent
import com.example.vlocguide.ui.Bg
import com.example.vlocguide.ui.ChoiceRow
import com.example.vlocguide.ui.Mint
import com.example.vlocguide.ui.OnAccent
import com.example.vlocguide.ui.SubText
import com.example.vlocguide.ui.SwitchRow
import com.example.vlocguide.ui.TechText
import com.example.vlocguide.ui.VlocTopBar

@Composable
fun SettingsScreen(appVm: AppViewModel, onBack: () -> Unit, onSaved: () -> Unit) {
    val message by appVm.message.collectAsState()
    var s by remember { mutableStateOf(AppSettings.load(appVm.getApplication())) }

    Column(Modifier.fillMaxSize().background(Bg)) {
        VlocTopBar("设置", onBack)
        Column(
            Modifier.fillMaxSize()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Text("网络", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            SwitchRow("通过中转网关访问", s.gatewayEnabled, "当前 demo 使用直连 REST") {
                s = s.copy(gatewayEnabled = it)
            }
            OutlinedTextField(
                value = s.serverUrl,
                onValueChange = { s = s.copy(serverUrl = it) },
                label = { Text("服务器地址") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (s.gatewayEnabled) {
                OutlinedTextField(
                    value = s.gatewayUrl,
                    onValueChange = { s = s.copy(gatewayUrl = it) },
                    label = { Text("网关地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
            Spacer(Modifier.height(16.dp))

            Text("建图", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ChoiceRow(
                "建图画面比例",
                s.captureAspect,
                "建图与指导统一；指导会自动读取地图比例",
            ) {
                s = s.copy(captureAspect = if (s.captureAspect == "4:3") "16:9" else "4:3")
            }
            Spacer(Modifier.height(16.dp))

            Text("引导", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            SwitchRow("指导时叠加参考画面", s.ghostEnabled) { s = s.copy(ghostEnabled = it) }
            ChoiceRow("特征图长边", s.maxSide.toString(), "只影响查询侧，不影响地图") {
                val opts = listOf(448, 512, 640, 800)
                s = s.copy(maxSide = opts[(opts.indexOf(s.maxSide).coerceAtLeast(0) + 1) % opts.size])
            }
            ChoiceRow("查询关键点上限", if (s.maxKeypoints == 0) "地图默认" else s.maxKeypoints.toString()) {
                val opts = listOf(512, 768, 1024, 0)
                s = s.copy(maxKeypoints = opts[(opts.indexOf(s.maxKeypoints).coerceAtLeast(0) + 1) % opts.size])
            }
            ChoiceRow("推理线程", s.threads.toString(), "修改后重新进入指导页生效") {
                val opts = listOf(2, 4, 6, 8)
                s = s.copy(threads = opts[(opts.indexOf(s.threads).coerceAtLeast(0) + 1) % opts.size])
            }
            ChoiceRow("每隔几帧定位一次 (stride)", s.stride.toString()) {
                val opts = listOf(1, 2, 3)
                s = s.copy(stride = opts[(opts.indexOf(s.stride).coerceAtLeast(0) + 1) % opts.size])
            }
            ChoiceRow("重定位间隔 (relocEvery)", s.relocEvery.toString(), "0=从不周期性重定位") {
                val opts = listOf(0, 1, 3, 5, 10)
                s = s.copy(relocEvery = opts[(opts.indexOf(s.relocEvery).coerceAtLeast(0) + 1) % opts.size])
            }
            SwitchRow("尝试 NNAPI 加速", s.nnapi) { s = s.copy(nnapi = it) }
            Spacer(Modifier.height(16.dp))

            Text("账号", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = s.nickname,
                onValueChange = { if (it.length <= 40) s = s.copy(nickname = it) },
                label = { Text("昵称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(20.dp))

            Button(
                onClick = {
                    appVm.saveSettings(s)
                    if (s.nickname.isNotBlank()) appVm.setNickname(s.nickname.trim())
                    appVm.health()
                    onSaved()
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
            ) { Text("保存并测试", fontWeight = FontWeight.Bold) }
            if (message.isNotBlank()) {
                Text(message, color = if (message.contains("已连接") || message.contains("已保存")) Mint else SubText, fontSize = 12.sp)
            }
            Text(
                "提示：网关模式仅保留接口，当前 demo 使用直连服务器；通过 adb reverse tcp:6666 tcp:6666 访问电脑。",
                color = TechText, fontSize = 11.sp, modifier = Modifier.padding(vertical = 10.dp),
            )
        }
    }
}
