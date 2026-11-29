package com.example.vlocguide

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import com.example.vlocguide.data.AppSettings
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.data.Case
import com.example.vlocguide.data.CaseRepository
import com.example.vlocguide.data.DownloadRecord
import com.example.vlocguide.data.LocationHelper
import com.example.vlocguide.ui.Accent
import com.example.vlocguide.ui.Bg
import com.example.vlocguide.ui.Card
import com.example.vlocguide.ui.Warn
import com.example.vlocguide.ui.OnAccent
import com.example.vlocguide.ui.Line
import com.example.vlocguide.ui.Danger
import com.example.vlocguide.ui.BgElevated
import com.example.vlocguide.ui.Mint
import com.example.vlocguide.ui.SubText
import com.example.vlocguide.ui.TechText
import com.example.vlocguide.ui.VlocTopBar

@Composable
fun CasesScreen(
    appVm: AppViewModel,
    onBack: () -> Unit,
    onOpenCase: (String) -> Unit,
) {
    val cases by appVm.cases.collectAsState()
    val settings by appVm.settings.collectAsState()
    val serverOk by appVm.serverOk.collectAsState()
    val message by appVm.message.collectAsState()
    val thumbRev by appVm.thumbRev.collectAsState()
    val history by appVm.history.collectAsState()
    val context = LocalContext.current
    val repo = remember { CaseRepository(context) }
    var tab by remember { mutableIntStateOf(2) }
    var nearby by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<String?>(null) }
    var deleteCase by remember { mutableStateOf<Case?>(null) }
    var deleteCloudCase by remember { mutableStateOf<Case?>(null) }
    var nicknameDialog by remember { mutableStateOf(false) }
    val openCaseOrDownload: (Case) -> Unit = { c ->
        if (downloading == null) {
            if (c.downloaded) {
                onOpenCase(c.id)
            } else {
                downloading = c.id
                appVm.download(c) { ok ->
                    downloading = null
                    if (ok) onOpenCase(c.id)
                }
            }
        }
    }

    LaunchedEffect(tab, nearby) {
        when {
            tab == 3 -> appVm.refreshHistory()
            nearby -> appVm.refresh("nearby")
            tab == 0 -> appVm.refresh("mine")
            else -> appVm.refresh("all")
        }
    }

    val filtered = when (tab) {
        0 -> cases.filter { it.owner.isNotBlank() && it.owner == settings.nickname }
        1 -> cases.filter { it.downloaded }
        else -> cases
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val landscape = maxWidth > maxHeight
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                CasesSideRail(
                    onBack = onBack,
                    settings = settings,
                    onLocate = {
                        if (LocationHelper.hasPermission(context)) appVm.updateLocation(context)
                        else Toast.makeText(context, "请先授予定位权限", Toast.LENGTH_SHORT).show()
                    },
                    onNickname = { nicknameDialog = true },
                    tab = tab,
                    onTab = { tab = it },
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(Line))
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .swipeTabs(tab, 4) { tab = it },
                ) {
                    if (tab == 3) {
                        HistoryHeader(history.size, onRefresh = { appVm.refreshHistory() })
                        HistoryList(
                            history = history,
                            repo = repo,
                            thumbRev = thumbRev,
                            appVm = appVm,
                            downloading = downloading,
                            onCaseClick = openCaseOrDownload,
                            onDownloadStart = { downloading = it },
                            onDownloadDone = { downloading = null },
                        )
                    } else {
                        CasesFilters(
                            nearby = nearby,
                            onNearby = { nearby = it },
                            settings = settings,
                            onRefresh = { appVm.refresh(if (nearby) "nearby" else "all") },
                            serverOk = serverOk,
                            message = message,
                        )
                        CasesList(
                            filtered = filtered,
                            repo = repo,
                            downloading = downloading,
                            thumbRev = thumbRev,
                            tab = tab,
                            onCaseClick = openCaseOrDownload,
                            onDownloadStart = { downloading = it },
                            onDownloadDone = { downloading = null },
                            appVm = appVm,
                            onDelete = { deleteCase = it },
                            onDeleteCloud = { deleteCloudCase = it },
                        )
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                VlocTopBar("机位案例", onBack) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            if (LocationHelper.hasPermission(context)) {
                                appVm.updateLocation(context)
                            } else {
                                Toast.makeText(context, "请先授予定位权限", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("定位", color = TechText, fontSize = 12.sp) }
                        TextButton(onClick = { nicknameDialog = true }) {
                            Text(settings.nickname.ifBlank { "未登录" }, color = Accent, fontSize = 13.sp)
                        }
                    }
                }
                CasesTabs(tab) { tab = it }
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .navigationBarsPadding()
                        .swipeTabs(tab, 4) { tab = it },
                ) {
                    if (tab == 3) {
                        HistoryHeader(history.size, onRefresh = { appVm.refreshHistory() })
                        HistoryList(
                            history = history,
                            repo = repo,
                            thumbRev = thumbRev,
                            appVm = appVm,
                            downloading = downloading,
                            onCaseClick = openCaseOrDownload,
                            onDownloadStart = { downloading = it },
                            onDownloadDone = { downloading = null },
                        )
                    } else {
                        CasesFilters(
                            nearby = nearby,
                            onNearby = { nearby = it },
                            settings = settings,
                            onRefresh = { appVm.refresh(if (nearby) "nearby" else "all") },
                            serverOk = serverOk,
                            message = message,
                        )
                        CasesList(
                            filtered = filtered,
                            repo = repo,
                            downloading = downloading,
                            thumbRev = thumbRev,
                            tab = tab,
                            onCaseClick = openCaseOrDownload,
                            onDownloadStart = { downloading = it },
                            onDownloadDone = { downloading = null },
                            appVm = appVm,
                            onDelete = { deleteCase = it },
                            onDeleteCloud = { deleteCloudCase = it },
                        )
                    }
                }
            }
        }
    }

    if (nicknameDialog) {
        var name by remember { mutableStateOf(settings.nickname) }
        AlertDialog(
            onDismissRequest = { nicknameDialog = false },
            title = { Text("修改昵称") },
            text = {
                OutlinedTextField(value = name, onValueChange = { if (it.length <= 40) name = it })
            },
            confirmButton = {
                TextButton(onClick = {
                    appVm.setNickname(name.trim())
                    nicknameDialog = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { nicknameDialog = false }) { Text("取消") } },
        )
    }
    deleteCloudCase?.let { c ->
        AlertDialog(
            onDismissRequest = { deleteCloudCase = null },
            title = { Text("删除案例") },
            text = { Text("将从服务器云端和本机同时删除「${c.name}」，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    appVm.deleteCloud(c)
                    deleteCloudCase = null
                }) { Text("删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { deleteCloudCase = null }) { Text("取消") } },
        )
    }
    deleteCase?.let { c ->
        AlertDialog(
            onDismissRequest = { deleteCase = null },
            title = { Text("删除本地案例") },
            text = { Text("只删除本机下载的 map/ref，不影响服务器上的案例。") },
            confirmButton = {
                TextButton(onClick = {
                    appVm.deleteLocal(c)
                    deleteCase = null
                }) { Text("删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { deleteCase = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun CasesSideRail(
    onBack: () -> Unit,
    settings: AppSettings,
    onLocate: () -> Unit,
    onNickname: () -> Unit,
    tab: Int,
    onTab: (Int) -> Unit,
) {
    Column(Modifier.width(184.dp).fillMaxHeight().statusBarsPadding().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "←", color = TechText, fontSize = 22.sp,
                modifier = Modifier.clickable(onClick = onBack).padding(end = 8.dp),
            )
            Text("机位案例", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            TextButton(onClick = onLocate) { Text("定位", color = TechText, fontSize = 12.sp) }
            TextButton(onClick = onNickname) {
                Text(settings.nickname.ifBlank { "未登录" }, color = Accent, fontSize = 12.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(12.dp))
        listOf("我的素材", "已下载", "素材库", "下载历史").forEachIndexed { i, title ->
            Column(
                Modifier.fillMaxWidth().clickable { onTab(i) }.padding(vertical = 8.dp),
            ) {
                Text(
                    title,
                    color = if (tab == i) Accent else SubText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (tab == i) Accent else Color.Transparent))
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun CasesTabs(tab: Int, onTab: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        listOf("我的素材", "已下载", "素材库", "下载历史").forEachIndexed { i, title ->
            Column(
                Modifier.clickable { onTab(i) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(title, color = if (tab == i) Accent else SubText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Box(Modifier.width(48.dp).height(2.dp).background(if (tab == i) Accent else Color.Transparent))
            }
        }
    }
}

@Composable
private fun CasesFilters(
    nearby: Boolean,
    onNearby: (Boolean) -> Unit,
    settings: AppSettings,
    onRefresh: () -> Unit,
    serverOk: Boolean,
    message: String,
) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("全部", !nearby) { onNearby(false) }
            Chip("附近 500m", nearby) { onNearby(true) }
            Spacer(Modifier.weight(1f))
            Text(
                String.format(java.util.Locale.US, "%.5f, %.5f", settings.lat, settings.lon) + " ±30m",
                color = TechText, fontSize = 10.sp, maxLines = 1,
            )
            TextButton(onClick = onRefresh) { Text("⟳", color = Accent, fontSize = 18.sp) }
        }
        if (!serverOk) {
            Text(
                message.ifBlank { "服务器未连接，使用已下载案例" },
                color = Warn, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun CasesList(
    filtered: List<Case>,
    repo: CaseRepository,
    downloading: String?,
    thumbRev: Int,
    tab: Int,
    onCaseClick: (Case) -> Unit,
    onDownloadStart: (String) -> Unit,
    onDownloadDone: () -> Unit,
    appVm: AppViewModel,
    onDelete: (Case) -> Unit,
    onDeleteCloud: (Case) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(filtered, key = { it.id }) { c ->
            CaseRow(
                c = c,
                repo = repo,
                downloading = downloading == c.id,
                thumbRev = thumbRev,
                tab = tab,
                onCaseClick = { onCaseClick(c) },
                onDownload = {
                    onDownloadStart(c.id)
                    appVm.download(c) { onDownloadDone() }
                },
                onDelete = { if (tab == 0) onDeleteCloud(c) else onDelete(c) },
            )
        }
    }
}

@Composable
private fun HistoryHeader(count: Int, onRefresh: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text("下载历史", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("$count 条 · 服务端 + 本地记录", color = TechText, fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onRefresh) { Text("⟳", color = Accent, fontSize = 18.sp) }
    }
}

@Composable
private fun HistoryList(
    history: List<DownloadRecord>,
    repo: CaseRepository,
    thumbRev: Int,
    appVm: AppViewModel,
    downloading: String?,
    onCaseClick: (Case) -> Unit,
    onDownloadStart: (String) -> Unit,
    onDownloadDone: () -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (history.isEmpty()) {
            item {
                Text(
                    "暂无下载历史",
                    color = TechText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        items(history, key = { it.id }) { h ->
            val c = appVm.caseById(h.id)
            val thumb = remember(h.id, c?.downloaded, thumbRev) {
                val f = if (c != null) repo.thumbFor(c) else repo.cachedThumb(h.id).takeIf { it.exists() }
                f?.let { BitmapFactory.decodeFile(it.path) }
            }
            Row(
                Modifier.fillMaxWidth()
                    .background(Card, RoundedCornerShape(12.dp))
                    .clickable(enabled = c != null) { c?.let(onCaseClick) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(72.dp).background(BgElevated, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().background(Bg),
                        )
                    } else {
                        Text(h.name.take(1), color = Accent, fontSize = 22.sp)
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(h.name.ifBlank { h.id }, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(
                        "${h.owner.ifBlank { "未知" }} · ${h.time.replace("T", " ").take(16)}",
                        color = TechText, fontSize = 11.sp, maxLines = 1,
                    )
                }
                when {
                    downloading == h.id -> CircularProgressIndicator(
                        modifier = Modifier.size(24.dp), color = Accent, strokeWidth = 2.dp,
                    )
                    c != null -> Button(
                        onClick = {
                            onDownloadStart(h.id)
                            appVm.download(c) { onDownloadDone() }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Card, contentColor = Mint),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) { Text("重新下载", fontSize = 12.sp) }
                    else -> Text("案例已失效", color = TechText, fontSize = 11.sp)
                }
            }
        }
    }
}

private fun Modifier.swipeTabs(current: Int, count: Int, onTab: (Int) -> Unit): Modifier =
    pointerInput(current, count) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragCancel = { total = 0f },
            onHorizontalDrag = { change, dragAmount ->
                change.consume()
                total += dragAmount
            },
            onDragEnd = {
                val threshold = 64.dp.toPx()
                if (abs(total) > threshold) {
                    if (total < 0 && current < count - 1) onTab(current + 1)
                    if (total > 0 && current > 0) onTab(current - 1)
                }
                total = 0f
            },
        )
    }

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Accent else Card,
            contentColor = if (selected) OnAccent else Color.White,
        ),
        shape = RoundedCornerShape(50),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
    ) { Text(text, fontSize = 12.sp) }
}

@Composable
private fun CaseRow(
    c: Case,
    repo: CaseRepository,
    downloading: Boolean,
    thumbRev: Int,
    tab: Int,
    onCaseClick: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val thumb = remember(c.id, c.downloaded, thumbRev) {
        repo.thumbFor(c)?.let { BitmapFactory.decodeFile(it.path) }
    }
    Row(
        Modifier.fillMaxWidth()
            .background(Card, RoundedCornerShape(12.dp))
            .clickable(onClick = onCaseClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(72.dp).background(BgElevated, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().background(Bg),
                )
            } else {
                Text(c.name.take(1), color = Accent, fontSize = 22.sp)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                c.name,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                "${c.owner.ifBlank { "未知" }} · ${c.numPoints} 点" +
                    if (c.downloaded) " · 已下载" else "",
                color = TechText, fontSize = 11.sp, maxLines = 1,
            )
            if (c.width > 0) Text("${c.width}×${c.height}", color = TechText, fontSize = 10.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            if (tab == 0 || tab == 1) {
                TextButton(onClick = onDelete) {
                    Text("删除", color = Danger, fontSize = 12.sp)
                }
            }
            when {
                downloading -> CircularProgressIndicator(
                    modifier = Modifier.size(24.dp), color = Accent, strokeWidth = 2.dp,
                )
                !c.downloaded -> Button(
                    onClick = onDownload,
                    colors = ButtonDefaults.buttonColors(containerColor = Card, contentColor = Mint),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) { Text("下载", fontSize = 12.sp) }
            }
        }
    }
}
