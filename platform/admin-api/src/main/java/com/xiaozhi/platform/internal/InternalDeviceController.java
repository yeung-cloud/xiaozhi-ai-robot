package com.xiaozhi.platform.internal;

import com.xiaozhi.platform.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.HexFormat;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/devices/{deviceId}")
@SecurityRequirement(name="gateway")
class InternalDeviceController {
    record GatewayCredential(String tokenHash, long notBefore, long expiresAt) {}
    record GatewayRecord(String deviceId, boolean requireNonce, List<GatewayCredential> credentials) {}
    record Presence(@NotNull Boolean online, @Pattern(regexp="[A-Za-z0-9.+_-]{1,64}") String modVersion,
                    @Pattern(regexp="[a-fA-F0-9:.]{2,45}") String ip, @Min(512) @Max(2048) Integer maxControlBytes) {}

    private final JdbcTemplate db;

    InternalDeviceController(JdbcTemplate db) {
        this.db = db;
    }

    @GetMapping("/credentials")
    GatewayRecord credentials(@PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String deviceId) {
        var credentials = db.query("""
                SELECT c.token_hash, UNIX_TIMESTAMP(c.not_before)*1000, UNIX_TIMESTAMP(c.expires_at)*1000
                FROM device d JOIN device_credential c ON d.id=c.device_id
                WHERE d.device_id=? AND d.status<>'DISABLED' AND c.revoked_at IS NULL
                    AND c.not_before<=NOW(3) AND c.expires_at>NOW(3)
                """, (rs, i) -> new GatewayCredential(HexFormat.of().formatHex(rs.getBytes(1)),
                        rs.getLong(2), rs.getLong(3)), deviceId);
        if (credentials.isEmpty()) throw missing();
        return new GatewayRecord(deviceId, true, credentials);
    }

    @PostMapping("/presence")
    void presence(@PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String deviceId,
                  @Valid @RequestBody Presence data) {
        if (db.update("""
                UPDATE device SET last_seen_at=NOW(3), last_ip=COALESCE(?,last_ip),
                    mod_version=COALESCE(?,mod_version), max_control_bytes=COALESCE(?,max_control_bytes),
                    online_until=IF(?,DATE_ADD(NOW(3),INTERVAL 45 SECOND),NULL)
                WHERE device_id=?
                """, data.ip(), data.modVersion(), data.maxControlBytes(), data.online(), deviceId) == 0) throw missing();
    }

    private ApiException missing() {
        return new ApiException(404, "DEVICE_NOT_FOUND", "设备或有效凭证不存在");
    }
}
