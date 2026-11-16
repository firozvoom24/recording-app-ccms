package com.ccms.web;

import com.ccms.domain.CallEntity;
import com.ccms.security.CcmsPrincipal;
import com.ccms.service.CallRecordingService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/calls")
public class CallController {
    private final CallRecordingService callRecordingService;

    public CallController(CallRecordingService callRecordingService) {
        this.callRecordingService = callRecordingService;
    }

    @PostMapping
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.CreateCallResponse upsertCall(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.CreateCallRequest req
    ) {
        return callRecordingService.upsertCall(principal.id(), req);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER','EMPLOYEE')")
    public Page<CallEntity> listCalls(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @RequestParam(required = false) String employeeId,
        @RequestParam(required = false) String deviceUuid,
        @RequestParam(required = false) String direction,
        @RequestParam(required = false) String phoneNumber,
        @RequestParam(required = false) Long fromUtc,
        @RequestParam(required = false) Long toUtc,
        @PageableDefault(size = 25, sort = "callStartUtc", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return callRecordingService.queryCalls(principal, employeeId, deviceUuid, direction, phoneNumber, fromUtc, toUtc, pageable);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER','EMPLOYEE')")
    public CallEntity getCall(
        @PathVariable("id") String callUuid,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        return callRecordingService.getCall(callUuid, principal);
    }
}
