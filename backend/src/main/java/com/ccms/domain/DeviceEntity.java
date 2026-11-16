package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "devices")
public class DeviceEntity {
    @Id
    @Column(name = "device_uuid", length = 36)
    private String deviceUuid;

    @Column(name = "device_code", nullable = false, unique = true, length = 64)
    private String deviceCode;

    @Column(nullable = false, length = 100)
    private String manufacturer;

    @Column(nullable = false, length = 100)
    private String model;

    @Column(name = "android_version", nullable = false, length = 32)
    private String androidVersion;

    @Column(name = "api_level", nullable = false)
    private int apiLevel;

    @Column(name = "app_version", nullable = false, length = 32)
    private String appVersion;

    @Column(name = "assigned_employee_id", length = 36)
    private String assignedEmployeeId;

    @Column(name = "device_status", nullable = false, length = 32)
    private String deviceStatus = "ACTIVE";

    @Column(name = "recording_capability", nullable = false, length = 40)
    private String recordingCapability = "TESTING_REQUIRED";

    @Column(name = "consent_accepted", nullable = false)
    private boolean consentAccepted = false;

    @Column(name = "consent_policy_version", length = 64)
    private String consentPolicyVersion;

    @Column(name = "enrollment_date_utc")
    private Long enrollmentDateUtc;

    @Column(name = "last_heartbeat_utc")
    private Long lastHeartbeatUtc;

    @Column(name = "last_sync_utc")
    private Long lastSyncUtc;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getDeviceUuid() { return deviceUuid; }
    public void setDeviceUuid(String deviceUuid) { this.deviceUuid = deviceUuid; }
    public String getDeviceCode() { return deviceCode; }
    public void setDeviceCode(String deviceCode) { this.deviceCode = deviceCode; }
    public String getManufacturer() { return manufacturer; }
    public void setManufacturer(String manufacturer) { this.manufacturer = manufacturer; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getAndroidVersion() { return androidVersion; }
    public void setAndroidVersion(String androidVersion) { this.androidVersion = androidVersion; }
    public int getApiLevel() { return apiLevel; }
    public void setApiLevel(int apiLevel) { this.apiLevel = apiLevel; }
    public String getAppVersion() { return appVersion; }
    public void setAppVersion(String appVersion) { this.appVersion = appVersion; }
    public String getAssignedEmployeeId() { return assignedEmployeeId; }
    public void setAssignedEmployeeId(String assignedEmployeeId) { this.assignedEmployeeId = assignedEmployeeId; }
    public String getDeviceStatus() { return deviceStatus; }
    public void setDeviceStatus(String deviceStatus) { this.deviceStatus = deviceStatus; }
    public String getRecordingCapability() { return recordingCapability; }
    public void setRecordingCapability(String recordingCapability) { this.recordingCapability = recordingCapability; }
    public boolean isConsentAccepted() { return consentAccepted; }
    public void setConsentAccepted(boolean consentAccepted) { this.consentAccepted = consentAccepted; }
    public String getConsentPolicyVersion() { return consentPolicyVersion; }
    public void setConsentPolicyVersion(String consentPolicyVersion) { this.consentPolicyVersion = consentPolicyVersion; }
    public Long getEnrollmentDateUtc() { return enrollmentDateUtc; }
    public void setEnrollmentDateUtc(Long enrollmentDateUtc) { this.enrollmentDateUtc = enrollmentDateUtc; }
    public Long getLastHeartbeatUtc() { return lastHeartbeatUtc; }
    public void setLastHeartbeatUtc(Long lastHeartbeatUtc) { this.lastHeartbeatUtc = lastHeartbeatUtc; }
    public Long getLastSyncUtc() { return lastSyncUtc; }
    public void setLastSyncUtc(Long lastSyncUtc) { this.lastSyncUtc = lastSyncUtc; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
