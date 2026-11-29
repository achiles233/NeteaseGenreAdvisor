package com.advisor.genre

import android.app.Application
import com.advisor.genre.ai.GenreAnalyzerClient
import com.advisor.genre.audio.AudioCaptureManager
import com.advisor.genre.data.local.AppDatabase
import com.advisor.genre.data.local.SettingsRepository
import com.advisor.genre.orchestrator.ReviewOrchestrator

class AppContainer(app: Application) {
    val database: AppDatabase = AppDatabase.create(app)
    val historyDao = database.reviewHistoryDao()
    val settingsRepository = SettingsRepository(app)
    val audioCaptureManager = AudioCaptureManager(app)
    val analyzerClient = GenreAnalyzerClient()
    val orchestrator = ReviewOrchestrator(
        settingsRepository = settingsRepository,
        historyDao = historyDao,
        audioCaptureManager = audioCaptureManager,
        analyzerClient = analyzerClient
    )
}

class GenreAdvisorApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
