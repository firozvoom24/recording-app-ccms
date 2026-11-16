package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "recordings")
public class RecordingEntity {
    @Id
    @Column(name = "recording_uuid", length = 36)
    private String recordingUuid;

    @Column(name = "call_uuid", nullable = false, unique = true, length = 36)
    private String callUuid;

    @Column(name = "device_uuid", nullable = false, length = 36)
    private String deviceUuid;

    @Column(name = "mime_type", nullable = false, length = 64)
    private String mimeType;

    @Column(name = "audio_source_used", nullable = false, length = 32)
    private String audioSourceUsed;

    @Column(name = "capability_state", nullable = false, length = 40)
    private String capabilityState;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column(name = "sha256_checksum", length = 64)
    private String sha256Checksum;

    @Column(name = "encryption_algorithm", nullable = false, length = 64)
    private String encryptionAlgorithm;

    @Column(name = "blob_container", length = 128)
    private String blobContainer;

    @Column(name = "blob_path", length = 512)
    private String blobPath;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @Column(name = "legal_hold", nullable = false)
    private boolean legalHold = false;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getRecordingUuid() { return recordingUuid; }
    public void setRecordingUuid(String v) { this.recordingUuid = v; }
    public String getCallUuid() { return callUuid; }
    public void setCallUuid(String v) { this.callUuid = v; }
    public String getDeviceUuid() { return deviceUuid; }
    public void setDeviceUuid(String v) { this.deviceUuid = v; }
    public String getMimeType() { return mimeType; }
    public void setMimeType(String v) { this.mimeType = v; }
    public String getAudioSourceUsed() { return audioSourceUsed; }
    public void setAudioSourceUsed(String v) { this.audioSourceUsed = v; }
    public String getCapabilityState() { return capabilityState; }
    public void setCapabilityState(String v) { this.capabilityState = v; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long v) { this.durationMs = v; }
    public long getFileSizeBytes() { return fileSizeBytes; }
    public void setFileSizeBytes(long v) { this.fileSizeBytes = v; }
    public String getSha256Checksum() { return sha256Checksum; }
    public void setSha256Checksum(String v) { this.sha256Checksum = v; }
    public String getEncryptionAlgorithm() { return encryptionAlgorithm; }
    public void setEncryptionAlgorithm(String v) { this.encryptionAlgorithm = v; }
    public String getBlobContainer() { return blobContainer; }
    public void setBlobContainer(String v) { this.blobContainer = v; }
    public String getBlobPath() { return blobPath; }
    public void setBlobPath(String v) { this.blobPath = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String v) { this.failureReason = v; }
    public boolean isLegalHold() { return legalHold; }
    public void setLegalHold(boolean v) { this.legalHold = v; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant v) { this.deletedAt = v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt = v; }
}
