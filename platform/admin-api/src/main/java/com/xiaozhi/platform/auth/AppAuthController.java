package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Duration;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/app")
class AppAuthController {
    record Send(@NotBlank @Email @Size(max=254) String email) {}
    record EmailLogin(@NotBlank @Email @Size(max=254) String email, @NotNull @Pattern(regexp="[0-9]{6}") String code) {}
    record Profile(long id, String email, String nickname, String avatarUrl) {}

    private final EmailCodes codes;
    private final Identities identities;
    private final RateLimiter limits;
    private final Sessions sessions;
    private final JdbcTemplate db;

    AppAuthController(EmailCodes codes, Identities identities, RateLimiter limits, Sessions sessions, JdbcTemplate db) {
        this.codes = codes;
        this.identities = identities;
        this.limits = limits;
        this.sessions = sessions;
        this.db = db;
    }

    @PostMapping("/auth/email/send-code")
    void send(@Valid @RequestBody Send input, HttpServletRequest request) {
        codes.send(input.email().toLowerCase(Locale.ROOT), request.getRemoteAddr());
    }

    @PostMapping("/auth/email/login")
    Sessions.Tokens login(@Valid @RequestBody EmailLogin input, HttpServletRequest request) {
        String email = input.email().toLowerCase(Locale.ROOT);
        limits.check("login-ip", request.getRemoteAddr(), 30, Duration.ofMinutes(5));
        limits.check("login-email", email, 10, Duration.ofMinutes(5));
        if (!codes.consume(email, input.code())) throw ApiException.unauthorized();
        return identities.login("EMAIL", email, null);
    }

    @PostMapping("/auth/refresh")
    Sessions.Tokens refresh(@Valid @RequestBody RefreshRequest input, HttpServletRequest request) {
        limits.check("app-refresh", request.getRemoteAddr(), 60, Duration.ofMinutes(1));
        return sessions.refresh(Sessions.Realm.APP, input.refreshToken());
    }

    @PostMapping("/auth/logout")
    @SecurityRequirement(name="bearer")
    void logout(@AuthenticationPrincipal Jwt jwt) {
        sessions.logout(jwt);
    }

    @GetMapping("/me")
    @SecurityRequirement(name="bearer")
    Profile me(@AuthenticationPrincipal Jwt jwt) {
        return db.queryForObject("SELECT id,email,nickname,avatar_url FROM app_user WHERE id=?",
                (rs, i) -> new Profile(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                Long.parseLong(jwt.getSubject()));
    }
}
