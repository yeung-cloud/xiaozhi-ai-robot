package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.Audit;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class AdminBootstrap implements ApplicationRunner {
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder encoder;
    private final String username;
    private final String password;
    private final Audit audit;

    AdminBootstrap(JdbcTemplate db, BCryptPasswordEncoder encoder, Audit audit,
            @Value("${ADMIN_BOOTSTRAP_USERNAME:}") String username,
            @Value("${ADMIN_BOOTSTRAP_PASSWORD:}") String password) {
        this.db = db;
        this.encoder = encoder;
        this.username = username;
        this.password = password;
        this.audit = audit;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        long role = db.queryForObject("SELECT id FROM role WHERE code='ADMIN' FOR UPDATE", Long.class);
        if (db.queryForObject("SELECT COUNT(*) FROM admin_user", Long.class) > 0) return;
        if (username.isBlank() && password.isEmpty()) return;
        if (!username.matches("[A-Za-z0-9._-]{1,64}") || password.strip().length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Check ADMIN_BOOTSTRAP_USERNAME and password length (12 chars to 72 bytes)");
        }
        db.update("INSERT INTO admin_user(username,password_hash) VALUES (?,?)", username, encoder.encode(password));
        long id = db.queryForObject("SELECT id FROM admin_user WHERE username=?", Long.class, username);
        db.update("INSERT INTO admin_user_role(admin_user_id,role_id) VALUES (?,?)", id, role);
        audit.admin(null, "ADMIN_BOOTSTRAP", "ADMIN", id, null);
    }
}
