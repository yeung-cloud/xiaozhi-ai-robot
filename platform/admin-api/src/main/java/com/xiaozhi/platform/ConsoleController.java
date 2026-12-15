package com.xiaozhi.platform;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
@SecurityRequirement(name="bearer")
class ConsoleController {
    private final JdbcTemplate db;
    private final Audit audit;

    ConsoleController(JdbcTemplate db, Audit audit) {
        this.db = db;
        this.audit = audit;
    }

    record User(long id, String email, String nickname, String status, Instant createdAt, long devices) {}
    record Status(@NotNull @Pattern(regexp="ACTIVE|BANNED") String status) {}
    record Binding(long id, String deviceId, String model, String nickname, long userId, String email,
                   String status, Instant boundAt) {}
    record Entry(long id, String actorType, String actorId, String action, String targetType,
                 String targetId, String ip, Instant at) {}
    record Parameter(String key, int value, String description) {}
    record Ttl(@NotNull @io.swagger.v3.oas.annotations.media.Schema(type="integer",minimum="1",maximum="3600")
               com.fasterxml.jackson.databind.JsonNode value) {}

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('user:manage')")
    public Slice<User> users(@RequestParam(defaultValue="") @Size(max=254) String q,
            @RequestParam(defaultValue="1") @Positive int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return Slice.of(db.query("""
                SELECT id,email,nickname,status,created_at,
                    (SELECT COUNT(*) FROM device d WHERE d.owner_user_id=u.id)
                FROM app_user u WHERE ?='' OR LOCATE(?,email)>0 OR LOCATE(?,nickname)>0 OR CAST(id AS CHAR)=?
                ORDER BY id DESC LIMIT ? OFFSET ?
                """,(rs,i) -> new User(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getTimestamp(5).toInstant(),rs.getLong(6)),q,q,q,q,size+1,(page-1L)*size),size);
    }

    @PatchMapping("/users/{id}")
    @PreAuthorize("hasAuthority('user:manage')")
    @Transactional
    public void status(@PathVariable @Positive long id, @Valid @RequestBody Status body,
                       Principal actor, HttpServletRequest request) {
        if (db.update("UPDATE app_user SET status=? WHERE id=?",body.status(),id)!=1)
            throw new ApiException(404,"USER_NOT_FOUND","用户不存在");
        boolean ban = "BANNED".equals(body.status());
        if (ban) db.update("DELETE FROM auth_session WHERE realm='APP' AND actor_id=?",id);
        audit.admin(Long.valueOf(actor.getName()),ban ? "USER_BAN" : "USER_UNBAN","USER",id,request.getRemoteAddr());
    }

    @GetMapping("/bindings")
    @PreAuthorize("hasAuthority('device:write')")
    public Slice<Binding> bindings(@RequestParam(defaultValue="") @Size(max=254) String q,
            @RequestParam(defaultValue="1") @Positive int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return Slice.of(db.query("""
                SELECT d.id,d.device_id,d.model,d.nickname,u.id,u.email,d.status,
                    (SELECT MAX(h.at) FROM device_binding_history h WHERE h.device_id=d.id AND h.action='BIND')
                FROM device d JOIN app_user u ON d.owner_user_id=u.id
                WHERE ?='' OR LOCATE(?,d.device_id)>0 OR LOCATE(?,u.email)>0 OR CAST(u.id AS CHAR)=?
                ORDER BY d.id DESC LIMIT ? OFFSET ?
                """,(rs,i) -> new Binding(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getLong(5),rs.getString(6),rs.getString(7),rs.getTimestamp(8)==null ? null : rs.getTimestamp(8).toInstant()),
                q,q,q,q,size+1,(page-1L)*size),size);
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasAuthority('audit:read')")
    public Slice<Entry> logs(@RequestParam(defaultValue="") @Size(max=100) String q,
            @RequestParam(defaultValue="") @Pattern(regexp="ADMIN|APP|") String actorType,
            @RequestParam(defaultValue="1") @Positive int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return Slice.of(db.query("""
                SELECT id,actor_type,actor_id,action,target_type,target_id,ip,at FROM audit_log
                WHERE (?='' OR actor_type=?) AND
                      (?='' OR LOCATE(?,action)>0 OR LOCATE(?,target_type)>0 OR actor_id=? OR target_id=?)
                ORDER BY id DESC LIMIT ? OFFSET ?
                """,(rs,i) -> new Entry(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getString(5),rs.getString(6),rs.getString(7),rs.getTimestamp(8).toInstant()),
                actorType,actorType,q,q,q,q,q,size+1,(page-1L)*size),size);
    }

    // Expose only parameters with a runtime consumer and explicit validation.
    @GetMapping("/parameters")
    @PreAuthorize("hasAuthority('parameter:manage')")
    public List<Parameter> parameters() {
        return db.query("SELECT `key`,`value`,description FROM sys_param WHERE `key`='pairing.ttlSeconds'",
                (rs,i) -> new Parameter(rs.getString(1),Integer.parseInt(rs.getString(2)),rs.getString(3)));
    }

    @PutMapping("/parameters/pairing.ttlSeconds")
    @PreAuthorize("hasAuthority('parameter:manage')")
    @Transactional
    public void ttl(@RequestBody @Valid Ttl body, Principal actor, HttpServletRequest request) {
        if (!body.value().isIntegralNumber() || !body.value().canConvertToInt()
                || body.value().intValue()<1 || body.value().intValue()>3600)
            throw new ApiException(400,"INVALID_TTL","有效期需为 1 至 3600 的整数秒");
        db.update("UPDATE sys_param SET `value`=? WHERE `key`='pairing.ttlSeconds'",body.value().toString());
        audit.admin(Long.valueOf(actor.getName()),"PAIRING_TTL_UPDATE","SYS_PARAM",null,request.getRemoteAddr());
    }
}
