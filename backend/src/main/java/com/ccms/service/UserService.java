package com.ccms.service;

import com.ccms.domain.DeviceEntity;
import com.ccms.domain.EmployeeEntity;
import com.ccms.domain.RefreshTokenEntity;
import com.ccms.domain.RoleEntity;
import com.ccms.domain.UserEntity;
import com.ccms.repository.DeviceRepository;
import com.ccms.repository.EmployeeRepository;
import com.ccms.repository.RefreshTokenRepository;
import com.ccms.repository.RoleRepository;
import com.ccms.repository.UserRepository;
import com.ccms.security.CcmsPrincipal;
import com.ccms.web.ApiDtos;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

@Service
public class UserService {
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final EmployeeRepository employeeRepository;
    private final DeviceRepository deviceRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public UserService(
        UserRepository userRepository,
        RoleRepository roleRepository,
        EmployeeRepository employeeRepository,
        DeviceRepository deviceRepository,
        RefreshTokenRepository refreshTokenRepository,
        PasswordEncoder passwordEncoder,
        AuditService auditService
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.employeeRepository = employeeRepository;
        this.deviceRepository = deviceRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    public List<ApiDtos.UserSummaryDto> listUsers(CcmsPrincipal principal) {
        List<UserEntity> users = userRepository.findAll().stream()
            .filter(u -> u.getDeletedAt() == null)
            .toList();

        Map<String, EmployeeEntity> employeesByUserId = new HashMap<>();
        Map<String, EmployeeEntity> employeesById = new HashMap<>();
        for (EmployeeEntity emp : employeeRepository.findAll()) {
            if (emp.getDeletedAt() == null) {
                employeesById.put(emp.getId(), emp);
                if (emp.getUserId() != null) {
                    employeesByUserId.put(emp.getUserId(), emp);
                }
            }
        }

        if (principal.hasRole("SUPER_ADMIN") || principal.hasRole("ADMIN")) {
            return users.stream()
                .map(u -> toSummary(u, employeesByUserId.get(u.getId()), employeesById))
                .toList();
        }

        // MANAGER sees self + direct reports
        EmployeeEntity selfEmp = employeesByUserId.get(principal.id());
        Set<String> allowedEmployeeIds = new HashSet<>();
        if (selfEmp != null) {
            allowedEmployeeIds.add(selfEmp.getId());
            employeeRepository.findByManagerIdAndDeletedAtIsNull(selfEmp.getId())
                .forEach(e -> allowedEmployeeIds.add(e.getId()));
        }

        return users.stream()
            .filter(u -> {
                if (u.getId().equals(principal.id())) return true;
                EmployeeEntity emp = employeesByUserId.get(u.getId());
                return emp != null && allowedEmployeeIds.contains(emp.getId());
            })
            .map(u -> toSummary(u, employeesByUserId.get(u.getId()), employeesById))
            .toList();
    }

    @Transactional
    public ApiDtos.UserSummaryDto createUser(ApiDtos.CreateUserRequest req, CcmsPrincipal actor) {
        String email = req.email().trim().toLowerCase();
        if (userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        }
        if (req.password().length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at least 8 characters");
        }

        List<String> requestedRoles = (req.roles() == null || req.roles().isEmpty())
            ? List.of("EMPLOYEE")
            : req.roles();
        Set<RoleEntity> roles = resolveRolesChecked(requestedRoles, actor);

        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID().toString());
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setFullName(req.fullName().trim());
        user.setRoles(roles);
        UserEntity saved = userRepository.save(user);

        EmployeeEntity linkedEmployee = upsertEmployeeForUser(
            saved,
            req.employeeCode(),
            req.department(),
            req.phoneExtension(),
            req.managerId(),
            true
        );

        auditService.log("USER", actor.id(), "USER_CREATED", "USER", saved.getId(), null);
        return toSummary(saved, linkedEmployee, loadEmployeeMap());
    }

    @Transactional
    public ApiDtos.UserSummaryDto updateUser(
        String userId,
        ApiDtos.UpdateUserRequest req,
        CcmsPrincipal actor
    ) {
        UserEntity target = userRepository.findById(userId)
            .filter(u -> u.getDeletedAt() == null)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        boolean targetIsSuperAdmin = target.getRoles().stream()
            .anyMatch(r -> "SUPER_ADMIN".equals(r.getName()));
        if (targetIsSuperAdmin && !actor.hasRole("SUPER_ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only SUPER_ADMIN can modify a SUPER_ADMIN account");
        }

        if (req.fullName() != null && !req.fullName().isBlank()) {
            target.setFullName(req.fullName().trim());
        }
        if (req.active() != null) {
            target.setActive(req.active());
        }
        if (req.roles() != null && !req.roles().isEmpty()) {
            target.setRoles(resolveRolesChecked(req.roles(), actor));
        }
        target.setUpdatedAt(Instant.now());
        UserEntity saved = userRepository.save(target);

        EmployeeEntity linked = upsertEmployeeForUser(
            saved,
            req.employeeCode(),
            req.department(),
            req.phoneExtension(),
            req.managerId(),
            false
        );

        auditService.log("USER", actor.id(), "USER_UPDATED", "USER", saved.getId(), null);
        return toSummary(saved, linked, loadEmployeeMap());
    }

    @Transactional
    public void deleteUser(String userId, CcmsPrincipal actor) {
        if (actor.id().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot delete your own account");
        }
        UserEntity target = userRepository.findById(userId)
            .filter(u -> u.getDeletedAt() == null)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        boolean targetIsSuperAdmin = target.getRoles().stream()
            .anyMatch(r -> "SUPER_ADMIN".equals(r.getName()));
        if (targetIsSuperAdmin && !actor.hasRole("SUPER_ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only SUPER_ADMIN can delete a SUPER_ADMIN account");
        }

        Instant now = Instant.now();
        List<RefreshTokenEntity> activeTokens = refreshTokenRepository.findByUserIdAndRevokedAtIsNull(target.getId());
        for (RefreshTokenEntity token : activeTokens) {
            token.setRevokedAt(now);
            refreshTokenRepository.save(token);
        }

        EmployeeEntity linkedEmp = employeeRepository.findByUserIdAndDeletedAtIsNull(target.getId()).orElse(null);
        if (linkedEmp != null) {
            for (EmployeeEntity report : employeeRepository.findByManagerIdAndDeletedAtIsNull(linkedEmp.getId())) {
                report.setManagerId(null);
                report.setUpdatedAt(now);
                employeeRepository.save(report);
            }
            for (DeviceEntity dev : deviceRepository.findByAssignedEmployeeIdAndDeletedAtIsNull(linkedEmp.getId())) {
                dev.setAssignedEmployeeId(null);
                dev.setUpdatedAt(now);
                deviceRepository.save(dev);
            }
            String archivedCode = "DEL_" + linkedEmp.getId().substring(0, 8) + "_" + linkedEmp.getEmployeeCode();
            linkedEmp.setEmployeeCode(archivedCode.length() > 64 ? archivedCode.substring(0, 64) : archivedCode);
            linkedEmp.setUserId(null);
            linkedEmp.setStatus("DELETED");
            linkedEmp.setDeletedAt(now);
            linkedEmp.setUpdatedAt(now);
            employeeRepository.save(linkedEmp);
        }

        String archivedEmail = "deleted_" + target.getId().substring(0, 8) + "_" + target.getEmail();
        target.setEmail(archivedEmail.length() > 190 ? archivedEmail.substring(0, 190) : archivedEmail);
        target.setActive(false);
        target.setDeletedAt(now);
        target.setUpdatedAt(now);
        userRepository.save(target);

        auditService.log("USER", actor.id(), "USER_DELETED", "USER", target.getId(), null);
    }

    @Transactional
    public void changePassword(String userId, ApiDtos.ChangePasswordRequest req) {
        UserEntity user = userRepository.findById(userId)
            .filter(u -> u.getDeletedAt() == null && u.isActive())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Current password is incorrect");
        }
        if (req.newPassword().length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "New password must be at least 8 characters");
        }
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);
        auditService.log("USER", userId, "PASSWORD_CHANGED", "USER", userId, null);
    }

    private Set<RoleEntity> resolveRolesChecked(List<String> requestedRoles, CcmsPrincipal actor) {
        Set<RoleEntity> roles = new HashSet<>();
        for (String roleName : requestedRoles) {
            String normalized = roleName.trim().toUpperCase();
            if ("SUPER_ADMIN".equals(normalized) && !actor.hasRole("SUPER_ADMIN")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only SUPER_ADMIN can assign the SUPER_ADMIN role");
            }
            RoleEntity role = roleRepository.findByName(normalized)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown role: " + roleName));
            roles.add(role);
        }
        return roles;
    }

    private EmployeeEntity upsertEmployeeForUser(
        UserEntity user,
        String employeeCode,
        String department,
        String phoneExtension,
        String managerId,
        boolean createIfMissing
    ) {
        EmployeeEntity existing = employeeRepository.findByUserIdAndDeletedAtIsNull(user.getId()).orElse(null);
        boolean hasEmployeeFields =
            createIfMissing ||
            (employeeCode != null && !employeeCode.isBlank()) ||
            (department != null && !department.isBlank()) ||
            (phoneExtension != null && !phoneExtension.isBlank()) ||
            (managerId != null && !managerId.isBlank());

        if (existing == null && !hasEmployeeFields) {
            return null;
        }

        if (managerId != null && !managerId.isBlank()) {
            employeeRepository.findByIdAndDeletedAtIsNull(managerId.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Manager employee not found"));
        }

        EmployeeEntity emp = existing != null ? existing : new EmployeeEntity();
        if (existing == null) {
            emp.setId(UUID.randomUUID().toString());
            emp.setUserId(user.getId());
            String code = (employeeCode != null && !employeeCode.isBlank())
                ? employeeCode.trim()
                : "EMP-" + user.getId().substring(0, 8).toUpperCase();
            emp.setEmployeeCode(code);
        } else if (employeeCode != null && !employeeCode.isBlank()) {
            emp.setEmployeeCode(employeeCode.trim());
        }

        emp.setFullName(user.getFullName());
        if (department != null) emp.setDepartment(department.isBlank() ? null : department.trim());
        if (phoneExtension != null) emp.setPhoneExtension(phoneExtension.isBlank() ? null : phoneExtension.trim());
        if (managerId != null) emp.setManagerId(managerId.isBlank() ? null : managerId.trim());
        emp.setStatus(user.isActive() ? "ACTIVE" : "INACTIVE");
        emp.setUpdatedAt(Instant.now());
        return employeeRepository.save(emp);
    }

    private Map<String, EmployeeEntity> loadEmployeeMap() {
        Map<String, EmployeeEntity> map = new HashMap<>();
        for (EmployeeEntity emp : employeeRepository.findAll()) {
            if (emp.getDeletedAt() == null) {
                map.put(emp.getId(), emp);
            }
        }
        return map;
    }

    private ApiDtos.UserSummaryDto toSummary(
        UserEntity u,
        EmployeeEntity emp,
        Map<String, EmployeeEntity> employeesById
    ) {
        String managerName = (emp != null && emp.getManagerId() != null && employeesById.containsKey(emp.getManagerId()))
            ? employeesById.get(emp.getManagerId()).getFullName()
            : null;
        return new ApiDtos.UserSummaryDto(
            u.getId(),
            u.getEmail(),
            u.getFullName(),
            u.isActive(),
            u.getRoles().stream().map(RoleEntity::getName).sorted().toList(),
            emp != null ? emp.getId() : null,
            emp != null ? emp.getEmployeeCode() : null,
            emp != null ? emp.getDepartment() : null,
            emp != null ? emp.getPhoneExtension() : null,
            emp != null ? emp.getManagerId() : null,
            managerName
        );
    }
}
