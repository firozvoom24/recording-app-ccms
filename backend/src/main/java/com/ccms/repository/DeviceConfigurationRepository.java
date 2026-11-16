package com.ccms.repository;

import com.ccms.domain.DeviceConfigurationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface DeviceConfigurationRepository extends JpaRepository<DeviceConfigurationEntity, String> {
    Optional<DeviceConfigurationEntity> findByDeviceUuid(String deviceUuid);
    Optional<DeviceConfigurationEntity> findByDeviceUuidIsNull();
}
