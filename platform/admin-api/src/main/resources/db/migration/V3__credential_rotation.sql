-- During a grace period an old credential may still authenticate, but cannot be rotated twice.
ALTER TABLE device_credential ADD COLUMN rotated_at DATETIME(3) NULL;
