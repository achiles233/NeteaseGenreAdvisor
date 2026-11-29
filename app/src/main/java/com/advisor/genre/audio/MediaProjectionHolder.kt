package com.advisor.genre.audio

import android.content.Intent
import android.media.projection.MediaProjection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object MediaProjectionHolder {

    @Volatile
    var resultCode: Int = 0
        private set

    @Volatile
    var resultData: Intent? = null
        private set

    @Volatile
    var mediaProjection: MediaProjection? = null
        private set

    private val _isProjectionReady = MutableStateFlow(false)
    val isProjectionReady: StateFlow<Boolean> = _isProjectionReady.asStateFlow()

    fun setProjectionGrant(code: Int, data: Intent) {
        resultCode = code
        resultData = data
        _isProjectionReady.value = true
    }

    fun attachProjection(projection: MediaProjection?) {
        mediaProjection?.stop()
        mediaProjection = projection
        _isProjectionReady.value = projection != null || resultData != null
    }

    fun clear() {
        mediaProjection?.stop()
        mediaProjection = null
        resultCode = 0
        resultData = null
        _isProjectionReady.value = false
    }
}
