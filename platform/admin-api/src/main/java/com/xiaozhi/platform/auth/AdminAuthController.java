package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.ApiException;
import com.xiaozhi.platform.Audit;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
class AdminAuthController {
    record AdminLogin(@NotBlank @Pattern(regexp="[A-Za-z0-9._-]{1,64}") String username,
                 @NotBlank @Size(max=72) String password) {}
    record Me(long id, String username, List<String> permissions) {}
    private record Admin(long id, String hash, String status) {}

    private final JdbcTemplate db;
    private final BCryptPasswordEncoder encoder;
    private final String dummyHash;
    private final Sessions sessions;
    private final RateLimiter limits;
    private final Audit audit;

    AdminAuthController(JdbcTemplate db, BCryptPasswordEncoder encoder, Sessions sessions, RateLimiter limits, Audit audit) {
        this.db = db;
        this.encoder = encoder;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
        this.sessions = sessions;
        this.limits = limits;
        this.audit = audit;
    }

    @PostMapping("/auth/login")
    Sessions.Tokens login(@Valid @RequestBody AdminLogin input, HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        limits.check("admin-ip", ip, 30, Duration.ofMinutes(5));
        limits.check("admin-account", input.username().toLowerCase(Locale.ROOT), 10, Duration.ofMinutes(5));
        Admin account = db.query("SELECT id,password_hash,status FROM admin_user WHERE username=?",
                (rs, i) -> new Admin(rs.getLong(1), rs.getString(2), rs.getString(3)), input.username())
                .stream().findFirst().orElse(null);
        if (input.password().getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(input.password(), account == null ? dummyHash : account.hash())
                || account == null || !"ACTIVE".equals(account.status())) {
            audit.admin(account == null ? null : account.id(), "LOGIN_FAILED", "ADMIN", null, ip);
            throw ApiException.unauthorized();
        }
        audit.admin(account.id(), "LOGIN", "ADMIN", account.id(), ip);
        return sessions.start(Sessions.Realm.ADMIN, account.id());
    }

    @GetMapping("/me")
    @SecurityRequirement(name="bearer")
    Me me(Authentication auth) {
        long id = Long.parseLong(auth.getName());
        return new Me(id, db.queryForObject("SELECT username FROM admin_user WHERE id=?", String.class, id),
                auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                        .filter(code -> !code.startsWith("ROLE_")).toList());
    }

    @PostMapping("/auth/refresh")
    Sessions.Tokens refresh(@Valid @RequestBody RefreshRequest input, HttpServletRequest request) {
        limits.check("admin-refresh", request.getRemoteAddr(), 60, Duration.ofMinutes(1));
        return sessions.refresh(Sessions.Realm.ADMIN, input.refreshToken());
    }

    @PostMapping("/auth/logout")
    @SecurityRequirement(name="bearer")
    void logout(@AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        sessions.logout(jwt);
        long id = Long.parseLong(jwt.getSubject());
        audit.admin(id, "LOGOUT", "ADMIN", id, request.getRemoteAddr());
    }
}
