INSERT INTO role (code, name) VALUES ('ADMIN', '平台管理员'), ('VIEWER', '设备观察员');
INSERT INTO permission (code, name) VALUES
    ('device:read', '查看设备'), ('device:write', '管理设备'), ('credential:write', '管理设备凭证');
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p WHERE r.code='ADMIN' OR p.code='device:read';

CREATE TABLE auth_session (
    id CHAR(36) PRIMARY KEY,
    realm VARCHAR(8) NOT NULL,
    actor_id BIGINT NOT NULL,
    refresh_id CHAR(36) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    INDEX (expires_at),
    INDEX (realm, actor_id)
);

-- Serialize initial identity creation even when two different openids share a unionid.
CREATE TABLE identity_lock (id INT PRIMARY KEY);
INSERT INTO identity_lock VALUES (1);
