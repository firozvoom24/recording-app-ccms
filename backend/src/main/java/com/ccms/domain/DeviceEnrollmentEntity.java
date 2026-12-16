package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "device_enrollments")
public class DeviceEnrollmentEntity {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "device_code", nullable = false, length = 64)
    private String deviceCode;

    @Column(name = "assigned_employee_id", length = 36)
    private String assignedEmployeeId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at_utc", nullable = false)
    private long expiresAtUtc;

    @Column(name = "used_at_utc")
    private Long usedAtUtc;

    @Column(name = "enrolled_device_uuid", length = 36)
    private String enrolledDeviceUuid;

    @Column(name = "created_by_user_id", nullable = false, length = 36)
    private String createdByUserId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getDeviceCode() { return deviceCode; }
    public void setDeviceCode(String deviceCode) { this.deviceCode = deviceCode; }
    public String getAssignedEmployeeId() { return assignedEmployeeId; }
    public void setAssignedEmployeeId(String assignedEmployeeId) { this.assignedEmployeeId = assignedEmployeeId; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public long getExpiresAtUtc() { return expiresAtUtc; }
    public void setExpiresAtUtc(long expiresAtUtc) { this.expiresAtUtc = expiresAtUtc; }
    public Long getUsedAtUtc() { return usedAtUtc; }
    public void setUsedAtUtc(Long usedAtUtc) { this.usedAtUtc = usedAtUtc; }
    public String getEnrolledDeviceUuid() { return enrolledDeviceUuid; }
    public void setEnrolledDeviceUuid(String enrolledDeviceUuid) { this.enrolledDeviceUuid = enrolledDeviceUuid; }
    public String getCreatedByUserId() { return createdByUserId; }
    public void setCreatedByUserId(String createdByUserId) { this.createdByUserId = createdByUserId; }
    public Instant getCreatedAt() { return createdAt; }
}
