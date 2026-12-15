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
        prompt.put("prompt","智".repeat(50));
        int extra = 512-json.writeValueAsBytes(snapshot).length;
        assertThat(extra).isPositive();
        prompt.put("prompt","智".repeat(50)+"x".repeat(extra));
        save(owner,snapshot).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CONFIG_TOO_LARGE"));
        prompt.put("prompt","智".repeat(50)+"x".repeat(extra-1));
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

    private ObjectNode face() throws Exception {
        return (ObjectNode)json.readTree(getClass().getResourceAsStream("/face.json"));
    }

    private static final String LIB = "/api/app/assets/faces";
    private static final String ADMIN = "/api/admin/assets/faces";

    private ResultActions send(String url, String token, Object value) throws Exception {
        return mvc.perform(post(url).header("Authorization",token).contentType("application/json")
                .content(json.writeValueAsBytes(value)));
    }

    @Test
    void schemaRejectsExtraKeysInvalidEyesMouthAndOversizedRawJson() throws Exception {
        for (var entry : java.util.Map.of("/canvas","left","/shape/eyes/left","x",
                "/shape/eyes/right","r","/shape/mouth","minHeight").entrySet()) {
            var invalid = face();
            ((ObjectNode)invalid.at(entry.getKey())).put(entry.getValue(),entry.getValue().equals("x") ? 1 : 180);
            send(LIB,owner,invalid).andExpect(status().isBadRequest());
        }
        var invalid = face();
        ((ObjectNode)invalid.at("/shape/eyes/left")).put("width",8);
        send(LIB,owner,invalid).andExpect(status().isBadRequest());
        send(LIB,owner,face().put("version",2)).andExpect(status().isBadRequest());
        send(LIB,owner,face().put("emotion","unknown")).andExpect(status().isBadRequest());
        mvc.perform(post(LIB).header("Authorization",owner).contentType("application/json")
                .content(" ".repeat(4096)+face())).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void privateAssetsReviewAndVersionedApplication() throws Exception {
        var admin = "Bearer "+adminToken();
        var item = body(send(LIB,owner,face()).andExpect(status().isOk()));
        long id = item.get("id").asLong();
        var apply = path.replace("/config","/face");
        var request = java.util.Map.of("version",0,"assetId",id);
        mvc.perform(get(LIB).header("Authorization",other)).andExpect(jsonPath("$.items[?(@.id == "+id+")]").isEmpty());
        mvc.perform(delete(LIB+"/"+id).header("Authorization",other)).andExpect(status().isNotFound());
        mvc.perform(put(LIB+"/"+id).header("Authorization",other).contentType("application/json").content(face().toString()))
                .andExpect(status().isNotFound());
        send(apply,other,request).andExpect(status().isNotFound());
        send(apply,owner,request).andExpect(status().isOk()).andExpect(jsonPath("$.config.face.preset").value("DOUBTFUL"))
                .andExpect(jsonPath("$.version").value(1));
        send(apply,owner,request).andExpect(status().isConflict());
        var review = java.util.Map.of("sha256",item.get("sha256").asText(),"status","REJECTED");
        send(ADMIN+"/"+id+"/review",admin,review).andExpect(status().isOk());
        send(apply,owner,request).andExpect(status().isNotFound());
        mvc.perform(put(LIB+"/"+id).header("Authorization",owner).contentType("application/json")
                .content(face().put("name","改名").toString())).andExpect(jsonPath("$.status").value("PENDING"));
        send(ADMIN+"/"+id+"/review",admin,review).andExpect(status().isConflict());
        mvc.perform(delete(LIB+"/"+id).header("Authorization",owner)).andExpect(status().isOk());
    }

    @Test
    void systemAssetsAreReadOnlyAndApplyRespectsControlLimit() throws Exception {
        String admin = "Bearer "+adminToken();
        long id = body(send(ADMIN,admin,face()).andExpect(status().isOk())).get("id").asLong();
        mvc.perform(delete(LIB+"/"+id).header("Authorization",owner)).andExpect(status().isNotFound());
        mvc.perform(post(internal+"/presence").header("Authorization",SERVICE)
                .contentType("application/json").content("{\"online\":true,\"maxControlBytes\":512}")).andExpect(status().isOk());
        section(snapshot,"persona").put("prompt","a".repeat(511-json.writeValueAsBytes(snapshot).length));
        save(owner,snapshot).andExpect(status().isOk());
        send(path.replace("/config","/face"),owner,java.util.Map.of("version",1,"assetId",id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CONFIG_TOO_LARGE"));
        mvc.perform(delete(ADMIN+"/"+id).header("Authorization",admin)).andExpect(status().isOk());
    }

    private ObjectNode batch() {
        var batch = json.createObjectNode().put("sessionId","s");
        var messages = batch.putArray("messages");
        for (String role : new String[]{"USER","ASSISTANT"})
            messages.addObject().put("role",role).put("content","private "+role).put("at",java.time.Instant.now().toString());
        return batch;
    }

    @Test
    void chatPaginationAuthAndPhysicalDeletion() throws Exception {
        String chats = path.replace("/config","/chats");
        String write = internal+"/chat-messages";
        send(write,owner,batch()).andExpect(status().isUnauthorized());
        send(write,SERVICE,batch()).andExpect(status().isOk());
        mvc.perform(get(chats).header("Authorization","Bearer "+adminToken())).andExpect(status().isForbidden());
        mvc.perform(get(chats).header("Authorization",other)).andExpect(status().isNotFound());
        mvc.perform(delete(chats).header("Authorization",other)).andExpect(status().isNotFound());
        var first = body(mvc.perform(get(chats+"?size=1").header("Authorization",owner))
                .andExpect(jsonPath("$.items[0].content").value("private ASSISTANT")));
        long id = first.get("nextCursor").asLong();
        mvc.perform(get(chats+"?cursor="+id).header("Authorization",owner))
                .andExpect(jsonPath("$.items[0].role").value("USER")).andExpect(jsonPath("$.nextCursor").isEmpty());
        mvc.perform(delete(chats+"/"+id).header("Authorization",other)).andExpect(status().isNotFound());
        mvc.perform(delete(chats+"/"+id).header("Authorization",owner)).andExpect(status().isOk());
        mvc.perform(delete(chats+"/"+id).header("Authorization",owner)).andExpect(status().isNotFound());
        mvc.perform(delete(chats).header("Authorization",owner)).andExpect(status().isOk());
        mvc.perform(get(chats).header("Authorization",owner)).andExpect(jsonPath("$.items").isEmpty());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE id=?",Integer.class,id)).isZero();
    }

    @Test
    void messageIdCannotBeDeletedThroughAnotherDeviceOfTheSameOwner() throws Exception {
        String second = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO device(device_id, model, owner_user_id, status)
                SELECT ?, model, owner_user_id, status FROM device WHERE device_id=?
                """,second,internal.substring(internal.lastIndexOf('/')+1));
        send(internal+"/chat-messages",SERVICE,batch()).andExpect(status().isOk());
        String chats = path.replace("/config","/chats");
        long id = body(mvc.perform(get(chats).header("Authorization",owner))).at("/items/0/id").asLong();
        mvc.perform(delete("/api/app/devices/"+second+"/chats/"+id).header("Authorization",owner))
                .andExpect(status().isNotFound());
        mvc.perform(get(chats).header("Authorization",owner)).andExpect(jsonPath("$.items[0].id").value(id));
    }

    @Test
    void disabledUnboundAndStaleBindingAreDiscarded() throws Exception {
        String write = internal+"/chat-messages";
        send(write,SERVICE,batch().put("bindingId",555)).andExpect(status().isOk());
        section(snapshot,"chatHistory").put("enabled","false");
        save(owner,snapshot).andExpect(status().isBadRequest());
        section(snapshot,"chatHistory").put("enabled",false);
        save(owner,snapshot).andExpect(status().isOk());
        ((ObjectNode)snapshot.get("config")).remove("chatHistory");
        save(owner,snapshot.put("version",1)).andExpect(jsonPath("$.config.chatHistory.enabled").value(false));
        send(write,SERVICE,batch()).andExpect(status().isOk());
        mvc.perform(delete(path.replace("/config","/binding")).header("Authorization",owner)).andExpect(status().isOk());
        send(write,SERVICE,batch()).andExpect(status().isOk());
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM chat_message c JOIN device d ON c.device_id=d.id WHERE d.device_id=?
                """,Integer.class,internal.substring(internal.lastIndexOf('/')+1))).isZero();
    }
}
