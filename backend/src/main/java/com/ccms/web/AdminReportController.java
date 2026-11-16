package com.ccms.web;

import com.ccms.service.DashboardReportService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
public class AdminReportController {
    private final DashboardReportService reportService;

    public AdminReportController(DashboardReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/dashboard")
    public ApiDtos.DashboardSummaryDto dashboard() {
        return reportService.getDashboardSummary();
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
