package com.example.security

import android.content.Context
import com.example.data.local.entity.RecordingEntity
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class StoredEncryptedAudio(
    val encryptedFile: File,
    val yearMonthFolder: String,
    val encryptedByteSize: Long,
    val sha256Checksum: String,
    val encryptionAlgorithm: String,
    val keyAlias: String,
)

data class PreparedUploadAudio(
    val uploadFile: File,
    val byteSize: Long,
    val sha256Checksum: String,
)

class EncryptedAudioStorage(
    private val context: Context,
    private val cryptoProvider: CryptoProvider,
) {
    private val recordingsRoot: File
        get() = File(context.filesDir, "recordings").apply { mkdirs() }

    fun encryptAndStoreFile(
        recordingUuid: String,
        plaintextAudioFile: File,
        timestampUtcMs: Long = System.currentTimeMillis(),
    ): StoredEncryptedAudio {
        require(plaintextAudioFile.exists() && plaintextAudioFile.length() > 0L) {
            "Plaintext audio file is missing or empty"
        }

        val yearMonth = formatYearMonth(timestampUtcMs)
        val targetDir = File(recordingsRoot, yearMonth).apply { mkdirs() }
        val targetFile = File(targetDir, "$recordingUuid.enc")

        val plaintextBytes = plaintextAudioFile.readBytes()
        val payload = cryptoProvider.encrypt(plaintextBytes)
        val framed = payload.toFramedBytes()
        targetFile.writeBytes(framed)

        val sha256 = sha256Hex(targetFile)

        // Securely remove unencrypted temporary file
        plaintextAudioFile.delete()

        return StoredEncryptedAudio(
            encryptedFile = targetFile,
            yearMonthFolder = yearMonth,
            encryptedByteSize = targetFile.length(),
            sha256Checksum = sha256,
            encryptionAlgorithm = cryptoProvider.algorithmName,
            keyAlias = cryptoProvider.keyAlias,
        )
    }

    fun verifyIntegrity(recording: RecordingEntity): Boolean {
        val path = recording.encryptedFilePath ?: return false
        val file = File(path)
        if (!file.exists() || file.length() <= 13L) return false

        val expectedSha = recording.sha256Checksum ?: return false
        val actualSha = sha256Hex(file)
        if (!actualSha.equals(expectedSha, ignoreCase = true)) return false

        return try {
            val payload = EncryptedPayload.fromFramedBytes(file.readBytes())
            val decrypted = cryptoProvider.decrypt(payload)
            decrypted.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun verifyAndStageUploadFile(recording: RecordingEntity): PreparedUploadAudio? {
        val path = recording.encryptedFilePath ?: return null
        val encFile = File(path)
        if (!encFile.exists() || encFile.length() <= 13L) return null

        val expectedSha = recording.sha256Checksum ?: return null
        val fileBytes = try {
            encFile.readBytes()
        } catch (_: Exception) {
            return null
        }

        val actualSha = MessageDigest.getInstance("SHA-256")
            .digest(fileBytes)
            .joinToString("") { "%02x".format(it) }
        if (!actualSha.equals(expectedSha, ignoreCase = true)) return null

        return try {
            val payload = EncryptedPayload.fromFramedBytes(fileBytes)
            val plaintext = cryptoProvider.decrypt(payload)
            if (plaintext.isEmpty()) return null

            val stagingDir = File(context.cacheDir, "upload_staging").apply { mkdirs() }
            val tempOut = File(stagingDir, "${recording.recordingUuid}.m4a")
            tempOut.writeBytes(plaintext)
            val uploadSha = MessageDigest.getInstance("SHA-256")
                .digest(plaintext)
                .joinToString("") { "%02x".format(it) }
            PreparedUploadAudio(
                uploadFile = tempOut,
                byteSize = tempOut.length(),
                sha256Checksum = uploadSha,
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Decrypts the local Keystore-protected .enc file into a temporary staging file in cacheDir
     * for TLS-encrypted upload to the backend server storage so browser playback in Admin Panel works.
     * Caller must delete [PreparedUploadAudio.uploadFile] in a finally block.
     */
    fun stageDecryptedUploadFile(recording: RecordingEntity): PreparedUploadAudio? =
        verifyAndStageUploadFile(recording)

    fun canPurgeLocally(
        recording: RecordingEntity,
        retentionDays: Int,
        nowUtcMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!recording.serverUploadConfirmed) return false
        if (!recording.serverChecksumConfirmed) return false
        if (recording.legalHold) return false
        val uploadedAt = recording.uploadedAtUtc ?: return false
        val retentionMillis = retentionDays.coerceAtLeast(1) * 86_400_000L
        return (nowUtcMs - uploadedAt) >= retentionMillis
    }

    fun deleteEncryptedFile(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val file = File(path)
        return if (file.exists()) file.delete() else false
    }

    fun calculateTotalLocalBytes(): Long {
        if (!recordingsRoot.exists()) return 0L
        return recordingsRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun purgeAllLocalEncryptedFiles(): Int {
        if (!recordingsRoot.exists()) return 0
        var count = 0
        recordingsRoot.walkTopDown().filter { it.isFile && it.extension == "enc" }.forEach {
            if (it.delete()) count++
        }
        return count
    }

    fun cleanupStaleUploadStaging(): Int {
        val stagingDir = File(context.cacheDir, "upload_staging")
        if (!stagingDir.exists()) return 0
        var removed = 0
        stagingDir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) removed++
        }
        return removed
    }

    companion object {
        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(8192)
                var read = input.read(buffer)
                while (read != -1) {
                    digest.update(buffer, 0, read)
                    read = input.read(buffer)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun formatYearMonth(timestampUtcMs: Long): String {
            val sdf = SimpleDateFormat("yyyy/MM", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return sdf.format(Date(timestampUtcMs))
        }
    }
}
