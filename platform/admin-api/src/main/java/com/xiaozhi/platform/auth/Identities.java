package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Identities {
    private final JdbcTemplate db;
    private final Sessions sessions;

    Identities(JdbcTemplate db, Sessions sessions) {
        this.db = db;
        this.sessions = sessions;
    }

    @Transactional
    public Sessions.Tokens login(String provider, String subject, String unionId) {
        db.queryForObject("SELECT id FROM identity_lock WHERE id=1 FOR UPDATE", Integer.class);
        Long id = db.queryForObject("""
                SELECT MAX(user_id) FROM app_user_identity WHERE provider=? AND subject=?
                """, Long.class, provider, subject);
        Long shared = unionId == null ? null : db.queryForObject(
                "SELECT MAX(user_id) FROM app_user_identity WHERE union_id=?", Long.class, unionId);
        if (id == null) {
            id = shared;
            if (id == null) {
                db.update("INSERT INTO app_user(email) VALUES (?)", "EMAIL".equals(provider) ? subject : null);
                id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            }
            db.update("INSERT INTO app_user_identity(user_id,provider,subject,union_id) VALUES (?,?,?,?)",
                    id, provider, subject, unionId);
        } else if (unionId != null) {
            if ((shared != null && !shared.equals(id)) || db.queryForObject("""
                    SELECT COUNT(*) FROM app_user_identity WHERE user_id=? AND union_id<>?
                    """, Integer.class, id, unionId) > 0) {
                throw new ApiException(409, "IDENTITY_CONFLICT", "微信身份冲突，请联系管理员");
            }
            db.update("UPDATE app_user_identity SET union_id=? WHERE provider=? AND subject=?", unionId, provider, subject);
        }
        return sessions.start(Sessions.Realm.APP, id);
    }
}
