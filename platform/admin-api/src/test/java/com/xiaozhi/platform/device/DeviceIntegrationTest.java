package com.xiaozhi.platform.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.xiaozhi.platform.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class DeviceIntegrationTest extends IntegrationTest {
    private static final String ROOT = "/api/admin/devices";
    private String bearer;

    @BeforeEach
    void authenticate() throws Exception {
        bearer = "Bearer " + adminToken();
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", bearer));
    }

    private ResultActions submit(String url, Object data) throws Exception {
        return call(post(url).contentType("application/json").content(json.writeValueAsBytes(data)));
    }

    private Map<String,String> row(String deviceId) {
        return Map.of("model", "CoreS3", "deviceId",deviceId);
    }

    private String register(String deviceId) throws Exception {
        return ROOT + "/" + body(submit(ROOT, row(deviceId)).andExpect(status().isOk())).get("id").asLong();
    }

    private JsonNode issue(String url) throws Exception {
        return body(call(post(url)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store"))));
    }

    @Test
    void importIsAtomicAndSupportsSearchPaginationAndCaseSensitiveIds() throws Exception {
        submit(ROOT + "/import", Map.of("devices", List.of(row("batch-A"),row("batch-a"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        submit(ROOT + "/import", Map.of("devices", List.of(row("batch-new"),row("batch-A"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_DEVICE"));
        call(get(ROOT + "?q=batch-&size=1&page=2&status=UNBOUND"))
                .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items[0].deviceId").value("batch-A"));
        submit(ROOT + "/import", Map.of("devices", List.of(row("invalid.device")))).andExpect(status().isBadRequest());
        call(get(ROOT + "?page=0")).andExpect(status().isBadRequest());
        call(get(ROOT + "?size=101")).andExpect(status().isBadRequest());
    }

    @Test
    void metadataCanBeCorrectedAndOnlyUnusedDevicesCanBeDeleted() throws Exception {
        String url = register("metadata");
        call(put(url).contentType("application/json").content("{\"model\":\"Core2\",\"serialNo\":\"sn\"}"))
                .andExpect(jsonPath("$.serialNo").value("sn"));
        call(delete(url)).andExpect(status().isOk());
        call(get(url)).andExpect(status().isNotFound());
        String used = register("used");
        issue(used + "/credentials");
        call(delete(used)).andExpect(status().isConflict());
    }

    @Test
    void tokenIsReturnedOnceAndOnlySha256IsStored() throws Exception {
        String url = register("once");
        String path = url + "/credentials";
        var response = issue(path);
        String token = response.get("token").asText();
        assertThat(token).matches("[A-Za-z0-9_-]{32,256}");
        assertThat(Base64.getUrlDecoder().decode(token)).hasSizeGreaterThanOrEqualTo(32);
        long id = response.at("/credential/id").asLong();
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        assertThat(db.queryForObject("SELECT token_hash FROM device_credential WHERE id=?", byte[].class,id))
                .isEqualTo(digest);
        for (String read : List.of(url, path, ROOT)) {
            call(get(read)).andExpect(status().isOk()).andExpect(content().string(not(containsString(token))))
                    .andExpect(content().string(not(containsString("tokenHash"))));
        }
        call(get(url)).andExpect(jsonPath("$.activeCredentials").value(1));
        call(delete(path + "/" + id)).andExpect(status().isOk());
        call(get(path)).andExpect(jsonPath("$.items[0].status").value("REVOKED"));
        call(get(url)).andExpect(jsonPath("$.activeCredentials").value(0));
        assertThat(db.queryForList("""
                SELECT action FROM audit_log WHERE target_type='CREDENTIAL' AND target_id=? AND detail_json IS NULL
                """, String.class, Long.toString(id))).containsExactlyInAnyOrder("CREDENTIAL_ISSUE","CREDENTIAL_REVOKE");
    }

    @Test
    void crossDeviceAccessAndDisabledIssuanceAreRejected() throws Exception {
        String first = register("first") + "/credentials";
        String second = register("other") + "/credentials";
        long id = issue(first).at("/credential/id").asLong();
        call(delete(second + "/" + id)).andExpect(status().isNotFound());
        call(post(second + "/" + id + "/rotate")).andExpect(status().isNotFound());
        call(get(first)).andExpect(jsonPath("$.items[0].status").value("ACTIVE"));
        db.update("UPDATE device SET status='DISABLED' WHERE device_id='other'");
        call(post(second)).andExpect(status().isConflict());
    }

    @Test
    void graceWindowAndLimitAreEnforcedAtomically() throws Exception {
        String path = register("grace") + "/credentials";
        submit(path, Map.of("validDays",0)).andExpect(status().isBadRequest());
        long id = issue(path).at("/credential/id").asLong();
        String rotate = path + "/" + id + "/rotate";
        submit(rotate, Map.of("graceSeconds",3601)).andExpect(status().isBadRequest());
        submit(rotate, Map.of("graceSeconds",600)).andExpect(status().isOk());
        call(get(path)).andExpect(jsonPath("$.items[1].status").value("RETIRING"));
        call(post(rotate)).andExpect(status().isConflict());
        issue(path);
        long last = issue(path).at("/credential/id").asLong();
        call(post(path)).andExpect(status().isConflict());
        String replace = path + "/" + last + "/rotate";
        submit(replace, Map.of("graceSeconds",600)).andExpect(status().isConflict());
        call(get(path)).andExpect(jsonPath("$.items[0].status").value("ACTIVE"));
        call(post(replace)).andExpect(status().isOk());
        call(get(path)).andExpect(jsonPath("$.items[1].status").value("REVOKED"));
    }

    @Test
    void expiryExcludesCredentialsAndGraceNeverExtendsValidity() throws Exception {
        String url = register("expiry");
        String path = url + "/credentials";
        long id = issue(path).at("/credential/id").asLong();
        db.update("UPDATE device_credential SET expires_at=DATE_ADD(NOW(3),INTERVAL 1 MINUTE) WHERE id=?", id);
        var expiry = db.queryForObject("SELECT expires_at FROM device_credential WHERE id=?", java.sql.Timestamp.class, id);
        submit(path + "/" + id + "/rotate", Map.of("graceSeconds",3600)).andExpect(status().isOk());
        assertThat(db.queryForObject("SELECT expires_at FROM device_credential WHERE id=?", java.sql.Timestamp.class, id))
                .isEqualTo(expiry);
        db.update("""
                UPDATE device_credential SET not_before=DATE_SUB(NOW(3),INTERVAL 1 DAY), expires_at=NOW(3)
                WHERE device_id=(SELECT id FROM device WHERE device_id='expiry')
                """);
        call(get(url)).andExpect(jsonPath("$.activeCredentials").value(0));
        call(get(path)).andExpect(jsonPath("$.items[0].status").value("EXPIRED"));
        call(post(path + "/" + id + "/rotate")).andExpect(status().isConflict());
    }

    @Test
    void concurrentRotationHasOneWinner() throws Exception {
        String path = register("race") + "/credentials";
        long id = issue(path).at("/credential/id").asLong();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Integer> rotate = () -> call(post(path + "/" + id + "/rotate")).andReturn().getResponse().getStatus();
            var results = pool.invokeAll(List.of(rotate,rotate));
            assertThat(List.of(results.getFirst().get(),results.getLast().get())).containsExactlyInAnyOrder(200,409);
        }
        call(get(path)).andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items[1].status").value("REVOKED"));
    }

    @Test
    void permissionsAreCheckedOnEveryRequest() throws Exception {
        String path = register("rbac") + "/credentials";
        mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        db.update("UPDATE admin_user_role SET role_id=(SELECT id FROM role WHERE code='VIEWER')");
        try {
            call(get(path)).andExpect(status().isOk());
            call(post(path)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
            submit(ROOT,row("forbidden")).andExpect(status().isForbidden());
        } finally {
            db.update("UPDATE admin_user_role SET role_id=(SELECT id FROM role WHERE code='ADMIN')");
        }
    }
}
