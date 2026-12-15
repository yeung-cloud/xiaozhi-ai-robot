package com.xiaozhi.platform.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class EmailCodes {
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;
    private final CodeDelivery delivery;
    private final RateLimiter limits;
    private final JdbcTemplate db;

    EmailCodes(@Value("${JWT_SECRET}") String secret, CodeDelivery delivery, RateLimiter limits, JdbcTemplate db) {
        key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.delivery = delivery;
        this.limits = limits;
        this.db = db;
    }

    private byte[] digest(String email, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(("email-login:" + email + ":" + code).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public void send(String email, String ip) {
        limits.check("mail-ip", ip, 30, Duration.ofMinutes(10));
        limits.check("mail-gap", email, 1, Duration.ofSeconds(60));
        limits.check("mail-day", email, 10, Duration.ofDays(1));
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        db.update("UPDATE email_code SET consumed_at=NOW(3) WHERE email=? AND purpose='LOGIN' AND consumed_at IS NULL", email);
        db.update("""
                INSERT INTO email_code(email,code_hash,purpose,expires_at)
                VALUES (?,?,'LOGIN',DATE_ADD(NOW(3), INTERVAL 10 MINUTE))
                """, email, digest(email, code));
        delivery.send(email, code);
    }

    // Return failure normally so failed attempts commit before the controller responds with 401.
    @Transactional
    public boolean consume(String email, String code) {
        return db.query("""
                SELECT id,code_hash FROM email_code WHERE email=? AND purpose='LOGIN'
                AND consumed_at IS NULL AND attempts<5 AND expires_at>NOW(3)
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """, rs -> {
            if (!rs.next()) return false;
            long id = rs.getLong(1);
            if (!MessageDigest.isEqual(rs.getBytes(2), digest(email, code))) {
                db.update("""
                        UPDATE email_code SET consumed_at=IF(attempts>=4,NOW(3),NULL),attempts=attempts+1 WHERE id=?
                        """, id);
                return false;
            }
            db.update("UPDATE email_code SET consumed_at=NOW(3) WHERE id=?", id);
            return true;
        }, email);
    }
}
