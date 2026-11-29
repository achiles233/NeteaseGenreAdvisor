package com.advisor.genre.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.advisor.genre.GenreAdvisorApp
import com.advisor.genre.accessibility.AdvisorAccessibilityService
import com.advisor.genre.audio.MediaProjectionHolder
import com.advisor.genre.data.model.GenreVerdict
import com.advisor.genre.data.model.ReviewState
import com.advisor.genre.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class FloatingOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isCollapsed = false

    // UI references
    private lateinit var headerTitle: TextView
    private lateinit var collapseBtn: TextView
    private lateinit var bodyContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var songInfoText: TextView
    private lateinit var verdictText: TextView
    private lateinit var reasonText: TextView
    private lateinit var cancelAutoBtn: Button
    private lateinit var yesBtn: Button
    private lateinit var noBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var dumpBtn: Button

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundWithCapabilities()
        attachMediaProjectionIfGranted()

        if (rootView == null) {
            createOverlayView()
        }

        val app = application as GenreAdvisorApp
        app.container.orchestrator.startMonitoring()
        _isRunning.value = true

        scope.launch {
            app.container.orchestrator.state.collect { state ->
                renderState(state)
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning.value = false
        val app = application as? GenreAdvisorApp
        app?.container?.orchestrator?.stopMonitoring()
        rootView?.let { runCatching { windowManager.removeView(it) } }
        rootView = null
        scope.cancel()
    }

    private fun startForegroundWithCapabilities() {
        val channelId = "genre_advisor_overlay"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            channelId,
            "曲风顾问悬浮窗服务",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("云音乐曲风顾问助手运行中")
            .setContentText("正在悬浮监听网易云顾问团曲风审核页面")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (MediaProjectionHolder.resultData != null) {
                serviceTypes = serviceTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            val hasMic = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                serviceTypes = serviceTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, serviceTypes)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun attachMediaProjectionIfGranted() {
        val data = MediaProjectionHolder.resultData ?: return
        if (MediaProjectionHolder.mediaProjection != null) return
        runCatching {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mgr.getMediaProjection(MediaProjectionHolder.resultCode, data)
            MediaProjectionHolder.attachProjection(projection)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayView() {
        val app = application as GenreAdvisorApp
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }

        val cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#E8161922"))
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.parseColor("#44FFFFFF"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        // Header (drag handle + collapse + close)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerTitle = TextView(this).apply {
            text = "🎵 曲风顾问助手"
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        collapseBtn = TextView(this).apply {
            text = "收起"
            setTextColor(Color.parseColor("#90CAF9"))
            textSize = 12f
            setPadding(dp(8), dp(2), dp(8), dp(2))
            setOnClickListener {
                isCollapsed = !isCollapsed
                bodyContainer.visibility = if (isCollapsed) View.GONE else View.VISIBLE
                text = if (isCollapsed) "展开" else "收起"
            }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#EF9A9A"))
            textSize = 14f
            setPadding(dp(6), dp(2), dp(2), dp(2))
            setOnClickListener { stopSelf() }
        }

        header.addView(headerTitle)
        header.addView(collapseBtn)
        header.addView(closeBtn)
        root.addView(header)

        // Body
        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }

        statusText = TextView(this).apply {
            text = "等待进入网易云顾问团审核页…"
            setTextColor(Color.parseColor("#B0BEC5"))
            textSize = 11f
        }

        songInfoText = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        }

        verdictText = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#81C784"))
            textSize = 15f
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        }

        reasonText = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#CFD8DC"))
            textSize = 11f
            setPadding(0, dp(2), 0, dp(6))
            visibility = View.GONE
        }

        cancelAutoBtn = makeActionButton("取消自动提交", "#D32F2F").apply {
            visibility = View.GONE
            setOnClickListener { app.container.orchestrator.cancelAutoSubmit() }
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }

        yesBtn = makeActionButton("点【正确】", "#2E7D32").apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(6) }
            setOnClickListener { app.container.orchestrator.manualSubmit(GenreVerdict.YES) }
        }
        noBtn = makeActionButton("点【错误】", "#C62828").apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener { app.container.orchestrator.manualSubmit(GenreVerdict.NO) }
        }
        row1.addView(yesBtn)
        row1.addView(noBtn)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        retryBtn = makeActionButton("重测当前", "#37474F").apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply { rightMargin = dp(6) }
            setOnClickListener { app.container.orchestrator.triggerManualReanalyze() }
        }
        dumpBtn = makeActionButton("抓节点", "#455A64").apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f)
            setOnClickListener {
                val svc = AdvisorAccessibilityService.instance
                if (svc == null) {
                    Toast.makeText(this@FloatingOverlayService, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
                } else {
                    svc.captureNodeTreeDump()
                    Toast.makeText(this@FloatingOverlayService, "已抓取节点树，请回 App「调试器」查看", Toast.LENGTH_SHORT).show()
                }
            }
        }
        row2.addView(retryBtn)
        row2.addView(dumpBtn)

        bodyContainer.addView(statusText)
        bodyContainer.addView(songInfoText)
        bodyContainer.addView(verdictText)
        bodyContainer.addView(reasonText)
        bodyContainer.addView(cancelAutoBtn)
        bodyContainer.addView(row1)
        bodyContainer.addView(row2)
        root.addView(bodyContainer)

        val params = WindowManager.LayoutParams(
            dp(260),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(120)
        }

        // Enable dragging by touching the header
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    runCatching { windowManager.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        layoutParams = params
        rootView = root
        windowManager.addView(root, params)
    }

    private fun makeActionButton(label: String, hexColor: String): Button {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = 18f
        }
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = bg
            setPadding(8, 2, 8, 2)
        }
    }

    private fun renderState(state: ReviewState) {
        if (rootView == null) return
        when (state) {
            is ReviewState.Idle -> {
                statusText.text = "已暂停监听"
                songInfoText.visibility = View.GONE
                verdictText.visibility = View.GONE
                reasonText.visibility = View.GONE
                cancelAutoBtn.visibility = View.GONE
            }
            is ReviewState.WaitingForSong -> {
                statusText.text = "👀 监听中：请打开网易云顾问团曲风审核页"
                songInfoText.visibility = View.GONE
                verdictText.visibility = View.GONE
                reasonText.visibility = View.GONE
                cancelAutoBtn.visibility = View.GONE
            }
            is ReviewState.Recording -> {
                statusText.text = "🎙️ ${state.sourceHint} (${state.elapsedSec}/${state.totalSec}s)"
                songInfoText.visibility = View.VISIBLE
                songInfoText.text = "${state.page.songTitle} · 待审【${state.page.targetGenre}】"
                verdictText.visibility = View.GONE
                reasonText.visibility = View.GONE
                cancelAutoBtn.visibility = View.GONE
            }
            is ReviewState.Analyzing -> {
                statusText.text = "🤖 AI 正在分析曲风（来源：${state.audioSource.label}）…"
                songInfoText.visibility = View.VISIBLE
                songInfoText.text = "${state.page.songTitle} · 待审【${state.page.targetGenre}】"
                verdictText.visibility = View.GONE
                reasonText.visibility = View.GONE
                cancelAutoBtn.visibility = View.GONE
            }
            is ReviewState.Countdown -> {
                val res = state.result
                val cacheTag = if (res.fromCache) " [缓存命中]" else ""
                statusText.text = "⏱️ 高置信度，${state.remainingSec} 秒后自动点击「${res.verdict.label}」$cacheTag"
                songInfoText.visibility = View.VISIBLE
                songInfoText.text = "${state.page.songTitle} · 待审【${state.page.targetGenre}】"
                verdictText.visibility = View.VISIBLE
                verdictText.setTextColor(verdictColor(res.verdict))
                verdictText.text = "${verdictIcon(res.verdict)} ${res.verdict.label}（置信度 ${res.confidence}%）"
                reasonText.visibility = View.VISIBLE
                reasonText.text = buildReasonLine(res.reasoning, res.suggestedGenres)
                cancelAutoBtn.visibility = View.VISIBLE
                cancelAutoBtn.text = "取消自动提交 (${state.remainingSec}s)"
            }
            is ReviewState.ResultReady -> {
                val res = state.result
                val cacheTag = if (res.fromCache) " [缓存]" else " [${res.audioSource.label}]"
                statusText.text = "${state.statusNote}$cacheTag"
                songInfoText.visibility = View.VISIBLE
                songInfoText.text = "${state.page.songTitle} · 待审【${state.page.targetGenre}】"
                verdictText.visibility = View.VISIBLE
                verdictText.setTextColor(verdictColor(res.verdict))
                verdictText.text = "${verdictIcon(res.verdict)} ${res.verdict.label}（置信度 ${res.confidence}%）"
                reasonText.visibility = View.VISIBLE
                reasonText.text = buildReasonLine(res.reasoning, res.suggestedGenres)
                cancelAutoBtn.visibility = View.GONE
            }
            is ReviewState.Error -> {
                statusText.text = "⚠️ 识别异常"
                songInfoText.visibility = if (state.page != null) View.VISIBLE else View.GONE
                songInfoText.text = state.page?.let { "${it.songTitle} · 待审【${it.targetGenre}】" }.orEmpty()
                verdictText.visibility = View.GONE
                reasonText.visibility = View.VISIBLE
                reasonText.text = state.message
                cancelAutoBtn.visibility = View.GONE
            }
        }
    }

    private fun verdictIcon(v: GenreVerdict): String = when (v) {
        GenreVerdict.YES -> "✅"
        GenreVerdict.NO -> "❌"
        GenreVerdict.UNSURE -> "❓"
    }

    private fun verdictColor(v: GenreVerdict): Int = when (v) {
        GenreVerdict.YES -> Color.parseColor("#81C784")
        GenreVerdict.NO -> Color.parseColor("#E57373")
        GenreVerdict.UNSURE -> Color.parseColor("#FFD54F")
    }

    private fun buildReasonLine(reasoning: String, suggested: List<String>): String {
        val sug = if (suggested.isNotEmpty()) "\n参考曲风：${suggested.joinToString(" / ")}" else ""
        return reasoning + sug
    }

    companion object {
        private const val NOTIFICATION_ID = 10086
        const val ACTION_STOP = "com.advisor.genre.action.STOP_OVERLAY"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
