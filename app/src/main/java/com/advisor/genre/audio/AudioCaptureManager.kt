package com.advisor.genre.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import androidx.core.content.ContextCompat
import com.advisor.genre.data.model.AudioCaptureSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class AudioCaptureResult(
    val wavBytes: ByteArray?,
    val source: AudioCaptureSource,
    val peakRms: Double
)

class AudioCaptureManager(private val context: Context) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val SILENCE_RMS_THRESHOLD = 35.0
        private const val INTERNAL_PROBE_MS = 1800L
    }

    /**
     * Captures audio using internal playback capture (AudioPlaybackCapture) first.
     * If internal capture is unavailable or returns silence (e.g. blocked by NetEase),
     * automatically falls back to microphone capture, and finally to metadata-only.
     */
    suspend fun captureAudio(
        durationSeconds: Int,
        onProgress: (sourceHint: String, elapsedSec: Int, totalSec: Int) -> Unit
    ): AudioCaptureResult = withContext(Dispatchers.IO) {
        val safeDuration = durationSeconds.coerceIn(4, 20)
        val projection = MediaProjectionHolder.mediaProjection

        // 1. Try internal system playback capture first
        if (projection != null) {
            val internal = recordFromInternalPlayback(projection, safeDuration, onProgress)
            if (internal != null && internal.peakRms >= SILENCE_RMS_THRESHOLD) {
                return@withContext internal
            }
        }

        // 2. Fallback to microphone if permission is granted
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasMicPerm) {
            val mic = recordFromMicrophone(safeDuration, onProgress)
            if (mic != null && mic.peakRms >= SILENCE_RMS_THRESHOLD) {
                return@withContext mic
            }
        }

        // 3. Fallback to metadata-only
        AudioCaptureResult(
            wavBytes = null,
            source = AudioCaptureSource.METADATA_ONLY,
            peakRms = 0.0
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordFromInternalPlayback(
        projection: MediaProjection,
        durationSeconds: Int,
        onProgress: (String, Int, Int) -> Unit
    ): AudioCaptureResult? {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return null

        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
            .coerceAtLeast(4096)

        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(AUDIO_FORMAT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .build()

        val recorder = try {
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (_: Exception) {
            return null
        }

        return recordLoop(
            recorder = recorder,
            source = AudioCaptureSource.INTERNAL_PLAYBACK,
            sourceHint = "系统内录中",
            durationSeconds = durationSeconds,
            abortIfSilentAfterMs = INTERNAL_PROBE_MS,
            onProgress = onProgress
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordFromMicrophone(
        durationSeconds: Int,
        onProgress: (String, Int, Int) -> Unit
    ): AudioCaptureResult? {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
            .coerceAtLeast(4096)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                minBuf * 2
            )
        } catch (_: Exception) {
            return null
        }

        return recordLoop(
            recorder = recorder,
            source = AudioCaptureSource.MICROPHONE_FALLBACK,
            sourceHint = "内录静音，已切换麦克风收音",
            durationSeconds = durationSeconds,
            abortIfSilentAfterMs = null,
            onProgress = onProgress
        )
    }

    private suspend fun recordLoop(
        recorder: AudioRecord,
        source: AudioCaptureSource,
        sourceHint: String,
        durationSeconds: Int,
        abortIfSilentAfterMs: Long?,
        onProgress: (String, Int, Int) -> Unit
    ): AudioCaptureResult? {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }

        val pcmOut = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var maxRms = 0.0

        try {
            recorder.startRecording()
            val startMs = System.currentTimeMillis()
            val targetMs = durationSeconds * 1000L
            var lastReportedSec = -1

            while (kotlin.coroutines.coroutineContext.isActive) {
                val elapsedMs = System.currentTimeMillis() - startMs
                if (elapsedMs >= targetMs) break

                val elapsedSec = (elapsedMs / 1000L).toInt().coerceAtMost(durationSeconds)
                if (elapsedSec != lastReportedSec) {
                    lastReportedSec = elapsedSec
                    onProgress(sourceHint, elapsedSec, durationSeconds)
                }

                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    pcmOut.write(buffer, 0, read)
                    val rms = WavEncoder.computeRms16BitPcm(buffer, read)
                    if (rms > maxRms) maxRms = rms
                }

                // Early-abort internal capture if NetEase blocks playback capture (pure silence)
                if (abortIfSilentAfterMs != null && elapsedMs >= abortIfSilentAfterMs && maxRms < SILENCE_RMS_THRESHOLD) {
                    return AudioCaptureResult(
                        wavBytes = null,
                        source = source,
                        peakRms = maxRms
                    )
                }
            }
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        val pcmBytes = pcmOut.toByteArray()
        if (pcmBytes.isEmpty()) return null
        val wav = WavEncoder.encodePcm16MonoToWav(pcmBytes, SAMPLE_RATE)
        return AudioCaptureResult(
            wavBytes = wav,
            source = source,
            peakRms = maxRms
        )
    }
}
