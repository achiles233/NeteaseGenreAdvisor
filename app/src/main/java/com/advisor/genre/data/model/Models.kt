package com.advisor.genre.data.model

import android.graphics.Rect

enum class ApiProvider(val displayName: String, val defaultBaseUrl: String, val defaultModel: String) {
    GEMINI(
        displayName = "Gemini 原生 API",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-3.8-flash"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI 兼容接口（中转站）",
        defaultBaseUrl = "https://api.openai.com",
        defaultModel = "gpt-4o-audio-preview"
    )
}

enum class GenreVerdict(val label: String) {
    YES("正确"),
    NO("错误"),
    UNSURE("存疑")
}

enum class AudioCaptureSource(val label: String) {
    INTERNAL_PLAYBACK("系统内录"),
    MICROPHONE_FALLBACK("麦克风降级"),
    METADATA_ONLY("仅元数据")
}

data class AppSettings(
    val provider: ApiProvider = ApiProvider.GEMINI,
    val apiKey: String = "",
    val baseUrl: String = ApiProvider.GEMINI.defaultBaseUrl,
    val modelName: String = ApiProvider.GEMINI.defaultModel,
    val autoSubmitEnabled: Boolean = true,
    val confidenceThreshold: Int = 90,
    val countdownSeconds: Int = 3,
    val recordDurationSeconds: Int = 10,
    val yesButtonKeywords: String = "同意,正确,是,符合,准确",
    val noButtonKeywords: String = "否决,错误,否,不符合,不准确",
    val unsureButtonKeywords: String = "跳过,不确定,不知道"
)

data class ParsedReviewPage(
    val songTitle: String,
    val artist: String,
    val targetGenre: String,
    val yesBounds: Rect?,
    val noBounds: Rect?,
    val unsureBounds: Rect?,
    val rawTexts: List<String>,
    val timestamp: Long = System.currentTimeMillis()
) {
    val pageKey: String
        get() = "${songTitle.trim().lowercase()}|${artist.trim().lowercase()}|${targetGenre.trim().lowercase()}"
}

data class AiAnalysisResult(
    val verdict: GenreVerdict,
    val confidence: Int,
    val reasoning: String,
    val suggestedGenres: List<String>,
    val audioSource: AudioCaptureSource,
    val fromCache: Boolean = false
)

sealed interface ReviewState {
    data object Idle : ReviewState
    data object WaitingForSong : ReviewState
    data class Recording(
        val page: ParsedReviewPage,
        val sourceHint: String,
        val elapsedSec: Int,
        val totalSec: Int
    ) : ReviewState

    data class Analyzing(
        val page: ParsedReviewPage,
        val audioSource: AudioCaptureSource
    ) : ReviewState

    data class Countdown(
        val page: ParsedReviewPage,
        val result: AiAnalysisResult,
        val remainingSec: Int
    ) : ReviewState

    data class ResultReady(
        val page: ParsedReviewPage,
        val result: AiAnalysisResult,
        val autoSubmitted: Boolean = false,
        val statusNote: String = ""
    ) : ReviewState

    data class Error(
        val page: ParsedReviewPage?,
        val message: String
    ) : ReviewState
}
