CREATE TABLE admin_user (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);

CREATE TABLE role (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    code VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL
);

CREATE TABLE permission (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    code VARCHAR(100) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL
);

CREATE TABLE admin_user_role (
    admin_user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (admin_user_id, role_id),
    FOREIGN KEY (admin_user_id) REFERENCES admin_user(id),
    FOREIGN KEY (role_id) REFERENCES role(id)
);

CREATE TABLE role_permission (
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    FOREIGN KEY (role_id) REFERENCES role(id),
    FOREIGN KEY (permission_id) REFERENCES permission(id)
);

CREATE TABLE app_user (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    email VARCHAR(254) UNIQUE,
    nickname VARCHAR(100),
    avatar_url VARCHAR(1024),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);

CREATE TABLE app_user_identity (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    provider VARCHAR(16) NOT NULL,
    subject VARCHAR(254) COLLATE utf8mb4_bin NOT NULL,
    union_id VARCHAR(128) COLLATE utf8mb4_bin,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE (provider, subject),
    INDEX (union_id),
    FOREIGN KEY (user_id) REFERENCES app_user(id),
    CHECK (provider IN ('EMAIL', 'WECHAT_MP', 'WECHAT_OPEN'))
);

CREATE TABLE email_code (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    email VARCHAR(254) NOT NULL,
    code_hash BINARY(32) NOT NULL,
    purpose VARCHAR(32) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    attempts INT UNSIGNED NOT NULL DEFAULT 0,
    consumed_at DATETIME(3),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX (email, purpose, created_at),
    INDEX (expires_at)
);

-- Only device.device_id crosses the gateway boundary. All references use device.id.
CREATE TABLE device (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    device_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    serial_no VARCHAR(128),
    model VARCHAR(64) NOT NULL,
    mod_version VARCHAR(64),
    firmware_version VARCHAR(64),
    status VARCHAR(16) NOT NULL DEFAULT 'UNBOUND',
    owner_user_id BIGINT,
    nickname VARCHAR(100),
    last_seen_at DATETIME(3),
    last_ip VARCHAR(45),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (owner_user_id) REFERENCES app_user(id),
    CHECK ((status = 'UNBOUND' AND owner_user_id IS NULL)
        OR (status = 'BOUND' AND owner_user_id IS NOT NULL)
        OR status = 'DISABLED')
);

CREATE TABLE device_credential (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    token_hash BINARY(32) NOT NULL UNIQUE,
    not_before DATETIME(3) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    revoked_at DATETIME(3),
    created_by BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX (device_id, revoked_at, expires_at),
    FOREIGN KEY (device_id) REFERENCES device(id),
    FOREIGN KEY (created_by) REFERENCES admin_user(id),
    CHECK (expires_at > not_before)
);

CREATE TABLE pairing_session (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    token_hash BINARY(32) NOT NULL UNIQUE,
    short_code_hash BINARY(32) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    consumed_at DATETIME(3),
    consumed_by_user_id BIGINT,
    attempts INT UNSIGNED NOT NULL DEFAULT 0,
    created_ip VARCHAR(45),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX (short_code_hash, expires_at),
    INDEX (device_id, expires_at),
    FOREIGN KEY (device_id) REFERENCES device(id),
    FOREIGN KEY (consumed_by_user_id) REFERENCES app_user(id)
);

CREATE TABLE device_binding_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    action VARCHAR(20) NOT NULL,
    operator VARCHAR(100) NOT NULL,
    at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (device_id) REFERENCES device(id),
    FOREIGN KEY (user_id) REFERENCES app_user(id),
    CHECK (action IN ('BIND', 'UNBIND', 'FORCE_UNBIND'))
);

CREATE TABLE persona (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    owner_user_id BIGINT,
    name VARCHAR(64) NOT NULL,
    system_prompt TEXT NOT NULL,
    language VARCHAR(32),
    voice_provider VARCHAR(64),
    voice_id VARCHAR(64),
    greeting VARCHAR(512),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (owner_user_id) REFERENCES app_user(id)
);

CREATE TABLE device_config (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    version BIGINT NOT NULL,
    config_json JSON NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE (device_id, version),
    FOREIGN KEY (device_id) REFERENCES device(id),
    CHECK (version > 0)
);

CREATE TABLE asset (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    owner_user_id BIGINT,
    type VARCHAR(16) NOT NULL,
    name VARCHAR(100) NOT NULL,
    content_json JSON,
    object_key VARCHAR(512),
    sha256 BINARY(32) NOT NULL,
    size_bytes BIGINT UNSIGNED NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (owner_user_id) REFERENCES app_user(id),
    CHECK (type IN ('FACE_JSON', 'IMAGE_PACK')),
    CHECK (content_json IS NOT NULL OR object_key IS NOT NULL),
    CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'))
);

CREATE TABLE device_asset (
    device_id BIGINT NOT NULL,
    asset_id BIGINT NOT NULL,
    slot VARCHAR(32) NOT NULL,
    applied_version BIGINT NOT NULL,
    PRIMARY KEY (device_id, slot),
    FOREIGN KEY (device_id, applied_version) REFERENCES device_config(device_id, version),
    FOREIGN KEY (asset_id) REFERENCES asset(id)
);

CREATE TABLE chat_message (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    session_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    deleted_at DATETIME(3),
    INDEX (user_id, device_id, deleted_at, id),
    FOREIGN KEY (device_id) REFERENCES device(id),
    FOREIGN KEY (user_id) REFERENCES app_user(id),
    CHECK (role IN ('USER', 'ASSISTANT'))
);

CREATE TABLE audit_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    actor_type VARCHAR(32) NOT NULL,
    actor_id VARCHAR(100),
    action VARCHAR(100) NOT NULL,
    target_type VARCHAR(32) NOT NULL,
    target_id VARCHAR(100),
    detail_json JSON,
    ip VARCHAR(45),
    at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX (target_type, target_id, at),
    INDEX (actor_type, actor_id, at)
);

CREATE TABLE sys_param (
    `key` VARCHAR(128) PRIMARY KEY,
    `value` JSON NOT NULL,
    description VARCHAR(512)
);
