package com.ccms.repository;

import com.ccms.domain.RefreshTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, String> {
    Optional<RefreshTokenEntity> findByTokenHashAndRevokedAtIsNull(String tokenHash);
    java.util.List<RefreshTokenEntity> findByUserIdAndRevokedAtIsNull(String userId);
    java.util.List<RefreshTokenEntity> findByDeviceUuidAndRevokedAtIsNull(String deviceUuid);
}
