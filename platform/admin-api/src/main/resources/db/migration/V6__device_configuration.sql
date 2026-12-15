ALTER TABLE device
    ADD COLUMN config_version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN max_control_bytes INT NOT NULL DEFAULT 2048,
    ADD CONSTRAINT device_control_limit CHECK (max_control_bytes BETWEEN 512 AND 2048);

UPDATE device d SET config_version =
    COALESCE((SELECT MAX(c.version) FROM device_config c WHERE c.device_id=d.id), 0);
