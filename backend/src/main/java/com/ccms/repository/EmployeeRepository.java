package com.ccms.repository;

import com.ccms.domain.EmployeeEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface EmployeeRepository extends JpaRepository<EmployeeEntity, String> {
    Optional<EmployeeEntity> findByIdAndDeletedAtIsNull(String id);
    Optional<EmployeeEntity> findByUserIdAndDeletedAtIsNull(String userId);
    List<EmployeeEntity> findByManagerIdAndDeletedAtIsNull(String managerId);
    Page<EmployeeEntity> findByDeletedAtIsNull(Pageable pageable);
}
