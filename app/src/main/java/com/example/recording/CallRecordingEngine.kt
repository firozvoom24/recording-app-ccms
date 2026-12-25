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
    @Volatile var tempPlaintextFile: File,
    @Volatile var audioSourceLabel: String,
    @Volatile var capabilityStateName: String,
    val startedAtUtc: Long,
    @Volatile var sourceStartedAtUtc: Long = startedAtUtc,
    @Volatile var currentCandidateIndex: Int = 0,
    val candidates: List<CallRecordingEngine.SourceCandidate> = emptyList(),
    val triedCandidateIndices: MutableSet<Int> = mutableSetOf(),
    val fgsMicActiveAtStart: Boolean = false,
    @Volatile var wrapAroundCount: Int = 0,
    val peakAmplitude: AtomicInteger = AtomicInteger(0),
    val silencedBySystem: AtomicBoolean = AtomicBoolean(false),
    @Volatile var currentlySilenced: AtomicBoolean = AtomicBoolean(false),
    val useV2Enhancement: Boolean = false,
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

    fun cleanupStaleStagingFiles(): Int {
        if (isRecording()) return 0
        val stagingDir = File(context.cacheDir, "rec_staging")
        if (!stagingDir.exists()) return 0
        var removed = 0
        stagingDir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) removed++
        }
        return removed
    }

    data class SourceCandidate(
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
        val fgsMicActiveAtStart = CallMonitorService.hasMicrophoneForegroundType.value

        var lastError = "No compatible audio source succeeded."
        var anySilencedByOs = false
        val triedIndices = mutableSetOf<Int>()

        for ((index, candidate) in candidates.withIndex()) {
            if (shouldAbort()) {
                return RecordingStartResult.Blocked(
                    capabilityState = candidate.capabilityState,
                    recordingStatus = RecordingStatus.NOT_AVAILABLE,
                    reason = "Call ended before audio capture initialized.",
                )
            }

            triedIndices.add(index)
            val probe = startCandidateWithRates(
                candidate = candidate,
                fileStem = "${recordingUuid}_s$index",
                stagingDir = stagingDir,
            )
            if (probe.recorder == null || probe.tempFile == null) {
                lastError = probe.error ?: lastError
                continue
            }

            val recorder = probe.recorder
            val tempFile = probe.tempFile
            val currentlySilenced = AtomicBoolean(false)
            val everSilenced = AtomicBoolean(false)
            val callback = registerAudioCallback(candidate.audioSource, currentlySilenced, everSilenced)

            // Prime peak amplitude meter
            runCatching { recorder.maxAmplitude }

            var peakAmp = 0
            // Brief startup check (~440ms) to catch immediate OS silencing while locking in quickly
            // so mid-call failover can switch seamlessly if audio changes after call connects.
            for (step in 0 until 2) {
                if (shouldAbort()) break
                try {
                    Thread.sleep(220L)
                } catch (_: InterruptedException) {
                    break
                }
                val amp = runCatching { recorder.maxAmplitude }.getOrDefault(0)
                if (amp > peakAmp) peakAmp = amp
                if (currentlySilenced.get() && peakAmp == 0) break
                if (peakAmp > 0) break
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

            val isCurrentlySilenced = currentlySilenced.get() ||
                isSourceActivelySilenced(candidate.audioSource)
            if (isCurrentlySilenced) {
                anySilencedByOs = true
                currentlySilenced.set(true)
                everSilenced.set(true)
            }

            if (peakAmp > 0 || !isCurrentlySilenced || index == candidates.lastIndex) {
                if (peakAmp > 0) {
                    everSilenced.set(false)
                }
                return lockInSession(
                    recordingUuid = recordingUuid,
                    callUuid = callUuid,
                    candidate = candidate,
                    candidateIndex = index,
                    candidates = candidates,
                    triedIndices = triedIndices,
                    fgsMicActiveAtStart = fgsMicActiveAtStart,
                    tempFile = tempFile,
                    recorder = recorder,
                    initialPeak = peakAmp,
                    currentlySilenced = currentlySilenced,
                    everSilenced = everSilenced,
                    callback = callback,
                    stagingDir = stagingDir,
                )
            }

            lastError = "${candidate.label}: silenced by Android audio policy"
            unregisterAudioCallback(callback)
            releaseQuietly(recorder, tempFile)
        }

        val diagnosticReason = if (anySilencedByOs) {
            buildSilenceDiagnosticReason(
                audioSourceLabel = candidates.firstOrNull()?.label ?: "MIC",
                report = report,
                explicitConcurrentSilencing = true,
                fgsMicActiveAtStart = fgsMicActiveAtStart,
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

        // On MIC_FALLBACK (without Accessibility), try MIC before VOICE_RECOGNITION so
        // Google Assistant / Voice Match is less likely to silence the initial stream;
        // live mid-call silence failover still switches across all sources automatically.
        val list = if (report.isAccessibilityHelperEnabled) {
            mutableListOf(
                SourceCandidate(MediaRecorder.AudioSource.VOICE_CALL, "${prefix}_VOICE_CALL", capState),
                SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "${prefix}_VOICE_RECOGNITION", capState),
                SourceCandidate(MediaRecorder.AudioSource.MIC, "${prefix}_MIC", capState),
                SourceCandidate(MediaRecorder.AudioSource.CAMCORDER, "${prefix}_CAMCORDER", capState),
                SourceCandidate(MediaRecorder.AudioSource.VOICE_COMMUNICATION, "${prefix}_VOICE_COMM", capState),
            )
        } else {
            mutableListOf(
                SourceCandidate(MediaRecorder.AudioSource.VOICE_CALL, "${prefix}_VOICE_CALL", capState),
                SourceCandidate(MediaRecorder.AudioSource.MIC, "${prefix}_MIC", capState),
                SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "${prefix}_VOICE_RECOGNITION", capState),
                SourceCandidate(MediaRecorder.AudioSource.CAMCORDER, "${prefix}_CAMCORDER", capState),
                SourceCandidate(MediaRecorder.AudioSource.VOICE_COMMUNICATION, "${prefix}_VOICE_COMM", capState),
            )
        }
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
        fileStem: String,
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
            val tempFile = File(stagingDir, "$fileStem.m4a")
            var recorder: MediaRecorder? = null
            try {
                val bitRate = when {
                    sampleRate >= 44_100 -> 96_000
                    sampleRate >= 16_000 -> 64_000
                    else -> 48_000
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
        candidateIndex: Int,
        candidates: List<SourceCandidate>,
        triedIndices: Set<Int>,
        fgsMicActiveAtStart: Boolean,
        tempFile: File,
        recorder: MediaRecorder,
        initialPeak: Int,
        currentlySilenced: AtomicBoolean,
        everSilenced: AtomicBoolean,
        callback: Any?,
        stagingDir: File,
    ): RecordingStartResult.Started {
        val now = System.currentTimeMillis()
        val session = ActiveRecordingSession(
            recordingUuid = recordingUuid,
            callUuid = callUuid,
            tempPlaintextFile = tempFile,
            audioSourceLabel = candidate.label,
            capabilityStateName = candidate.capabilityState.name,
            startedAtUtc = now,
            sourceStartedAtUtc = now,
            currentCandidateIndex = candidateIndex,
            candidates = candidates,
            triedCandidateIndices = triedIndices.toMutableSet(),
            fgsMicActiveAtStart = fgsMicActiveAtStart,
            peakAmplitude = AtomicInteger(initialPeak),
            silencedBySystem = everSilenced,
            currentlySilenced = currentlySilenced,
            useV2Enhancement = RecordingV2Preferences.enabled(context),
        )
        if (session.useV2Enhancement) RecordingV2Preferences.result(context, "Waiting for call completion")
        val job = monitorScope.launch {
            while (isActive) {
                delay(550L)
                val currentRecorder: MediaRecorder
                val currentSource: Int
                val sourceElapsedMs: Long
                val hasUntriedCandidate: Boolean
                synchronized(stateLock) {
                    if (activeSession?.recordingUuid != recordingUuid || mediaRecorder == null) {
                        return@launch
                    }
                    currentRecorder = mediaRecorder!!
                    currentSource = session.candidates
                        .getOrNull(session.currentCandidateIndex)
                        ?.audioSource
                        ?: MediaRecorder.AudioSource.MIC
                    sourceElapsedMs = System.currentTimeMillis() - session.sourceStartedAtUtc
                    hasUntriedCandidate = session.triedCandidateIndices.size < session.candidates.size
                }

                val amp = runCatching { currentRecorder.maxAmplitude }.getOrDefault(0)
                if (amp > 0) {
                    session.peakAmplitude.updateAndGet { prev -> maxOf(prev, amp) }
                    session.silencedBySystem.set(false)
                    session.currentlySilenced.set(false)
                    continue
                }

                // Only attempt mid-call failover while peakAmplitude is still 0 (pure silence so far)
                if (session.peakAmplitude.get() == 0) {
                    if (isSourceActivelySilenced(currentSource)) {
                        session.currentlySilenced.set(true)
                        session.silencedBySystem.set(true)
                    }
                    val canRetryAfterRingback = !hasUntriedCandidate &&
                        session.wrapAroundCount == 0 &&
                        session.candidates.size > 1 &&
                        sourceElapsedMs >= 10_000L
                    if (canRetryAfterRingback) {
                        synchronized(stateLock) {
                            if (activeSession?.recordingUuid == recordingUuid && session.wrapAroundCount == 0) {
                                session.wrapAroundCount = 1
                                session.triedCandidateIndices.clear()
                                session.triedCandidateIndices.add(session.currentCandidateIndex)
                            }
                        }
                    }
                    val untriedNow = synchronized(stateLock) {
                        session.triedCandidateIndices.size < session.candidates.size
                    }
                    val silenceTimeoutMs = if (currentSource == MediaRecorder.AudioSource.VOICE_CALL) {
                        16_000L
                    } else {
                        8_000L
                    }
                    val shouldFailover = untriedNow && (
                        (session.currentlySilenced.get() && sourceElapsedMs >= 900L) ||
                            sourceElapsedMs >= silenceTimeoutMs
                        )
                    if (shouldFailover) {
                        attemptMidCallFailover(session, stagingDir)
                    }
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

    private fun attemptMidCallFailover(
        session: ActiveRecordingSession,
        stagingDir: File,
    ) {
        val nextIndex: Int
        val nextCandidate: SourceCandidate
        val oldRecorder: MediaRecorder?
        val oldFile: File
        val oldCallback: Any?

        synchronized(stateLock) {
            if (activeSession?.recordingUuid != session.recordingUuid || session.peakAmplitude.get() > 0) {
                return
            }
            val foundIndex = session.candidates.indices.firstOrNull { idx ->
                idx !in session.triedCandidateIndices
            } ?: return
            nextIndex = foundIndex
            nextCandidate = session.candidates[foundIndex]
            session.triedCandidateIndices.add(foundIndex)

            oldRecorder = mediaRecorder
            oldFile = session.tempPlaintextFile
            oldCallback = activeRecordingCallback
            mediaRecorder = null
            activeRecordingCallback = null
        }

        unregisterAudioCallback(oldCallback)
        releaseQuietly(oldRecorder, oldFile)

        val attempt = startCandidateWithRates(
            candidate = nextCandidate,
            fileStem = "${session.recordingUuid}_s$nextIndex",
            stagingDir = stagingDir,
        )
        if (attempt.recorder == null || attempt.tempFile == null) {
            // Leave mediaRecorder null only until we try another candidate on next loop or restore;
            // immediately try any remaining candidate synchronously so recording isn't left empty.
            val fallbackFound = synchronized(stateLock) {
                if (activeSession?.recordingUuid != session.recordingUuid) return
                session.candidates.indices.firstOrNull { it !in session.triedCandidateIndices }
            }
            if (fallbackFound != null) {
                attemptMidCallFailover(session, stagingDir)
            }
            return
        }

        val newCurrentlySilenced = AtomicBoolean(false)
        val newEverSilenced = AtomicBoolean(false)
        val newCallback = registerAudioCallback(
            expectedAudioSource = nextCandidate.audioSource,
            currentlySilenced = newCurrentlySilenced,
            everSilenced = newEverSilenced,
        )
        runCatching { attempt.recorder.maxAmplitude }

        val installed = synchronized(stateLock) {
            if (activeSession?.recordingUuid != session.recordingUuid) {
                false
            } else {
                mediaRecorder = attempt.recorder
                activeRecordingCallback = newCallback
                session.tempPlaintextFile = attempt.tempFile
                session.audioSourceLabel = nextCandidate.label
                session.capabilityStateName = nextCandidate.capabilityState.name
                session.currentCandidateIndex = nextIndex
                session.sourceStartedAtUtc = System.currentTimeMillis()
                session.currentlySilenced = newCurrentlySilenced
                if (newEverSilenced.get()) {
                    session.silencedBySystem.set(true)
                }
                true
            }
        }
        if (!installed) {
            unregisterAudioCallback(newCallback)
            releaseQuietly(attempt.recorder, attempt.tempFile)
        }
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

        if (recorder == null) {
            session.tempPlaintextFile.delete()
            return RecordingStopResult.Failed(
                recordingUuid = session.recordingUuid,
                status = if (interrupted) RecordingStatus.INTERRUPTED else RecordingStatus.FAILED,
                reason = "All recording sources failed mid-call on ${session.audioSourceLabel}.",
                audioSourceLabel = session.audioSourceLabel,
            )
        }

        return try {
            val lastAmp = runCatching { recorder.maxAmplitude }.getOrDefault(0)
            val finalPeak = maxOf(session.peakAmplitude.get(), lastAmp)

            recorder.stop()
            recorder.release()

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

            // Detect Android 10-16 digital silence (all 0x0000 PCM samples / peak amplitude 0)
            if (actualDurationMs >= 2_500L && finalPeak == 0) {
                if (session.useV2Enhancement) RecordingV2Preferences.result(context, "V2 unavailable: no captured audio")
                file.delete()
                val report = inspector.inspect()
                return RecordingStopResult.Failed(
                    recordingUuid = session.recordingUuid,
                    status = RecordingStatus.FAILED,
                    reason = buildSilenceDiagnosticReason(
                        audioSourceLabel = session.audioSourceLabel,
                        report = report,
                        explicitConcurrentSilencing = session.silencedBySystem.get() ||
                            session.currentlySilenced.get(),
                        fgsMicActiveAtStart = session.fgsMicActiveAtStart,
                    ),
                    audioSourceLabel = session.audioSourceLabel,
                )
            }

            val enhanced = if (session.useV2Enhancement) {
                V2AudioEnhancer.enhance(file, actualDurationMs)
            } else null
            val stored = try {
                if (enhanced != null) {
                    try {
                        val value = encryptedAudioStorage.encryptAndStoreFile(
                            recordingUuid = session.recordingUuid,
                            plaintextAudioFile = enhanced,
                            timestampUtcMs = session.startedAtUtc,
                        )
                        file.delete()
                        RecordingV2Preferences.result(context, "V2 applied (both voices not verified)")
                        value
                    } catch (_: Exception) {
                        RecordingV2Preferences.result(context, "V2 storage failed; using V1 original")
                        encryptedAudioStorage.encryptAndStoreFile(
                            recordingUuid = session.recordingUuid,
                            plaintextAudioFile = file,
                            timestampUtcMs = session.startedAtUtc,
                        )
                    }
                } else {
                    if (session.useV2Enhancement) {
                        RecordingV2Preferences.result(context, "V2 skipped or conversion failed; using V1 original")
                    }
                    encryptedAudioStorage.encryptAndStoreFile(
                        recordingUuid = session.recordingUuid,
                        plaintextAudioFile = file,
                        timestampUtcMs = session.startedAtUtc,
                    )
                }
            } finally {
                enhanced?.delete()
            }

            RecordingStopResult.Completed(
                recordingUuid = session.recordingUuid,
                storedAudio = stored,
                durationMs = actualDurationMs,
                mimeType = "audio/mp4",
                audioSourceLabel = session.audioSourceLabel,
                capabilityStateName = session.capabilityStateName,
            )
        } catch (ex: Exception) {
            runCatching { recorder.release() }
            if (session.useV2Enhancement) RecordingV2Preferences.result(context, "Recording finalization failed")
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
        fgsMicActiveAtStart: Boolean,
    ): String {
        val fgsMicActive = fgsMicActiveAtStart || CallMonitorService.hasMicrophoneForegroundType.value
        val micFgsError = CallMonitorService.lastMicFgsError.value
        val helperOn = report.isAccessibilityHelperEnabled
        val overlayOn = report.isOverlayPermissionGranted
        return when {
            !fgsMicActive && !micFgsError.isNullOrBlank() ->
                "Android blocked background microphone service ($micFgsError). Open CCMS Agent -> Settings and enable Display Over Apps, Battery No Restrictions & Call Audio Helper."
            !fgsMicActive ->
                "Background mic service did not elevate in time for $audioSourceLabel. Open CCMS Agent -> Settings and enable Display Over Apps, Battery No Restrictions & Call Audio Helper."
            !helperOn ->
                "Android muted background $audioSourceLabel during the call (peak amplitude 0) because CCMS Call Audio Helper (Accessibility) is OFF. Open CCMS Agent -> Settings -> enable Call Audio Helper."
            !overlayOn ->
                "Android silenced $audioSourceLabel during the call (peak amplitude 0). Open CCMS Agent -> Settings -> allow Display Over Apps & Battery No Restrictions."
            explicitConcurrentSilencing ->
                "Android silenced audio source $audioSourceLabel during the call (peak amplitude 0). Turn off Phone app's built-in Call Recording or Google Voice Match if active."
            else ->
                "Audio source $audioSourceLabel captured zero voice (peak amplitude 0). Turn off built-in Phone Call Recording / Hey Google and verify Call Audio Helper & Battery No Restrictions."
        }
    }

    private fun matchesExpectedSource(
        config: AudioRecordingConfiguration,
        expectedAudioSource: Int,
    ): Boolean {
        if (config.clientAudioSource == expectedAudioSource) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && config.audioSource == expectedAudioSource) {
            return true
        }
        if (expectedAudioSource == MediaRecorder.AudioSource.DEFAULT &&
            config.clientAudioSource == MediaRecorder.AudioSource.MIC
        ) {
            return true
        }
        return false
    }

    private fun isSourceActivelySilenced(expectedAudioSource: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val configs = runCatching { am.activeRecordingConfigurations }.getOrNull() ?: return false
        val matching = configs.filter { matchesExpectedSource(it, expectedAudioSource) }
        return matching.isNotEmpty() && matching.any { it.isClientSilenced }
    }

    private fun registerAudioCallback(
        expectedAudioSource: Int,
        currentlySilenced: AtomicBoolean,
        everSilenced: AtomicBoolean,
    ): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val matching = configs.filter { matchesExpectedSource(it, expectedAudioSource) }
                if (matching.isEmpty()) return
                val silencedNow = matching.any { it.isClientSilenced }
                currentlySilenced.set(silencedNow)
                if (silencedNow) {
                    everSilenced.set(true)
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
