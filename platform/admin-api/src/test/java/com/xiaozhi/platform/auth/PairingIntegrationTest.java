package com.xiaozhi.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.xiaozhi.platform.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;

class PairingIntegrationTest extends IntegrationTest {
    @Autowired Identities identities;
    private static final String SERVICE = "Bearer " + INTERNAL;
    private String id, path, alice, bob, ip;
    private long pk;

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry registry) {
        registry.add("APP_DOMAIN", () -> "app.example.org");
        registry.add("PAIRING_SECRET", () -> UUID.randomUUID().toString());
    }

    @BeforeEach
    void prepare() {
        id = UUID.randomUUID().toString();
        path = "/internal/devices/" + id;
        db.update("INSERT INTO device(device_id,model) VALUES (?,'CoreS3')", id);
        pk = db.queryForObject("SELECT id FROM device WHERE device_id=?", Long.class, id);
        ip = "192.0.2." + pk;
        alice = "Bearer " + identities.login("EMAIL", id + "@example.org", null).accessToken();
        bob = "Bearer " + identities.login("EMAIL", id + "b@example.org", null).accessToken();
    }

    private JsonNode create() throws Exception {
        return body(mvc.perform(post(path + "/pairing-sessions").header("Authorization", SERVICE))
                .andExpect(status().isOk()));
    }

    private String token(JsonNode ticket) {
        return ticket.path("qrUrl").asText().split("t=")[1];
    }

    private String code(JsonNode ticket) {
        return ticket.path("shortCode").asText();
    }

    private ResultActions submit(String operation, String bearer, Map<String,String> proof) throws Exception {
        return mvc.perform(post("/api/app/pairing/" + operation).header("Authorization", bearer)
                .with(request -> { request.setRemoteAddr(ip); return request; })
                .contentType("application/json").content(json.writeValueAsBytes(proof)));
    }

    private int count(String sql) {
        return db.queryForObject(sql, Integer.class, pk);
    }

    @Test
    void secretOnlyOnceAndPreviewIsMinimalWithStrictInput() throws Exception {
        mvc.perform(post(path + "/pairing-sessions").header("Authorization", alice)).andExpect(status().isUnauthorized());
        var ticket = create();
        assertThat(ticket.get("qrUrl").asText()).matches("https://app[.]example[.]org/bind[?]t=[a-zA-Z0-9_-]{43}");
        assertThat(code(ticket)).matches("[0-9]{6}");
        assertThat(ticket.path("expiresAt").asLong() - System.currentTimeMillis()).isBetween(290000L,301000L);
        submit("resolve", alice, Map.of("token", token(ticket), "shortCode", code(ticket))).andExpect(status().isBadRequest());
        submit("resolve", alice, Map.of("deviceId", id)).andExpect(status().isBadRequest());
        submit("confirm", alice, Map.of("shortCode", "00000A")).andExpect(status().isBadRequest());
        var preview = body(submit("resolve", alice, Map.of("token", token(ticket))).andExpect(status().isOk()));
        assertThat(preview.size()).isEqualTo(3);
        assertThat(preview.get("model").asText()).isEqualTo("CoreS3");
        assertThat(preview.get("suffix").asText()).isEqualTo(id.substring(id.length()-4));
        assertThat(preview.get("status").asText()).isEqualTo("UNBOUND");
        submit("confirm", alice, Map.of("shortCode",code(ticket))).andExpect(status().isOk());
        submit("confirm", bob, Map.of("token",token(ticket))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEVICE_BOUND")).andExpect(jsonPath("$.owner").doesNotExist());
        mvc.perform(post(path + "/pairing-sessions").header("Authorization", SERVICE)).andExpect(status().isConflict());
        mvc.perform(get(path + "/binding").header("Authorization", SERVICE)).andExpect(jsonPath("$.status").value("BOUND"));
    }

    @Test
    void replacementAndExpiryInvalidateBothProofs() throws Exception {
        var old = create();
        db.update("UPDATE sys_param SET `value`='45' WHERE `key`='pairing.ttlSeconds'");
        JsonNode next;
        try {
            next = create();
            assertThat(next.path("expiresAt").asLong() - System.currentTimeMillis()).isBetween(40000L,46000L);
        } finally {
            db.update("UPDATE sys_param SET `value`='300' WHERE `key`='pairing.ttlSeconds'");
        }
        submit("confirm", alice, Map.of("token",token(old))).andExpect(status().isBadRequest());
        submit("resolve", alice, Map.of("shortCode",code(old))).andExpect(status().isBadRequest());
        db.update("UPDATE pairing_session SET expires_at=NOW(3) WHERE device_id=?",pk);
        submit("resolve", alice, Map.of("token",token(next))).andExpect(status().isBadRequest());
        submit("confirm", alice, Map.of("shortCode",code(next))).andExpect(status().isBadRequest());
    }

    @Test
    void attemptsExhaustTheWholeSessionAndBothRateDimensionsAreEnforced() throws Exception {
        var ticket = create();
        var proof = Map.of("shortCode",code(ticket));
        for (int i=0; i<4; i++) submit("resolve",alice,proof).andExpect(status().isOk());
        submit("resolve",alice,proof).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("PAIRING_EXHAUSTED"));
        assertThat(count("SELECT attempts FROM pairing_session WHERE device_id=?")).isEqualTo(5);
        submit("confirm",bob,Map.of("token",token(ticket))).andExpect(status().isBadRequest());
        submit("confirm",bob,proof).andExpect(status().isTooManyRequests());
        ip = "198.51.100.1";
        submit("resolve",alice,proof).andExpect(status().isTooManyRequests());
    }

    @Test
    void missesCountEvenWithoutMatchingSession() throws Exception {
        // Remove our ticket to guarantee a miss regardless of randomly allocated codes in other tests.
        var absent = code(create());
        db.update("DELETE FROM pairing_session WHERE device_id=?", pk);
        for (int i=0; i<5; i++) {
            submit("confirm",alice,Map.of("shortCode",absent)).andExpect(status().isBadRequest());
        }
        submit("confirm",alice,Map.of("shortCode",code(create()))).andExpect(status().isTooManyRequests());
    }

    @Test
    void simultaneousTokenAndCodeCanOnlyBindOneOwner() throws Exception {
        var ticket = create();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                start.await(5,TimeUnit.SECONDS);
                return submit("confirm",alice,Map.of("token",token(ticket))).andReturn().getResponse().getStatus();
            });
            var second = pool.submit(() -> {
                start.await(5,TimeUnit.SECONDS);
                return submit("confirm",bob,Map.of("shortCode",code(ticket))).andReturn().getResponse().getStatus();
            });
            assertThat(new int[]{first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200,409);
        }
        assertThat(count("""
                SELECT COUNT(*) FROM device d JOIN pairing_session p ON d.id=p.device_id
                JOIN device_binding_history h ON d.id=h.device_id
                WHERE d.id=? AND p.consumed_by_user_id=d.owner_user_id AND h.user_id=d.owner_user_id
                """)).isOne();
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE action='BIND' AND target_id=?")).isOne();
    }

    @Test
    void onlyOwnerOrAuthorizedAdminCanReleaseAndResetSettings() throws Exception {
        String remove = "/api/app/devices/" + id + "/binding";
        String force = "/api/admin/devices/" + pk + "/force-unbind";
        String admin = "Bearer " + adminToken();
        var proof = Map.of("token",token(create()));
        submit("confirm",alice,proof).andExpect(status().isOk());
        mvc.perform(get("/api/app/devices").header("Authorization",alice)).andExpect(jsonPath("$.items[0].deviceId").value(id));
        mvc.perform(get("/api/app/devices").header("Authorization",bob)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(delete(remove).header("Authorization",bob)).andExpect(status().isNotFound());
        mvc.perform(post(force).header("Authorization",bob)).andExpect(status().isForbidden());
        db.update("INSERT INTO device_config(device_id,version,config_json,updated_by) VALUES (?,1,JSON_OBJECT(),'test')",pk);
        mvc.perform(delete(remove).header("Authorization",alice)).andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM device_config WHERE device_id=?")).isZero();
        submit("confirm",bob,proof).andExpect(status().isBadRequest());
        submit("confirm",bob,Map.of("shortCode",code(create()))).andExpect(status().isOk());
        db.update("UPDATE admin_user_role SET role_id=(SELECT id FROM role WHERE code='VIEWER')");
        try {
            mvc.perform(post(force).header("Authorization",admin)).andExpect(status().isForbidden());
        } finally {
            db.update("UPDATE admin_user_role SET role_id=(SELECT id FROM role WHERE code='ADMIN')");
        }
        mvc.perform(post(force).header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(get(path + "/binding").header("Authorization",SERVICE)).andExpect(jsonPath("$.status").value("UNBOUND"));
        assertThat(db.queryForList("""
                SELECT action FROM audit_log WHERE target_type='DEVICE' AND target_id=? ORDER BY id
                """, String.class, pk)).containsExactly("BIND","UNBIND","BIND","FORCE_UNBIND");
        assertThat(count("SELECT COUNT(*) FROM device_binding_history WHERE device_id=?")).isEqualTo(4);
    }
}
