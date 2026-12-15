package com.xiaozhi.platform.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhi.platform.ApiError;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.core.annotation.Order;
import org.springframework.security.authorization.AuthorizationDecision;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableScheduling
@EnableMethodSecurity
@SecurityScheme(name = "bearer", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
@SecurityScheme(name = "gateway", type = SecuritySchemeType.HTTP, scheme = "bearer")
class SecurityConfiguration {
    @Bean
    @Order(1)
    SecurityFilterChain internal(HttpSecurity http, ObjectMapper json,
            @Value("${PLATFORM_INTERNAL_TOKEN:}") String token) throws Exception {
        if (!token.isEmpty() && !token.matches("[A-Za-z0-9_-]{32,256}"))
            throw new IllegalArgumentException("Invalid PLATFORM_INTERNAL_TOKEN");
        byte[] expected = digest("Bearer " + token);
        return http.securityMatcher("/internal/**")
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().access((authentication, context) -> {
                    String header = context.getRequest().getHeader("Authorization");
                    return new AuthorizationDecision(!token.isEmpty() && header != null
                            && MessageDigest.isEqual(expected, digest(header)));
                }))
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) ->
                        error(res, json, 401, "UNAUTHORIZED", "服务令牌无效")))
                .build();
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Bean
    BCryptPasswordEncoder passwords() {
        return new BCryptPasswordEncoder(12);
    }

    static String trustedOrigin(String value) {
        // Never grant credentials to opaque origins ("null") or origin patterns.
        try {
            URI origin = new URI(value);
            if (("https".equals(origin.getScheme()) || "http".equals(origin.getScheme()))
                    && origin.getHost() != null && origin.getUserInfo() == null
                    && origin.getPort() <= 65535 && origin.getPort() != 0
                    && origin.getRawQuery() == null && origin.getRawFragment() == null
                    && origin.getRawPath().isEmpty() && !value.endsWith(":")) return value;
        } catch (java.net.URISyntaxException ignored) {
            // Do not include the configured value in startup errors.
        }
        throw new IllegalArgumentException("Invalid CORS_ORIGINS");
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, Sessions sessions, JdbcTemplate db, ObjectMapper json,
            @Value("${CORS_ORIGINS:}") List<String> origins) throws Exception {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins.stream().map(SecurityConfiguration::trustedOrigin).toList());
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cors.setAllowCredentials(true);
        cors.validateAllowCredentials();
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        AuthenticationEntryPoint unauthorized = (req, res, e) ->
                error(res, json, 401, "UNAUTHORIZED", "登录信息无效或已过期");
        return http.csrf(csrf -> csrf.disable())
                .cors(c -> c.configurationSource(source))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/admin/auth/login", "/api/admin/auth/refresh",
                                "/api/app/auth/email/**", "/api/app/auth/wechat/**", "/api/app/auth/refresh").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/app/**").hasRole("APP")
                        .requestMatchers("/internal/**").denyAll()
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((req, res, ex) -> error(res, json, 403, "FORBIDDEN", "权限不足")))
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(unauthorized)
                        .jwt(j -> j.decoder(sessions::access).jwtAuthenticationConverter(jwt -> {
                            var roles = new ArrayList<SimpleGrantedAuthority>();
                            String realm = jwt.getAudience().getFirst();
                            roles.add(new SimpleGrantedAuthority("ROLE_" + realm));
                            if ("ADMIN".equals(realm)) {
                                db.queryForList("""
                                        SELECT DISTINCT p.code FROM permission p
                                        JOIN role_permission rp ON p.id=rp.permission_id
                                        JOIN admin_user_role ar ON rp.role_id=ar.role_id
                                        WHERE ar.admin_user_id=?
                                        """, String.class, Long.parseLong(jwt.getSubject()))
                                        .forEach(code -> roles.add(new SimpleGrantedAuthority(code)));
                            }
                            return new JwtAuthenticationToken(jwt, roles);
                        }))).build();
    }

    private static void error(HttpServletResponse res, ObjectMapper json, int status, String code, String message)
            throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        json.writeValue(res.getOutputStream(), new ApiError(code, message));
    }
}
