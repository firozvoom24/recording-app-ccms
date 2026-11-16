package com.ccms.repository;

import com.ccms.domain.DeviceEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface DeviceRepository extends JpaRepository<DeviceEntity, String> {
    Optional<DeviceEntity> findByDeviceUuidAndDeletedAtIsNull(String deviceUuid);
    Optional<DeviceEntity> findByDeviceCode(String deviceCode);
    java.util.List<DeviceEntity> findByAssignedEmployeeIdAndDeletedAtIsNull(String assignedEmployeeId);
    Page<DeviceEntity> findByDeletedAtIsNull(Pageable pageable);

    long countByDeletedAtIsNull();

    @Query("SELECT COUNT(d) FROM DeviceEntity d WHERE d.deletedAt IS NULL AND d.deviceStatus = 'ACTIVE' AND d.lastHeartbeatUtc >= :cutoffUtc")
    long countActiveDevices(@Param("cutoffUtc") long cutoffUtc);
}
