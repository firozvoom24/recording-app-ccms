package com.ccms.repository;

import com.ccms.domain.DeviceEnrollmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface DeviceEnrollmentRepository extends JpaRepository<DeviceEnrollmentEntity, String> {
    Optional<DeviceEnrollmentEntity> findByTokenHash(String tokenHash);
    List<DeviceEnrollmentEntity> findAllByOrderByCreatedAtDesc();
    void deleteByDeviceCodeAndUsedAtUtcIsNull(String deviceCode);
}
