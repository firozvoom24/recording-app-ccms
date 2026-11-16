package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CcmsDatabase
import com.example.data.local.entity.CallDirection
import com.example.data.local.entity.CallEntity
import com.example.data.local.entity.CallState
import com.example.data.local.entity.DeviceEntity
import com.example.data.local.entity.RecordingEntity
import com.example.data.local.entity.RecordingStatus
import com.example.data.local.entity.SyncEntityType
import com.example.data.local.entity.SyncQueueEntity
import com.example.data.local.entity.SyncStatus
import com.example.recording.DeviceCompatibilityInspector
import com.example.recording.RecordingCapabilityState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CcmsDatabaseTest {

    private lateinit var db: CcmsDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, CcmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `transactional persistence inserts call, recording, and deduplicated sync queue items`() = runTest {
        val device = DeviceEntity(
            deviceUuid = "dev-uuid-1",
            deviceCode = "DEV-001",
            manufacturer = "Google",
            model = "Pixel",
            androidVersion = "16",
            apiLevel = 36,
            appVersion = "1.0",
            assignedEmployeeId = null,
            assignedEmployeeName = null,
            enrollmentDateUtc = null,
            lastHeartbeatUtc = null,
            lastSyncUtc = null,
            deviceStatus = "UNENROLLED",
            isEnrolled = false,
            consentAccepted = true,
            consentTimestampUtc = 1000L,
            consentPolicyVersion = "DPDP-CCMS-2026.1",
        )
        db.deviceDao().upsertDevice(device)

        val call = CallEntity(
            callUuid = "call-uuid-1",
            deviceUuid = "dev-uuid-1",
            phoneNumber = "+919876543210",
            callerNumber = "+919876543210",
            receiverNumber = "+919900112233",
            callerName = "Jordan Client",
            receiverName = "Alex Employee",
            direction = CallDirection.INCOMING.name,
            callState = CallState.COMPLETED.name,
            callStartUtc = 10_000L,
            callAnswerUtc = 12_000L,
            callEndUtc = 42_000L,
            ringDurationMs = 2_000L,
            connectedDurationMs = 30_000L,
            simSlotIndex = 0,
            recordingStatus = RecordingStatus.NOT_AVAILABLE.name,
            recordingUuid = "rec-uuid-1",
            metadataSynced = false,
            createdAtUtc = 10_000L,
            updatedAtUtc = 42_000L,
        )

        val recording = RecordingEntity(
            recordingUuid = "rec-uuid-1",
            callUuid = "call-uuid-1",
            encryptedFilePath = null,
            storageYearMonth = "2026/11",
            mimeType = "audio/mp4",
            audioSourceUsed = "NONE_BLOCKED",
            capabilityState = RecordingCapabilityState.OEM_INTEGRATION_REQUIRED.name,
            durationMs = 0L,
            fileSizeBytes = 0L,
            sha256Checksum = null,
            encryptionAlgorithm = "NONE",
            keyAlias = "none",
            status = RecordingStatus.NOT_AVAILABLE.name,
            failureReason = "BLOCKED: CAPTURE_AUDIO_OUTPUT requires OEM integration",
            serverUploadConfirmed = false,
            serverChecksumConfirmed = false,
            legalHold = false,
            createdAtUtc = 42_000L,
            uploadedAtUtc = null,
            deletedLocallyAtUtc = null,
        )

        val queueItem = SyncQueueEntity(
            entityType = SyncEntityType.CALL_METADATA.name,
            entityUuid = "call-uuid-1",
            status = SyncStatus.PENDING.name,
            retryCount = 0,
            nextRetryUtc = 42_000L,
            lastError = null,
            createdAtUtc = 42_000L,
            updatedAtUtc = 42_000L,
        )

        db.transactionalCallDao().persistCallAndRecordingAtomically(
            callDao = db.callDao(),
            recordingDao = db.recordingDao(),
            syncQueueDao = db.syncQueueDao(),
            call = call,
            recording = recording,
            queueItems = listOf(queueItem, queueItem), // duplicate must be ignored cleanly
        )

        val storedCalls = db.callDao().observeCallsWithRecordings().first()
        assertEquals(1, storedCalls.size)
        assertEquals("+919876543210", storedCalls.first().call.callerNumber)
        assertEquals("+919900112233", storedCalls.first().call.receiverNumber)
        assertEquals("Jordan Client", storedCalls.first().call.callerName)
        assertEquals("Alex Employee", storedCalls.first().call.receiverName)
        assertNotNull(storedCalls.first().recording)
        assertEquals(RecordingStatus.NOT_AVAILABLE.name, storedCalls.first().recording?.status)
        assertEquals(1, db.syncQueueDao().getPendingCount())
    }

    @Test
    fun `compatibility inspector never reports SUPPORTED without CAPTURE_AUDIO_OUTPUT`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inspector = DeviceCompatibilityInspector(context)
        val report = inspector.inspect()

        assertTrue(report.capabilityState != RecordingCapabilityState.SUPPORTED)
        assertTrue(report.permissions.isNotEmpty())
        assertTrue(report.toMarkdownReport().contains("CCMS Device Compatibility"))
    }
}
