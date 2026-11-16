package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "recording_uploads")
public class RecordingUploadEntity {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "recording_uuid", nullable = false, length = 36)
    private String recordingUuid;

    @Column(name = "blob_path", nullable = false, length = 512)
    private String blobPath;

    @Column(name = "upload_status", nullable = false, length = 32)
    private String uploadStatus;

    @Column(name = "expected_sha256", nullable = false, length = 64)
    private String expectedSha256;

    @Column(name = "verified_sha256", length = 64)
    private String verifiedSha256;

    @Column(name = "expires_at_utc", nullable = false)
    private long expiresAtUtc;

    @Column(name = "completed_at_utc")
    private Long completedAtUtc;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public String getId() { return id; }
    public void setId(String v) { this.id = v; }
    public String getRecordingUuid() { return recordingUuid; }
    public void setRecordingUuid(String v) { this.recordingUuid = v; }
    public String getBlobPath() { return blobPath; }
    public void setBlobPath(String v) { this.blobPath = v; }
    public String getUploadStatus() { return uploadStatus; }
    public void setUploadStatus(String v) { this.uploadStatus = v; }
    public String getExpectedSha256() { return expectedSha256; }
    public void setExpectedSha256(String v) { this.expectedSha256 = v; }
    public String getVerifiedSha256() { return verifiedSha256; }
    public void setVerifiedSha256(String v) { this.verifiedSha256 = v; }
    public long getExpiresAtUtc() { return expiresAtUtc; }
    public void setExpiresAtUtc(long v) { this.expiresAtUtc = v; }
    public Long getCompletedAtUtc() { return completedAtUtc; }
    public void setCompletedAtUtc(Long v) { this.completedAtUtc = v; }
}
