package com.xiaozhi.platform.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.xiaozhi.platform.ApiException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Sessions {
    enum Realm { ADMIN, APP }
    record Tokens(String accessToken, String refreshToken, long expiresIn) {}

    private final JdbcTemplate db;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private static final Duration ACCESS = Duration.ofMinutes(15);
    private static final Duration REFRESH = Duration.ofDays(7);

    Sessions(JdbcTemplate db, @Value("${JWT_SECRET}") String secret) {
        this.db = db;
        if (secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("JWT_SECRET requires at least 32 bytes");
        }
        SecretKey key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }

    @Transactional
    public Tokens start(Realm realm, long actor) {
        // Serialize APP session creation with bans so an unban never revives a pre-ban token.
        if (realm == Realm.APP) {
            if (db.queryForList("SELECT id FROM app_user WHERE id=? AND status='ACTIVE' FOR UPDATE",
                    Long.class,actor).isEmpty()) throw ApiException.unauthorized();
        } else if (!active(realm, actor)) throw ApiException.unauthorized();
        String sid = UUID.randomUUID().toString();
        String nonce = UUID.randomUUID().toString();
        Instant expiry = Instant.now().plus(REFRESH);
        db.update("INSERT INTO auth_session(id,realm,actor_id,refresh_id,expires_at) VALUES (?,?,?,?,?)",
                sid, realm.name(), actor, nonce, Timestamp.from(expiry));
        return issue(realm, actor, sid, nonce, expiry);
    }

    private Tokens issue(Realm realm, long actor, String sid, String nonce, Instant expiry) {
        Instant now = Instant.now();
        Instant end = now.plus(ACCESS).isBefore(expiry) ? now.plus(ACCESS) : expiry;
        return new Tokens(sign(realm, actor, sid, "access", UUID.randomUUID().toString(), now, end),
                sign(realm, actor, sid, "refresh", nonce, now, expiry), end.getEpochSecond() - now.getEpochSecond());
    }

    private String sign(Realm realm, long actor, String sid, String kind, String id, Instant now, Instant expiry) {
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        var claims = JwtClaimsSet.builder().subject(Long.toString(actor)).id(id).issuedAt(now).expiresAt(expiry)
                .audience(List.of(realm.name())).claim("sid", sid).claim("kind", kind).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private boolean active(Realm realm, long actor) {
        String table = realm == Realm.ADMIN ? "admin_user" : "app_user";
        return db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=? AND status='ACTIVE'",
                Integer.class, actor) == 1;
    }

    Jwt access(String token) {
        Jwt jwt = decoder.decode(token);
        Realm realm = Realm.valueOf(jwt.getAudience().getFirst());
        long actor = Long.parseLong(jwt.getSubject());
        if (!"access".equals(jwt.getClaimAsString("kind")) || !jwt.getExpiresAt().isAfter(Instant.now())
                || db.queryForObject("""
                        SELECT COUNT(*) FROM auth_session WHERE id=? AND realm=? AND actor_id=? AND expires_at>NOW(3)
                        """, Integer.class, jwt.getClaimAsString("sid"), realm.name(), actor) != 1
                || !active(realm, actor)) throw new BadJwtException("Invalid access token");
        return jwt;
    }

    @Transactional
    public Tokens refresh(Realm realm, String token) {
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException e) {
            throw ApiException.unauthorized();
        }
        if (!"refresh".equals(jwt.getClaimAsString("kind")) || !jwt.getAudience().equals(List.of(realm.name()))
                || !jwt.getExpiresAt().isAfter(Instant.now())) throw ApiException.unauthorized();
        long actor = Long.parseLong(jwt.getSubject());
        String sid = jwt.getClaimAsString("sid");
        String nonce = UUID.randomUUID().toString();
        if (!active(realm, actor) || db.update("""
                UPDATE auth_session SET refresh_id=?
                WHERE id=? AND realm=? AND actor_id=? AND refresh_id=? AND expires_at>NOW(3)
                """, nonce, sid, realm.name(), actor, jwt.getId()) != 1) throw ApiException.unauthorized();
        return issue(realm, actor, sid, nonce, jwt.getExpiresAt());
    }

    void logout(Jwt jwt) {
        db.update("DELETE FROM auth_session WHERE id=?", jwt.getClaimAsString("sid"));
    }

    @Scheduled(fixedDelay = 3600000)
    void cleanup() {
        db.update("DELETE FROM auth_session WHERE expires_at < NOW(3)");
        db.update("DELETE FROM email_code WHERE expires_at < NOW(3)");
    }
}
