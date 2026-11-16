package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.RecordingEntity
import com.example.data.local.entity.RecordingStatus
import com.example.security.EncryptedAudioStorage
import com.example.security.SoftwareAesGcmCryptoProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EncryptedAudioStorageTest {

    @Test
    fun `encrypts audio file to private yyyy-mm folder, verifies sha256, and detects tampering`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val crypto = SoftwareAesGcmCryptoProvider()
        val storage = EncryptedAudioStorage(context, crypto)

        val tempPlain = File(context.cacheDir, "sample_plain_${UUID.randomUUID()}.m4a")
        tempPlain.writeBytes("REAL_AUDIO_FRAME_BYTES_1234567890".encodeToByteArray())

        val recUuid = UUID.randomUUID().toString()
        val fixedUtc = 1_794_555_000_000L // Nov 2026 UTC
        val stored = storage.encryptAndStoreFile(recUuid, tempPlain, fixedUtc)

        assertFalse("Plaintext temp file must be deleted after encryption", tempPlain.exists())
        assertTrue(stored.encryptedFile.exists())
        assertTrue(stored.encryptedFile.absolutePath.contains("recordings/2026/11/$recUuid.enc"))
        assertEquals(64, stored.sha256Checksum.length)

        val entity = RecordingEntity(
            recordingUuid = recUuid,
            callUuid = UUID.randomUUID().toString(),
            encryptedFilePath = stored.encryptedFile.absolutePath,
            storageYearMonth = stored.yearMonthFolder,
            mimeType = "audio/mp4",
            audioSourceUsed = "VOICE_CALL",
            capabilityState = "SUPPORTED",
            durationMs = 5000L,
            fileSizeBytes = stored.encryptedByteSize,
            sha256Checksum = stored.sha256Checksum,
            encryptionAlgorithm = stored.encryptionAlgorithm,
            keyAlias = stored.keyAlias,
            status = RecordingStatus.UPLOAD_PENDING.name,
            failureReason = null,
            serverUploadConfirmed = false,
            serverChecksumConfirmed = false,
            legalHold = false,
            createdAtUtc = fixedUtc,
            uploadedAtUtc = null,
            deletedLocallyAtUtc = null,
        )

        assertTrue(storage.verifyIntegrity(entity))

        val staged = storage.stageDecryptedUploadFile(entity)
        assertTrue(staged != null)
        assertEquals("REAL_AUDIO_FRAME_BYTES_1234567890", staged!!.uploadFile.readBytes().decodeToString())
        assertEquals(EncryptedAudioStorage.sha256Hex(staged.uploadFile), staged.sha256Checksum)
        staged.uploadFile.delete()

        // Tamper with ciphertext
        val bytes = stored.encryptedFile.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        stored.encryptedFile.writeBytes(bytes)
        assertFalse("Tampered encrypted file must fail integrity check", storage.verifyIntegrity(entity))

        stored.encryptedFile.delete()
    }

    @Test
    fun `purge rule requires upload, checksum, retention elapsed, and no legal hold`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = EncryptedAudioStorage(context, SoftwareAesGcmCryptoProvider())
        val uploadedAt = 1_000_000_000L
        val after8Days = uploadedAt + 8L * 86_400_000L

        val base = RecordingEntity(
            recordingUuid = "rec-1",
            callUuid = "call-1",
            encryptedFilePath = "/tmp/none.enc",
            storageYearMonth = "2026/11",
            mimeType = "audio/mp4",
            audioSourceUsed = "VOICE_CALL",
            capabilityState = "SUPPORTED",
            durationMs = 1000L,
            fileSizeBytes = 512L,
            sha256Checksum = "abc",
            encryptionAlgorithm = "AES-256-GCM",
            keyAlias = "k",
            status = RecordingStatus.VERIFIED.name,
            failureReason = null,
            serverUploadConfirmed = true,
            serverChecksumConfirmed = true,
            legalHold = false,
            createdAtUtc = uploadedAt - 1000L,
            uploadedAtUtc = uploadedAt,
            deletedLocallyAtUtc = null,
        )

        assertTrue(storage.canPurgeLocally(base, retentionDays = 7, nowUtcMs = after8Days))
        assertFalse(storage.canPurgeLocally(base.copy(legalHold = true), retentionDays = 7, nowUtcMs = after8Days))
        assertFalse(storage.canPurgeLocally(base.copy(serverChecksumConfirmed = false), retentionDays = 7, nowUtcMs = after8Days))
        assertFalse(storage.canPurgeLocally(base.copy(serverUploadConfirmed = false), retentionDays = 7, nowUtcMs = after8Days))
        assertFalse(storage.canPurgeLocally(base, retentionDays = 10, nowUtcMs = after8Days))
    }
}
