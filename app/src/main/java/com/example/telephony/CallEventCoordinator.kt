package com.example.telephony

import android.content.Context
import android.media.AudioManager
import com.example.data.local.entity.CallDirection
import com.example.data.local.entity.RecordingEligibilityPolicy
import com.example.data.local.entity.RecordingStatus
import com.example.data.repository.CcmsRepository
import com.example.recording.CallRecordingEngine
import com.example.recording.RecordingCapabilityState
import com.example.recording.RecordingStartResult
import com.example.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

class CallEventCoordinator(
    private val context: Context,
    private val repository: CcmsRepository,
    private val stateMachine: CallStateMachine,
    private val recordingEngine: CallRecordingEngine,
    private val syncScheduler: SyncScheduler,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val transitionMutex = Mutex()
    private val abortRecordingProbe = AtomicBoolean(false)
    private var lastBlockedStart: RecordingStartResult.Blocked? = null

    fun onCallScreened(phoneNumber: String?, direction: CallDirection, rejectedBySystem: Boolean = false) {
        stateMachine.onCallScreened(phoneNumber, direction, rejectedBySystem)
    }

    fun onTelephonyRinging(incomingNumber: String?, simSlotIndex: Int? = null): Job {
        return scope.launch {
            onTelephonyRingingSuspend(incomingNumber, simSlotIndex)
        }
    }

    suspend fun onTelephonyRingingSuspend(incomingNumber: String?, simSlotIndex: Int? = null) {
        transitionMutex.withLock {
            abortRecordingProbe.set(false)
            val event = stateMachine.onTelephonyRinging(incomingNumber, simSlotIndex)
            if (event is CallTransitionEvent.CallStarted) {
                if (recordingEngine.isRecording()) {
                    recordingEngine.discardStaleActiveSession()
                }
                lastBlockedStart = null
                repository.persistActiveCallStart(event.context)
            }
        }
    }

    fun onTelephonyOffHook(numberHint: String? = null, simSlotIndex: Int? = null): Job {
        return scope.launch {
            onTelephonyOffHookSuspend(numberHint, simSlotIndex)
        }
    }

    suspend fun onTelephonyOffHookSuspend(numberHint: String? = null, simSlotIndex: Int? = null) {
        transitionMutex.withLock {
            abortRecordingProbe.set(false)
            when (val event = stateMachine.onTelephonyOffHook(numberHint, simSlotIndex)) {
                is CallTransitionEvent.CallStarted -> {
                    if (recordingEngine.isRecording()) {
                        recordingEngine.discardStaleActiveSession()
                    }
                    lastBlockedStart = null
                    repository.persistActiveCallStart(event.context)
                    maybeStartRecording(event.context)
                }
                is CallTransitionEvent.CallAnswered -> {
                    repository.persistActiveCallStart(event.context)
                    maybeStartRecording(event.context)
                }
                else -> Unit
            }
        }
    }

    fun onTelephonyIdle(rejectedHint: Boolean = false): Job {
        abortRecordingProbe.set(true)
        return scope.launch {
            onTelephonyIdleSuspend(rejectedHint)
        }
    }

    suspend fun onTelephonyIdleSuspend(rejectedHint: Boolean = false) {
        abortRecordingProbe.set(true)
        transitionMutex.withLock {
            val event = stateMachine.onTelephonyIdle(rejectedHint)
            if (event !is CallTransitionEvent.CallFinished) {
                if (recordingEngine.isRecording()) {
                    recordingEngine.discardStaleActiveSession()
                }
                return
            }

            val stopResult = if (recordingEngine.isRecording()) {
                recordingEngine.stopAndEncryptRecording(interrupted = false)
            } else {
                null
            }
            if (CallMonitorService.isRunning.value) {
                runCatching { PhoneStateReceiver.startMonitoringServiceIfPermitted(context, callActive = false) }
            }
            val blocked = lastBlockedStart
            lastBlockedStart = null

            val baseOutcome = event.outcome
            var remoteNumber = CallNumberResolver.sanitizePhoneNumber(baseOutcome.phoneNumber)
            var callLogEntry = CallNumberResolver.resolveCallLogEntry(
                context = context,
                callStartUtc = baseOutcome.callStartUtc,
                callEndUtc = baseOutcome.callEndUtc,
            )
            if (callLogEntry == null ||
                callLogEntry.startDeltaMs > 8_000L ||
                (remoteNumber == null && callLogEntry.phoneNumber == null) ||
                (remoteNumber != null && !samePhoneTail(remoteNumber, callLogEntry.phoneNumber))
            ) {
                // Android Telecom usually flushes the CallLog row within ~500-700ms after IDLE
                delay(700L)
                callLogEntry = CallNumberResolver.resolveCallLogEntry(
                    context = context,
                    callStartUtc = baseOutcome.callStartUtc,
                    callEndUtc = baseOutcome.callEndUtc,
                )
                if ((callLogEntry == null || callLogEntry.startDeltaMs > 8_000L) && remoteNumber == null) {
                    delay(700L)
                    callLogEntry = CallNumberResolver.resolveCallLogEntry(
                        context = context,
                        callStartUtc = baseOutcome.callStartUtc,
                        callEndUtc = baseOutcome.callEndUtc,
                    )
                }
            }
            if (remoteNumber == null) {
                remoteNumber = callLogEntry?.phoneNumber
            }
            val resolvedDirection = if (remoteNumber == baseOutcome.phoneNumber) {
                baseOutcome.direction
            } else {
                callLogEntry?.direction ?: baseOutcome.direction
            }
            val ownSimNumber = CallNumberResolver.resolveOwnSimNumber(context, baseOutcome.simSlotIndex)
            val device = repository.deviceFlow.firstOrNull()
            val ownName = device?.assignedEmployeeName?.takeIf { it.isNotBlank() }
            val remoteName = callLogEntry?.contactName

            val callerNumber = if (resolvedDirection == CallDirection.OUTGOING) ownSimNumber else remoteNumber
            val receiverNumber = if (resolvedDirection == CallDirection.OUTGOING) remoteNumber else ownSimNumber
            val callerName = if (resolvedDirection == CallDirection.OUTGOING) ownName else remoteName
            val receiverName = if (resolvedDirection == CallDirection.OUTGOING) remoteName else ownName

            val enrichedOutcome = baseOutcome.copy(
                direction = resolvedDirection,
                phoneNumber = remoteNumber,
                callerNumber = callerNumber,
                receiverNumber = receiverNumber,
                callerName = callerName,
                receiverName = receiverName,
            )

            repository.finalizeCallAndRecording(
                outcome = enrichedOutcome,
                recordingStartBlocked = blocked,
                recordingStopResult = stopResult,
            )
            val config = repository.configFlow.firstOrNull()
            val wifiOnly = config?.wifiOnlyUpload ?: false
            val requireCharging = config?.requireChargingForUpload ?: false
            if (!wifiOnly && !requireCharging) {
                scope.launch {
                    val firstTry = repository.processSyncQueue(ignoreBackoff = true)
                    if (firstTry.isFailure || repository.hasPendingSyncItems()) {
                        // Brief grace retry for VoLTE-to-data radio handoff right after call ends
                        delay(4_000L)
                        repository.processSyncQueue(ignoreBackoff = true)
                    }
                    if (repository.hasPendingSyncItems()) {
                        syncScheduler.scheduleRetryAfterDelay(
                            delaySeconds = 30L,
                            wifiOnly = false,
                            requireCharging = false,
                        )
                    }
                }
            } else {
                syncScheduler.triggerImmediateSync(
                    wifiOnly = wifiOnly,
                    requireCharging = requireCharging,
                )
            }
        }
    }

    private suspend fun maybeStartRecording(activeCall: ActiveCallContext) {
        val device = repository.deviceFlow.firstOrNull()
        val config = repository.configFlow.firstOrNull()

        if (device == null || !device.consentAccepted) {
            lastBlockedStart = RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.PERMISSION_REQUIRED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = "Employee consent has not been accepted on this device.",
            )
            return
        }

        if (!device.isEnrolled ||
            device.assignedEmployeeId.isNullOrBlank() ||
            !device.deviceStatus.equals("ACTIVE", ignoreCase = true) ||
            (config != null && !config.deviceActive)
        ) {
            lastBlockedStart = RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.UNSUPPORTED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = if (device.assignedEmployeeId.isNullOrBlank()) {
                    "Device is unassigned; only assigned and active users can record calls."
                } else {
                    "Device or assigned user account is inactive by enterprise policy."
                },
            )
            return
        }

        val policy = config?.recordingEligibilityPolicy ?: RecordingEligibilityPolicy.ALL_ELIGIBLE.name
        val eligible = when (policy) {
            RecordingEligibilityPolicy.DISABLED.name -> false
            RecordingEligibilityPolicy.INCOMING_ONLY.name -> activeCall.direction == CallDirection.INCOMING
            RecordingEligibilityPolicy.OUTGOING_ONLY.name -> activeCall.direction == CallDirection.OUTGOING
            else -> true
        }

        if (!eligible) {
            lastBlockedStart = RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.UNSUPPORTED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = "Call direction ${activeCall.direction} excluded by remote recording eligibility policy ($policy).",
            )
            return
        }

        // Promote foreground service to callActive=true (MICROPHONE type) BEFORE opening MediaRecorder
        if (!CallMonitorService.hasMicrophoneForegroundType.value) {
            runCatching { PhoneStateReceiver.startMonitoringServiceIfPermitted(context, callActive = true) }
        }

        // Wait for both Microphone FGS elevation and telephony audio HAL routing (MODE_IN_CALL)
        // so Android 11-16 does not treat MediaRecorder as background mic access.
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        for (step in 0 until 12) {
            if (abortRecordingProbe.get()) return
            val micFgsReady = CallMonitorService.hasMicrophoneForegroundType.value
            val inCallMode = audioManager?.mode == AudioManager.MODE_IN_CALL
            if (step >= 3 && micFgsReady && inCallMode) {
                break
            }
            if (step >= 8 && micFgsReady) {
                break
            }
            delay(70L)
        }
        if (abortRecordingProbe.get()) return

        when (
            val start = recordingEngine.startRecordingForCall(
                callUuid = activeCall.callUuid,
                shouldAbort = { abortRecordingProbe.get() },
            )
        ) {
            is RecordingStartResult.Started -> {
                lastBlockedStart = null
            }
            is RecordingStartResult.Blocked -> {
                lastBlockedStart = start
                runCatching { PhoneStateReceiver.startMonitoringServiceIfPermitted(context, callActive = false) }
            }
        }
    }

    private fun samePhoneTail(a: String?, b: String?): Boolean {
        val da = a?.filter { it.isDigit() } ?: return false
        val db = b?.filter { it.isDigit() } ?: return false
        if (da.isEmpty() || db.isEmpty()) return false
        val len = minOf(7, da.length, db.length)
        return da.takeLast(len) == db.takeLast(len)
    }
}
