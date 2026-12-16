package com.ccms.service;

import com.ccms.config.CcmsProperties;
import com.ccms.domain.*;
import com.ccms.repository.*;
import com.ccms.security.CcmsPrincipal;
import com.ccms.storage.BlobStorageService;
import com.ccms.web.ApiDtos;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class CallRecordingService {
    private final CallRepository callRepository;
    private final RecordingRepository recordingRepository;
    private final RecordingUploadRepository uploadRepository;
    private final DeviceRepository deviceRepository;
    private final EmployeeRepository employeeRepository;
    private final UserRepository userRepository;
    private final BlobStorageService blobStorageService;
    private final AuditService auditService;
    private final CcmsProperties properties;

    public CallRecordingService(
        CallRepository callRepository,
        RecordingRepository recordingRepository,
        RecordingUploadRepository uploadRepository,
        DeviceRepository deviceRepository,
        EmployeeRepository employeeRepository,
        UserRepository userRepository,
        BlobStorageService blobStorageService,
        AuditService auditService,
        CcmsProperties properties
    ) {
        this.callRepository = callRepository;
        this.recordingRepository = recordingRepository;
        this.uploadRepository = uploadRepository;
        this.deviceRepository = deviceRepository;
        this.employeeRepository = employeeRepository;
        this.userRepository = userRepository;
        this.blobStorageService = blobStorageService;
        this.auditService = auditService;
        this.properties = properties;
    }

    @Transactional
    public ApiDtos.CreateCallResponse upsertCall(String authenticatedDeviceUuid, ApiDtos.CreateCallRequest req) {
        if (!authenticatedDeviceUuid.equals(req.deviceUuid())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Device identity mismatch");
        }
        DeviceEmployeePair pair = requireAssignedActiveDevice(authenticatedDeviceUuid);
        DeviceEntity device = pair.device();
        EmployeeEntity emp = pair.employee();

        String empNumber = (emp.getPhoneExtension() != null && !emp.getPhoneExtension().isBlank())
            ? emp.getPhoneExtension().trim()
            : null;
        String empName = emp.getFullName();
        boolean isOutgoing = "OUTGOING".equalsIgnoreCase(req.direction());
        String remoteNumber = firstNonBlank(
            req.phoneNumber(),
            isOutgoing ? req.receiverNumber() : req.callerNumber()
        );
        String callerNumber = firstNonBlank(
            req.callerNumber(),
            isOutgoing ? empNumber : remoteNumber
        );
        String receiverNumber = firstNonBlank(
            req.receiverNumber(),
            isOutgoing ? remoteNumber : empNumber
        );
        String callerName = firstNonBlank(
            req.callerName(),
            isOutgoing ? empName : null
        );
        String receiverName = firstNonBlank(
            req.receiverName(),
            isOutgoing ? null : empName
        );

        CallEntity call = callRepository.findById(req.callUuid()).orElseGet(CallEntity::new);
        call.setCallUuid(req.callUuid());
        call.setDeviceUuid(device.getDeviceUuid());
        call.setEmployeeId(device.getAssignedEmployeeId());
        call.setPhoneNumber(remoteNumber);
        call.setCallerNumber(callerNumber);
        call.setReceiverNumber(receiverNumber);
        call.setCallerName(callerName);
        call.setReceiverName(receiverName);
        call.setDirection(req.direction());
        call.setCallState(req.callState());
        call.setCallStartUtc(req.callStartUtc());
        call.setCallAnswerUtc(req.callAnswerUtc());
        call.setCallEndUtc(req.callEndUtc());
        call.setRingDurationMs(req.ringDurationMs());
        call.setConnectedDurationMs(req.connectedDurationMs());
        call.setSimSlotIndex(req.simSlotIndex());
        call.setRecordingStatus(req.recordingStatus());
        call.setRecordingUuid(req.recordingUuid());
        call.setUpdatedAt(Instant.now());
        callRepository.save(call);

        return new ApiDtos.CreateCallResponse(call.getCallUuid(), "PERSISTED");
    }

    public Page<CallEntity> queryCalls(
        CcmsPrincipal principal,
        String employeeId,
        String deviceUuid,
        String direction,
        String phoneNumber,
        Long fromUtc,
        Long toUtc,
        Pageable pageable
    ) {
        List<String> scopedEmployeeIds = resolveAllowedEmployeeScope(principal);
        Specification<CallEntity> spec = (root, query, cb) -> {
            List<Predicate> preds = new ArrayList<>();
            preds.add(cb.isNotNull(root.get("employeeId")));
            preds.add(root.get("employeeId").in(buildActiveEmployeeSubquery(query, cb)));
            if (scopedEmployeeIds != null) {
                if (scopedEmployeeIds.isEmpty()) return cb.disjunction();
                preds.add(root.get("employeeId").in(scopedEmployeeIds));
            }
            if (employeeId != null && !employeeId.isBlank()) {
                preds.add(cb.equal(root.get("employeeId"), employeeId.trim()));
            }
            if (deviceUuid != null && !deviceUuid.isBlank()) {
                preds.add(cb.equal(root.get("deviceUuid"), deviceUuid.trim()));
            }
            if (direction != null && !direction.isBlank()) {
                preds.add(cb.equal(root.get("direction"), direction.trim().toUpperCase()));
            }
            if (phoneNumber != null && !phoneNumber.isBlank()) {
                String pattern = "%" + phoneNumber.trim().toLowerCase() + "%";
                preds.add(cb.or(
                    cb.like(cb.lower(root.get("phoneNumber")), pattern),
                    cb.like(cb.lower(root.get("callerNumber")), pattern),
                    cb.like(cb.lower(root.get("receiverNumber")), pattern),
                    cb.like(cb.lower(root.get("callerName")), pattern),
                    cb.like(cb.lower(root.get("receiverName")), pattern)
                ));
            }
            if (fromUtc != null) {
                preds.add(cb.greaterThanOrEqualTo(root.get("callStartUtc"), fromUtc));
            }
            if (toUtc != null) {
                preds.add(cb.lessThanOrEqualTo(root.get("callStartUtc"), toUtc));
            }
            return cb.and(preds.toArray(new Predicate[0]));
        };
        return callRepository.findAll(spec, pageable);
    }

    public CallEntity getCall(String callUuid, CcmsPrincipal principal) {
        CallEntity call = callRepository.findById(callUuid)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
        enforceCallAccess(call, principal);
        return call;
    }

    @Transactional
    public ApiDtos.InitiateRecordingResponse initiateRecording(
        String authenticatedDeviceUuid,
        ApiDtos.InitiateRecordingRequest req
    ) {
        if (!authenticatedDeviceUuid.equals(req.deviceUuid())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Device identity mismatch");
        }
        requireAssignedActiveDevice(authenticatedDeviceUuid);
        CallEntity call = callRepository.findById(req.callUuid())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parent call not found"));
        if (!authenticatedDeviceUuid.equals(call.getDeviceUuid())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Call belongs to another device");
        }

        RecordingEntity rec = recordingRepository.findById(req.recordingUuid()).orElseGet(RecordingEntity::new);
        rec.setRecordingUuid(req.recordingUuid());
        rec.setCallUuid(req.callUuid());
        rec.setDeviceUuid(authenticatedDeviceUuid);
        rec.setMimeType(req.mimeType());
        rec.setAudioSourceUsed(req.audioSourceUsed());
        rec.setCapabilityState(req.capabilityState());
        rec.setDurationMs(req.durationMs());
        rec.setFileSizeBytes(req.fileSizeBytes());
        rec.setSha256Checksum(req.sha256Checksum());
        rec.setEncryptionAlgorithm(req.encryptionAlgorithm());
        rec.setStatus(req.status());
        rec.setFailureReason(req.failureReason());
        rec.setUpdatedAt(Instant.now());
        recordingRepository.save(rec);

        return new ApiDtos.InitiateRecordingResponse(rec.getRecordingUuid(), rec.getStatus());
    }

    @Transactional
    public ApiDtos.UploadAuthorizeResponse authorizeUpload(
        String authenticatedDeviceUuid,
        String recordingUuid,
        ApiDtos.UploadAuthorizeRequest req
    ) {
        RecordingEntity rec = requireOwnedRecording(authenticatedDeviceUuid, recordingUuid);
        if ("VERIFIED".equals(rec.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording already verified");
        }

        BlobStorageService.StorageHealthReport health = blobStorageService.inspectStorageHealth();
        if (!health.ready()) {
            throw new IllegalStateException("Local recording storage is not ready: " + health.details());
        }

        BlobStorageService.SasUploadTicket ticket =
            blobStorageService.generateWriteOnlyUploadSas(authenticatedDeviceUuid, recordingUuid);

        rec.setStatus("UPLOADING");
        rec.setUpdatedAt(Instant.now());
        recordingRepository.save(rec);

        RecordingUploadEntity upload = new RecordingUploadEntity();
        upload.setId(UUID.randomUUID().toString());
        upload.setRecordingUuid(recordingUuid);
        upload.setBlobPath(ticket.blobPath());
        upload.setUploadStatus("AUTHORIZED");
        upload.setExpectedSha256(req.sha256Checksum());
        upload.setExpiresAtUtc(ticket.expiresAtUtc());
        uploadRepository.save(upload);

        return new ApiDtos.UploadAuthorizeResponse(recordingUuid, ticket.uploadUrl(), ticket.blobPath(), ticket.expiresAtUtc());
    }

    @Transactional
    public ApiDtos.CompleteUploadResponse completeUpload(
        String authenticatedDeviceUuid,
        String recordingUuid,
        ApiDtos.CompleteUploadRequest req
    ) {
        RecordingEntity rec = requireOwnedRecording(authenticatedDeviceUuid, recordingUuid);
        String blobPath = req.blobPath() != null ? req.blobPath() : rec.getBlobPath();
        if (blobPath == null || blobPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Blob path missing");
        }

        BlobStorageService.BlobVerificationResult verified =
            blobStorageService.verifyBlobAndComputeSha256(blobPath);
        if (!verified.exists()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded blob not found in storage");
        }

        boolean checksumMatches = req.sha256Checksum().equalsIgnoreCase(verified.actualSha256Hex())
            && verified.sizeBytes() == req.fileSizeBytes();

        RecordingUploadEntity upload = uploadRepository.findTopByRecordingUuidOrderByCreatedAtDesc(recordingUuid)
            .orElse(null);
        if (upload != null) {
            upload.setVerifiedSha256(verified.actualSha256Hex());
            upload.setUploadStatus(checksumMatches ? "COMPLETED" : "CHECKSUM_FAILED");
            upload.setCompletedAtUtc(System.currentTimeMillis());
            uploadRepository.save(upload);
        }

        if (!checksumMatches) {
            rec.setStatus("FAILED");
            rec.setFailureReason("SHA-256 checksum or size mismatch after storage upload");
            rec.setUpdatedAt(Instant.now());
            recordingRepository.save(rec);
            return new ApiDtos.CompleteUploadResponse(recordingUuid, "FAILED", false, rec.isLegalHold());
        }

        rec.setBlobContainer(properties.getStorage().getContainerLabel());
        rec.setBlobPath(blobPath);
        rec.setStatus("VERIFIED");
        rec.setFailureReason(null);
        rec.setSha256Checksum(verified.actualSha256Hex());
        rec.setFileSizeBytes(verified.sizeBytes());
        rec.setUpdatedAt(Instant.now());
        recordingRepository.save(rec);

        callRepository.findById(rec.getCallUuid()).ifPresent(call -> {
            call.setRecordingStatus("VERIFIED");
            call.setUpdatedAt(Instant.now());
            callRepository.save(call);
        });

        deviceRepository.findByDeviceUuidAndDeletedAtIsNull(authenticatedDeviceUuid).ifPresent(dev -> {
            dev.setLastSyncUtc(System.currentTimeMillis());
            deviceRepository.save(dev);
        });

        auditService.log("DEVICE", authenticatedDeviceUuid, "RECORDING_UPLOAD_VERIFIED", "RECORDING", recordingUuid, null);
        return new ApiDtos.CompleteUploadResponse(recordingUuid, "VERIFIED", true, rec.isLegalHold());
    }

    @Transactional
    public ApiDtos.CompleteUploadResponse directUpload(
        String authenticatedDeviceUuid,
        String recordingUuid,
        String expectedSha256,
        Long expectedFileSizeBytes,
        InputStream content
    ) {
        RecordingEntity rec = requireOwnedRecording(authenticatedDeviceUuid, recordingUuid);
        if ("VERIFIED".equals(rec.getStatus())) {
            return new ApiDtos.CompleteUploadResponse(recordingUuid, "VERIFIED", true, rec.isLegalHold());
        }

        BlobStorageService.DirectUploadResult stored =
            blobStorageService.storeDirect(authenticatedDeviceUuid, recordingUuid, content);
        return finalizeStoredUpload(rec, authenticatedDeviceUuid, expectedSha256, expectedFileSizeBytes, stored);
    }

    @Transactional
    public ApiDtos.CompleteUploadResponse chunkUpload(
        String authenticatedDeviceUuid,
        String recordingUuid,
        int chunkIndex,
        int totalChunks,
        String expectedSha256,
        Long expectedFileSizeBytes,
        InputStream content
    ) {
        RecordingEntity rec = requireOwnedRecording(authenticatedDeviceUuid, recordingUuid);
        if ("VERIFIED".equals(rec.getStatus())) {
            return new ApiDtos.CompleteUploadResponse(recordingUuid, "VERIFIED", true, rec.isLegalHold());
        }

        BlobStorageService.DirectUploadResult stored = blobStorageService.storeChunk(
            authenticatedDeviceUuid,
            recordingUuid,
            chunkIndex,
            totalChunks,
            content
        );
        if (stored == null) {
            if (!"UPLOADING".equals(rec.getStatus())) {
                rec.setStatus("UPLOADING");
                rec.setUpdatedAt(Instant.now());
                recordingRepository.save(rec);
            }
            return new ApiDtos.CompleteUploadResponse(recordingUuid, "UPLOADING", false, rec.isLegalHold());
        }
        return finalizeStoredUpload(rec, authenticatedDeviceUuid, expectedSha256, expectedFileSizeBytes, stored);
    }

    private RecordingEntity requireOwnedRecording(String authenticatedDeviceUuid, String recordingUuid) {
        requireAssignedActiveDevice(authenticatedDeviceUuid);
        RecordingEntity rec = recordingRepository.findByRecordingUuidAndDeletedAtIsNull(recordingUuid)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recording not found"));
        if (!authenticatedDeviceUuid.equals(rec.getDeviceUuid())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Recording ownership denied");
        }
        return rec;
    }

    private record DeviceEmployeePair(DeviceEntity device, EmployeeEntity employee) {}

    private DeviceEmployeePair requireAssignedActiveDevice(String authenticatedDeviceUuid) {
        DeviceEntity device = deviceRepository.findByDeviceUuidAndDeletedAtIsNull(authenticatedDeviceUuid)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));
        if (!"ACTIVE".equalsIgnoreCase(device.getDeviceStatus())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Device is not active; recordings are disabled");
        }
        String empId = device.getAssignedEmployeeId();
        if (empId == null || empId.isBlank()) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Device is unassigned; only assigned and active users can save call recordings"
            );
        }
        EmployeeEntity emp = employeeRepository.findByIdAndDeletedAtIsNull(empId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Assigned employee is deleted or missing; recordings are disabled"
            ));
        if (!"ACTIVE".equalsIgnoreCase(emp.getStatus())) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Assigned employee is inactive; only active users can save call recordings"
            );
        }
        if (emp.getUserId() != null && !emp.getUserId().isBlank()) {
            UserEntity user = userRepository.findById(emp.getUserId()).orElse(null);
            if (user == null || user.getDeletedAt() != null || !user.isActive()) {
                throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Assigned user account is inactive or deleted; only active users can save call recordings"
                );
            }
        }
        return new DeviceEmployeePair(device, emp);
    }

    private ApiDtos.CompleteUploadResponse finalizeStoredUpload(
        RecordingEntity rec,
        String authenticatedDeviceUuid,
        String expectedSha256,
        Long expectedFileSizeBytes,
        BlobStorageService.DirectUploadResult stored
    ) {
        String recordingUuid = rec.getRecordingUuid();
        if (stored.sizeBytes() <= 0L) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded recording payload is empty");
        }

        boolean shaMatches = expectedSha256 == null || expectedSha256.isBlank()
            || expectedSha256.trim().equalsIgnoreCase(stored.actualSha256Hex());
        boolean sizeMatches = expectedFileSizeBytes == null || expectedFileSizeBytes <= 0L
            || expectedFileSizeBytes == stored.sizeBytes();
        boolean checksumMatches = shaMatches && sizeMatches;

        RecordingUploadEntity upload = new RecordingUploadEntity();
        upload.setId(UUID.randomUUID().toString());
        upload.setRecordingUuid(recordingUuid);
        upload.setBlobPath(stored.blobPath());
        upload.setUploadStatus(checksumMatches ? "COMPLETED" : "CHECKSUM_FAILED");
        upload.setExpectedSha256(
            (expectedSha256 != null && !expectedSha256.isBlank()) ? expectedSha256.trim() : stored.actualSha256Hex()
        );
        upload.setVerifiedSha256(stored.actualSha256Hex());
        upload.setExpiresAtUtc(System.currentTimeMillis());
        upload.setCompletedAtUtc(System.currentTimeMillis());
        uploadRepository.save(upload);

        if (!checksumMatches) {
            blobStorageService.deleteBlob(stored.blobPath());
            rec.setStatus("FAILED");
            rec.setFailureReason("SHA-256 checksum or size mismatch during upload");
            rec.setUpdatedAt(Instant.now());
            recordingRepository.save(rec);
            return new ApiDtos.CompleteUploadResponse(recordingUuid, "FAILED", false, rec.isLegalHold());
        }

        rec.setBlobContainer(properties.getStorage().getContainerLabel());
        rec.setBlobPath(stored.blobPath());
        rec.setStatus("VERIFIED");
        rec.setFailureReason(null);
        rec.setSha256Checksum(stored.actualSha256Hex());
        rec.setFileSizeBytes(stored.sizeBytes());
        rec.setUpdatedAt(Instant.now());
        recordingRepository.save(rec);

        callRepository.findById(rec.getCallUuid()).ifPresent(call -> {
            call.setRecordingStatus("VERIFIED");
            call.setUpdatedAt(Instant.now());
            callRepository.save(call);
        });

        deviceRepository.findByDeviceUuidAndDeletedAtIsNull(authenticatedDeviceUuid).ifPresent(dev -> {
            dev.setLastSyncUtc(System.currentTimeMillis());
            deviceRepository.save(dev);
        });

        auditService.log("DEVICE", authenticatedDeviceUuid, "RECORDING_UPLOAD_VERIFIED", "RECORDING", recordingUuid, null);
        return new ApiDtos.CompleteUploadResponse(recordingUuid, "VERIFIED", true, rec.isLegalHold());
    }

    public Page<ApiDtos.RecordingSummaryDto> queryRecordings(
        CcmsPrincipal principal,
        String employeeId,
        String userId,
        String deviceUuid,
        String status,
        String direction,
        String phoneNumber,
        Long fromUtc,
        Long toUtc,
        Pageable pageable
    ) {
        List<String> scopedEmployeeIds = resolveAllowedEmployeeScope(principal);
        String resolvedEmployeeId = employeeId;
        if ((resolvedEmployeeId == null || resolvedEmployeeId.isBlank()) && userId != null && !userId.isBlank()) {
            resolvedEmployeeId = employeeRepository.findByUserIdAndDeletedAtIsNull(userId.trim())
                .map(EmployeeEntity::getId)
                .orElse("__NO_MATCH__");
        }
        final String targetEmployeeId = resolvedEmployeeId;

        Specification<RecordingEntity> spec = (root, query, cb) -> {
            List<Predicate> preds = new ArrayList<>();
            preds.add(cb.isNull(root.get("deletedAt")));
            if (deviceUuid != null && !deviceUuid.isBlank()) {
                preds.add(cb.equal(root.get("deviceUuid"), deviceUuid.trim()));
            }
            if (status != null && !status.isBlank()) {
                preds.add(cb.equal(root.get("status"), status.trim().toUpperCase()));
            }

            if (scopedEmployeeIds != null && scopedEmployeeIds.isEmpty()) {
                return cb.disjunction();
            }
            var subquery = query.subquery(String.class);
            var callRoot = subquery.from(CallEntity.class);
            List<Predicate> callPreds = new ArrayList<>();
            callPreds.add(cb.isNotNull(callRoot.get("employeeId")));
            callPreds.add(callRoot.get("employeeId").in(buildActiveEmployeeSubquery(query, cb)));
            if (scopedEmployeeIds != null) {
                callPreds.add(callRoot.get("employeeId").in(scopedEmployeeIds));
            }
            if (targetEmployeeId != null && !targetEmployeeId.isBlank()) {
                callPreds.add(cb.equal(callRoot.get("employeeId"), targetEmployeeId.trim()));
            }
            if (direction != null && !direction.isBlank()) {
                callPreds.add(cb.equal(callRoot.get("direction"), direction.trim().toUpperCase()));
            }
            if (phoneNumber != null && !phoneNumber.isBlank()) {
                String pattern = "%" + phoneNumber.trim().toLowerCase() + "%";
                callPreds.add(cb.or(
                    cb.like(cb.lower(callRoot.get("phoneNumber")), pattern),
                    cb.like(cb.lower(callRoot.get("callerNumber")), pattern),
                    cb.like(cb.lower(callRoot.get("receiverNumber")), pattern),
                    cb.like(cb.lower(callRoot.get("callerName")), pattern),
                    cb.like(cb.lower(callRoot.get("receiverName")), pattern)
                ));
            }
            if (fromUtc != null) {
                callPreds.add(cb.greaterThanOrEqualTo(callRoot.get("callStartUtc"), fromUtc));
            }
            if (toUtc != null) {
                callPreds.add(cb.lessThanOrEqualTo(callRoot.get("callStartUtc"), toUtc));
            }
            subquery.select(callRoot.get("callUuid")).where(cb.and(callPreds.toArray(new Predicate[0])));
            preds.add(root.get("callUuid").in(subquery));
            return cb.and(preds.toArray(new Predicate[0]));
        };

        Page<RecordingEntity> page = recordingRepository.findAll(spec, pageable);
        if (page.isEmpty()) {
            return page.map(r -> toRecordingSummary(r, null, null, null));
        }

        List<String> callIds = page.getContent().stream().map(RecordingEntity::getCallUuid).distinct().toList();
        var callsById = new java.util.HashMap<String, CallEntity>();
        callRepository.findAllById(callIds).forEach(c -> callsById.put(c.getCallUuid(), c));

        List<String> deviceIds = page.getContent().stream().map(RecordingEntity::getDeviceUuid).distinct().toList();
        var devicesById = new java.util.HashMap<String, DeviceEntity>();
        deviceRepository.findAllById(deviceIds).forEach(d -> devicesById.put(d.getDeviceUuid(), d));

        List<String> empIds = callsById.values().stream()
            .map(CallEntity::getEmployeeId)
            .filter(java.util.Objects::nonNull)
            .distinct()
            .toList();
        var employeesById = new java.util.HashMap<String, EmployeeEntity>();
        if (!empIds.isEmpty()) {
            employeeRepository.findAllById(empIds).forEach(e -> employeesById.put(e.getId(), e));
        }

        return page.map(rec -> {
            CallEntity call = callsById.get(rec.getCallUuid());
            DeviceEntity dev = devicesById.get(rec.getDeviceUuid());
            EmployeeEntity emp = (call != null && call.getEmployeeId() != null)
                ? employeesById.get(call.getEmployeeId())
                : null;
            return toRecordingSummary(rec, call, dev, emp);
        });
    }

    private ApiDtos.RecordingSummaryDto toRecordingSummary(
        RecordingEntity rec,
        CallEntity call,
        DeviceEntity dev,
        EmployeeEntity emp
    ) {
        String empNumber = (emp != null && emp.getPhoneExtension() != null && !emp.getPhoneExtension().isBlank())
            ? emp.getPhoneExtension().trim()
            : null;
        String empName = emp != null ? firstNonBlank(emp.getFullName()) : null;
        boolean isOutgoing = call != null && "OUTGOING".equalsIgnoreCase(call.getDirection());
        String remoteNumber = call != null ? call.getPhoneNumber() : null;
        String callerNumber = call != null
            ? firstNonBlank(call.getCallerNumber(), isOutgoing ? empNumber : remoteNumber)
            : null;
        String receiverNumber = call != null
            ? firstNonBlank(call.getReceiverNumber(), isOutgoing ? remoteNumber : empNumber)
            : null;
        String callerName = call != null
            ? firstNonBlank(call.getCallerName(), isOutgoing ? empName : null)
            : null;
        String receiverName = call != null
            ? firstNonBlank(call.getReceiverName(), isOutgoing ? null : empName)
            : null;

        boolean hasVerifiedStatus = "VERIFIED".equalsIgnoreCase(rec.getStatus())
            || "COMPLETED".equalsIgnoreCase(rec.getStatus())
            || "UPLOADED".equalsIgnoreCase(rec.getStatus());
        boolean hasAudioBlob = hasVerifiedStatus && blobStorageService.existsInStorage(rec.getBlobPath());

        return new ApiDtos.RecordingSummaryDto(
            rec.getRecordingUuid(),
            rec.getCallUuid(),
            rec.getDeviceUuid(),
            dev != null ? dev.getDeviceCode() : null,
            emp != null ? emp.getId() : (call != null ? call.getEmployeeId() : null),
            empName,
            emp != null ? emp.getEmployeeCode() : null,
            empNumber,
            emp != null ? emp.getDepartment() : null,
            remoteNumber,
            callerNumber,
            receiverNumber,
            callerName,
            receiverName,
            call != null ? call.getDirection() : null,
            call != null ? call.getCallState() : null,
            call != null ? call.getCallStartUtc() : null,
            rec.getMimeType(),
            rec.getAudioSourceUsed(),
            rec.getCapabilityState(),
            rec.getDurationMs(),
            rec.getFileSizeBytes(),
            rec.getSha256Checksum(),
            rec.getEncryptionAlgorithm(),
            rec.getStatus(),
            rec.getFailureReason(),
            rec.isLegalHold(),
            hasAudioBlob,
            rec.getCreatedAt() != null ? rec.getCreatedAt().toString() : null
        );
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    public RecordingEntity getRecordingAuthorized(String recordingUuid, CcmsPrincipal principal) {
        RecordingEntity rec = recordingRepository.findByRecordingUuidAndDeletedAtIsNull(recordingUuid)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recording not found"));
        CallEntity call = callRepository.findById(rec.getCallUuid())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
        enforceCallAccess(call, principal);
        return rec;
    }

    public InputStream openPlaybackStream(String recordingUuid, CcmsPrincipal principal) {
        RecordingEntity rec = getRecordingAuthorized(recordingUuid, principal);
        if (rec.getBlobPath() == null || rec.getBlobPath().isBlank() || !blobStorageService.existsInStorage(rec.getBlobPath())) {
            throw new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Audio file is not stored on server yet (status: " + rec.getStatus() + ")"
            );
        }
        auditService.log("USER", principal.id(), "RECORDING_PLAYED", "RECORDING", recordingUuid, null);
        return blobStorageService.openBlobStream(rec.getBlobPath());
    }

    @Transactional
    public void deleteRecording(String recordingUuid, CcmsPrincipal principal) {
        RecordingEntity rec = getRecordingAuthorized(recordingUuid, principal);
        if (rec.isLegalHold()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording is under legal hold and cannot be deleted");
        }
        blobStorageService.deleteBlob(rec.getBlobPath());
        rec.setDeletedAt(Instant.now());
        recordingRepository.save(rec);
        auditService.log("USER", principal.id(), "RECORDING_DELETED", "RECORDING", recordingUuid, null);
    }

    public ApiDtos.BulkDeleteRecordingsResponse bulkDeleteRecordings(
        List<String> recordingUuids,
        CcmsPrincipal principal
    ) {
        List<String> uniqueIds = recordingUuids == null
            ? List.of()
            : recordingUuids.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();

        int deletedCount = 0;
        List<String> skippedLegalHold = new ArrayList<>();
        List<String> failedIds = new ArrayList<>();
        Instant now = Instant.now();

        for (String recordingUuid : uniqueIds) {
            try {
                RecordingEntity rec = recordingRepository.findByRecordingUuidAndDeletedAtIsNull(recordingUuid)
                    .orElse(null);
                if (rec == null) {
                    failedIds.add(recordingUuid);
                    continue;
                }
                CallEntity call = callRepository.findById(rec.getCallUuid()).orElse(null);
                if (call != null) {
                    enforceCallAccess(call, principal);
                }
                if (rec.isLegalHold()) {
                    skippedLegalHold.add(recordingUuid);
                    continue;
                }
                blobStorageService.deleteBlob(rec.getBlobPath());
                rec.setDeletedAt(now);
                recordingRepository.save(rec);
                auditService.log("USER", principal.id(), "RECORDING_DELETED", "RECORDING", recordingUuid, null);
                deletedCount++;
            } catch (Exception ex) {
                failedIds.add(recordingUuid);
            }
        }

        return new ApiDtos.BulkDeleteRecordingsResponse(deletedCount, skippedLegalHold, failedIds);
    }

    public ApiDtos.BulkDeleteRecordingsResponse deleteAllRecordings(CcmsPrincipal principal) {
        List<RecordingEntity> allActive = recordingRepository.findByDeletedAtIsNull();
        int deletedCount = 0;
        List<String> skippedLegalHold = new ArrayList<>();
        List<String> failedIds = new ArrayList<>();
        Instant now = Instant.now();

        for (RecordingEntity rec : allActive) {
            if (rec.isLegalHold()) {
                skippedLegalHold.add(rec.getRecordingUuid());
                continue;
            }
            try {
                blobStorageService.deleteBlob(rec.getBlobPath());
                rec.setDeletedAt(now);
                recordingRepository.save(rec);
                deletedCount++;
            } catch (Exception ex) {
                failedIds.add(rec.getRecordingUuid());
            }
        }

        auditService.log(
            "USER",
            principal.id(),
            "RECORDINGS_DELETED_ALL",
            "RECORDING",
            null,
            "{\"deleted_count\":" + deletedCount + ",\"skipped_legal_hold\":" + skippedLegalHold.size() + "}"
        );
        return new ApiDtos.BulkDeleteRecordingsResponse(deletedCount, skippedLegalHold, failedIds);
    }

    private jakarta.persistence.criteria.Subquery<String> buildActiveEmployeeSubquery(
        jakarta.persistence.criteria.AbstractQuery<?> query,
        jakarta.persistence.criteria.CriteriaBuilder cb
    ) {
        var empSub = query.subquery(String.class);
        var empRoot = empSub.from(EmployeeEntity.class);
        var userSub = empSub.subquery(String.class);
        var userRoot = userSub.from(UserEntity.class);
        userSub.select(userRoot.get("id")).where(
            cb.equal(userRoot.get("id"), empRoot.get("userId")),
            cb.isNull(userRoot.get("deletedAt")),
            cb.isTrue(userRoot.get("active"))
        );
        empSub.select(empRoot.get("id")).where(
            cb.isNull(empRoot.get("deletedAt")),
            cb.equal(cb.upper(empRoot.get("status")), "ACTIVE"),
            cb.or(
                cb.isNull(empRoot.get("userId")),
                cb.exists(userSub)
            )
        );
        return empSub;
    }

    private List<String> resolveAllowedEmployeeScope(CcmsPrincipal principal) {
        if (principal.hasRole("SUPER_ADMIN") || principal.hasRole("ADMIN")) {
            return null; // full org visibility
        }
        EmployeeEntity self = employeeRepository.findByUserIdAndDeletedAtIsNull(principal.id()).orElse(null);
        if (self == null) return List.of();
        if (principal.hasRole("MANAGER")) {
            List<String> ids = new ArrayList<>();
            ids.add(self.getId());
            employeeRepository.findByManagerIdAndDeletedAtIsNull(self.getId()).forEach(e -> ids.add(e.getId()));
            return ids;
        }
        return List.of(self.getId());
    }

    private void enforceCallAccess(CallEntity call, CcmsPrincipal principal) {
        List<String> allowed = resolveAllowedEmployeeScope(principal);
        if (allowed != null && (call.getEmployeeId() == null || !allowed.contains(call.getEmployeeId()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized to access this employee's call/recording");
        }
    }
}
