package com.example.telephony

import android.content.Context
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

class CallEventCoordinator(
    private val context: Context,
    private val repository: CcmsRepository,
    private val stateMachine: CallStateMachine,
    private val recordingEngine: CallRecordingEngine,
    private val syncScheduler: SyncScheduler,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastBlockedStart: RecordingStartResult.Blocked? = null

    fun onCallScreened(phoneNumber: String?, direction: CallDirection, rejectedBySystem: Boolean = false) {
        stateMachine.onCallScreened(phoneNumber, direction, rejectedBySystem)
    }

    fun onTelephonyRinging(incomingNumber: String?, simSlotIndex: Int? = null) {
        val event = stateMachine.onTelephonyRinging(incomingNumber, simSlotIndex)
        if (event is CallTransitionEvent.CallStarted) {
            scope.launch {
                repository.persistActiveCallStart(event.context)
            }
        }
    }

    fun onTelephonyOffHook(numberHint: String? = null, simSlotIndex: Int? = null) {
        val event = stateMachine.onTelephonyOffHook(numberHint, simSlotIndex)
        when (event) {
            is CallTransitionEvent.CallStarted -> {
                scope.launch {
                    repository.persistActiveCallStart(event.context)
                    maybeStartRecording(event.context)
                }
            }
            is CallTransitionEvent.CallAnswered -> {
                scope.launch {
                    repository.persistActiveCallStart(event.context)
                    maybeStartRecording(event.context)
                }
            }
            else -> Unit
        }
    }

    fun onTelephonyIdle(rejectedHint: Boolean = false) {
        val event = stateMachine.onTelephonyIdle(rejectedHint)
        if (event is CallTransitionEvent.CallFinished) {
            scope.launch {
                val stopResult = if (recordingEngine.isRecording()) {
                    recordingEngine.stopAndEncryptRecording(interrupted = false)
                } else {
                    null
                }
                val blocked = lastBlockedStart
                lastBlockedStart = null

                val baseOutcome = event.outcome
                var remoteNumber = CallNumberResolver.sanitizePhoneNumber(baseOutcome.phoneNumber)
                if (remoteNumber == null) {
                    // Android Telecom often flushes the CallLog row ~500-1200ms after IDLE
                    delay(1200L)
                }
                val callLogEntry = CallNumberResolver.resolveCallLogEntry(
                    context = context,
                    callStartUtc = baseOutcome.callStartUtc,
                    callEndUtc = baseOutcome.callEndUtc,
                )
                if (remoteNumber == null) {
                    remoteNumber = callLogEntry?.phoneNumber
                }
                val resolvedDirection = if (remoteNumber == baseOutcome.phoneNumber) {
                    baseOutcome.direction
                } else {
                    callLogEntry?.direction ?: baseOutcome.direction
                }
                val ownSimNumber = CallNumberResolver.resolveOwnSimNumber(context, baseOutcome.simSlotIndex)
                val callerNumber = if (resolvedDirection == CallDirection.OUTGOING) ownSimNumber else remoteNumber
                val receiverNumber = if (resolvedDirection == CallDirection.OUTGOING) remoteNumber else ownSimNumber

                val enrichedOutcome = baseOutcome.copy(
                    direction = resolvedDirection,
                    phoneNumber = remoteNumber,
                    callerNumber = callerNumber,
                    receiverNumber = receiverNumber,
                )

                repository.finalizeCallAndRecording(
                    outcome = enrichedOutcome,
                    recordingStartBlocked = blocked,
                    recordingStopResult = stopResult,
                )
                val config = repository.configFlow.firstOrNull()
                syncScheduler.triggerImmediateSync(
                    wifiOnly = config?.wifiOnlyUpload ?: false,
                    requireCharging = config?.requireChargingForUpload ?: false,
                )
            }
        }
    }

    private suspend fun maybeStartRecording(context: ActiveCallContext) {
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

        if (config != null && !config.deviceActive) {
            lastBlockedStart = RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.UNSUPPORTED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = "Device is marked inactive by enterprise remote policy.",
            )
            return
        }

        val policy = config?.recordingEligibilityPolicy ?: RecordingEligibilityPolicy.ALL_ELIGIBLE.name
        val eligible = when (policy) {
            RecordingEligibilityPolicy.DISABLED.name -> false
            RecordingEligibilityPolicy.INCOMING_ONLY.name -> context.direction == CallDirection.INCOMING
            RecordingEligibilityPolicy.OUTGOING_ONLY.name -> context.direction == CallDirection.OUTGOING
            else -> true
        }

        if (!eligible) {
            lastBlockedStart = RecordingStartResult.Blocked(
                capabilityState = RecordingCapabilityState.UNSUPPORTED,
                recordingStatus = RecordingStatus.NOT_AVAILABLE,
                reason = "Call direction ${context.direction} excluded by remote recording eligibility policy ($policy).",
            )
            return
        }

        when (val start = recordingEngine.startRecordingForCall(context.callUuid)) {
            is RecordingStartResult.Started -> {
                lastBlockedStart = null
            }
            is RecordingStartResult.Blocked -> {
                lastBlockedStart = start
            }
        }
    }
}
