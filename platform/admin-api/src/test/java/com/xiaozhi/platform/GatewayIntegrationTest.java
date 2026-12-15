package com.xiaozhi.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class GatewayIntegrationTest extends IntegrationTest {
    private static final String SERVICE = "Bearer " + INTERNAL;

    @Test
    void internalCredentialsRequireIndependentSecretAndExcludeInactiveKeys() throws Exception {
        String path = "/internal/devices/Test/credentials";
        String admin = "Bearer " + adminToken();
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", admin)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", SERVICE + "x")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/devices").header("Authorization", SERVICE)).andExpect(status().isUnauthorized());
        db.update("INSERT INTO device(device_id,model) VALUES ('Test','S3')");
        long id = db.queryForObject("SELECT id FROM device WHERE device_id='Test'", Long.class);
        String url = "/api/admin/devices/" + id + "/credentials";
        var issued = body(mvc.perform(post(url).header("Authorization", admin)).andExpect(status().isOk()));
        String token = issued.get("token").asText();
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        var result = body(mvc.perform(get(path).header("Authorization", SERVICE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.requireNonce").value(true))
                .andExpect(jsonPath("$.credentials[0].tokenHash").value(hash)));
        assertThat(result.toString()).doesNotContain(token);
        assertThat(result.at("/credentials/0/expiresAt").asLong()).isGreaterThan(System.currentTimeMillis());
        db.update("UPDATE device SET status='DISABLED' WHERE id=?", id);
        mvc.perform(get(path).header("Authorization", SERVICE)).andExpect(status().isNotFound());
        db.update("UPDATE device SET status='UNBOUND' WHERE id=?", id);
        mvc.perform(delete(url + "/" + issued.at("/credential/id").asLong()).header("Authorization", admin))
                .andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", SERVICE)).andExpect(status().isNotFound());
    }

    @Test
    void reportsOnlineWithLeaseAndClearsOnDisconnect() throws Exception {
        db.update("INSERT INTO device(device_id,model) VALUES ('live','S3')");
        long id = db.queryForObject("SELECT id FROM device WHERE device_id='live'", Long.class);
        String path = "/internal/devices/live/presence";
        String admin = "Bearer " + adminToken();
        mvc.perform(post(path).header("Authorization", SERVICE).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        for (boolean online : new boolean[]{true, false}) {
            mvc.perform(post(path).header("Authorization", SERVICE).contentType("application/json")
                    .content(online ? "{\"online\":true,\"ip\":\"127.0.0.1\",\"modVersion\":\"v1\"}" : "{\"online\":false}"))
                    .andExpect(status().isOk());
            mvc.perform(get("/api/admin/devices/" + id).header("Authorization", admin))
                    .andExpect(jsonPath("$.online").value(online)).andExpect(jsonPath("$.lastSeenAt").isString())
                    .andExpect(jsonPath("$.modVersion").value("v1")).andExpect(jsonPath("$.lastIp").value("127.0.0.1"));
        }
    }
}
