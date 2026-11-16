package com.example.telephony

import com.example.data.local.entity.CallDirection
import com.example.data.local.entity.CallState
import java.util.UUID

data class ActiveCallContext(
    val callUuid: String,
    val direction: CallDirection,
    val phoneNumber: String?,
    val simSlotIndex: Int?,
    val callStartUtc: Long,
    val callAnswerUtc: Long? = null,
    val currentState: CallState,
    val screeningRejected: Boolean = false,
)

data class CompletedCallOutcome(
    val callUuid: String,
    val direction: CallDirection,
    val phoneNumber: String?,
    val simSlotIndex: Int?,
    val finalState: CallState,
    val callStartUtc: Long,
    val callAnswerUtc: Long?,
    val callEndUtc: Long,
    val ringDurationMs: Long,
    val connectedDurationMs: Long,
    val callerNumber: String? = null,
    val receiverNumber: String? = null,
    val callerName: String? = null,
    val receiverName: String? = null,
)

sealed interface CallTransitionEvent {
    data class CallStarted(val context: ActiveCallContext, val shouldAttemptRecording: Boolean) : CallTransitionEvent
    data class CallAnswered(val context: ActiveCallContext, val shouldAttemptRecording: Boolean) : CallTransitionEvent
    data class CallFinished(val outcome: CompletedCallOutcome) : CallTransitionEvent
    data object NoOp : CallTransitionEvent
}

class CallStateMachine(
    private val clockUtcMs: () -> Long = { System.currentTimeMillis() },
) {
    private var activeCall: ActiveCallContext? = null
    private var pendingScreenedNumber: String? = null
    private var pendingScreenedDirection: CallDirection? = null
    private var pendingScreenedAtUtc: Long = 0L

    fun currentActiveCall(): ActiveCallContext? = activeCall

    @Synchronized
    fun onCallScreened(
        phoneNumber: String?,
        direction: CallDirection,
        wasRejectedBySystem: Boolean = false,
    ) {
        pendingScreenedNumber = phoneNumber
        pendingScreenedDirection = direction
        pendingScreenedAtUtc = clockUtcMs()
        if (wasRejectedBySystem) {
            activeCall = activeCall?.copy(screeningRejected = true)
        }
    }

    @Synchronized
    fun onTelephonyRinging(incomingNumber: String?, simSlotIndex: Int? = null): CallTransitionEvent {
        val now = clockUtcMs()
        val existing = activeCall
        if (existing != null && existing.currentState == CallState.RINGING) {
            val resolvedNumber = incomingNumber ?: existing.phoneNumber ?: resolveRecentScreenedNumber(now, CallDirection.INCOMING)
            activeCall = existing.copy(phoneNumber = resolvedNumber)
            return CallTransitionEvent.NoOp
        }

        val resolvedNumber = incomingNumber ?: resolveRecentScreenedNumber(now, CallDirection.INCOMING)
        val newCall = ActiveCallContext(
            callUuid = UUID.randomUUID().toString(),
            direction = CallDirection.INCOMING,
            phoneNumber = resolvedNumber,
            simSlotIndex = simSlotIndex,
            callStartUtc = now,
            callAnswerUtc = null,
            currentState = CallState.RINGING,
        )
        activeCall = newCall
        return CallTransitionEvent.CallStarted(newCall, shouldAttemptRecording = false)
    }

    @Synchronized
    fun onTelephonyOffHook(numberHint: String? = null, simSlotIndex: Int? = null): CallTransitionEvent {
        val now = clockUtcMs()
        val existing = activeCall
        return if (existing != null && existing.currentState == CallState.RINGING) {
            val answered = existing.copy(
                phoneNumber = existing.phoneNumber ?: numberHint,
                callAnswerUtc = now,
                currentState = CallState.ANSWERED,
            )
            activeCall = answered
            CallTransitionEvent.CallAnswered(answered, shouldAttemptRecording = true)
        } else if (existing == null) {
            val resolvedNumber = numberHint ?: resolveRecentScreenedNumber(now, CallDirection.OUTGOING)
            val outgoing = ActiveCallContext(
                callUuid = UUID.randomUUID().toString(),
                direction = CallDirection.OUTGOING,
                phoneNumber = resolvedNumber,
                simSlotIndex = simSlotIndex,
                callStartUtc = now,
                callAnswerUtc = now,
                currentState = CallState.ANSWERED,
            )
            activeCall = outgoing
            CallTransitionEvent.CallStarted(outgoing, shouldAttemptRecording = true)
        } else {
            CallTransitionEvent.NoOp
        }
    }

    @Synchronized
    fun onTelephonyIdle(rejectedHint: Boolean = false): CallTransitionEvent {
        val existing = activeCall ?: return CallTransitionEvent.NoOp
        activeCall = null
        val now = clockUtcMs()

        val finalState: CallState
        val ringDurationMs: Long
        val connectedDurationMs: Long

        if (existing.callAnswerUtc != null) {
            finalState = CallState.COMPLETED
            ringDurationMs = (existing.callAnswerUtc - existing.callStartUtc).coerceAtLeast(0L)
            connectedDurationMs = (now - existing.callAnswerUtc).coerceAtLeast(0L)
        } else {
            finalState = if (rejectedHint || existing.screeningRejected) {
                CallState.REJECTED
            } else {
                CallState.MISSED
            }
            ringDurationMs = (now - existing.callStartUtc).coerceAtLeast(0L)
            connectedDurationMs = 0L
        }

        return CallTransitionEvent.CallFinished(
            CompletedCallOutcome(
                callUuid = existing.callUuid,
                direction = existing.direction,
                phoneNumber = existing.phoneNumber,
                simSlotIndex = existing.simSlotIndex,
                finalState = finalState,
                callStartUtc = existing.callStartUtc,
                callAnswerUtc = existing.callAnswerUtc,
                callEndUtc = now,
                ringDurationMs = ringDurationMs,
                connectedDurationMs = connectedDurationMs,
            ),
        )
    }

    private fun resolveRecentScreenedNumber(nowUtc: Long, expectedDirection: CallDirection): String? {
        val ageMs = nowUtc - pendingScreenedAtUtc
        if (ageMs in 0..10_000 && pendingScreenedDirection == expectedDirection) {
            val num = pendingScreenedNumber
            pendingScreenedNumber = null
            pendingScreenedDirection = null
            return num
        }
        return null
    }
}
