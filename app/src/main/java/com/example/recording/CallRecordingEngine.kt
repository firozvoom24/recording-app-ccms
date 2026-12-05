package com.example.recording

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.data.local.entity.RecordingStatus
import com.example.security.EncryptedAudioStorage
import com.example.security.StoredEncryptedAudio
import com.example.telephony.CallMonitorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    val peakAmplitude: AtomicInteger = AtomicInteger(0),
    val silencedBySystem: AtomicBoolean = AtomicBoolean(false),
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
        val audioSourceLabel: String = "VOICE_CALL",
    ) : RecordingStopResult
}

class CallRecordingEngine(
    private val context: Context,
    private val inspector: DeviceCompatibilityInspector,
    private val encryptedAudioStorage: EncryptedAudioStorage,
) {
    private val stateLock = Any()
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var mediaRecorder: MediaRecorder? = null
    private var activeSession: ActiveRecordingSession? = null
    private var amplitudeMonitorJob: Job? = null
    private var activeRecordingCallback: Any? = null

    fun isRecording(): Boolean = synchronized(stateLock) { activeSession != null }

    fun discardStaleActiveSession() {
        val staleSession: ActiveRecordingSession?
        val recorder: MediaRecorder?
        val job: Job?
        val callback: Any?
        synchronized(stateLock) {
            staleSession = activeSession
            activeSession = null
            recorder = mediaRecorder
            mediaRecorder = null
            job = amplitudeMonitorJob
            amplitudeMonitorJob = null
            callback = activeRecordingCallback
            activeRecordingCallback = null
        }
        job?.cancel()
        unregisterAudioCallback(callback)
        runCatching { recorder?.stop() }
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        staleSession?.tempPlaintextFile?.delete()
    }

    private data class SourceCandidate(
        val audioSource: Int,
        val label: String,
        val capabilityState: RecordingCapabilityState,
    )

    fun startRecordingForCall(
        callUuid: String,
        shouldAbort: () -> Boolean = { false },
    ): RecordingStartResult {
        if (isRecording()) {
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

        val candidates = buildCandidates(report)
        val recordingUuid = UUID.randomUUID().toString()
        val stagingDir = File(context.cacheDir, "rec_staging").apply { mkdirs() }

        var lastError = "No compatible audio source succeeded."
        var fallbackCandidate: SourceCandidate? = null
        var anySilencedByOs = false

        for (candidate in candidates) {
            if (shouldAbort()) {
                return RecordingStartResult.Blocked(
                    capabilityState = candidate.capabilityState,
                    recordingStatus = RecordingStatus.NOT_AVAILABLE,
                    reason = "Call ended before audio capture initialized.",
                )
            }

            val probe = startCandidateWithRates(
                candidate = candidate,
                recordingUuid = recordingUuid,
                stagingDir = stagingDir,
            )
            if (probe.recorder == null || probe.tempFile == null) {
                lastError = probe.error ?: lastError
                continue
            }

            val recorder = probe.recorder
            val tempFile = probe.tempFile
            val silencedFlag = AtomicBoolean(false)
            val callback = registerAudioCallback(candidate.audioSource, silencedFlag)

            // Prime peak amplitude meter
            runCatching { recorder.maxAmplitude }

            var peakAmp = 0
            // Sample over ~750ms in short slices so we detect OS silencing quickly
            // while aborting immediately if the call disconnects.
            for (step in 0 until 3) {
                if (shouldAbort()) break
                try {
                    Thread.sleep(250L)
                } catch (_: InterruptedException) {
                    break
                }
                val amp = runCatching { recorder.maxAmplitude }.getOrDefault(0)
                if (amp > peakAmp) peakAmp = amp
                if (silencedFlag.get()) break
                if (peakAmp > 0) break
            }

            val isSilenced = silencedFlag.get()
            if (isSilenced) {
                anySilencedByOs = true
            }

            if (!isSilenced && peakAmp > 0) {
                return lockInSession(
                    recordingUuid = recordingUuid,
                    callUuid = callUuid,
                    candidate = candidate,
                    tempFile = tempFile,
                    recorder = recorder,
                    initialPeak = peakAmp,
                    silencedFlag = silencedFlag,
                    callback = callback,
                )
            }

            if (shouldAbort()) {
                unregisterAudioCallback(callback)
                releaseQuietly(recorder, tempFile)
                return RecordingStartResult.Blocked(
                    capabilityState = candidate.capabilityState,
                    recordingStatus = RecordingStatus.NOT_AVAILABLE,
                    reason = "Call ended before active voice capture started.",
                )
            }

            // Record first unsilenced candidate (e.g., quiet room or outgoing ringback before voice connects)
            if (!isSilenced && fallbackCandidate == null) {
                fallbackCandidate = candidate
            }

            lastError = if (isSilenced) {
                "${candidate.label}: silenced by Android audio policy"
            } else {
                "${candidate.label}: zero amplitude during initial probe"
            }

            // Keep this recorder open ONLY if it wasn't explicitly silenced and no other candidates remain
            val hasMoreCandidates = candidate != candidates.last()
            if (!hasMoreCandidates && !isSilenced) {
                return lockInSession(
                    recordingUuid = recordingUuid,
                    callUuid = callUuid,
                    candidate = candidate,
                    tempFile = tempFile,
                    recorder = recorder,
                    initialPeak = peakAmp,
                    silencedFlag = silencedFlag,
                    callback = callback,
                )
            }

            // Otherwise close this silenced/quiet probe and try the next audio source
            unregisterAudioCallback(callback)
            releaseQuietly(recorder, tempFile)
        }

        // If every source had 0 amplitude during ringback, but at least one was NOT explicitly silenced
        // by Android's AudioPolicy, start that best unsilenced source and monitor amplitude across the call.
        if (fallbackCandidate != null && !shouldAbort()) {
            val restarted = startCandidateWithRates(
                candidate = fallbackCandidate,
                recordingUuid = recordingUuid,
                stagingDir = stagingDir,
            )
            if (restarted.recorder != null && restarted.tempFile != null) {
                val silencedFlag = AtomicBoolean(false)
                val callback = registerAudioCallback(fallbackCandidate.audioSource, silencedFlag)
                runCatching { restarted.recorder.maxAmplitude }
                return lockInSession(
                    recordingUuid = recordingUuid,
                    callUuid = callUuid,
                    candidate = fallbackCandidate,
                    tempFile = restarted.tempFile,
                    recorder = restarted.recorder,
                    initialPeak = 0,
                    silencedFlag = silencedFlag,
                    callback = callback,
                )
            }
        }

        val diagnosticReason = if (anySilencedByOs) {
            buildSilenceDiagnosticReason(
                audioSourceLabel = candidates.firstOrNull()?.label ?: "MIC",
                report = report,
                explicitConcurrentSilencing = true,
            )
        } else {
            "All call recording audio sources failed ($lastError)"
        }

        return RecordingStartResult.Blocked(
            capabilityState = RecordingCapabilityState.RECORDING_FAILED,
            recordingStatus = RecordingStatus.FAILED,
            reason = diagnosticReason,
        )
    }

    private fun buildCandidates(report: DeviceCompatibilityReport): List<SourceCandidate> {
        if (report.hasCaptureAudioOutput) {
            return listOf(
                SourceCandidate(
                    MediaRecorder.AudioSource.VOICE_CALL,
                    "VOICE_CALL",
                    RecordingCapabilityState.SUPPORTED,
                ),
            )
        }

        val prefix = if (report.isAccessibilityHelperEnabled) "ACCESSIBILITY" else "MIC_FALLBACK"
        val capState = if (report.isAccessibilityHelperEnabled) {
            RecordingCapabilityState.ACCESSIBILITY_ASSISTED
        } else {
            RecordingCapabilityState.MIC_FALLBACK
        }

        val list = mutableListOf(
            SourceCandidate(MediaRecorder.AudioSource.VOICE_CALL, "${prefix}_VOICE_CALL", capState),
            SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "${prefix}_VOICE_RECOGNITION", capState),
            SourceCandidate(MediaRecorder.AudioSource.VOICE_COMMUNICATION, "${prefix}_VOICE_COMM", capState),
            SourceCandidate(MediaRecorder.AudioSource.MIC, "${prefix}_MIC", capState),
            SourceCandidate(MediaRecorder.AudioSource.CAMCORDER, "${prefix}_CAMCORDER", capState),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            list.add(
                SourceCandidate(MediaRecorder.AudioSource.UNPROCESSED, "${prefix}_UNPROCESSED", capState),
            )
        }
        list.add(SourceCandidate(MediaRecorder.AudioSource.DEFAULT, "${prefix}_DEFAULT", capState))
        return list
    }

    private data class StartProbeAttempt(
        val recorder: MediaRecorder? = null,
        val tempFile: File? = null,
        val error: String? = null,
    )

    private fun startCandidateWithRates(
        candidate: SourceCandidate,
        recordingUuid: String,
        stagingDir: File,
    ): StartProbeAttempt {
        val isLineSource = candidate.audioSource == MediaRecorder.AudioSource.VOICE_CALL
        val sampleRates = if (isLineSource) {
            listOf(16_000, 8_000, 44_100)
        } else {
            listOf(44_100, 16_000)
        }
        var lastError = "${candidate.label}: prepare failed"
        for (sampleRate in sampleRates) {
            val tempFile = File(stagingDir, "$recordingUuid.m4a")
            var recorder: MediaRecorder? = null
            try {
                val bitRate = when {
                    sampleRate >= 44_100 -> 64_000
                    sampleRate >= 16_000 -> 48_000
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
                return StartProbeAttempt(recorder = recorder, tempFile = tempFile)
            } catch (ex: Exception) {
                lastError = "${candidate.label}@${sampleRate}Hz: ${ex.message ?: ex.javaClass.simpleName}"
                releaseQuietly(recorder, tempFile)
            }
        }
        return StartProbeAttempt(error = lastError)
    }

    private fun lockInSession(
        recordingUuid: String,
        callUuid: String,
        candidate: SourceCandidate,
        tempFile: File,
        recorder: MediaRecorder,
        initialPeak: Int,
        silencedFlag: AtomicBoolean,
        callback: Any?,
    ): RecordingStartResult.Started {
        val session = ActiveRecordingSession(
            recordingUuid = recordingUuid,
            callUuid = callUuid,
            tempPlaintextFile = tempFile,
            audioSourceLabel = candidate.label,
            capabilityStateName = candidate.capabilityState.name,
            startedAtUtc = System.currentTimeMillis(),
            peakAmplitude = AtomicInteger(initialPeak),
            silencedBySystem = silencedFlag,
        )
        val job = monitorScope.launch {
            while (isActive) {
                delay(1_200L)
                val currentRecorder = synchronized(stateLock) {
                    if (activeSession?.recordingUuid == recordingUuid) mediaRecorder else null
                } ?: break
                val amp = runCatching { currentRecorder.maxAmplitude }.getOrDefault(0)
                if (amp > 0) {
                    session.peakAmplitude.updateAndGet { prev -> maxOf(prev, amp) }
                }
            }
        }
        synchronized(stateLock) {
            mediaRecorder = recorder
            activeSession = session
            amplitudeMonitorJob = job
            activeRecordingCallback = callback
        }
        return RecordingStartResult.Started(session)
    }

    fun stopAndEncryptRecording(interrupted: Boolean = false): RecordingStopResult? {
        val session: ActiveRecordingSession?
        val recorder: MediaRecorder?
        val job: Job?
        val callback: Any?
        synchronized(stateLock) {
            session = activeSession
            activeSession = null
            recorder = mediaRecorder
            mediaRecorder = null
            job = amplitudeMonitorJob
            amplitudeMonitorJob = null
            callback = activeRecordingCallback
            activeRecordingCallback = null
        }
        if (session == null) return null

        job?.cancel()
        unregisterAudioCallback(callback)

        return try {
            val lastAmp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
            val finalPeak = maxOf(session.peakAmplitude.get(), lastAmp)

            recorder?.stop()
            recorder?.release()

            val file = session.tempPlaintextFile
            if (!file.exists() || file.length() <= 0L) {
                file.delete()
                return RecordingStopResult.Failed(
                    recordingUuid = session.recordingUuid,
                    status = if (interrupted) RecordingStatus.INTERRUPTED else RecordingStatus.FAILED,
                    reason = "Captured audio file is empty or missing.",
                    audioSourceLabel = session.audioSourceLabel,
                )
            }

            val actualDurationMs = extractAudioDurationMs(file)
            if (actualDurationMs <= 0L) {
                file.delete()
                return RecordingStopResult.Failed(
                    recordingUuid = session.recordingUuid,
                    status = RecordingStatus.FAILED,
                    reason = "Captured audio failed container/duration integrity verification.",
                    audioSourceLabel = session.audioSourceLabel,
                )
            }

            // Detect Android 10-15 digital silence (all 0x0000 PCM samples / peak amplitude 0)
            if (actualDurationMs >= 2_500L && finalPeak == 0) {
                file.delete()
                val report = inspector.inspect()
                return RecordingStopResult.Failed(
                    recordingUuid = session.recordingUuid,
                    status = RecordingStatus.FAILED,
                    reason = buildSilenceDiagnosticReason(
                        audioSourceLabel = session.audioSourceLabel,
                        report = report,
                        explicitConcurrentSilencing = session.silencedBySystem.get(),
                    ),
                    audioSourceLabel = session.audioSourceLabel,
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
                audioSourceLabel = session.audioSourceLabel,
            )
        }
    }

    private fun buildSilenceDiagnosticReason(
        audioSourceLabel: String,
        report: DeviceCompatibilityReport,
        explicitConcurrentSilencing: Boolean,
    ): String {
        val fgsMicActive = CallMonitorService.hasMicrophoneForegroundType.value
        val hasBgMicExemption = report.isAccessibilityHelperEnabled || report.isOverlayPermissionGranted
        return when {
            !hasBgMicExemption && !fgsMicActive ->
                "Android blocked background mic capture on $audioSourceLabel (peak amplitude 0). Open CCMS Agent -> Settings -> allow Display Over Apps (or Call Audio Helper) & Battery No Restrictions."
            !hasBgMicExemption ->
                "Android silenced $audioSourceLabel during the call (peak amplitude 0). Open CCMS Agent -> Settings -> allow Display Over Apps / Call Audio Helper & Battery No Restrictions."
            explicitConcurrentSilencing ->
                "Android silenced audio source $audioSourceLabel during the call (peak amplitude 0). Turn off Phone app's built-in Call Recording or Google Voice Match if active."
            else ->
                "Audio source $audioSourceLabel captured zero voice (peak amplitude 0). Enable Display Over Apps, Battery No Restrictions, and turn off any other call recorder."
        }
    }

    private fun registerAudioCallback(
        expectedAudioSource: Int,
        silencedFlag: AtomicBoolean,
    ): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val matching = configs.filter { it.clientAudioSource == expectedAudioSource }
                val target = matching.ifEmpty { configs }
                if (target.any { it.isClientSilenced }) {
                    silencedFlag.set(true)
                }
            }
        }
        runCatching {
            am.registerAudioRecordingCallback(cb, Handler(Looper.getMainLooper()))
        }
        return cb
    }

    private fun unregisterAudioCallback(callback: Any?) {
        if (callback == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (callback is AudioManager.AudioRecordingCallback) {
            runCatching { am.unregisterAudioRecordingCallback(callback) }
        }
    }

    private fun releaseQuietly(recorder: MediaRecorder?, tempFile: File?) {
        runCatching { recorder?.stop() }
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        tempFile?.delete()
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
