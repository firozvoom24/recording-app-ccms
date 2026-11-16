package com.example

import com.example.data.local.entity.CallDirection
import com.example.data.local.entity.CallState
import com.example.telephony.CallStateMachine
import com.example.telephony.CallTransitionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStateMachineTest {

    @Test
    fun `incoming answered call separates ring duration and connected duration`() {
        var now = 1_000_000L
        val sm = CallStateMachine(clockUtcMs = { now })

        sm.onCallScreened("+919876543210", CallDirection.INCOMING)
        val ringEvent = sm.onTelephonyRinging(null)
        assertTrue(ringEvent is CallTransitionEvent.CallStarted)

        now += 4_500L
        val ansEvent = sm.onTelephonyOffHook()
        assertTrue(ansEvent is CallTransitionEvent.CallAnswered)
        assertTrue((ansEvent as CallTransitionEvent.CallAnswered).shouldAttemptRecording)

        now += 32_000L
        val endEvent = sm.onTelephonyIdle()
        assertTrue(endEvent is CallTransitionEvent.CallFinished)
        val outcome = (endEvent as CallTransitionEvent.CallFinished).outcome

        assertEquals(CallDirection.INCOMING, outcome.direction)
        assertEquals(CallState.COMPLETED, outcome.finalState)
        assertEquals("+919876543210", outcome.phoneNumber)
        assertEquals(4_500L, outcome.ringDurationMs)
        assertEquals(32_000L, outcome.connectedDurationMs)
    }

    @Test
    fun `missed incoming call has zero connected duration`() {
        var now = 2_000_000L
        val sm = CallStateMachine(clockUtcMs = { now })

        sm.onTelephonyRinging("+911122334455")
        now += 12_000L
        val endEvent = sm.onTelephonyIdle() as CallTransitionEvent.CallFinished

        assertEquals(CallState.MISSED, endEvent.outcome.finalState)
        assertEquals(12_000L, endEvent.outcome.ringDurationMs)
        assertEquals(0L, endEvent.outcome.connectedDurationMs)
        assertNull(endEvent.outcome.callAnswerUtc)
    }

    @Test
    fun `rejected incoming call marks state REJECTED`() {
        var now = 3_000_000L
        val sm = CallStateMachine(clockUtcMs = { now })

        sm.onTelephonyRinging("+910000000001")
        now += 2_000L
        val endEvent = sm.onTelephonyIdle(rejectedHint = true) as CallTransitionEvent.CallFinished

        assertEquals(CallState.REJECTED, endEvent.outcome.finalState)
        assertEquals(0L, endEvent.outcome.connectedDurationMs)
    }

    @Test
    fun `outgoing call starts on offhook and completes on idle`() {
        var now = 4_000_000L
        val sm = CallStateMachine(clockUtcMs = { now })

        sm.onCallScreened("+919988776655", CallDirection.OUTGOING)
        val startEvent = sm.onTelephonyOffHook() as CallTransitionEvent.CallStarted
        assertEquals(CallDirection.OUTGOING, startEvent.context.direction)
        assertTrue(startEvent.shouldAttemptRecording)

        now += 18_000L
        val endEvent = sm.onTelephonyIdle() as CallTransitionEvent.CallFinished
        assertEquals(CallState.COMPLETED, endEvent.outcome.finalState)
        assertEquals(18_000L, endEvent.outcome.connectedDurationMs)
        assertEquals(0L, endEvent.outcome.ringDurationMs)
    }
}
