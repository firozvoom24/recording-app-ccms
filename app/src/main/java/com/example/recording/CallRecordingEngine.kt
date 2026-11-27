package com.example.recording

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import com.example.data.local.entity.RecordingStatus
import com.example.security.EncryptedAudioStorage
import com.example.security.StoredEncryptedAudio
import java.io.File
import java.util.UUID

sealed interface RecordingStartResult {
    data class Started(val session: ActiveRecordingSession) : RecordingStartResult
    data class Blocked(
        val capabilityState: RecordingCapabilityState,
        val recordingStatus: RecordingStatus,
        val reason: String,
    ) : RecordingStartResult
}

data class ActiveRecordingSession(
    val recordingUuid: String,
    val callUuid: String,
    val tempPlaintextFile: File,
    val audioSourceLabel: String,
    val capabilityStateName: String,
    val startedAtUtc: Long,
)

sealed interface RecordingStopResult {
    data class Completed(
        val recordingUuid: String,
        val storedAudio: StoredEncryptedAudio,
        val durationMs: Long,
        val mimeType: String,
        val audioSourceLabel: String,
        val capabilityStateName: String,
    ) : RecordingStopResult

    data class Failed(
        val recordingUuid: String,
        val status: RecordingStatus,
        val reason: String,
    ) : RecordingStopResult
}

class CallRecordingEngine(
    private val context: Context,
    private val inspector: DeviceCompatibilityInspector,
    private val encryptedAudioStorage: EncryptedAudioStorage,
) {
    private var mediaRecorder: MediaRecorder? = null
    private var activeSession: ActiveRecordingSession? = null

    fun isRecording(): Boolean = activeSession != null

    @Synchronized
    fun discardStaleActiveSession() {
        val stale = activeSession
        activeSession = null
        val recorder = mediaRecorder
        mediaRecorder = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        stale?.tempPlaintextFile?.delete()
    }

    private data class SourceCandidate(
        val audioSource: Int,
        val label: String,
        val capabilityState: RecordingCapabilityState,
    )

    @Synchronized
    fun startRecordingForCall(callUuid: String): RecordingStartResult {
        if (activeSession != null) {
            return RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.RECORDING_FAILED,
                recordingStatus = RecordingStatus.FAILED,
                reason = "Another recording session is already active.",
            )
        }

        val report = inspector.inspect()
        if (!report.hasTelephonyHardware) {
            return RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.UNSUPPORTED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = report.technicalReason,
            )
        }

        if (report.capabilityState == RecordingCapabilityState.PERMISSION_REQUIRED) {
            return RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.PERMISSION_REQUIRED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = report.technicalReason,
            )
        }

        val candidates = if (report.hasCaptureAudioOutput) {
            listOf(
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_CALL,
                    "VOICE_CALL",
                    RecordingCapabilityState.SUPPORTED,
                ),
            )
        } else if (report.isAccessibilityHelperEnabled) {
            listOf(
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_CALL,
                    "ACCESSIBILITY_VOICE_CALL",
                    RecordingCapabilityState.ACCESSIBILITY_ASSISTED,
                ),
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    "ACCESSIBILITY_VOICE_RECOGNITION",
                    RecordingCapabilityState.ACCESSIBILITY_ASSISTED,
                ),
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    "ACCESSIBILITY_VOICE_COMM",
                    RecordingCapabilityState.ACCESSIBILITY_ASSISTED,
                ),
                SourceCandidate(
                    MediaRecorder.AudioSource.MIC,
                    "ACCESSIBILITY_MIC",
                    RecordingCapabilityState.ACCESSIBILITY_ASSISTED,
                ),
            )
        } else {
            listOf(
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    "MIC_FALLBACK_VOICE_RECOGNITION",
                    RecordingCapabilityState.MIC_FALLBACK,
                ),
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    "MIC_FALLBACK_VOICE_COMM",
                    RecordingCapabilityState.MIC_FALLBACK,
                ),
                SourceCandidate(
                    MediaRecorder.AudioSource.MIC,
                    "MIC_FALLBACK_MIC",
                    RecordingCapabilityState.MIC_FALLBACK,
                ),
            )
        }

        val recordingUuid = UUID.randomUUID().toString()
        val stagingDir = File(context.cacheDir, "rec_staging").apply { mkdirs() }
        var lastError = "No compatible audio source succeeded."

        for (candidate in candidates) {
            val isLineSource = candidate.audioSource == MediaRecorder.AudioSource.VOICE_CALL
            val sampleRates = if (isLineSource) {
                listOf(16_000, 8_000, 44_100)
            } else {
                listOf(44_100, 16_000)
            }
            for (sampleRate in sampleRates) {
                val tempFile = File(stagingDir, "$recordingUuid.m4a")
                var recorder: MediaRecorder? = null
                try {
                    val bitRate = when {
                        sampleRate >= 44_100 -> 128_000
                        sampleRate >= 16_000 -> 64_000
                        else -> 32_000
                    }
                    recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        MediaRecorder(context)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaRecorder()
                    }
                    recorder.apply {
                        setAudioSource(candidate.audioSource)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioEncodingBitRate(bitRate)
                        setAudioSamplingRate(sampleRate)
                        setOutputFile(tempFile.absolutePath)
                        prepare()
                        start()
                    }
                    mediaRecorder = recorder
                    val session = ActiveRecordingSession(
                        recordingUuid = recordingUuid,
                        callUuid = callUuid,
                        tempPlaintextFile = tempFile,
                        audioSourceLabel = candidate.label,
                        capabilityStateName = candidate.capabilityState.name,
                        startedAtUtc = System.currentTimeMillis(),
                    )
                    activeSession = session
                    return RecordingStartResult.Started(session)
                } catch (ex: Exception) {
                    lastError = "${candidate.label}@${sampleRate}Hz: ${ex.message ?: ex.javaClass.simpleName}"
                    runCatching { recorder?.reset() }
                    runCatching { recorder?.release() }
                    tempFile.delete()
                }
            }
        }

        return RecordingStartResult.Blocked(
            capabilityState = RecordingCapabilityState.RECORDING_FAILED,
            recordingStatus = RecordingStatus.NOT_AVAILABLE,
            reason = "All call recording audio sources failed ($lastError)",
        )
    }

    @Synchronized
    fun stopAndEncryptRecording(interrupted: Boolean = false): RecordingStopResult? {
        val session = activeSession ?: return null
        activeSession = null
        val recorder = mediaRecorder
        mediaRecorder = null

        return try {
            recorder?.stop()
            recorder?.release()

            val file = session.tempPlaintextFile
            if (!file.exists() || file.length() <= 0L) {
                file.delete()
                return RecordingStopResult.Failed(
                    recordingUuid = session.recordingUuid,
                    status = if (interrupted) RecordingStatus.INTERRUPTED else RecordingStatus.FAILED,
                    reason = "Captured audio file is empty or missing.",
                )
            }

            val actualDurationMs = extractAudioDurationMs(file)
            if (actualDurationMs <= 0L) {
                file.delete()
                return RecordingStopResult.Failed(
                    recordingUuid = session.recordingUuid,
                    status = RecordingStatus.FAILED,
                    reason = "Captured audio failed container/duration integrity verification.",
                )
            }

            val stored = encryptedAudioStorage.encryptAndStoreFile(
                recordingUuid = session.recordingUuid,
                plaintextAudioFile = file,
                timestampUtcMs = session.startedAtUtc,
            )

            RecordingStopResult.Completed(
                recordingUuid = session.recordingUuid,
                storedAudio = stored,
                durationMs = actualDurationMs,
                mimeType = "audio/mp4",
                audioSourceLabel = session.audioSourceLabel,
                capabilityStateName = session.capabilityStateName,
            )
        } catch (ex: Exception) {
            runCatching { recorder?.release() }
            session.tempPlaintextFile.delete()
            RecordingStopResult.Failed(
                recordingUuid = session.recordingUuid,
                status = if (interrupted) RecordingStatus.INTERRUPTED else RecordingStatus.FAILED,
                reason = "Failed to finalize/encrypt recording: ${ex.message ?: ex.javaClass.simpleName}",
            )
        }
    }

    private fun extractAudioDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            raw?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }
}
