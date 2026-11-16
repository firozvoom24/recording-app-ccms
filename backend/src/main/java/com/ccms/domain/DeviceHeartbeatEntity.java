package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "device_heartbeats")
public class DeviceHeartbeatEntity {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "device_uuid", nullable = false, length = 36)
    private String deviceUuid;

    @Column(name = "battery_level", nullable = false)
    private int batteryLevel;

    @Column(name = "network_type", nullable = false, length = 32)
    private String networkType;

    @Column(name = "available_storage_bytes", nullable = false)
    private long availableStorageBytes;

    @Column(name = "app_version", nullable = false, length = 32)
    private String appVersion;

    @Column(name = "android_version", nullable = false, length = 32)
    private String androidVersion;

    @Column(name = "recording_capability", nullable = false, length = 40)
    private String recordingCapability;

    @Column(name = "pending_upload_count", nullable = false)
    private int pendingUploadCount;

    @Column(name = "last_successful_sync_utc")
    private Long lastSuccessfulSyncUtc;

    @Column(name = "recorded_at_utc", nullable = false)
    private long recordedAtUtc;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getDeviceUuid() { return deviceUuid; }
    public void setDeviceUuid(String deviceUuid) { this.deviceUuid = deviceUuid; }
    public int getBatteryLevel() { return batteryLevel; }
    public void setBatteryLevel(int batteryLevel) { this.batteryLevel = batteryLevel; }
    public String getNetworkType() { return networkType; }
    public void setNetworkType(String networkType) { this.networkType = networkType; }
    public long getAvailableStorageBytes() { return availableStorageBytes; }
    public void setAvailableStorageBytes(long availableStorageBytes) { this.availableStorageBytes = availableStorageBytes; }
    public String getAppVersion() { return appVersion; }
    public void setAppVersion(String appVersion) { this.appVersion = appVersion; }
    public String getAndroidVersion() { return androidVersion; }
    public void setAndroidVersion(String androidVersion) { this.androidVersion = androidVersion; }
    public String getRecordingCapability() { return recordingCapability; }
    public void setRecordingCapability(String recordingCapability) { this.recordingCapability = recordingCapability; }
    public int getPendingUploadCount() { return pendingUploadCount; }
    public void setPendingUploadCount(int pendingUploadCount) { this.pendingUploadCount = pendingUploadCount; }
    public Long getLastSuccessfulSyncUtc() { return lastSuccessfulSyncUtc; }
    public void setLastSuccessfulSyncUtc(Long lastSuccessfulSyncUtc) { this.lastSuccessfulSyncUtc = lastSuccessfulSyncUtc; }
    public long getRecordedAtUtc() { return recordedAtUtc; }
    public void setRecordedAtUtc(long recordedAtUtc) { this.recordedAtUtc = recordedAtUtc; }
}
