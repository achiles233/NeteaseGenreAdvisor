package com.advisor.genre.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.advisor.genre.AppContainer
import com.advisor.genre.GenreAdvisorApp
import com.advisor.genre.accessibility.AdvisorAccessibilityService
import com.advisor.genre.audio.MediaProjectionHolder
import com.advisor.genre.data.local.ReviewHistoryEntity
import com.advisor.genre.data.model.ApiProvider
import com.advisor.genre.data.model.AppSettings
import com.advisor.genre.data.model.GenreVerdict
import com.advisor.genre.data.model.ReviewState
import com.advisor.genre.overlay.FloatingOverlayService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as GenreAdvisorApp).container
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                GenreAdvisorRootScreen(container)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GenreAdvisorRootScreen(container: AppContainer) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        "控制台" to Icons.Default.Dashboard,
        "历史记录" to Icons.Default.History,
        "节点调试" to Icons.Default.BugReport,
        "设置" to Icons.Default.Settings
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("云音乐曲风顾问助手", fontWeight = FontWeight.Bold) }
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { idx, (title, icon) ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(icon, contentDescription = title) },
                        label = { Text(title) }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> DashboardTab(container)
                1 -> HistoryTab(container)
                2 -> DebuggerTab(container)
                3 -> SettingsTab(container)
            }
        }
    }
}

@Composable
private fun DashboardTab(container: AppContainer) {
    val context = LocalContext.current
    val accessibilityConnected by AdvisorAccessibilityService.isConnected.collectAsState()
    val projectionReady by MediaProjectionHolder.isProjectionReady.collectAsState()
    val overlayRunning by FloatingOverlayService.isRunning.collectAsState()
    val reviewState by container.orchestrator.state.collectAsState()
    val settings by container.settingsRepository.settingsFlow.collectAsState(initial = AppSettings())

    var hasOverlayPerm by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        hasMicPerm = perms[Manifest.permission.RECORD_AUDIO] == true
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            MediaProjectionHolder.setProjectionGrant(res.resultCode, res.data!!)
            Toast.makeText(context, "已授权系统音频内录", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "未授权内录，将自动降级为麦克风收音", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(overlayRunning) {
        hasOverlayPerm = Settings.canDrawOverlays(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Master Switch Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (overlayRunning) "悬浮助手运行中" else "悬浮助手未启动",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        settings.apiKey.isBlank() -> "提示：请先前往「设置」填入 API Key。"
                        !accessibilityConnected -> "提示：请先开启无障碍服务以读取网易云页面。"
                        else -> "启动后切到网易云音乐顾问团曲风审核页即可自动识别。"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            hasOverlayPerm = Settings.canDrawOverlays(context)
                            if (!hasOverlayPerm) {
                                Toast.makeText(context, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                                return@Button
                            }
                            if (overlayRunning) {
                                FloatingOverlayService.stop(context)
                            } else {
                                FloatingOverlayService.start(context)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (overlayRunning) Color(0xFFC62828) else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(if (overlayRunning) "停止悬浮窗" else "启动悬浮窗")
                    }

                    OutlinedButton(
                        onClick = {
                            val launch = context.packageManager.getLaunchIntentForPackage(AdvisorAccessibilityService.NETEASE_PACKAGE)
                            if (launch != null) {
                                context.startActivity(launch)
                            } else {
                                Toast.makeText(context, "未检测到网易云音乐 App", Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text("打开网易云音乐")
                    }
                }
            }
        }

        // Permissions Checklist
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("权限与运行准备", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                PermissionRow(
                    title = "1. 无障碍服务（读屏 & 辅助点击）",
                    granted = accessibilityConnected,
                    actionLabel = "去开启"
                ) {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }

                PermissionRow(
                    title = "2. 悬浮窗权限",
                    granted = hasOverlayPerm,
                    actionLabel = "去授权"
                ) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                }

                PermissionRow(
                    title = "3. 录音权限（内录必需 & 麦克风降级）",
                    granted = hasMicPerm,
                    actionLabel = "申请权限"
                ) {
                    val req = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray()
                    micLauncher.launch(req)
                }

                PermissionRow(
                    title = "4. 系统音频内录（推荐，戴耳机也能听）",
                    granted = projectionReady,
                    actionLabel = "授权内录"
                ) {
                    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(mgr.createScreenCaptureIntent())
                }
            }
        }

        // Live State Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("实时审核状态", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val desc = when (val st = reviewState) {
                    is ReviewState.Idle -> "空闲"
                    is ReviewState.WaitingForSong -> "等待进入网易云顾问团审核页…"
                    is ReviewState.Recording -> "采集中：${st.page.songTitle}（${st.sourceHint} ${st.elapsedSec}/${st.totalSec}s）"
                    is ReviewState.Analyzing -> "AI 分析中：${st.page.songTitle} · 待审【${st.page.targetGenre}】"
                    is ReviewState.Countdown -> "倒计时 ${st.remainingSec}s 自动点「${st.result.verdict.label}」(${st.result.confidence}%)"
                    is ReviewState.ResultReady -> "结论：${st.result.verdict.label} (${st.result.confidence}%) · ${st.statusNote}"
                    is ReviewState.Error -> "异常：${st.message}"
                }
                Text(desc, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (granted) "已就绪" else "未授权",
                color = if (granted) Color(0xFF81C784) else Color(0xFFFFB74D),
                style = MaterialTheme.typography.labelSmall
            )
        }
        OutlinedButton(onClick = onAction) {
            Text(if (granted) "重设" else actionLabel)
        }
    }
}

@Composable
private fun HistoryTab(container: AppContainer) {
    val history by container.historyDao.observeRecent().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("本地审核与缓存记录（${history.size} 条）", fontWeight = FontWeight.Bold)
            OutlinedButton(
                onClick = { scope.launch { container.historyDao.clearAll() } },
                enabled = history.isNotEmpty()
            ) {
                Text("清空")
            }
        }
        Spacer(Modifier.height(8.dp))

        if (history.isEmpty()) {
            Text("暂无记录。开始审核后，所有分析结果会自动保存在本地并作为缓存复用。", color = Color.Gray)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(history, key = { it.id }) { item ->
                    HistoryItemCard(item, fmt.format(Date(item.timestamp)))
                }
            }
        }
    }
}

@Composable
private fun HistoryItemCard(item: ReviewHistoryEntity, timeStr: String) {
    val verdict = runCatching { GenreVerdict.valueOf(item.verdict) }.getOrDefault(GenreVerdict.UNSURE)
    val badgeColor = when (verdict) {
        GenreVerdict.YES -> Color(0xFF81C784)
        GenreVerdict.NO -> Color(0xFFE57373)
        GenreVerdict.UNSURE -> Color(0xFFFFD54F)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${item.songTitle}${if (item.artist.isNotBlank()) " - ${item.artist}" else ""}",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${verdict.label} ${item.confidence}%",
                    color = badgeColor,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "待审曲风：【${item.targetGenre}】 · ${if (item.autoSubmitted) "已自动提交" else "人工确认"} · $timeStr",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFB0BEC5)
            )
            Text(text = item.reasoning, style = MaterialTheme.typography.bodySmall)
            if (item.suggestedGenresCsv.isNotBlank()) {
                Text(
                    text = "参考曲风：${item.suggestedGenresCsv.replace(",", " / ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF90CAF9)
                )
            }
        }
    }
}

@Composable
private fun DebuggerTab(container: AppContainer) {
    val context = LocalContext.current
    val dump by AdvisorAccessibilityService.latestDebugDump.collectAsState()
    val settings by container.settingsRepository.settingsFlow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()

    var yesKw by remember(settings.yesButtonKeywords) { mutableStateOf(settings.yesButtonKeywords) }
    var noKw by remember(settings.noButtonKeywords) { mutableStateOf(settings.noButtonKeywords) }
    var unsureKw by remember(settings.unsureButtonKeywords) { mutableStateOf(settings.unsureButtonKeywords) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("页面控件树调试器", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            "如果网易云音乐改版导致无法识别按钮或歌曲，请在顾问团页面点击悬浮窗的「抓节点」，然后在此查看控件文本并微调下方匹配关键词。",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFB0BEC5)
        )

        OutlinedTextField(
            value = yesKw,
            onValueChange = { yesKw = it },
            label = { Text("「正确」按钮匹配词（逗号分隔）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = noKw,
            onValueChange = { noKw = it },
            label = { Text("「错误」按钮匹配词（逗号分隔）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = unsureKw,
            onValueChange = { unsureKw = it },
            label = { Text("「不确定」按钮匹配词（逗号分隔）") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                scope.launch {
                    container.settingsRepository.update {
                        it.copy(
                            yesButtonKeywords = yesKw,
                            noButtonKeywords = noKw,
                            unsureButtonKeywords = unsureKw
                        )
                    }
                    Toast.makeText(context, "按钮匹配规则已保存", Toast.LENGTH_SHORT).show()
                }
            }) {
                Text("保存匹配规则")
            }

            OutlinedButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("NodeTreeDump", dump))
                Toast.makeText(context, "已复制控件树到剪贴板", Toast.LENGTH_SHORT).show()
            }) {
                Text("复制节点日志")
            }
        }

        HorizontalDivider()

        Card(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = dump,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(12.dp)
            )
        }
    }
}

@Composable
private fun SettingsTab(container: AppContainer) {
    val context = LocalContext.current
    val settings by container.settingsRepository.settingsFlow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()

    var provider by remember(settings.provider) { mutableStateOf(settings.provider) }
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var modelName by remember(settings.modelName) { mutableStateOf(settings.modelName) }
    var autoSubmit by remember(settings.autoSubmitEnabled) { mutableStateOf(settings.autoSubmitEnabled) }
    var threshold by remember(settings.confidenceThreshold) { mutableIntStateOf(settings.confidenceThreshold) }
    var countdown by remember(settings.countdownSeconds) { mutableIntStateOf(settings.countdownSeconds) }
    var recordSec by remember(settings.recordDurationSeconds) { mutableIntStateOf(settings.recordDurationSeconds) }
    var testStatus by remember { mutableStateOf("") }
    var isTesting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AI 模型与接口配置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ApiProvider.entries.forEach { item ->
                FilterChip(
                    selected = provider == item,
                    onClick = {
                        provider = item
                        baseUrl = item.defaultBaseUrl
                        modelName = item.defaultModel
                    },
                    label = { Text(item.displayName) }
                )
            }
        }

        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Base URL（支持自定义中转地址）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("API Key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = modelName,
            onValueChange = { modelName = it },
            label = { Text("模型名称（如 gemini-3.8-flash）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        HorizontalDivider()
        Text("自动提交与防误触策略", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("高置信度自动提交")
                Text("置信度达标时倒计时后自动点击", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
            Switch(checked = autoSubmit, onCheckedChange = { autoSubmit = it })
        }

        Text("自动提交置信度阈值：$threshold%")
        Slider(
            value = threshold.toFloat(),
            onValueChange = { threshold = it.roundToInt() },
            valueRange = 70f..99f
        )

        Text("自动提交前倒计时缓冲：$countdown 秒")
        Slider(
            value = countdown.toFloat(),
            onValueChange = { countdown = it.roundToInt() },
            valueRange = 1f..5f,
            steps = 3
        )

        Text("音频采集时长：$recordSec 秒")
        Slider(
            value = recordSec.toFloat(),
            onValueChange = { recordSec = it.roundToInt() },
            valueRange = 5f..15f,
            steps = 9
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                scope.launch {
                    container.settingsRepository.update {
                        it.copy(
                            provider = provider,
                            baseUrl = baseUrl.trim(),
                            apiKey = apiKey.trim(),
                            modelName = modelName.trim(),
                            autoSubmitEnabled = autoSubmit,
                            confidenceThreshold = threshold,
                            countdownSeconds = countdown,
                            recordDurationSeconds = recordSec
                        )
                    }
                    Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
                }
            }) {
                Text("保存配置")
            }

            OutlinedButton(
                enabled = !isTesting,
                onClick = {
                    isTesting = true
                    testStatus = "正在测试连接…"
                    scope.launch {
                        val probeSettings = settings.copy(
                            provider = provider,
                            baseUrl = baseUrl.trim(),
                            apiKey = apiKey.trim(),
                            modelName = modelName.trim()
                        )
                        val res = container.analyzerClient.testConnection(probeSettings)
                        testStatus = res.fold(
                            onSuccess = { "✅ $it" },
                            onFailure = { "❌ ${it.message}" }
                        )
                        isTesting = false
                    }
                }
            ) {
                Text(if (isTesting) "测试中…" else "测试 API 连接")
            }
        }

        if (testStatus.isNotBlank()) {
            Text(testStatus, style = MaterialTheme.typography.bodySmall)
        }
    }
}
