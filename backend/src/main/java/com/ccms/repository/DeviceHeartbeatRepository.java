package com.ccms.repository;

import com.ccms.domain.DeviceHeartbeatEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceHeartbeatRepository extends JpaRepository<DeviceHeartbeatEntity, String> {
}
