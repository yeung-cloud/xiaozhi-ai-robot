package com.xiaozhi.platform.device;

import com.xiaozhi.platform.ApiException;
import com.xiaozhi.platform.Audit;
import com.xiaozhi.platform.device.DeviceMapper.Credential;
import com.xiaozhi.platform.device.DeviceMapper.Device;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DeviceService {
    record Page<T>(List<T> items, long total, int page, int size) {}
    record Issued(Credential credential, String token) {}
    record Operator(long id, String ip) {}

    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;
    private final DeviceMapper mapper;
    private final Audit audit;

    DeviceService(JdbcTemplate db, DeviceMapper mapper, Audit audit) {
        this.db = db;
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional(readOnly=true)
    public Page<Device> list(String q, String status, int page, int size) {
        var rows = mapper.list(q, status, size, (long)(page - 1) * size);
        return new Page<>(rows, mapper.count(q, status), page, size);
    }

    Device get(long id) {
        Device device = mapper.find(id);
        if (device == null) throw missing();
        return device;
    }

    private ApiException missing() {
        return new ApiException(404, "DEVICE_NOT_FOUND", "设备不存在");
    }

    // All mutations of existing devices take this lock before reading credential state.
    private String lock(long id) {
        return db.queryForList("SELECT status FROM device WHERE id=? FOR UPDATE", String.class, id)
                .stream().findFirst().orElseThrow(this::missing);
    }

    @Transactional
    public List<Device> register(List<DeviceController.Registration> rows, Operator actor) {
        return rows.stream().map(row -> {
            try {
                db.update("INSERT INTO device(device_id,serial_no,model) VALUES (?,?,?)",
                        row.deviceId(), row.serialNo(), row.model());
            } catch (DuplicateKeyException ex) {
                throw new ApiException(409, "DUPLICATE_DEVICE", "设备 ID 重复：" + row.deviceId());
            }
            long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            audit.admin(actor.id(), "DEVICE_REGISTER", "DEVICE", id, actor.ip());
            return get(id);
        }).toList();
    }

    @Transactional
    public Device update(long id, DeviceController.Metadata data, Operator actor) {
        lock(id);
        db.update("UPDATE device SET model=?,serial_no=? WHERE id=?", data.model(), data.serialNo(), id);
        audit.admin(actor.id(), "DEVICE_UPDATE", "DEVICE", id, actor.ip());
        return get(id);
    }

    @Transactional
    public void remove(long id, Operator actor) {
        var inUse = new ApiException(409, "DEVICE_IN_USE", "只能删除未绑定且没有关联记录的设备");
        if (!"UNBOUND".equals(lock(id))) throw inUse;
        try {
            db.update("DELETE FROM device WHERE id=?", id);
        } catch (DataIntegrityViolationException ex) {
            // Foreign keys protect historical data, including already revoked credentials.
            throw inUse;
        }
        audit.admin(actor.id(), "DEVICE_REMOVE", "DEVICE", id, actor.ip());
    }

    @Transactional(readOnly=true)
    public Page<Credential> credentials(long id, int page, int size) {
        get(id);
        return new Page<>(mapper.credentials(id, size, (long)(page - 1) * size),
                mapper.credentialCount(id), page, size);
    }

    private Credential require(long id, long cid) {
        var credential = mapper.credential(id, cid);
        if (credential == null) throw new ApiException(404, "CREDENTIAL_NOT_FOUND", "设备凭证不存在");
        return credential;
    }

    @Transactional
    public void revoke(long id, long cid, Operator actor) {
        lock(id);
        if (require(id, cid).revokedAt() != null) return;
        db.update("UPDATE device_credential SET revoked_at=NOW(3) WHERE device_id=? AND id=?", id, cid);
        audit.admin(actor.id(), "CREDENTIAL_REVOKE", "CREDENTIAL", cid, actor.ip());
    }

    @Transactional
    public Issued issue(long id, Long previous, int days, int grace, Operator actor) {
        if ("DISABLED".equals(lock(id))) {
            throw new ApiException(409, "DEVICE_DISABLED", "设备已禁用");
        }
        if (previous != null) {
            if (!"ACTIVE".equals(require(id, previous).status())) {
                throw new ApiException(409, "INACTIVE_CREDENTIAL", "只能轮换当前有效且未轮换的凭证");
            }
            if (grace == 0) {
                db.update("""
                        UPDATE device_credential SET revoked_at=NOW(3),rotated_at=NOW(3) WHERE device_id=? AND id=?
                        """, id, previous);
            } else {
                db.update("""
                        UPDATE device_credential SET rotated_at=NOW(3),
                        expires_at=LEAST(expires_at, DATE_ADD(NOW(3),INTERVAL ? SECOND)) WHERE device_id=? AND id=?
                        """, grace, id, previous);
            }
            audit.admin(actor.id(), "CREDENTIAL_ROTATE", "CREDENTIAL", previous, actor.ip());
        }
        // The existing gateway accepts up to four credentials including those being retired.
        if (db.queryForObject("""
                SELECT COUNT(*) FROM device_credential WHERE device_id=? AND revoked_at IS NULL AND expires_at>NOW(3)
                """, Integer.class, id) >= 4) {
            throw new ApiException(409, "CREDENTIAL_LIMIT", "最多保留 4 份有效凭证，请吊销旧凭证或立即轮换");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("""
                INSERT INTO device_credential(device_id,token_hash,not_before,expires_at,created_by)
                VALUES (?,?,NOW(3),DATE_ADD(NOW(3),INTERVAL ? DAY),?)
                """, id, hash(token), days, actor.id());
        long cid = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        audit.admin(actor.id(), "CREDENTIAL_ISSUE", "CREDENTIAL", cid, actor.ip());
        return new Issued(require(id, cid), token);
    }

    private byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
