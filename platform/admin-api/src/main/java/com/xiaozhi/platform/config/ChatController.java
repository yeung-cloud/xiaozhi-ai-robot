package com.xiaozhi.platform.config;

import com.xiaozhi.platform.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class ChatController {
    private static final String CHATS = "/api/app/devices/{deviceId}/chats";
    private static final String ID = "[A-Za-z0-9_-]{1,64}";
    private final DeviceConfigService configs;
    private final JdbcTemplate db;

    ChatController(DeviceConfigService configs, JdbcTemplate db) {
        this.configs = configs;
        this.db = db;
    }

    record Transcript(@NotNull @Pattern(regexp="USER|ASSISTANT") String role,
                      @NotBlank @Size(max=16384) String content, @NotNull Instant at) {}
    record Batch(@NotNull @Pattern(regexp=ID) String sessionId, @PositiveOrZero Long bindingId,
                 @NotEmpty @Size(max=2) List<@NotNull @Valid Transcript> messages) {}
    record Message(long id, String sessionId, String role, String content, Instant at) {}
    record ChatPage(List<Message> items, Long nextCursor) {}

    @PostMapping("/internal/devices/{deviceId}/chat-messages")
    @SecurityRequirement(name="gateway")
    @Transactional
    public void write(@PathVariable @Pattern(regexp=ID) String deviceId, @RequestBody @Valid Batch batch) {
        Long owner = configs.historyOwner(deviceId,batch.bindingId());
        if (owner == null) return;
        for (var m : batch.messages()) {
            if (m.at().isBefore(Instant.EPOCH) || m.at().isAfter(Instant.now().plusSeconds(300)))
                throw new ApiException(400,"INVALID_TIME","消息时间无效");
            db.update("""
                    INSERT INTO chat_message(device_id,user_id,session_id,role,content,created_at)
                    SELECT id,?,?,?,?,? FROM device WHERE device_id=? AND owner_user_id=?
                    """,owner,batch.sessionId(),m.role(),m.content(),Timestamp.from(m.at()),deviceId,owner);
        }
    }

    private long owned(String deviceId, long user) {
        return db.query("SELECT id FROM device WHERE device_id=? AND owner_user_id=? FOR UPDATE",
                (rs,i) -> rs.getLong(1),deviceId,user).stream().findFirst()
                .orElseThrow(() -> new ApiException(404,"DEVICE_NOT_FOUND","设备不存在"));
    }

    @GetMapping(CHATS)
    @SecurityRequirement(name="bearer")
    @Transactional
    public ChatPage list(@PathVariable @Pattern(regexp=ID) String deviceId, Principal principal,
                         @RequestParam(required=false) @Positive Long cursor,
                         @RequestParam(defaultValue="30") @Min(1) @Max(100) int size) {
        long user = Long.parseLong(principal.getName());
        var items = db.query("""
                SELECT id,session_id,role,content,created_at FROM chat_message
                WHERE device_id=? AND user_id=? AND deleted_at IS NULL AND id<? ORDER BY id DESC LIMIT ?
                """,(rs,i) -> new Message(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getTimestamp(5).toInstant()),owned(deviceId,user),user,cursor==null ? Long.MAX_VALUE : cursor,size+1);
        return new ChatPage(items.stream().limit(size).toList(), items.size()>size ? items.get(size-1).id() : null);
    }

    @DeleteMapping(CHATS+"/{messageId}")
    @SecurityRequirement(name="bearer")
    @Transactional
    public void delete(@PathVariable @Pattern(regexp=ID) String deviceId, @PathVariable @Positive long messageId,
                       Principal principal) {
        long user = Long.parseLong(principal.getName());
        if (db.update("DELETE FROM chat_message WHERE device_id=? AND user_id=? AND id=?",
                owned(deviceId,user),user,messageId)!=1) throw new ApiException(404,"MESSAGE_NOT_FOUND","消息不存在");
    }

    @DeleteMapping(CHATS)
    @SecurityRequirement(name="bearer")
    @Transactional
    public void clear(@PathVariable @Pattern(regexp=ID) String deviceId, Principal principal) {
        long user = Long.parseLong(principal.getName());
        db.update("DELETE FROM chat_message WHERE device_id=? AND user_id=?",owned(deviceId,user),user);
    }
}
