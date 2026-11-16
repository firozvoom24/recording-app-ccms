CREATE TABLE roles (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(32) NOT NULL UNIQUE,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE permissions (
    id VARCHAR(36) PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE users (
    id VARCHAR(36) PRIMARY KEY,
    email VARCHAR(190) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    failed_login_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMP NULL,
    deleted_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE user_roles (
    user_id VARCHAR(36) NOT NULL,
    role_id VARCHAR(36) NOT NULL,
    assigned_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_user_roles_role FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE
);

CREATE TABLE refresh_tokens (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NULL,
    device_uuid VARCHAR(36) NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    revoked_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_refresh_user ON refresh_tokens(user_id);
CREATE INDEX idx_refresh_device ON refresh_tokens(device_uuid);

CREATE TABLE employees (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NULL UNIQUE,
    employee_code VARCHAR(64) NOT NULL UNIQUE,
    full_name VARCHAR(150) NOT NULL,
    department VARCHAR(100) NULL,
    manager_id VARCHAR(36) NULL,
    phone_extension VARCHAR(32) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    deleted_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_emp_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL,
    CONSTRAINT fk_emp_manager FOREIGN KEY (manager_id) REFERENCES employees(id) ON DELETE SET NULL
);

CREATE TABLE devices (
    device_uuid VARCHAR(36) PRIMARY KEY,
    device_code VARCHAR(64) NOT NULL UNIQUE,
    manufacturer VARCHAR(100) NOT NULL,
    model VARCHAR(100) NOT NULL,
    android_version VARCHAR(32) NOT NULL,
    api_level INT NOT NULL,
    app_version VARCHAR(32) NOT NULL,
    assigned_employee_id VARCHAR(36) NULL,
    device_status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    recording_capability VARCHAR(40) NOT NULL DEFAULT 'TESTING_REQUIRED',
    consent_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    consent_policy_version VARCHAR(64) NULL,
    enrollment_date_utc BIGINT NULL,
    last_heartbeat_utc BIGINT NULL,
    last_sync_utc BIGINT NULL,
    deleted_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_device_employee FOREIGN KEY (assigned_employee_id) REFERENCES employees(id) ON DELETE SET NULL
);
CREATE INDEX idx_devices_status ON devices(device_status);
CREATE INDEX idx_devices_heartbeat ON devices(last_heartbeat_utc);

CREATE TABLE device_enrollments (
    id VARCHAR(36) PRIMARY KEY,
    device_code VARCHAR(64) NOT NULL,
    assigned_employee_id VARCHAR(36) NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at_utc BIGINT NOT NULL,
    used_at_utc BIGINT NULL,
    enrolled_device_uuid VARCHAR(36) NULL,
    created_by_user_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_enroll_emp FOREIGN KEY (assigned_employee_id) REFERENCES employees(id) ON DELETE SET NULL,
    CONSTRAINT fk_enroll_creator FOREIGN KEY (created_by_user_id) REFERENCES users(id)
);

CREATE TABLE device_heartbeats (
    id VARCHAR(36) PRIMARY KEY,
    device_uuid VARCHAR(36) NOT NULL,
    battery_level INT NOT NULL,
    network_type VARCHAR(32) NOT NULL,
    available_storage_bytes BIGINT NOT NULL,
    app_version VARCHAR(32) NOT NULL,
    android_version VARCHAR(32) NOT NULL,
    recording_capability VARCHAR(40) NOT NULL,
    pending_upload_count INT NOT NULL,
    last_successful_sync_utc BIGINT NULL,
    recorded_at_utc BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_hb_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid) ON DELETE CASCADE
);
CREATE INDEX idx_hb_device_time ON device_heartbeats(device_uuid, recorded_at_utc);

CREATE TABLE device_configurations (
    id VARCHAR(36) PRIMARY KEY,
    device_uuid VARCHAR(36) NULL UNIQUE,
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
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_cfg_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid) ON DELETE CASCADE
);

CREATE TABLE calls (
    call_uuid VARCHAR(36) PRIMARY KEY,
    device_uuid VARCHAR(36) NOT NULL,
    employee_id VARCHAR(36) NULL,
    phone_number VARCHAR(64) NULL,
    direction VARCHAR(16) NOT NULL,
    call_state VARCHAR(24) NOT NULL,
    call_start_utc BIGINT NOT NULL,
    call_answer_utc BIGINT NULL,
    call_end_utc BIGINT NULL,
    ring_duration_ms BIGINT NOT NULL DEFAULT 0,
    connected_duration_ms BIGINT NOT NULL DEFAULT 0,
    sim_slot_index INT NULL,
    recording_status VARCHAR(32) NOT NULL,
    recording_uuid VARCHAR(36) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_call_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid),
    CONSTRAINT fk_call_employee FOREIGN KEY (employee_id) REFERENCES employees(id) ON DELETE SET NULL
);
CREATE INDEX idx_calls_device_start ON calls(device_uuid, call_start_utc);
CREATE INDEX idx_calls_emp_start ON calls(employee_id, call_start_utc);

CREATE TABLE recordings (
    recording_uuid VARCHAR(36) PRIMARY KEY,
    call_uuid VARCHAR(36) NOT NULL UNIQUE,
    device_uuid VARCHAR(36) NOT NULL,
    mime_type VARCHAR(64) NOT NULL,
    audio_source_used VARCHAR(32) NOT NULL,
    capability_state VARCHAR(40) NOT NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    file_size_bytes BIGINT NOT NULL DEFAULT 0,
    sha256_checksum VARCHAR(64) NULL,
    encryption_algorithm VARCHAR(64) NOT NULL,
    blob_container VARCHAR(128) NULL,
    blob_path VARCHAR(512) NULL,
    status VARCHAR(32) NOT NULL,
    failure_reason TEXT NULL,
    legal_hold BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_rec_call FOREIGN KEY (call_uuid) REFERENCES calls(call_uuid) ON DELETE CASCADE,
    CONSTRAINT fk_rec_device FOREIGN KEY (device_uuid) REFERENCES devices(device_uuid)
);
CREATE INDEX idx_rec_status ON recordings(status);

CREATE TABLE recording_uploads (
    id VARCHAR(36) PRIMARY KEY,
    recording_uuid VARCHAR(36) NOT NULL,
    blob_path VARCHAR(512) NOT NULL,
    upload_status VARCHAR(32) NOT NULL,
    expected_sha256 VARCHAR(64) NOT NULL,
    verified_sha256 VARCHAR(64) NULL,
    expires_at_utc BIGINT NOT NULL,
    completed_at_utc BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_upload_rec FOREIGN KEY (recording_uuid) REFERENCES recordings(recording_uuid) ON DELETE CASCADE
);

CREATE TABLE audit_logs (
    id VARCHAR(36) PRIMARY KEY,
    actor_type VARCHAR(32) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(64) NULL,
    correlation_id VARCHAR(36) NULL,
    ip_address VARCHAR(45) NULL,
    details_json TEXT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_audit_created ON audit_logs(created_at);
CREATE INDEX idx_audit_action ON audit_logs(action);

CREATE TABLE organization_settings (
    setting_key VARCHAR(64) PRIMARY KEY,
    setting_value TEXT NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
