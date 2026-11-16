package com.ccms.service;

import com.ccms.config.CcmsProperties;
import com.ccms.domain.RefreshTokenEntity;
import com.ccms.domain.RoleEntity;
import com.ccms.domain.UserEntity;
import com.ccms.repository.DeviceRepository;
import com.ccms.repository.RefreshTokenRepository;
import com.ccms.repository.UserRepository;
import com.ccms.security.HashUtils;
import com.ccms.security.JwtService;
import com.ccms.web.ApiDtos;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class AuthService {
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long LOCKOUT_SECONDS = 900;

    private final UserRepository userRepository;
    private final DeviceRepository deviceRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;
    private final CcmsProperties properties;

    public AuthService(
        UserRepository userRepository,
        DeviceRepository deviceRepository,
        RefreshTokenRepository refreshTokenRepository,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        AuditService auditService,
        CcmsProperties properties
    ) {
        this.userRepository = userRepository;
        this.deviceRepository = deviceRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
        this.properties = properties;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public ApiDtos.AuthTokenResponse login(ApiDtos.LoginRequest req) {
        String email = req.email().trim().toLowerCase();
        UserEntity user = userRepository.findByEmailAndDeletedAtIsNull(email)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        if (!user.isActive()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account disabled");
        }

        Instant now = Instant.now();
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Account temporarily locked due to repeated failed attempts");
        }

        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= MAX_FAILED_ATTEMPTS) {
                user.setLockedUntil(now.plusSeconds(LOCKOUT_SECONDS));
            }
            user.setUpdatedAt(now);
            userRepository.save(user);
            auditService.log("USER", user.getId(), "LOGIN_FAILED", "USER", user.getId(), null);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        user.setUpdatedAt(now);
        userRepository.save(user);

        List<String> roles = user.getRoles().stream().map(RoleEntity::getName).sorted().toList();
        String access = jwtService.issueUserAccessToken(user.getId(), user.getEmail(), roles);
        String rawRefresh = issueRefreshToken(user.getId(), null);

        auditService.log("USER", user.getId(), "LOGIN_SUCCESS", "USER", user.getId(), null);
        return new ApiDtos.AuthTokenResponse(access, rawRefresh, user.getId(), user.getEmail(), user.getFullName(), roles);
    }

    @Transactional
    public ApiDtos.RefreshResponse refresh(String rawRefreshToken) {
        String hash = HashUtils.sha256Hex(rawRefreshToken);
        RefreshTokenEntity existing = refreshTokenRepository.findByTokenHashAndRevokedAtIsNull(hash)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or revoked refresh token"));

        Instant now = Instant.now();
        if (existing.getExpiresAt().isBefore(now)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Refresh token expired");
        }

        existing.setRevokedAt(now);
        refreshTokenRepository.save(existing);

        if (existing.getDeviceUuid() != null) {
            var device = deviceRepository.findByDeviceUuidAndDeletedAtIsNull(existing.getDeviceUuid())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Device inactive"));
            if (!"ACTIVE".equals(device.getDeviceStatus())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Device suspended");
            }
            String access = jwtService.issueDeviceAccessToken(device.getDeviceUuid(), device.getDeviceCode());
            String nextRefresh = issueRefreshToken(null, device.getDeviceUuid());
            return new ApiDtos.RefreshResponse(access, nextRefresh);
        }

        UserEntity user = userRepository.findById(existing.getUserId())
            .filter(u -> u.isActive() && u.getDeletedAt() == null)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User inactive"));
        List<String> roles = user.getRoles().stream().map(RoleEntity::getName).sorted().toList();
        String access = jwtService.issueUserAccessToken(user.getId(), user.getEmail(), roles);
        String nextRefresh = issueRefreshToken(user.getId(), null);
        return new ApiDtos.RefreshResponse(access, nextRefresh);
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) return;
        String hash = HashUtils.sha256Hex(rawRefreshToken);
        refreshTokenRepository.findByTokenHashAndRevokedAtIsNull(hash).ifPresent(rt -> {
            rt.setRevokedAt(Instant.now());
            refreshTokenRepository.save(rt);
        });
    }

    public String issueRefreshToken(String userId, String deviceUuid) {
        String raw = HashUtils.generateOpaqueToken(48);
        RefreshTokenEntity entity = new RefreshTokenEntity();
        entity.setId(UUID.randomUUID().toString());
        entity.setUserId(userId);
        entity.setDeviceUuid(deviceUuid);
        entity.setTokenHash(HashUtils.sha256Hex(raw));
        entity.setExpiresAt(Instant.now().plusSeconds(properties.getJwt().getRefreshTokenTtlSeconds()));
        refreshTokenRepository.save(entity);
        return raw;
    }
}
