package com.advisor.genre.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.advisor.genre.data.model.ApiProvider
import com.advisor.genre.data.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "advisor_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val PROVIDER = stringPreferencesKey("provider")
        val API_KEY = stringPreferencesKey("api_key")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL_NAME = stringPreferencesKey("model_name")
        val AUTO_SUBMIT = booleanPreferencesKey("auto_submit")
        val CONFIDENCE_THRESHOLD = intPreferencesKey("confidence_threshold")
        val COUNTDOWN_SECONDS = intPreferencesKey("countdown_seconds")
        val RECORD_DURATION = intPreferencesKey("record_duration")
        val YES_KEYWORDS = stringPreferencesKey("yes_keywords")
        val NO_KEYWORDS = stringPreferencesKey("no_keywords")
        val UNSURE_KEYWORDS = stringPreferencesKey("unsure_keywords")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val provider = runCatching {
            ApiProvider.valueOf(prefs[Keys.PROVIDER] ?: ApiProvider.GEMINI.name)
        }.getOrDefault(ApiProvider.GEMINI)

        val savedModel = prefs[Keys.MODEL_NAME]
        val resolvedModel = when {
            savedModel.isNullOrBlank() -> provider.defaultModel
            provider == ApiProvider.GEMINI && savedModel.removePrefix("models/") == "gemini-2.5-flash" -> ApiProvider.GEMINI.defaultModel
            else -> savedModel
        }

        AppSettings(
            provider = provider,
            apiKey = prefs[Keys.API_KEY] ?: "",
            baseUrl = prefs[Keys.BASE_URL] ?: provider.defaultBaseUrl,
            modelName = resolvedModel,
            autoSubmitEnabled = prefs[Keys.AUTO_SUBMIT] ?: true,
            confidenceThreshold = prefs[Keys.CONFIDENCE_THRESHOLD] ?: 90,
            countdownSeconds = prefs[Keys.COUNTDOWN_SECONDS] ?: 3,
            recordDurationSeconds = prefs[Keys.RECORD_DURATION] ?: 10,
            yesButtonKeywords = prefs[Keys.YES_KEYWORDS] ?: "同意,正确,是,符合,准确",
            noButtonKeywords = prefs[Keys.NO_KEYWORDS] ?: "否决,错误,否,不符合,不准确",
            unsureButtonKeywords = prefs[Keys.UNSURE_KEYWORDS] ?: "跳过,不确定,不知道"
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val currentProvider = runCatching {
                ApiProvider.valueOf(prefs[Keys.PROVIDER] ?: ApiProvider.GEMINI.name)
            }.getOrDefault(ApiProvider.GEMINI)
            val current = AppSettings(
                provider = currentProvider,
                apiKey = prefs[Keys.API_KEY] ?: "",
                baseUrl = prefs[Keys.BASE_URL] ?: currentProvider.defaultBaseUrl,
                modelName = prefs[Keys.MODEL_NAME] ?: currentProvider.defaultModel,
                autoSubmitEnabled = prefs[Keys.AUTO_SUBMIT] ?: true,
                confidenceThreshold = prefs[Keys.CONFIDENCE_THRESHOLD] ?: 90,
                countdownSeconds = prefs[Keys.COUNTDOWN_SECONDS] ?: 3,
                recordDurationSeconds = prefs[Keys.RECORD_DURATION] ?: 10,
                yesButtonKeywords = prefs[Keys.YES_KEYWORDS] ?: "同意,正确,是,符合,准确",
                noButtonKeywords = prefs[Keys.NO_KEYWORDS] ?: "否决,错误,否,不符合,不准确",
                unsureButtonKeywords = prefs[Keys.UNSURE_KEYWORDS] ?: "跳过,不确定,不知道"
            )
            val updated = transform(current)
            prefs[Keys.PROVIDER] = updated.provider.name
            prefs[Keys.API_KEY] = updated.apiKey
            prefs[Keys.BASE_URL] = updated.baseUrl
            prefs[Keys.MODEL_NAME] = updated.modelName
            prefs[Keys.AUTO_SUBMIT] = updated.autoSubmitEnabled
            prefs[Keys.CONFIDENCE_THRESHOLD] = updated.confidenceThreshold
            prefs[Keys.COUNTDOWN_SECONDS] = updated.countdownSeconds
            prefs[Keys.RECORD_DURATION] = updated.recordDurationSeconds
            prefs[Keys.YES_KEYWORDS] = updated.yesButtonKeywords
            prefs[Keys.NO_KEYWORDS] = updated.noButtonKeywords
            prefs[Keys.UNSURE_KEYWORDS] = updated.unsureButtonKeywords
        }
    }
}
