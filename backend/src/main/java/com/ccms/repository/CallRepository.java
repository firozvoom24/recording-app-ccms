package com.ccms.repository;

import com.ccms.domain.CallEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import java.util.Collection;

public interface CallRepository extends JpaRepository<CallEntity, String>, JpaSpecificationExecutor<CallEntity> {
    long countByDirection(String direction);
    long countByCallState(String callState);
    long countByCallStartUtcBetween(long startUtc, long endUtc);
    long countByEmployeeIdIn(Collection<String> employeeIds);
}
