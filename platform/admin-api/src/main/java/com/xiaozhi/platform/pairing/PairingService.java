package com.xiaozhi.platform.pairing;

import com.xiaozhi.platform.ApiException;
import com.xiaozhi.platform.Audit;
import com.xiaozhi.platform.auth.RateLimiter;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PairingService {
    record Ticket(String qrUrl, String shortCode, long expiresAt) {}
    record Preview(String model, String suffix, String status) {}
    record OwnedDevice(String deviceId, String model, String nickname, boolean online) {}
    record OwnedPage(List<OwnedDevice> items, long total, int page, int size) {}
    record BindingStatus(String status) {}
    private record Device(long id, String deviceId, String model, String status, Long owner) {}
    private record Candidate(long id, long deviceId) {}
    private record Session(byte[] hash, boolean expired, boolean consumed, int attempts) {}

    private final JdbcTemplate db;
    private final RateLimiter limits;
    private final Audit audit;
    private final SecureRandom random = new SecureRandom();
    private final String domain;
    private final SecretKeySpec key;

    PairingService(JdbcTemplate db, RateLimiter limits, Audit audit,
                   @Value("${APP_DOMAIN:}") String domain, @Value("${PAIRING_SECRET:}") String secret) {
        this.db = db;
        this.limits = limits;
        this.audit = audit;
        if (!domain.isEmpty() && !domain.matches("(?=.{1,253}$)[A-Za-z0-9-]+([.][A-Za-z0-9-]+)*"))
            throw new IllegalArgumentException("Invalid APP_DOMAIN");
        this.domain = domain;
        if (!secret.isEmpty() && secret.strip().length() < 32)
            throw new IllegalArgumentException("Invalid PAIRING_SECRET");
        key = secret.isEmpty() ? null : new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private byte[] digest(String value) {
        if (key == null || domain.isEmpty())
            throw new ApiException(503, "PAIRING_NOT_CONFIGURED", "配对服务尚未配置");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(value.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private Device lock(Object id) {
        String column = id instanceof String ? "device_id" : "id";
        return db.query("SELECT id,device_id,model,status,owner_user_id FROM device WHERE " + column + "=? FOR UPDATE",
                (rs, i) -> new Device(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getObject(5, Long.class)), id)
                .stream().findFirst().orElseThrow(this::missing);
    }

    private ApiException missing() {
        return new ApiException(404, "DEVICE_NOT_FOUND", "设备不存在");
    }

    private ApiException invalid() {
        return new ApiException(400, "PAIRING_INVALID", "配对码无效或已失效，请刷新设备上的配对码");
    }

    private void requireUnbound(Device device) {
        if ("DISABLED".equals(device.status())) throw new ApiException(409, "DEVICE_DISABLED", "设备已禁用");
        if (device.owner() != null) throw new ApiException(409, "DEVICE_BOUND", "设备已绑定，请先解绑");
    }

    private void invalidate(long id) {
        db.update("UPDATE pairing_session SET consumed_at=NOW(3) WHERE device_id=? AND consumed_at IS NULL", id);
    }

    @Transactional
    public Ticket create(String deviceId, String ip) {
        limits.check("pair-create", deviceId, 10, Duration.ofMinutes(1));
        Device device = lock(deviceId);
        requireUnbound(device);
        // Serialize allocation before taking the first consistent read. Reserve even replaced codes until expiry.
        String value = db.queryForObject("""
                SELECT `value` FROM sys_param WHERE `key`='pairing.ttlSeconds' FOR UPDATE
                """, String.class);
        if (value == null || !value.matches("[1-9][0-9]{0,3}") || Integer.parseInt(value)>3600)
            throw new ApiException(503, "PAIRING_TTL_INVALID", "配对时限配置错误");
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        for (int i = 0; i < 20; i++) {
            String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
            byte[] hash = digest("code:" + code);
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM pairing_session WHERE short_code_hash=? AND expires_at>NOW(3)
                    """, Integer.class, hash) != 0) continue;
            invalidate(device.id());
            db.update("""
                    INSERT INTO pairing_session(device_id,token_hash,short_code_hash,expires_at,created_ip)
                    VALUES (?,?,?,DATE_ADD(NOW(3), INTERVAL ? SECOND),?)
                    """, device.id(), digest("token:" + token), hash, Integer.parseInt(value), ip);
            long expiresAt = db.queryForObject("""
                    SELECT UNIX_TIMESTAMP(expires_at)*1000 FROM pairing_session WHERE id=LAST_INSERT_ID()
                    """, Long.class);
            return new Ticket("https://" + domain + "/bind?t=" + token, code, expiresAt);
        }
        throw new ApiException(503, "PAIRING_BUSY", "配对服务繁忙，请稍后重试");
    }

    @Transactional
    public Preview verify(PairingController.Proof proof, long user, String ip, boolean confirm) {
        boolean shortCode = proof.shortCode() != null;
        if (shortCode == (proof.token() != null)) throw invalid();
        String operation = shortCode ? "pair-code" : "pair-token";
        int limit = shortCode ? 5 : 30;
        limits.check(operation + "-user", Long.toString(user), limit, Duration.ofMinutes(10));
        limits.check(operation + "-ip", ip, limit, Duration.ofMinutes(10));
        String column = shortCode ? "short_code_hash" : "token_hash";
        byte[] hash = digest(shortCode ? "code:" + proof.shortCode() : "token:" + proof.token());

        // The initial index lookup is only a hint. Always lock device first, then re-read the session.
        Candidate candidate = db.query("SELECT id,device_id FROM pairing_session WHERE " + column +
                        "=? ORDER BY id DESC LIMIT 1", (rs, i) -> new Candidate(rs.getLong(1), rs.getLong(2)), hash)
                .stream().findFirst().orElseThrow(this::invalid);
        Device device = lock(candidate.deviceId());
        Session session = db.query("SELECT " + column + ", expires_at<=NOW(3), consumed_at IS NOT NULL, attempts " +
                        "FROM pairing_session WHERE id=? AND device_id=? FOR UPDATE",
                (rs, i) -> new Session(rs.getBytes(1), rs.getBoolean(2), rs.getBoolean(3), rs.getInt(4)),
                candidate.id(), device.id()).stream().findFirst().orElseThrow(this::invalid);
        if (!MessageDigest.isEqual(session.hash(), hash) || session.expired()) throw invalid();
        requireUnbound(device);
        if (session.consumed() || session.attempts() >= 5) throw invalid();
        if (shortCode) {
            db.update("UPDATE pairing_session SET attempts=attempts+1 WHERE id=?", candidate.id());
            if (!confirm && session.attempts() == 4) {
                invalidate(device.id());
                return null; // Commit exhaustion before the controller reports the error.
            }
        }
        if (confirm) {
            if (db.update("""
                    UPDATE pairing_session SET consumed_at=NOW(3), consumed_by_user_id=?
                    WHERE id=? AND consumed_at IS NULL AND expires_at>NOW(3)
                    """, user, candidate.id()) != 1) throw invalid();
            db.update("UPDATE device SET owner_user_id=?,status='BOUND' WHERE id=?", user, device.id());
            history(device.id(), user, "BIND", "APP", user, ip);
        }
        String id = device.deviceId();
        return new Preview(device.model(), id.substring(Math.max(0, id.length() - 4)), confirm ? "BOUND" : "UNBOUND");
    }

    @Transactional
    public void unbind(String deviceId, long user, String ip) {
        Device device = lock(deviceId);
        if (!Objects.equals(device.owner(), user)) throw missing();
        release(device, "UNBIND", "APP", user, ip);
    }

    @Transactional
    public void forceUnbind(long id, Long ownerId, long admin, String ip) {
        Device device = lock(id);
        if (device.owner() == null) throw new ApiException(409, "DEVICE_UNBOUND", "设备尚未绑定");
        if (ownerId != null && !ownerId.equals(device.owner()))
            throw new ApiException(409,"OWNER_CHANGED","绑定关系已变更，请刷新后重试");
        release(device, "FORCE_UNBIND", "ADMIN", admin, ip);
    }

    private void release(Device device, String action, String realm, long actor, String ip) {
        long id = device.id();
        invalidate(id);
        db.update("DELETE FROM device_asset WHERE device_id=?", id);
        db.update("DELETE FROM device_config WHERE device_id=?", id);
        db.update("""
                UPDATE device SET owner_user_id=NULL, nickname=NULL, config_version=config_version+1, status=IF(status='DISABLED','DISABLED','UNBOUND')
                WHERE id=?
                """, id);
        history(id, device.owner(), action, realm, actor, ip);
    }

    private void history(long id, long user, String action, String realm, long actor, String ip) {
        db.update("INSERT INTO device_binding_history(device_id,user_id,action,operator) VALUES (?,?,?,?)",
                id, user, action, realm + ":" + actor);
        audit.record(realm, actor, action, "DEVICE", id, ip);
    }

    BindingStatus status(String deviceId) {
        return db.query("SELECT status FROM device WHERE device_id=?", (rs,i) -> new BindingStatus(rs.getString(1)), deviceId)
                .stream().findFirst().orElseThrow(this::missing);
    }

    record Detail(String deviceId, String model, String nickname, boolean online, String status,
                  String modVersion, String firmwareVersion, java.time.Instant lastSeenAt, long version) {}

    Detail detail(String deviceId, long user) {
        return db.query("""
                SELECT device_id,model,nickname,online_until>NOW(3),status,mod_version,firmware_version,last_seen_at,config_version
                FROM device WHERE device_id=? AND owner_user_id=?
                """,(rs,i) -> new Detail(rs.getString(1),rs.getString(2),rs.getString(3),rs.getBoolean(4),
                rs.getString(5),rs.getString(6),rs.getString(7),rs.getTimestamp(8)==null ? null : rs.getTimestamp(8).toInstant(),
                rs.getLong(9)),deviceId,user).stream().findFirst().orElseThrow(this::missing);
    }

    @Transactional(readOnly=true)
    public OwnedPage devices(long user, int page, int size) {
        var items = db.query("""
                SELECT device_id,model,nickname,online_until>NOW(3) FROM device WHERE owner_user_id=?
                ORDER BY id DESC LIMIT ? OFFSET ?
                """, (rs,i) -> new OwnedDevice(rs.getString(1),rs.getString(2),rs.getString(3),rs.getBoolean(4)),
                user, size, (long)(page - 1) * size);
        long total = db.queryForObject("SELECT COUNT(*) FROM device WHERE owner_user_id=?", Long.class, user);
        return new OwnedPage(items, total, page, size);
    }
}
