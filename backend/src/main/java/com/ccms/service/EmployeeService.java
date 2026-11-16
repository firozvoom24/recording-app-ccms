package com.ccms.service;

import com.ccms.domain.EmployeeEntity;
import com.ccms.repository.EmployeeRepository;
import com.ccms.web.ApiDtos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Service
public class EmployeeService {
    private final EmployeeRepository employeeRepository;
    private final AuditService auditService;

    public EmployeeService(EmployeeRepository employeeRepository, AuditService auditService) {
        this.employeeRepository = employeeRepository;
        this.auditService = auditService;
    }

    public Page<EmployeeEntity> list(Pageable pageable) {
        return employeeRepository.findByDeletedAtIsNull(pageable);
    }

    public EmployeeEntity get(String id) {
        return employeeRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
    }

    @Transactional
    public EmployeeEntity create(ApiDtos.EmployeeRequest req, String actorId) {
        EmployeeEntity emp = new EmployeeEntity();
        emp.setId(UUID.randomUUID().toString());
        emp.setEmployeeCode(req.employeeCode().trim());
        emp.setFullName(req.fullName().trim());
        emp.setDepartment(req.department());
        emp.setManagerId(req.managerId());
        emp.setPhoneExtension(req.phoneExtension());
        emp.setUserId(req.userId());
        emp.setStatus(req.status() != null ? req.status() : "ACTIVE");
        EmployeeEntity saved = employeeRepository.save(emp);
        auditService.log("USER", actorId, "EMPLOYEE_CREATED", "EMPLOYEE", saved.getId(), null);
        return saved;
    }

    @Transactional
    public EmployeeEntity update(String id, ApiDtos.EmployeeRequest req, String actorId) {
        EmployeeEntity emp = get(id);
        emp.setEmployeeCode(req.employeeCode().trim());
        emp.setFullName(req.fullName().trim());
        emp.setDepartment(req.department());
        emp.setManagerId(req.managerId());
        emp.setPhoneExtension(req.phoneExtension());
        emp.setUserId(req.userId());
        if (req.status() != null) emp.setStatus(req.status());
        emp.setUpdatedAt(Instant.now());
        EmployeeEntity saved = employeeRepository.save(emp);
        auditService.log("USER", actorId, "EMPLOYEE_UPDATED", "EMPLOYEE", saved.getId(), null);
        return saved;
    }

    @Transactional
    public void softDelete(String id, String actorId) {
        EmployeeEntity emp = get(id);
        emp.setDeletedAt(Instant.now());
        emp.setStatus("INACTIVE");
        employeeRepository.save(emp);
        auditService.log("USER", actorId, "EMPLOYEE_DELETED", "EMPLOYEE", id, null);
    }
}
