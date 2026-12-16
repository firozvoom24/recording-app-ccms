package com.ccms.service;

import com.ccms.domain.*;
import com.ccms.repository.*;
import com.ccms.security.HashUtils;
import com.ccms.security.JwtService;
import com.ccms.web.ApiDtos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class DeviceService {
    private final DeviceRepository deviceRepository;
    private final DeviceEnrollmentRepository enrollmentRepository;
    private final DeviceHeartbeatRepository heartbeatRepository;
    private final DeviceConfigurationRepository configRepository;
    private final EmployeeRepository employeeRepository;
    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtService jwtService;
    private final AuthService authService;
    private final AuditService auditService;

    public DeviceService(
        DeviceRepository deviceRepository,
        DeviceEnrollmentRepository enrollmentRepository,
        DeviceHeartbeatRepository heartbeatRepository,
        DeviceConfigurationRepository configRepository,
        EmployeeRepository employeeRepository,
        UserRepository userRepository,
        RefreshTokenRepository refreshTokenRepository,
        JwtService jwtService,
        AuthService authService,
        AuditService auditService
    ) {
        this.deviceRepository = deviceRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.heartbeatRepository = heartbeatRepository;
        this.configRepository = configRepository;
        this.employeeRepository = employeeRepository;
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtService = jwtService;
        this.authService = authService;
        this.auditService = auditService;
    }

    @Transactional
    public ApiDtos.CreateEnrollmentTokenResponse createEnrollmentToken(
        ApiDtos.CreateEnrollmentTokenRequest req,
        String adminUserId
    ) {
        if (req.assignedEmployeeId() != null && !req.assignedEmployeeId().isBlank()) {
            employeeRepository.findByIdAndDeletedAtIsNull(req.assignedEmployeeId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Assigned employee not found"));
        }

        int ttlMinutes = req.expiresInMinutes() != null ? Math.max(5, Math.min(req.expiresInMinutes(), 1440)) : 60;
        long expiresAtUtc = Instant.now().plusSeconds(ttlMinutes * 60L).toEpochMilli();
        String rawToken = HashUtils.generateEnrollmentCode();

        DeviceEnrollmentEntity entity = new DeviceEnrollmentEntity();
        entity.setId(UUID.randomUUID().toString());
        entity.setDeviceCode(req.deviceCode().trim());
        entity.setAssignedEmployeeId(req.assignedEmployeeId());
        entity.setTokenHash(HashUtils.sha256Hex(rawToken));
        entity.setExpiresAtUtc(expiresAtUtc);
        entity.setCreatedByUserId(adminUserId);
        enrollmentRepository.save(entity);

        auditService.log("USER", adminUserId, "ENROLLMENT_TOKEN_ISSUED", "DEVICE_ENROLLMENT", entity.getId(), null);
        return new ApiDtos.CreateEnrollmentTokenResponse(entity.getId(), rawToken, entity.getDeviceCode(), expiresAtUtc);
    }

    @Transactional
    public ApiDtos.EnrollDeviceResponse enroll(ApiDtos.EnrollDeviceRequest req) {
        if (!req.consentAccepted()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Employee consent is required prior to enrollment");
        }
        String sanitized = req.enrollmentToken().replaceAll("\\s+", "");
        String hash = HashUtils.sha256Hex(sanitized);
        DeviceEnrollmentEntity enrollment = enrollmentRepository.findByTokenHash(hash)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid enrollment token"));

        long nowMs = System.currentTimeMillis();
        if (enrollment.getUsedAtUtc() != null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Enrollment token has already been used");
        }
        if (enrollment.getExpiresAtUtc() < nowMs) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Enrollment token expired");
        }

        DeviceEntity conflicting = deviceRepository.findByDeviceCode(enrollment.getDeviceCode()).orElse(null);
        if (conflicting != null && !conflicting.getDeviceUuid().equals(req.deviceUuid())) {
            String replacedCode = conflicting.getDeviceCode() + "_REPL_" + conflicting.getDeviceUuid().substring(0, 6);
            conflicting.setDeviceCode(replacedCode.length() > 64 ? replacedCode.substring(0, 64) : replacedCode);
            conflicting.setDeviceStatus("REPLACED");
            conflicting.setDeletedAt(Instant.now());
            conflicting.setUpdatedAt(Instant.now());
            deviceRepository.saveAndFlush(conflicting);
        }

        DeviceEntity device = deviceRepository.findByDeviceUuidAndDeletedAtIsNull(req.deviceUuid())
            .orElseGet(DeviceEntity::new);
        device.setDeviceUuid(req.deviceUuid());
        device.setDeviceCode(enrollment.getDeviceCode());
        device.setManufacturer(req.manufacturer());
        device.setModel(req.model());
        device.setAndroidVersion(req.androidVersion());
        device.setApiLevel(req.apiLevel());
        device.setAppVersion(req.appVersion());
        device.setAssignedEmployeeId(enrollment.getAssignedEmployeeId());
        device.setDeviceStatus("ACTIVE");
        device.setConsentAccepted(true);
        device.setConsentPolicyVersion(req.consentPolicyVersion());
        device.setEnrollmentDateUtc(nowMs);
        device.setUpdatedAt(Instant.now());
        deviceRepository.save(device);

        enrollment.setUsedAtUtc(nowMs);
        enrollment.setEnrolledDeviceUuid(device.getDeviceUuid());
        enrollmentRepository.save(enrollment);

        String employeeName = null;
        if (device.getAssignedEmployeeId() != null) {
            employeeName = employeeRepository.findByIdAndDeletedAtIsNull(device.getAssignedEmployeeId())
                .map(EmployeeEntity::getFullName)
                .orElse(null);
        }

        String access = jwtService.issueDeviceAccessToken(device.getDeviceUuid(), device.getDeviceCode());
        String refresh = authService.issueRefreshToken(null, device.getDeviceUuid());
        auditService.log("DEVICE", device.getDeviceUuid(), "DEVICE_ENROLLED", "DEVICE", device.getDeviceUuid(), null);

        return new ApiDtos.EnrollDeviceResponse(
            device.getDeviceUuid(),
            device.getDeviceCode(),
            access,
            refresh,
            device.getAssignedEmployeeId(),
            employeeName,
            device.getDeviceStatus(),
            Instant.ofEpochMilli(nowMs).toString()
        );
    }

    @Transactional
    public ApiDtos.DeviceHeartbeatResponse recordHeartbeat(String authenticatedDeviceUuid, ApiDtos.DeviceHeartbeatRequest req) {
        if (!authenticatedDeviceUuid.equals(req.deviceUuid())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Device identity mismatch");
        }
        DeviceEntity device = deviceRepository.findByDeviceUuidAndDeletedAtIsNull(authenticatedDeviceUuid)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));

        long nowMs = System.currentTimeMillis();
        device.setLastHeartbeatUtc(nowMs);
        if (req.lastSuccessfulSyncUtc() != null) {
            device.setLastSyncUtc(req.lastSuccessfulSyncUtc());
        }
        device.setAppVersion(req.appVersion());
        device.setAndroidVersion(req.androidVersion());
        device.setRecordingCapability(req.recordingCapability());
        device.setUpdatedAt(Instant.now());
        deviceRepository.save(device);

        DeviceHeartbeatEntity hb = new DeviceHeartbeatEntity();
        hb.setId(UUID.randomUUID().toString());
        hb.setDeviceUuid(device.getDeviceUuid());
        hb.setBatteryLevel(req.batteryLevel());
        hb.setNetworkType(req.networkType());
        hb.setAvailableStorageBytes(req.availableStorageBytes());
        hb.setAppVersion(req.appVersion());
        hb.setAndroidVersion(req.androidVersion());
        hb.setRecordingCapability(req.recordingCapability());
        hb.setPendingUploadCount(req.pendingUploadCount());
        hb.setLastSuccessfulSyncUtc(req.lastSuccessfulSyncUtc());
        hb.setRecordedAtUtc(req.timestampUtc() > 0 ? req.timestampUtc() : nowMs);
        heartbeatRepository.save(hb);

        ApiDtos.DeviceConfigDto cfg = getConfigForDevice(device.getDeviceUuid());
        EmployeeEntity activeEmployee = resolveActiveAssignedEmployee(device);
        boolean eligible = activeEmployee != null && "ACTIVE".equalsIgnoreCase(device.getDeviceStatus());
        return new ApiDtos.DeviceHeartbeatResponse(
            "OK",
            device.getDeviceStatus(),
            nowMs,
            cfg.configVersion(),
            activeEmployee != null ? activeEmployee.getId() : null,
            activeEmployee != null ? activeEmployee.getFullName() : null,
            eligible
        );
    }

    public EmployeeEntity resolveActiveAssignedEmployee(DeviceEntity device) {
        if (device == null || device.getDeletedAt() != null) {
            return null;
        }
        String empId = device.getAssignedEmployeeId();
        if (empId == null || empId.isBlank()) {
            return null;
        }
        EmployeeEntity emp = employeeRepository.findByIdAndDeletedAtIsNull(empId).orElse(null);
        if (emp == null || !"ACTIVE".equalsIgnoreCase(emp.getStatus())) {
            return null;
        }
        if (emp.getUserId() != null && !emp.getUserId().isBlank()) {
            UserEntity user = userRepository.findById(emp.getUserId()).orElse(null);
            if (user == null || user.getDeletedAt() != null || !user.isActive()) {
                return null;
            }
        }
        return emp;
    }

    public ApiDtos.DeviceConfigDto getConfigForDevice(String deviceUuid) {
        DeviceConfigurationEntity cfg = configRepository.findByDeviceUuid(deviceUuid)
            .or(() -> configRepository.findByDeviceUuidIsNull())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Default config missing"));
        DeviceEntity device = deviceRepository.findByDeviceUuidAndDeletedAtIsNull(deviceUuid).orElse(null);
        boolean eligible = device != null
            && "ACTIVE".equalsIgnoreCase(device.getDeviceStatus())
            && resolveActiveAssignedEmployee(device) != null;
        return new ApiDtos.DeviceConfigDto(
            cfg.getSyncIntervalMinutes(),
            cfg.getRecordingEligibilityPolicy(),
            cfg.getMaxLocalStorageMb(),
            cfg.getLocalRetentionDays(),
            cfg.isWifiOnlyUpload(),
            cfg.isRequireChargingForUpload(),
            cfg.isDeviceActive() && eligible,
            cfg.isLegalHoldActive(),
            cfg.isCallerNoticeRequired(),
            cfg.getConfigVersion()
        );
    }

    public Page<DeviceEntity> listDevices(Pageable pageable) {
        return deviceRepository.findByDeletedAtIsNull(pageable);
    }

    public DeviceEntity getDevice(String deviceUuid) {
        return deviceRepository.findByDeviceUuidAndDeletedAtIsNull(deviceUuid)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));
    }

    @Transactional
    public DeviceEntity updateDeviceStatus(String deviceUuid, String newStatus, String adminUserId) {
        DeviceEntity device = getDevice(deviceUuid);
        device.setDeviceStatus(newStatus);
        device.setUpdatedAt(Instant.now());
        DeviceEntity saved = deviceRepository.save(device);
        auditService.log("USER", adminUserId, "DEVICE_STATUS_UPDATED", "DEVICE", deviceUuid, "{\"status\":\"" + newStatus + "\"}");
        return saved;
    }

    @Transactional
    public DeviceEntity reassignDevice(String deviceUuid, String assignedEmployeeId, String adminUserId) {
        DeviceEntity device = getDevice(deviceUuid);
        String cleanEmployeeId = (assignedEmployeeId != null && !assignedEmployeeId.isBlank())
            ? assignedEmployeeId.trim()
            : null;
        if (cleanEmployeeId != null) {
            employeeRepository.findByIdAndDeletedAtIsNull(cleanEmployeeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Assigned employee not found"));
        }
        device.setAssignedEmployeeId(cleanEmployeeId);
        device.setUpdatedAt(Instant.now());
        DeviceEntity saved = deviceRepository.save(device);
        auditService.log(
            "USER",
            adminUserId,
            "DEVICE_REASSIGNED",
            "DEVICE",
            deviceUuid,
            "{\"assigned_employee_id\":\"" + (cleanEmployeeId == null ? "" : cleanEmployeeId) + "\"}"
        );
        return saved;
    }

    @Transactional
    public ApiDtos.CreateEnrollmentTokenResponse reissueTokenForDevice(
        String deviceUuid,
        String assignedEmployeeId,
        Integer expiresInMinutes,
        String adminUserId
    ) {
        DeviceEntity device = getDevice(deviceUuid);
        String targetEmployeeId = (assignedEmployeeId != null && !assignedEmployeeId.isBlank())
            ? assignedEmployeeId.trim()
            : device.getAssignedEmployeeId();
        return createEnrollmentToken(
            new ApiDtos.CreateEnrollmentTokenRequest(device.getDeviceCode(), targetEmployeeId, expiresInMinutes),
            adminUserId
        );
    }

    @Transactional
    public ApiDtos.DeviceConfigDto updateConfigForDevice(
        String deviceUuid,
        ApiDtos.DeviceConfigDto req,
        String adminUserId
    ) {
        getDevice(deviceUuid);
        DeviceConfigurationEntity cfg = configRepository.findByDeviceUuid(deviceUuid)
            .orElseGet(() -> {
                DeviceConfigurationEntity created = new DeviceConfigurationEntity();
                created.setId(UUID.randomUUID().toString());
                created.setDeviceUuid(deviceUuid);
                return created;
            });
        cfg.setSyncIntervalMinutes(Math.max(15, req.syncIntervalMinutes()));
        cfg.setRecordingEligibilityPolicy(req.recordingEligibilityPolicy());
        cfg.setMaxLocalStorageMb(Math.max(64, req.maxLocalStorageMb()));
        cfg.setLocalRetentionDays(Math.max(1, req.localRetentionDays()));
        cfg.setWifiOnlyUpload(req.wifiOnlyUpload());
        cfg.setRequireChargingForUpload(req.requireChargingForUpload());
        cfg.setDeviceActive(req.deviceActive());
        cfg.setLegalHoldActive(req.legalHoldActive());
        cfg.setCallerNoticeRequired(req.callerNoticeRequired());
        cfg.setConfigVersion(req.configVersion() != null && !req.configVersion().isBlank()
            ? req.configVersion()
            : "v-" + System.currentTimeMillis());
        cfg.setUpdatedAt(Instant.now());
        configRepository.save(cfg);

        auditService.log("USER", adminUserId, "DEVICE_CONFIG_UPDATED", "DEVICE_CONFIG", deviceUuid, null);
        return getConfigForDevice(deviceUuid);
    }

    @Transactional
    public void deleteDevice(String deviceUuid, String adminUserId) {
        DeviceEntity device = getDevice(deviceUuid);
        String originalCode = device.getDeviceCode();
        Instant now = Instant.now();

        for (RefreshTokenEntity token : refreshTokenRepository.findByDeviceUuidAndRevokedAtIsNull(deviceUuid)) {
            token.setRevokedAt(now);
            refreshTokenRepository.save(token);
        }

        enrollmentRepository.deleteByDeviceCodeAndUsedAtUtcIsNull(originalCode);

        String archivedCode = "DEL_" + deviceUuid.substring(0, Math.min(8, deviceUuid.length())) + "_" + originalCode;
        device.setDeviceCode(archivedCode.length() > 64 ? archivedCode.substring(0, 64) : archivedCode);
        device.setAssignedEmployeeId(null);
        device.setDeviceStatus("DELETED");
        device.setDeletedAt(now);
        device.setUpdatedAt(now);
        deviceRepository.save(device);

        auditService.log(
            "USER",
            adminUserId,
            "DEVICE_DELETED",
            "DEVICE",
            deviceUuid,
            "{\"device_code\":\"" + originalCode + "\"}"
        );
    }

    @Transactional
    public ApiDtos.DeleteCountResponse bulkDeleteDevices(List<String> deviceUuids, String adminUserId) {
        if (deviceUuids == null || deviceUuids.isEmpty()) {
            return new ApiDtos.DeleteCountResponse(0);
        }
        int deleted = 0;
        for (String rawId : deviceUuids) {
            if (rawId == null || rawId.isBlank()) continue;
            String id = rawId.trim();
            if (deviceRepository.findByDeviceUuidAndDeletedAtIsNull(id).isPresent()) {
                deleteDevice(id, adminUserId);
                deleted++;
            }
        }
        return new ApiDtos.DeleteCountResponse(deleted);
    }

    public List<ApiDtos.EnrollmentTokenSummaryDto> listEnrollmentTokens() {
        List<DeviceEnrollmentEntity> tokens = enrollmentRepository.findAllByOrderByCreatedAtDesc();
        Map<String, String> empNames = new HashMap<>();
        employeeRepository.findAll().forEach(e -> {
            if (e.getDeletedAt() == null) {
                empNames.put(e.getId(), e.getFullName());
            }
        });
        long nowMs = System.currentTimeMillis();
        return tokens.stream().map(t -> {
            String status;
            if (t.getUsedAtUtc() != null) {
                status = "USED";
            } else if (t.getExpiresAtUtc() < nowMs) {
                status = "EXPIRED";
            } else {
                status = "ACTIVE";
            }
            return new ApiDtos.EnrollmentTokenSummaryDto(
                t.getId(),
                t.getDeviceCode(),
                t.getAssignedEmployeeId(),
                t.getAssignedEmployeeId() != null ? empNames.get(t.getAssignedEmployeeId()) : null,
                t.getExpiresAtUtc(),
                t.getUsedAtUtc(),
                t.getEnrolledDeviceUuid(),
                status,
                t.getCreatedAt() != null ? t.getCreatedAt().toString() : null
            );
        }).toList();
    }

    @Transactional
    public void deleteEnrollmentToken(String enrollmentId, String adminUserId) {
        DeviceEnrollmentEntity token = enrollmentRepository.findById(enrollmentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Enrollment token not found"));
        String code = token.getDeviceCode();
        enrollmentRepository.delete(token);
        auditService.log(
            "USER",
            adminUserId,
            "ENROLLMENT_TOKEN_DELETED",
            "DEVICE_ENROLLMENT",
            enrollmentId,
            "{\"device_code\":\"" + code + "\"}"
        );
    }

    @Transactional
    public ApiDtos.DeleteCountResponse deleteAllEnrollmentTokens(String adminUserId) {
        List<DeviceEnrollmentEntity> all = enrollmentRepository.findAll();
        int count = all.size();
        if (count > 0) {
            enrollmentRepository.deleteAll(all);
        }
        auditService.log(
            "USER",
            adminUserId,
            "ENROLLMENT_TOKENS_DELETED_ALL",
            "DEVICE_ENROLLMENT",
            null,
            "{\"deleted_count\":" + count + "}"
        );
        return new ApiDtos.DeleteCountResponse(count);
    }
}
