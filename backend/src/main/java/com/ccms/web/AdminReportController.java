package com.ccms.web;

import com.ccms.repository.RecordingRepository;
import com.ccms.service.DashboardReportService;
import com.ccms.storage.BlobStorageService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
public class AdminReportController {
    private final DashboardReportService reportService;
    private final BlobStorageService blobStorageService;
    private final RecordingRepository recordingRepository;

    public AdminReportController(
        DashboardReportService reportService,
        BlobStorageService blobStorageService,
        RecordingRepository recordingRepository
    ) {
        this.reportService = reportService;
        this.blobStorageService = blobStorageService;
        this.recordingRepository = recordingRepository;
    }

    @GetMapping("/dashboard")
    public ApiDtos.DashboardSummaryDto dashboard() {
        return reportService.getDashboardSummary();
    }

    @GetMapping("/storage-diagnostics")
    public Map<String, Object> storageDiagnostics() {
        BlobStorageService.StorageHealthReport health = blobStorageService.inspectStorageHealth();
        long uploadPending = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("UPLOAD_PENDING"));
        long uploading = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("UPLOADING"));
        long verified = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("VERIFIED", "COMPLETED", "UPLOADED"));
        long failed = recordingRepository.countByDeletedAtIsNullAndStatusIn(List.of("FAILED", "INTERRUPTED", "NOT_AVAILABLE"));
        return Map.of(
            "storage_mode", health.mode(),
            "target", health.target(),
            "ready", health.ready(),
            "details", health.details(),
            "direct_upload_supported", true,
            "upload_pending_count", uploadPending,
            "uploading_count", uploading,
            "verified_count", verified,
            "failed_count", failed
        );
    }

    @GetMapping("/reports/calls")
    public Map<String, Object> callsReport(
        @RequestParam(defaultValue = "0") long fromUtc,
        @RequestParam(required = false) Long toUtc
    ) {
        long end = toUtc != null ? toUtc : System.currentTimeMillis();
        return reportService.getCallsReport(fromUtc, end);
    }

    @GetMapping("/reports/recordings")
    public Map<String, Object> recordingsReport() {
        return reportService.getRecordingsReport();
    }

    @GetMapping("/reports/devices")
    public Map<String, Object> devicesReport() {
        return reportService.getDevicesReport();
    }
}
