package com.ccms.config;

import com.ccms.domain.DeviceConfigurationEntity;
import com.ccms.domain.RoleEntity;
import com.ccms.domain.UserEntity;
import com.ccms.repository.DeviceConfigurationRepository;
import com.ccms.repository.RoleRepository;
import com.ccms.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class BootstrapInitializer implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(BootstrapInitializer.class);

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final DeviceConfigurationRepository configRepository;
    private final PasswordEncoder passwordEncoder;
    private final CcmsProperties properties;

    public BootstrapInitializer(
        RoleRepository roleRepository,
        UserRepository userRepository,
        DeviceConfigurationRepository configRepository,
        PasswordEncoder passwordEncoder,
        CcmsProperties properties
    ) {
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.configRepository = configRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seedRoles();
        seedDefaultConfig();
        seedBootstrapAdminIfConfigured();
    }

    private void seedRoles() {
        List<String[]> roles = List.of(
            new String[]{"SUPER_ADMIN", "Full organization, security, configuration, and audit access"},
            new String[]{"ADMIN", "Organization device, employee, and authorized recording management"},
            new String[]{"MANAGER", "Team call and authorized recording visibility"},
            new String[]{"EMPLOYEE", "Own permitted call metadata access only"}
        );
        for (String[] pair : roles) {
            if (roleRepository.findByName(pair[0]).isEmpty()) {
                RoleEntity role = new RoleEntity();
                role.setId(UUID.randomUUID().toString());
                role.setName(pair[0]);
                role.setDescription(pair[1]);
                roleRepository.save(role);
            }
        }
    }

    private void seedDefaultConfig() {
        if (configRepository.findByDeviceUuidIsNull().isEmpty()) {
            DeviceConfigurationEntity cfg = new DeviceConfigurationEntity();
            cfg.setId(UUID.randomUUID().toString());
            cfg.setDeviceUuid(null);
            cfg.setConfigVersion("org-default-v1");
            configRepository.save(cfg);
        }
    }

    private void seedBootstrapAdminIfConfigured() {
        if (userRepository.count() > 0) return;
        String email = properties.getBootstrap().getAdminEmail();
        String password = properties.getBootstrap().getAdminPassword();
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            log.warn("No users exist and CCMS_BOOTSTRAP_ADMIN_EMAIL/PASSWORD are not set. Admin creation must be provisioned via environment variables.");
            return;
        }
        RoleEntity superAdminRole = roleRepository.findByName("SUPER_ADMIN")
            .orElseThrow(() -> new IllegalStateException("SUPER_ADMIN role missing"));
        UserEntity admin = new UserEntity();
        admin.setId(UUID.randomUUID().toString());
        admin.setEmail(email.trim().toLowerCase());
        admin.setFullName(properties.getBootstrap().getAdminName());
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setRoles(Set.of(superAdminRole));
        userRepository.save(admin);
        log.info("Provisioned initial SUPER_ADMIN account for {}", admin.getEmail());
    }
}
