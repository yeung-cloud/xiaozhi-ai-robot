package com.xiaozhi.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaozhi.platform.IntegrationTest;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

class DeviceConfigIntegrationTest extends IntegrationTest {
    @Autowired Identities identities;
    private static final String SERVICE = "Bearer " + INTERNAL;
    private String path, internal, owner, other;
    private ObjectNode snapshot;

    @BeforeEach
    void prepare() throws Exception {
        String id = UUID.randomUUID().toString();
        path = "/api/app/devices/" + id + "/config";
        internal = "/internal/devices/" + id;
        String email = id + "@example.org";
        owner = "Bearer " + identities.login("EMAIL", email, null).accessToken();
        other = "Bearer " + identities.login("EMAIL", "b"+email, null).accessToken();
        db.update("""
                INSERT INTO device(device_id, model, owner_user_id, status)
                SELECT ?, 'CoreS3', id, 'BOUND' FROM app_user WHERE email=?
                """, id,email);
        snapshot = (ObjectNode) body(mvc.perform(get(path).header("Authorization",owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0)));
    }

    private ResultActions save(String user, ObjectNode value) throws Exception {
        return mvc.perform(put(path).header("Authorization",user).contentType("application/json")
                .content(json.writeValueAsBytes(value)));
    }

    private ObjectNode section(ObjectNode input, String name) {
        return (ObjectNode) input.get("config").get(name);
    }

    @Test
    void ownerOnlyAndUnbindClearsContentWithoutReusingVersion() throws Exception {
        mvc.perform(get(path).header("Authorization",other)).andExpect(status().isNotFound());
        save(other,snapshot).andExpect(status().isNotFound());
        mvc.perform(get(internal+"/config").header("Authorization",owner)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/app/voices").header("Authorization",owner)).andExpect(jsonPath("$[0]").value("Tina"));
        var changed = snapshot.deepCopy();
        ((ObjectNode)changed.get("config")).put("nickname","伙伴");
        section(changed,"persona").put("prompt","简洁回答");
        section(changed,"voice").put("voiceId","Tina");
        save(owner,changed).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        save(owner,changed).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFIG_CONFLICT"));
        mvc.perform(get("/api/app/devices").header("Authorization",owner)).andExpect(jsonPath("$.items[0].nickname").value("伙伴"));
        mvc.perform(get(internal+"/config").header("Authorization",SERVICE))
                .andExpect(jsonPath("$.config.persona.prompt").value("简洁回答"))
                .andExpect(jsonPath("$.config.voice.voiceId").value("Tina"));
        mvc.perform(delete(path.replace("/config","/binding")).header("Authorization",owner)).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization",owner)).andExpect(status().isNotFound());
        var reset = body(mvc.perform(get(internal+"/config").header("Authorization",SERVICE))
                .andExpect(jsonPath("$.status").value("UNBOUND")).andExpect(jsonPath("$.version").value(2)));
        assertThat(reset.get("config")).isEqualTo(snapshot.get("config"));
    }

    @Test
    void whitelistIsRecursiveAndRejectsCoercions() throws Exception {
        for (String name : new String[]{"persona","voice","audio","face"}) {
            var invalid = snapshot.deepCopy();
            section(invalid,name).put("injected",true);
            save(owner,invalid).andExpect(status().isBadRequest());
        }
        save(owner,snapshot.deepCopy().put("owner","x")).andExpect(status().isBadRequest());
        save(owner,snapshot.deepCopy().put("version","0")).andExpect(status().isBadRequest());
        var invalid = snapshot.deepCopy();
        section(invalid,"audio").put("volume",1.5);
        save(owner,invalid).andExpect(status().isBadRequest());
        section(invalid,"audio").put("volume",101);
        save(owner,invalid).andExpect(status().isBadRequest());
        invalid = snapshot.deepCopy();
        section(invalid,"voice").put("voiceId","unknown");
        save(owner,invalid).andExpect(status().isBadRequest());
        invalid = snapshot.deepCopy();
        section(invalid,"face").put("preset","constructor");
        save(owner,invalid).andExpect(status().isBadRequest());
        invalid = snapshot.deepCopy();
        ((ObjectNode)section(invalid,"face").get("colors")).put("primary","red");
        save(owner,invalid).andExpect(status().isBadRequest());
        invalid = snapshot.deepCopy();
        section(invalid,"persona").put("prompt","a".repeat(1025));
        save(owner,invalid).andExpect(status().isBadRequest());
    }

    @Test
    void reportedUtf8LimitIsExclusiveEvenForMultibytePrompts() throws Exception {
        mvc.perform(post(internal+"/presence").header("Authorization",SERVICE)
                .contentType("application/json").content("{\"online\":true,\"maxControlBytes\":512}"))
                .andExpect(status().isOk());
        var prompt = section(snapshot,"persona");
        prompt.put("prompt","智".repeat(70));
        int extra = 512-json.writeValueAsBytes(snapshot).length;
        assertThat(extra).isPositive();
        prompt.put("prompt","智".repeat(70)+"x".repeat(extra));
        save(owner,snapshot).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CONFIG_TOO_LARGE"));
        prompt.put("prompt","智".repeat(70)+"x".repeat(extra-1));
        save(owner,snapshot).andExpect(status().isOk());
    }

    @Test
    void defaultBudgetRejectsLargeUtf8EvenBelowCharacterLimit() throws Exception {
        section(snapshot,"persona").put("prompt","智".repeat(700));
        save(owner,snapshot).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CONFIG_TOO_LARGE"));
        section(snapshot,"persona").put("prompt","a".repeat(700));
        save(owner,snapshot).andExpect(status().isOk());
    }

    @Test
    void openApiDocumentsTheActualVersionedSavePayload() throws Exception {
        var spec = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        var operation = spec.get("paths").get("/api/app/devices/{deviceId}/config").get("put");
        var ref = operation.at("/requestBody/content/application~1json/schema/$ref").asText();
        assertThat(ref).startsWith("#/");
        var fields = spec.at(ref.substring(1)).get("properties");
        snapshot.fieldNames().forEachRemaining(key -> assertThat(fields.has(key)).isTrue());
    }

    @Test
    void concurrentSavesCannotOverwriteEachOther() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                barrier.await(5,TimeUnit.SECONDS);
                return save(owner,snapshot).andReturn().getResponse().getStatus();
            });
            var second = pool.submit(() -> {
                barrier.await(5,TimeUnit.SECONDS);
                return save(owner,snapshot).andReturn().getResponse().getStatus();
            });
            assertThat(new int[]{first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200,409);
        }
    }
}
