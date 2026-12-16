package com.ccms.web;

import com.ccms.domain.DeviceEntity;
import com.ccms.security.CcmsPrincipal;
import com.ccms.service.DeviceService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {
    private final DeviceService deviceService;

    public DeviceController(DeviceService deviceService) {
        this.deviceService = deviceService;
    }

    @PostMapping("/enrollment-tokens")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.CreateEnrollmentTokenResponse createEnrollmentToken(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.CreateEnrollmentTokenRequest req
    ) {
        return deviceService.createEnrollmentToken(req, principal.id());
    }

    @PostMapping("/enroll")
    public ApiDtos.EnrollDeviceResponse enroll(@Valid @RequestBody ApiDtos.EnrollDeviceRequest req) {
        return deviceService.enroll(req);
    }

    @PostMapping("/heartbeat")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.DeviceHeartbeatResponse heartbeat(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.DeviceHeartbeatRequest req
    ) {
        return deviceService.recordHeartbeat(principal.id(), req);
    }

    @GetMapping("/config")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.DeviceConfigDto getOwnConfig(@AuthenticationPrincipal CcmsPrincipal principal) {
        return deviceService.getConfigForDevice(principal.id());
    }

    @PutMapping("/{id}/config")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.DeviceConfigDto updateDeviceConfig(
        @PathVariable("id") String deviceUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.DeviceConfigDto req
    ) {
        return deviceService.updateConfigForDevice(deviceUuid, req, principal.id());
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
    public Page<DeviceEntity> listDevices(
        @PageableDefault(size = 25, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return deviceService.listDevices(pageable);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
    public DeviceEntity getDevice(@PathVariable("id") String deviceUuid) {
        return deviceService.getDevice(deviceUuid);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public DeviceEntity updateStatus(
        @PathVariable("id") String deviceUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.DeviceStatusPatchRequest req
    ) {
        return deviceService.updateDeviceStatus(deviceUuid, req.deviceStatus(), principal.id());
    }

    @PatchMapping("/{id}/assign")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public DeviceEntity reassignDevice(
        @PathVariable("id") String deviceUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @RequestBody ApiDtos.ReassignDeviceRequest req
    ) {
        return deviceService.reassignDevice(deviceUuid, req.assignedEmployeeId(), principal.id());
    }

    @PostMapping("/{id}/reissue-token")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.CreateEnrollmentTokenResponse reissueToken(
        @PathVariable("id") String deviceUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @RequestBody(required = false) ApiDtos.ReissueDeviceTokenRequest req
    ) {
        String empId = req != null ? req.assignedEmployeeId() : null;
        Integer ttl = req != null ? req.expiresInMinutes() : null;
        return deviceService.reissueTokenForDevice(deviceUuid, empId, ttl, principal.id());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public void deleteDevice(
        @PathVariable("id") String deviceUuid,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        deviceService.deleteDevice(deviceUuid, principal.id());
    }

    @PostMapping("/bulk-delete")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.DeleteCountResponse bulkDeleteDevices(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.BulkDeleteDevicesRequest req
    ) {
        return deviceService.bulkDeleteDevices(req.deviceUuids(), principal.id());
    }

    @GetMapping("/enrollment-tokens")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
    public java.util.List<ApiDtos.EnrollmentTokenSummaryDto> listEnrollmentTokens() {
        return deviceService.listEnrollmentTokens();
    }

    @DeleteMapping("/enrollment-tokens/{tokenId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public void deleteEnrollmentToken(
        @PathVariable("tokenId") String tokenId,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        deviceService.deleteEnrollmentToken(tokenId, principal.id());
    }

    @PostMapping("/enrollment-tokens/delete-all")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.DeleteCountResponse deleteAllEnrollmentTokens(
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        return deviceService.deleteAllEnrollmentTokens(principal.id());
    }
}
