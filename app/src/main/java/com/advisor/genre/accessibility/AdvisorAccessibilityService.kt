package com.advisor.genre.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import com.advisor.genre.GenreAdvisorApp
import com.advisor.genre.data.model.AppSettings
import com.advisor.genre.data.model.GenreVerdict
import com.advisor.genre.data.model.ParsedReviewPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AdvisorAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var debounceJob: Job? = null
    @Volatile
    private var latestSettings: AppSettings = AppSettings()

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true
        instance = this

        val app = application as? GenreAdvisorApp
        if (app != null) {
            scope.launch {
                app.container.settingsRepository.settingsFlow.collect {
                    latestSettings = it
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != NETEASE_PACKAGE) return

        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(350L)
            scanCurrentWindow()
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        _isConnected.value = false
        if (instance === this) {
            instance = null
        }
        scope.cancel()
    }

    fun scanCurrentWindow(): ParsedReviewPage? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() != NETEASE_PACKAGE) return null
        val parsed = AdvisorPageParser.parse(root, latestSettings)
        if (parsed != null) {
            _currentPage.value = parsed
        }
        return parsed
    }

    fun captureNodeTreeDump(): String {
        val root = rootInActiveWindow
        val dump = AdvisorPageParser.dumpNodeTree(root)
        _latestDebugDump.value = dump
        return dump
    }

    fun performVerdictClick(verdict: GenreVerdict): Boolean {
        val page = _currentPage.value ?: scanCurrentWindow() ?: return false
        val targetBounds: Rect = when (verdict) {
            GenreVerdict.YES -> page.yesBounds
            GenreVerdict.NO -> page.noBounds
            GenreVerdict.UNSURE -> page.unsureBounds
        } ?: return false

        val centerX = targetBounds.exactCenterX()
        val centerY = targetBounds.exactCenterY()
        if (centerX <= 0f || centerY <= 0f) return false

        val clickPath = Path().apply { moveTo(centerX, centerY) }
        val stroke = GestureDescription.StrokeDescription(clickPath, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    companion object {
        const val NETEASE_PACKAGE = "com.netease.cloudmusic"

        @Volatile
        var instance: AdvisorAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _currentPage = MutableStateFlow<ParsedReviewPage?>(null)
        val currentPage: StateFlow<ParsedReviewPage?> = _currentPage.asStateFlow()

        private val _latestDebugDump = MutableStateFlow("尚未抓取节点树。打开网易云音乐顾问团页面后，点击悬浮窗上的“抓节点”按钮即可查看。")
        val latestDebugDump: StateFlow<String> = _latestDebugDump.asStateFlow()
    }
}
