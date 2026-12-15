package com.xiaozhi.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.xiaozhi.platform.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ConsoleIntegrationTest extends IntegrationTest {
    @Autowired Identities identities;
    private String admin, user, email;
    private long userId;
    private static final String ROOT = "/api/admin/";

    @BeforeEach
    void prepare() throws Exception {
        admin = "Bearer " + adminToken();
        email = UUID.randomUUID()+"@example.org";
        user = "Bearer "+identities.login("EMAIL",email,null).accessToken();
        userId = db.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,email);
    }

    private ResultActions call(MockHttpServletRequestBuilder req, String token, Object value) throws Exception {
        return mvc.perform(req.header("Authorization",token).contentType("application/json")
                .content(json.writeValueAsBytes(value)));
    }

    @Test
    void viewerAndAppDeniedAcrossAllConsoleResources() throws Exception {
        db.update("UPDATE admin_user_role SET role_id=(SELECT id FROM role WHERE code='VIEWER')");
        try {
            for (var path : new String[]{"users","personas","audit-logs","parameters","bindings","assets/faces"}) {
                for (var token : new String[]{admin,user})
                    mvc.perform(get(ROOT+path).header("Authorization",token)).andExpect(status().isForbidden());
            }
            call(patch(ROOT+"users/"+userId),admin,Map.of("status","BANNED")).andExpect(status().isForbidden());
        } finally {
            db.update("UPDATE admin_user_role SET role_id=(SELECT id FROM role WHERE code='ADMIN')");
        }
    }

    @Test
    void banRevokesSessionsEvenAfterUnbanAndAuditsWithoutSecrets() throws Exception {
        mvc.perform(get(ROOT+"users").param("q",email).header("Authorization",admin))
                .andExpect(jsonPath("$.items[0].id").value(userId));
        var url = ROOT+"users/"+userId;
        call(patch(url),admin,Map.of("status","BANNED")).andExpect(status().isOk());
        mvc.perform(get("/api/app/me").header("Authorization",user)).andExpect(status().isUnauthorized());
        call(patch(url),admin,Map.of("status","ACTIVE")).andExpect(status().isOk());
        mvc.perform(get("/api/app/me").header("Authorization",user)).andExpect(status().isUnauthorized());
        var logs = body(mvc.perform(get(ROOT+"audit-logs?q=USER_BAN&actorType=ADMIN").header("Authorization",admin))
                .andExpect(jsonPath("$.items[0].targetId").value(Long.toString(userId))));
        assertThat(logs.toString()).doesNotContain(email,"detail","content");
    }

    @Test
    void parameterWhitelistAndRange() throws Exception {
        var path = ROOT+"parameters";
        call(put(path+"/pairing.ttlSeconds"),admin,Map.of("value",3601)).andExpect(status().isBadRequest());
        call(put(path+"/pairing.ttlSeconds"),admin,Map.of("value",5.5)).andExpect(status().isBadRequest());
        call(put(path+"/pairing.ttlSeconds"),admin,Map.of("value",93)).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization",admin)).andExpect(jsonPath("$[0].value").value(93));
        call(put(path+"/unknown"),admin,Map.of("value",93)).andExpect(status().isNotFound());
    }

    @Test
    void personaTemplatesAreIsolatedAndUseDeviceVoiceValidation() throws Exception {
        String app = "/api/app/personas", system = ROOT+"personas";
        var template = json.createObjectNode();
        template.putObject("persona").put("name","小宝").put("language","zh-CN").put("prompt","private").put("greeting","你好");
        var voice = template.putObject("voice").put("provider","apiyi").put("voiceId","invalid");
        call(post(system),admin,template).andExpect(status().isBadRequest());
        voice.put("voiceId","Tina");
        var sysId = body(call(post(system),admin,template).andExpect(status().isOk())).get("id").asLong();
        var id = body(call(post(app),user,template).andExpect(status().isOk())).get("id").asLong();
        call(put(app+"/"+sysId),user,template).andExpect(status().isNotFound());
        call(delete(system+"/"+id),admin,Map.of()).andExpect(status().isNotFound());
        var other = "Bearer "+identities.login("EMAIL","other@example.org",null).accessToken();
        mvc.perform(get(app).header("Authorization",other)).andExpect(jsonPath("$.items[0].id").value(sysId));
        call(delete(app+"/"+id),other,Map.of()).andExpect(status().isNotFound());
        call(put(system+"/"+sysId),admin,template).andExpect(status().isOk());
        call(delete(system+"/"+sysId),admin,Map.of()).andExpect(status().isOk());
    }

    @Test
    void detailRenameAndForceUnbindCheckOwnershipAndVersion() throws Exception {
        String device = UUID.randomUUID().toString();
        String path = "/api/app/devices/"+device;
        db.update("INSERT INTO device(device_id,model,status,owner_user_id) VALUES (?,'CoreS3','BOUND',?)",device,userId);
        var found = body(mvc.perform(get(ROOT+"bindings").param("q",device).header("Authorization",admin))
                .andExpect(jsonPath("$.items[0].userId").value(userId)));
        var id = found.at("/items/0/id").asLong();
        var other = "Bearer "+identities.login("EMAIL","other@example.org",null).accessToken();
        mvc.perform(get(path).header("Authorization",other)).andExpect(status().isNotFound());
        var rename = Map.of("nickname","小白","version",0);
        call(patch(path),other,rename).andExpect(status().isNotFound());
        call(patch(path),user,rename).andExpect(status().isOk());
        call(patch(path),user,rename).andExpect(status().isConflict());
        mvc.perform(get(path).header("Authorization",user)).andExpect(jsonPath("$.nickname").value("小白"));
        String force = ROOT+"devices/"+id+"/force-unbind?ownerId=";
        call(post(force+(userId+1)),admin,Map.of()).andExpect(status().isConflict());
        call(post(force+userId),admin,Map.of()).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization",user)).andExpect(status().isNotFound());
    }
}
