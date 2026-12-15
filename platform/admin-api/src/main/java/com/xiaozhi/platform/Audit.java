package com.xiaozhi.platform;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class Audit {
    private final JdbcTemplate db;

    public Audit(JdbcTemplate db) {
        this.db = db;
    }

    public void admin(Long actor, String action, String type, Long target, String ip) {
        record("ADMIN", actor, action, type, target, ip);
    }

    public void record(String realm, Long actor, String action, String type, Long target, String ip) {
        db.update("""
                INSERT INTO audit_log(actor_type,actor_id,action,target_type,target_id,ip)
                VALUES (?,?,?,?,?,?)
                """, realm, actor, action, type, target, ip);
    }
}
