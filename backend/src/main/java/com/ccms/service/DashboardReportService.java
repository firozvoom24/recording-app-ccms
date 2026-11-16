package com.ccms.service;

import com.ccms.config.CcmsProperties;
import com.ccms.repository.CallRepository;
import com.ccms.repository.DeviceRepository;
import com.ccms.repository.RecordingRepository;
import com.ccms.web.ApiDtos;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class DashboardReportService {
    private final DeviceRepository deviceRepository;
    private final CallRepository callRepository;
    private final RecordingRepository recordingRepository;
    private final CcmsProperties properties;

    public DashboardReportService(
        DeviceRepository deviceRepository,
        CallRepository callRepository,
        RecordingRepository recordingRepository,
        CcmsProperties properties
    ) {
        this.deviceRepository = deviceRepository;
        this.callRepository = callRepository;
        this.recordingRepository = recordingRepository;
        this.properties = properties;
    }

    public ApiDtos.DashboardSummaryDto getDashboardSummary() {
        long windowMinutes = properties.getDevice().getActiveHeartbeatWindowMinutes();
        long cutoffUtc = Instant.now().minusSeconds(windowMinutes * 60L).toEpochMilli();

        long totalDevices = deviceRepository.countByDeletedAtIsNull();
        long activeDevices = deviceRepository.countActiveDevices(cutoffUtc);
        long inactiveDevices = Math.max(0L, totalDevices - activeDevices);

        long totalCalls = callRepository.count();
        long incomingCalls = callRepository.countByDirection("INCOMING");
        long outgoingCalls = callRepository.countByDirection("OUTGOING");
        long completedCalls = callRepository.countByCallState("COMPLETED");
        long missedCalls = callRepository.countByCallState("MISSED");

        long successfulRecordings = recordingRepository.countByDeletedAtIsNullAndStatusIn(
            List.of("COMPLETED", "UPLOADED", "VERIFIED")
        );
        long failedRecordings = recordingRepository.countByDeletedAtIsNullAndStatusIn(
            List.of("FAILED", "INTERRUPTED", "NOT_AVAILABLE")
        );
        long pendingUploads = recordingRepository.countByDeletedAtIsNullAndStatusIn(
            List.of("UPLOAD_PENDING", "UPLOADING", "PENDING")
        );
        long totalStorageBytes = recordingRepository.sumTotalStorageBytes();

        return new ApiDtos.DashboardSummaryDto(
            totalDevices,
            activeDevices,
            inactiveDevices,
            "Device status = ACTIVE AND last_heartbeat_utc within " + windowMinutes + " minutes",
            totalCalls,
            incomingCalls,
            outgoingCalls,
            completedCalls,
            missedCalls,
            successfulRecordings,
            failedRecordings,
            pendingUploads,
            totalStorageBytes
        );
    }

    public Map<String, Object> getCallsReport(long fromUtc, long toUtc) {
        long callsInRange = callRepository.countByCallStartUtcBetween(fromUtc, toUtc);
        return Map.of(
            "from_utc", fromUtc,
            "to_utc", toUtc,
            "total_calls_in_range", callsInRange,
            "incoming_total", callRepository.countByDirection("INCOMING"),
            "outgoing_total", callRepository.countByDirection("OUTGOING")
        );
    }

    public Map<String, Object> getRecordingsReport() {
        long verified = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("COMPLETED", "UPLOADED", "VERIFIED"));
        long failed = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("FAILED", "INTERRUPTED", "NOT_AVAILABLE"));
        long pending = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("UPLOAD_PENDING", "UPLOADING", "PENDING"));
        long storageBytes = recordingRepository.sumTotalStorageBytes();
        return Map.of(
            "verified_recordings", verified,
            "failed_recordings", failed,
            "pending_uploads", pending,
            "total_storage_bytes", storageBytes
        );
    }

    public Map<String, Object> getDevicesReport() {
        long windowMinutes = properties.getDevice().getActiveHeartbeatWindowMinutes();
        long cutoffUtc = Instant.now().minusSeconds(windowMinutes * 60L).toEpochMilli();
        long total = deviceRepository.countByDeletedAtIsNull();
        long active = deviceRepository.countActiveDevices(cutoffUtc);
        return Map.of(
            "total_devices", total,
            "active_devices", active,
            "inactive_devices", Math.max(0L, total - active),
            "active_window_minutes", windowMinutes
        );
    }
}
