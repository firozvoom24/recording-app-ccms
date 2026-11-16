-- CCMS Normalized MySQL 8.0 Schema (Flyway V1)
-- Covers all 15 required enterprise tables with UUID PKs, FKs, UTC timestamps, and soft deletes.

CREATE TABLE roles (
    id CHAR(36) PRIMARY KEY,
    name VARCHAR(32) NOT NULL UNIQUE, -- SUPER_ADMIN, ADMIN, MANAGER, EMPLOYEE
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE permissions (
    id CHAR(36) PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE users (
    id CHAR(36) PRIMARY KEY,
    email VARCHAR(190) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    failed_login_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMP(3) NULL,
    deleted_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE user_roles (
    user_id CHAR(36) NOT NULL,
    role_id CHAR(36) NOT NULL,
    assigned_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_user_roles_role FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE refresh_tokens (
    id CHAR(36) PRIMARY KEY,
    user_id CHAR(36) NULL,
    device_uuid CHAR(36) NULL,
    token_hash CHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP(3) NOT NULL,
    revoked_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_refresh_user (user_id),
    INDEX idx_refresh_device (device_uuid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE employees (
    id CHAR(36) PRIMARY KEY,
    user_id CHAR(36) NULL UNIQUE,
    employee_code VARCHAR(64) NOT NULL UNIQUE,
    full_name VARCHAR(150) NOT NULL,
    department VARCHAR(100) NULL,
    manager_id CHAR(36) NULL,
    phone_extension VARCHAR(32) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    deleted_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_emp_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL,
    CONSTRAINT fk_emp_manager FOREIGN KEY (manager_id) REFERENCES employees(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE devices (
    device_uuid CHAR(36) PRIMARY KEY,
    device_code VARCHAR(64) NOT NULL UNIQUE,
    manufacturer VARCHAR(100) NOT NULL,
    model VARCHAR(100) NOT NULL,
    android_version VARCHAR(32) NOT NULL,
    api_level INT NOT NULL,
    app_version VARCHAR(32) NOT NULL,
    assigned_employee_id CHAR(36) NULL,
    device_status VARCHAR(32) NOT NULL DEFAULT 'PENDING_ENROLLMENT',
    recording_capability VARCHAR(40) NOT NULL DEFAULT 'TESTING_REQUIRED',
    enrollment_date_utc TIMESTAMP(3) NULL,
    last_heartbeat_utc TIMESTAMP(3) NULL,
    last_sync_utc TIMESTAMP(3) NULL,
    deleted_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_device_employee FOREIGN KEY (assigned_employee_id) REFERENCES employees(id) ON DELETE SET NULL,
    INDEX idx_devices_status (device_status),
    INDEX idx_devices_heartbeat (last_heartbeat_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE device_enrollments (
    id CHAR(36) PRIMARY KEY,
    device_code VARCHAR(64) NOT NULL,
    assigned_employee_id CHAR(36) NULL,
    token_hash CHAR(64) NOT NULL UNIQUE,
    expires_at_utc TIMESTAMP(3) NOT NULL,
    used_at_utc TIMESTAMP(3) NULL,
    enrolled_device_uuid CHAR(36) NULL,
    created_by_user_id CHAR(36) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_enroll_emp FOREIGN KEY (assigned_employee_id) REFERENCES employees(id) ON DELETE SET NULL,
    CONSTRAINT fk_enroll_creator FOREIGN KEY (created_by_user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE device_heartbeats (
    id CHAR(36) PRIMARY KEY,
    device_uuid CHAR(36) NOT NULL,
    battery_level INT NOT NULL,
    network_type VARCHAR(32) NOT NULL,
    available_storage_bytes BIGINT NOT NULL,
    app_version VARCHAR(32) NOT NULL,
    android_version VARCHAR(32) NOT NULL,
    recording_capability VARCHAR(40) NOT NULL,
    pending_upload_count INT NOT NULL,
    recorded_at_utc TIMESTAMP(3) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_hb_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid) ON DELETE CASCADE,
    INDEX idx_hb_device_time (device_uuid, recorded_at_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE device_configurations (
    id CHAR(36) PRIMARY KEY,
    device_uuid CHAR(36) NULL UNIQUE, -- NULL = organization default
    sync_interval_minutes INT NOT NULL DEFAULT 15,
    recording_eligibility_policy VARCHAR(32) NOT NULL DEFAULT 'ALL_ELIGIBLE',
    max_local_storage_mb INT NOT NULL DEFAULT 1024,
    local_retention_days INT NOT NULL DEFAULT 7,
    wifi_only_upload BOOLEAN NOT NULL DEFAULT FALSE,
    require_charging_for_upload BOOLEAN NOT NULL DEFAULT FALSE,
    device_active BOOLEAN NOT NULL DEFAULT TRUE,
    legal_hold_active BOOLEAN NOT NULL DEFAULT FALSE,
    caller_notice_required BOOLEAN NOT NULL DEFAULT TRUE,
    config_version VARCHAR(64) NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_cfg_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE calls (
    call_uuid CHAR(36) PRIMARY KEY,
    device_uuid CHAR(36) NOT NULL,
    employee_id CHAR(36) NULL,
    phone_number VARCHAR(64) NULL,
    direction VARCHAR(16) NOT NULL, -- INCOMING, OUTGOING
    call_state VARCHAR(24) NOT NULL, -- RINGING, ANSWERED, COMPLETED, MISSED, REJECTED, INTERRUPTED
    call_start_utc TIMESTAMP(3) NOT NULL,
    call_answer_utc TIMESTAMP(3) NULL,
    call_end_utc TIMESTAMP(3) NULL,
    ring_duration_ms BIGINT NOT NULL DEFAULT 0,
    connected_duration_ms BIGINT NOT NULL DEFAULT 0,
    sim_slot_index INT NULL,
    recording_status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_call_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid),
    CONSTRAINT fk_call_employee FOREIGN KEY (employee_id) REFERENCES employees(id) ON DELETE SET NULL,
    INDEX idx_calls_device_start (device_uuid, call_start_utc),
    INDEX idx_calls_emp_start (employee_id, call_start_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE recordings (
    recording_uuid CHAR(36) PRIMARY KEY,
    call_uuid CHAR(36) NOT NULL UNIQUE,
    device_uuid CHAR(36) NOT NULL,
    mime_type VARCHAR(64) NOT NULL,
    audio_source_used VARCHAR(32) NOT NULL,
    capability_state VARCHAR(40) NOT NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    file_size_bytes BIGINT NOT NULL DEFAULT 0,
    sha256_checksum CHAR(64) NULL,
    encryption_algorithm VARCHAR(64) NOT NULL,
    blob_container VARCHAR(128) NULL,
    blob_path VARCHAR(512) NULL,
    status VARCHAR(32) NOT NULL,
    failure_reason TEXT NULL,
    legal_hold BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_rec_call FOREIGN KEY (call_uuid) REFERENCES calls(call_uuid) ON DELETE CASCADE,
    CONSTRAINT fk_rec_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid),
    INDEX idx_rec_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE recording_uploads (
    id CHAR(36) PRIMARY KEY,
    recording_uuid CHAR(36) NOT NULL,
    blob_path VARCHAR(512) NOT NULL,
    upload_status VARCHAR(32) NOT NULL, -- AUTHORIZED, COMPLETED, CHECKSUM_FAILED, EXPIRED
    expected_sha256 CHAR(64) NOT NULL,
    verified_sha256 CHAR(64) NULL,
    expires_at_utc TIMESTAMP(3) NOT NULL,
    completed_at_utc TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_upload_rec FOREIGN KEY (recording_uuid) REFERENCES recordings(recording_uuid) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE audit_logs (
    id CHAR(36) PRIMARY KEY,
    actor_type VARCHAR(32) NOT NULL, -- USER, DEVICE, SYSTEM
    actor_id VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(64) NULL,
    correlation_id CHAR(36) NULL,
    ip_address VARCHAR(45) NULL,
    details JSON NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_audit_created (created_at),
    INDEX idx_audit_action (action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE organization_settings (
    setting_key VARCHAR(64) PRIMARY KEY,
    setting_value TEXT NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
