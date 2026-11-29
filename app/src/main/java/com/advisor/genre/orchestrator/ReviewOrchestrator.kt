package com.advisor.genre.orchestrator

import com.advisor.genre.accessibility.AdvisorAccessibilityService
import com.advisor.genre.ai.GenreAnalyzerClient
import com.advisor.genre.audio.AudioCaptureManager
import com.advisor.genre.data.local.ReviewHistoryDao
import com.advisor.genre.data.local.ReviewHistoryEntity
import com.advisor.genre.data.local.SettingsRepository
import com.advisor.genre.data.model.AiAnalysisResult
import com.advisor.genre.data.model.AppSettings
import com.advisor.genre.data.model.AudioCaptureSource
import com.advisor.genre.data.model.GenreVerdict
import com.advisor.genre.data.model.ParsedReviewPage
import com.advisor.genre.data.model.ReviewState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ReviewOrchestrator(
    private val settingsRepository: SettingsRepository,
    private val historyDao: ReviewHistoryDao,
    private val audioCaptureManager: AudioCaptureManager,
    private val analyzerClient: GenreAnalyzerClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<ReviewState>(ReviewState.Idle)
    val state: StateFlow<ReviewState> = _state.asStateFlow()

    private val _isMonitoring = MutableStateFlow(false)
    val isMonitoring: StateFlow<Boolean> = _isMonitoring.asStateFlow()

    private var monitorJob: Job? = null
    private var activeTaskJob: Job? = null
    private var lastProcessedPageKey: String? = null
    private var lastInsertedRowId: Long = -1L

    fun startMonitoring() {
        if (_isMonitoring.value) return
        _isMonitoring.value = true
        _state.value = ReviewState.WaitingForSong
        lastProcessedPageKey = null

        monitorJob?.cancel()
        monitorJob = scope.launch {
            AdvisorAccessibilityService.currentPage.collect { page ->
                if (!_isMonitoring.value) return@collect
                if (page == null) return@collect
                if (page.pageKey != lastProcessedPageKey) {
                    lastProcessedPageKey = page.pageKey
                    analyzePage(page, forceRefresh = false)
                }
            }
        }
    }

    fun stopMonitoring() {
        _isMonitoring.value = false
        monitorJob?.cancel()
        activeTaskJob?.cancel()
        _state.value = ReviewState.Idle
    }

    fun triggerManualReanalyze() {
        val page = AdvisorAccessibilityService.instance?.scanCurrentWindow()
            ?: AdvisorAccessibilityService.currentPage.value
        if (page == null) {
            _state.value = ReviewState.Error(null, "未检测到网易云顾问团曲风审核页面，请先打开审核页或点击“抓节点”排查。")
            return
        }
        lastProcessedPageKey = page.pageKey
        analyzePage(page, forceRefresh = true)
    }

    fun cancelAutoSubmit() {
        val current = _state.value
        if (current is ReviewState.Countdown) {
            activeTaskJob?.cancel()
            _state.value = ReviewState.ResultReady(
                page = current.page,
                result = current.result,
                autoSubmitted = false,
                statusNote = "已取消自动提交，请手动点击确认"
            )
        }
    }

    fun manualSubmit(verdict: GenreVerdict): Boolean {
        activeTaskJob?.cancel()
        val clicked = AdvisorAccessibilityService.instance?.performVerdictClick(verdict) == true
        val current = _state.value
        val page = when (current) {
            is ReviewState.ResultReady -> current.page
            is ReviewState.Countdown -> current.page
            else -> AdvisorAccessibilityService.currentPage.value
        }
        val result = when (current) {
            is ReviewState.ResultReady -> current.result
            is ReviewState.Countdown -> current.result
            else -> null
        }
        if (page != null && result != null) {
            _state.value = ReviewState.ResultReady(
                page = page,
                result = result,
                autoSubmitted = false,
                statusNote = if (clicked) "已辅助点击「${verdict.label}」" else "未能定位「${verdict.label}」按钮，请手动点击"
            )
        }
        return clicked
    }

    private fun analyzePage(page: ParsedReviewPage, forceRefresh: Boolean) {
        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            try {
                val settings = settingsRepository.settingsFlow.first()

                // 1. Check local cache first (unless user clicked manual re-analyze)
                if (!forceRefresh) {
                    val cached = historyDao.findLatestByCacheKey(page.pageKey)
                    if (cached != null) {
                        val cachedResult = AiAnalysisResult(
                            verdict = runCatching { GenreVerdict.valueOf(cached.verdict) }.getOrDefault(GenreVerdict.UNSURE),
                            confidence = cached.confidence,
                            reasoning = cached.reasoning,
                            suggestedGenres = cached.suggestedGenresCsv.split(",").filter { it.isNotBlank() },
                            audioSource = runCatching { AudioCaptureSource.valueOf(cached.audioSource) }
                                .getOrDefault(AudioCaptureSource.METADATA_ONLY),
                            fromCache = true
                        )
                        handleResultWithGuardrails(page, cachedResult, settings, rowId = cached.id)
                        return@launch
                    }
                }

                // 2. Capture audio (Internal playback -> Mic fallback -> Metadata only)
                _state.value = ReviewState.Recording(
                    page = page,
                    sourceHint = "准备音频采集…",
                    elapsedSec = 0,
                    totalSec = settings.recordDurationSeconds
                )
                val audioResult = audioCaptureManager.captureAudio(
                    durationSeconds = settings.recordDurationSeconds
                ) { hint, elapsed, total ->
                    _state.value = ReviewState.Recording(
                        page = page,
                        sourceHint = hint,
                        elapsedSec = elapsed,
                        totalSec = total
                    )
                }

                // 3. Call Multimodal AI
                _state.value = ReviewState.Analyzing(page, audioResult.source)
                val result = analyzerClient.analyze(
                    settings = settings,
                    page = page,
                    wavBytes = audioResult.wavBytes,
                    audioSource = audioResult.source
                )

                // 4. Persist to local Room DB (history & cache)
                val rowId = historyDao.insert(
                    ReviewHistoryEntity(
                        cacheKey = page.pageKey,
                        songTitle = page.songTitle,
                        artist = page.artist,
                        targetGenre = page.targetGenre,
                        verdict = result.verdict.name,
                        confidence = result.confidence,
                        reasoning = result.reasoning,
                        suggestedGenresCsv = result.suggestedGenres.joinToString(","),
                        audioSource = result.audioSource.name,
                        autoSubmitted = false
                    )
                )
                lastInsertedRowId = rowId

                handleResultWithGuardrails(page, result, settings, rowId)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.value = ReviewState.Error(page, e.message ?: "分析失败，请检查网络和 API 配置")
            }
        }
    }

    private suspend fun handleResultWithGuardrails(
        page: ParsedReviewPage,
        result: AiAnalysisResult,
        settings: AppSettings,
        rowId: Long
    ) {
        val shouldAutoSubmit = settings.autoSubmitEnabled &&
            result.verdict != GenreVerdict.UNSURE &&
            result.confidence >= settings.confidenceThreshold

        if (!shouldAutoSubmit) {
            val reason = when {
                !settings.autoSubmitEnabled -> "自动提交已关闭，请人工确认"
                result.verdict == GenreVerdict.UNSURE -> "AI 判定存疑，等待人工确认"
                else -> "置信度 ${result.confidence}% 低于阈值 ${settings.confidenceThreshold}%，等待人工确认"
            }
            _state.value = ReviewState.ResultReady(page, result, autoSubmitted = false, statusNote = reason)
            return
        }

        // Countdown safety buffer (default 3s) before auto-clicking
        val countdown = settings.countdownSeconds.coerceIn(1, 5)
        for (sec in countdown downTo 1) {
            _state.value = ReviewState.Countdown(page, result, remainingSec = sec)
            delay(1000L)
        }

        val clicked = AdvisorAccessibilityService.instance?.performVerdictClick(result.verdict) == true
        if (clicked && rowId > 0L) {
            historyDao.markSubmitted(rowId, true)
        }
        _state.value = ReviewState.ResultReady(
            page = page,
            result = result,
            autoSubmitted = clicked,
            statusNote = if (clicked) "高置信度已自动提交「${result.verdict.label}」" else "自动点击失败，请手动点击"
        )
    }
}
