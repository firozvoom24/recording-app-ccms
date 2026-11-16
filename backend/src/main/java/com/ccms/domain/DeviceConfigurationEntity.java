package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "device_configurations")
public class DeviceConfigurationEntity {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "device_uuid", unique = true, length = 36)
    private String deviceUuid;

    @Column(name = "sync_interval_minutes", nullable = false)
    private int syncIntervalMinutes = 15;

    @Column(name = "recording_eligibility_policy", nullable = false, length = 32)
    private String recordingEligibilityPolicy = "ALL_ELIGIBLE";

    @Column(name = "max_local_storage_mb", nullable = false)
    private int maxLocalStorageMb = 1024;

    @Column(name = "local_retention_days", nullable = false)
    private int localRetentionDays = 7;

    @Column(name = "wifi_only_upload", nullable = false)
    private boolean wifiOnlyUpload = false;

    @Column(name = "require_charging_for_upload", nullable = false)
    private boolean requireChargingForUpload = false;

    @Column(name = "device_active", nullable = false)
    private boolean deviceActive = true;

    @Column(name = "legal_hold_active", nullable = false)
    private boolean legalHoldActive = false;

    @Column(name = "caller_notice_required", nullable = false)
    private boolean callerNoticeRequired = true;

    @Column(name = "config_version", nullable = false, length = 64)
    private String configVersion = "v1";

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getDeviceUuid() { return deviceUuid; }
    public void setDeviceUuid(String deviceUuid) { this.deviceUuid = deviceUuid; }
    public int getSyncIntervalMinutes() { return syncIntervalMinutes; }
    public void setSyncIntervalMinutes(int v) { this.syncIntervalMinutes = v; }
    public String getRecordingEligibilityPolicy() { return recordingEligibilityPolicy; }
    public void setRecordingEligibilityPolicy(String v) { this.recordingEligibilityPolicy = v; }
    public int getMaxLocalStorageMb() { return maxLocalStorageMb; }
    public void setMaxLocalStorageMb(int v) { this.maxLocalStorageMb = v; }
    public int getLocalRetentionDays() { return localRetentionDays; }
    public void setLocalRetentionDays(int v) { this.localRetentionDays = v; }
    public boolean isWifiOnlyUpload() { return wifiOnlyUpload; }
    public void setWifiOnlyUpload(boolean v) { this.wifiOnlyUpload = v; }
    public boolean isRequireChargingForUpload() { return requireChargingForUpload; }
    public void setRequireChargingForUpload(boolean v) { this.requireChargingForUpload = v; }
    public boolean isDeviceActive() { return deviceActive; }
    public void setDeviceActive(boolean v) { this.deviceActive = v; }
    public boolean isLegalHoldActive() { return legalHoldActive; }
    public void setLegalHoldActive(boolean v) { this.legalHoldActive = v; }
    public boolean isCallerNoticeRequired() { return callerNoticeRequired; }
    public void setCallerNoticeRequired(boolean v) { this.callerNoticeRequired = v; }
    public String getConfigVersion() { return configVersion; }
    public void setConfigVersion(String v) { this.configVersion = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt = v; }
}
