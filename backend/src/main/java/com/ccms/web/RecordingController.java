package com.ccms.web;

import com.ccms.domain.RecordingEntity;
import com.ccms.security.CcmsPrincipal;
import com.ccms.service.CallRecordingService;
import com.ccms.storage.BlobStorageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.io.InputStream;

@RestController
@RequestMapping("/api/v1/recordings")
public class RecordingController {
    private final CallRecordingService callRecordingService;
    private final BlobStorageService blobStorageService;

    public RecordingController(
        CallRecordingService callRecordingService,
        BlobStorageService blobStorageService
    ) {
        this.callRecordingService = callRecordingService;
        this.blobStorageService = blobStorageService;
    }

    @GetMapping("/upload-health")
    @PreAuthorize("hasRole('DEVICE')")
    public java.util.Map<String, Object> uploadHealth() {
        BlobStorageService.StorageHealthReport health = blobStorageService.inspectStorageHealth();
        return java.util.Map.of(
            "storage_mode", health.mode(),
            "target", health.target(),
            "ready", health.ready(),
            "details", health.details(),
            "direct_upload_supported", true
        );
    }

    @PostMapping("/initiate")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.InitiateRecordingResponse initiate(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.InitiateRecordingRequest req
    ) {
        return callRecordingService.initiateRecording(principal.id(), req);
    }

    @PostMapping("/{id}/upload-authorize")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.UploadAuthorizeResponse authorizeUpload(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.UploadAuthorizeRequest req
    ) {
        return callRecordingService.authorizeUpload(principal.id(), recordingUuid, req);
    }

    @PutMapping("/{id}/blob-upload")
    @ResponseStatus(HttpStatus.CREATED)
    public void uploadSignedLocalBlob(
        @PathVariable("id") String recordingUuid,
        @RequestParam("blobPath") String blobPath,
        @RequestParam("expires") long expires,
        @RequestParam("sig") String sig,
        HttpServletRequest request
    ) throws IOException {
        try (InputStream in = request.getInputStream()) {
            blobStorageService.storeSignedUpload(recordingUuid, blobPath, expires, sig, in);
        }
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.CompleteUploadResponse completeUpload(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.CompleteUploadRequest req
    ) {
        return callRecordingService.completeUpload(principal.id(), recordingUuid, req);
    }

    @PostMapping("/{id}/direct-upload")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.CompleteUploadResponse directUpload(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @RequestHeader(value = "X-Content-Sha256", required = false) String sha256Checksum,
        @RequestHeader(value = "X-File-Size-Bytes", required = false) Long fileSizeBytes,
        HttpServletRequest request
    ) throws IOException {
        try (InputStream in = request.getInputStream()) {
            return callRecordingService.directUpload(
                principal.id(),
                recordingUuid,
                sha256Checksum,
                fileSizeBytes,
                in
            );
        }
    }

    @PostMapping("/{id}/chunk-upload")
    @PreAuthorize("hasRole('DEVICE')")
    public ApiDtos.CompleteUploadResponse chunkUpload(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal,
        @RequestHeader("X-Chunk-Index") int chunkIndex,
        @RequestHeader("X-Total-Chunks") int totalChunks,
        @RequestHeader(value = "X-Content-Sha256", required = false) String sha256Checksum,
        @RequestHeader(value = "X-File-Size-Bytes", required = false) Long fileSizeBytes,
        HttpServletRequest request
    ) throws IOException {
        try (InputStream in = request.getInputStream()) {
            return callRecordingService.chunkUpload(
                principal.id(),
                recordingUuid,
                chunkIndex,
                totalChunks,
                sha256Checksum,
                fileSizeBytes,
                in
            );
        }
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER','EMPLOYEE')")
    public Page<ApiDtos.RecordingSummaryDto> listRecordings(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @RequestParam(required = false) String employeeId,
        @RequestParam(required = false) String userId,
        @RequestParam(required = false) String deviceUuid,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String direction,
        @RequestParam(required = false) String phoneNumber,
        @RequestParam(required = false) Long fromUtc,
        @RequestParam(required = false) Long toUtc,
        @PageableDefault(size = 25, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return callRecordingService.queryRecordings(
            principal, employeeId, userId, deviceUuid, status, direction, phoneNumber, fromUtc, toUtc, pageable
        );
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER','EMPLOYEE')")
    public RecordingEntity getRecording(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        return callRecordingService.getRecordingAuthorized(recordingUuid, principal);
    }

    @GetMapping("/{id}/play")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN','MANAGER')")
    public ResponseEntity<InputStreamResource> streamRecording(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        RecordingEntity rec = callRecordingService.getRecordingAuthorized(recordingUuid, principal);
        InputStream stream = callRecordingService.openPlaybackStream(recordingUuid, principal);
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            if (rec.getMimeType() != null && !rec.getMimeType().isBlank()) {
                mediaType = MediaType.parseMediaType(rec.getMimeType());
            }
        } catch (Exception ignored) {}

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
            .contentType(mediaType)
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + recordingUuid + "\"");
        if (rec.getFileSizeBytes() > 0) {
            builder.contentLength(rec.getFileSizeBytes());
        }
        return builder.body(new InputStreamResource(stream));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public void deleteRecording(
        @PathVariable("id") String recordingUuid,
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        callRecordingService.deleteRecording(recordingUuid, principal);
    }

    @PostMapping("/bulk-delete")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.BulkDeleteRecordingsResponse bulkDeleteRecordings(
        @AuthenticationPrincipal CcmsPrincipal principal,
        @Valid @RequestBody ApiDtos.BulkDeleteRecordingsRequest req
    ) {
        return callRecordingService.bulkDeleteRecordings(req.recordingUuids(), principal);
    }

    @PostMapping("/delete-all")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','ADMIN')")
    public ApiDtos.BulkDeleteRecordingsResponse deleteAllRecordings(
        @AuthenticationPrincipal CcmsPrincipal principal
    ) {
        return callRecordingService.deleteAllRecordings(principal);
    }
}
