package com.xiaozhi.platform.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.xiaozhi.platform.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

class AuthIntegrationTest extends IntegrationTest {
    @MockitoBean CodeDelivery delivery;
    @MockitoBean WeChatClient wechat;
    @Autowired AdminBootstrap bootstrap;
    @Autowired StringRedisTemplate redis;
    private static final String WX = "/api/app/auth/wechat";
    private static final String EMAIL = "/api/app/auth/email";

    @DynamicPropertySource
    static void channels(DynamicPropertyRegistry registry) {
        registry.add("CORS_ORIGINS", () -> "https://app.example.org,https://admin.example.org");
        registry.add("WECHAT_MP_APPID", () -> "mpTest");
        registry.add("WECHAT_OPEN_APPID", () -> "openTest");
        registry.add("WECHAT_OPEN_SECRET", () -> UUID.randomUUID().toString());
        registry.add("WECHAT_MP_SECRET", () -> UUID.randomUUID().toString());
        registry.add("WECHAT_CALLBACK_URL", () -> "https://example.org/login");
    }

    @Test
    void corsAllowsOnlyExplicitWebOriginsAndNeverGrantsInternalAccess() throws Exception {
        String trusted = "https://app.example.org";
        mvc.perform(options(EMAIL+"/login").header("Origin",trusted)
                .header("Access-Control-Request-Method","POST"))
                .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",trusted));
        for (String origin : new String[]{"null", trusted+".invalid", "http://app.example.org"}) {
            mvc.perform(post(EMAIL+"/login").header("Origin",origin))
                    .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        }
        mvc.perform(options("/internal/devices/unit/config").header("Origin",trusted)
                .header("Access-Control-Request-Method","GET"))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void opaqueOriginsAndPatternsCannotBeConfigured() {
        for (String origin : new String[]{"*", "null", "https://*.example.org", "https://app.example.org/login",
                "https://user@app.example.org", "https://example.org?x=1"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> SecurityConfiguration.trustedOrigin(origin));
        }
    }

    @Test
    void forwardedHeadersCannotBypassLoginIpLimit() throws Exception {
        for (int i=0; i<=30; i++) {
            var result = mvc.perform(post(EMAIL+"/login").with(request -> {
                request.setRemoteAddr("192.0.2.42");
                return request;
            }).header("X-Forwarded-For","192.0.2."+i).contentType("application/json")
                    .content(json.writeValueAsBytes(Map.of("email","limit"+i+"@example.org","code","000000"))));
            result.andExpect(i<30 ? status().isUnauthorized() : status().isTooManyRequests());
        }
    }

    private ResultActions submit(String url, Object input) throws Exception {
        return mvc.perform(post(url).contentType("application/json").content(json.writeValueAsBytes(input)));
    }

    private String send(String email) throws Exception {
        submit(EMAIL + "/send-code", Map.of("email", email)).andExpect(status().isOk());
        var code = ArgumentCaptor.forClass(String.class);
        verify(delivery).send(eq(email), code.capture());
        assertThat(code.getValue()).matches("[0-9]{6}");
        return code.getValue();
    }

    @Test
    void bootstrapDoesNotResetAnExistingPasswordAndPermissionsAreLive() throws Exception {
        String hash = db.queryForObject("SELECT password_hash FROM admin_user", String.class);
        assertThat(hash).isNotEqualTo(PASSWORD);
        bootstrap.run(null);
        assertThat(db.queryForObject("SELECT password_hash FROM admin_user", String.class)).isEqualTo(hash);
        submit("/api/admin/auth/login", Map.of("username","operator","password","incorrect")).andExpect(status().isUnauthorized());
        String bearer = "Bearer " + adminToken();
        mvc.perform(get("/api/admin/me").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.permissions").isNotEmpty());
        mvc.perform(get("/api/app/me").header("Authorization", bearer)).andExpect(status().isForbidden());
        db.update("UPDATE admin_user SET status='DISABLED'");
        try {
            mvc.perform(get("/api/admin/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        } finally {
            db.update("UPDATE admin_user SET status='ACTIVE'");
        }
    }

    @Test
    void adminRefreshAndLogoutCannotBeReplayed() throws Exception {
        var tokens = body(submit("/api/admin/auth/login", Map.of("username","operator","password",PASSWORD))
                .andExpect(status().isOk()));
        var old = Map.of("refreshToken", tokens.get("refreshToken").asText());
        submit("/api/app/auth/refresh", old).andExpect(status().isUnauthorized());
        var next = body(submit("/api/admin/auth/refresh", old).andExpect(status().isOk()));
        submit("/api/admin/auth/refresh", old).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/auth/logout").header("Authorization","Bearer " + next.get("accessToken").asText()))
                .andExpect(status().isOk());
        submit("/api/admin/auth/refresh", Map.of("refreshToken",next.get("refreshToken").asText()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/me").header("Authorization","Bearer " + tokens.get("accessToken").asText()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void emailIsSingleUseAndRefreshIsAudienceBoundRotatedAndRevocable() throws Exception {
        String email = "user@example.org";
        String code = send(email);
        submit(EMAIL + "/send-code", Map.of("email","User@example.org")).andExpect(status().isTooManyRequests());
        var login = Map.of("email",email,"code",code);
        JsonNode first = body(submit(EMAIL + "/login", login).andExpect(status().isOk()));
        submit(EMAIL + "/login", login).andExpect(status().isUnauthorized());
        String bearer = "Bearer " + first.get("accessToken").asText();
        String refresh = first.get("refreshToken").asText();
        mvc.perform(get("/api/app/me").header("Authorization", bearer)).andExpect(jsonPath("$.email").value(email));
        mvc.perform(get("/api/admin/me").header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/app/me").header("Authorization", "Bearer " + refresh)).andExpect(status().isUnauthorized());
        submit("/api/admin/auth/refresh", Map.of("refreshToken",refresh)).andExpect(status().isUnauthorized());
        var next = body(submit("/api/app/auth/refresh", Map.of("refreshToken",refresh)).andExpect(status().isOk()));
        submit("/api/app/auth/refresh", Map.of("refreshToken",refresh)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/app/auth/logout").header("Authorization","Bearer " + next.get("accessToken").asText()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/app/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        submit("/api/app/auth/refresh", Map.of("refreshToken",next.get("refreshToken").asText()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void fiveFailuresConsumeCodeAndLoginHasItsOwnLimit() throws Exception {
        String email = "limit@example.org";
        String code = send(email);
        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 10; i++) {
            submit(EMAIL + "/login", Map.of("email",email,"code",i < 5 ? wrong : code))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(db.queryForObject("SELECT attempts FROM email_code WHERE email=?", Integer.class, email)).isEqualTo(5);
        submit(EMAIL + "/login", Map.of("email",email,"code",code)).andExpect(status().isTooManyRequests());
    }

    @Test
    void dailyQuotaAppliesAcrossSendWindows() throws Exception {
        String email = "daily@example.org";
        for (int i = 0; i < 10; i++) {
            submit(EMAIL + "/send-code", Map.of("email",email)).andExpect(status().isOk());
            var gaps = redis.keys("limit:mail-gap:*");
            assertThat(gaps).isNotEmpty();
            redis.delete(gaps);
        }
        submit(EMAIL + "/send-code", Map.of("email",email)).andExpect(status().isTooManyRequests());
        verify(delivery, times(10)).send(eq(email),anyString());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM email_code WHERE email=? AND consumed_at IS NULL",
                Integer.class, email)).isOne();
    }

    @Test
    void expiredCodeIsRejected() throws Exception {
        String email = "expired@example.org";
        String code = send(email);
        db.update("UPDATE email_code SET expires_at=NOW(3) WHERE email=?", email);
        submit(EMAIL + "/login", Map.of("email",email,"code",code)).andExpect(status().isUnauthorized());
    }

    @Test
    void stateBindsBrowserRedirectAndChannelAndMergesUnionId() throws Exception {
        String redirect = "/bind?t=abc_123&src=qr";
        mvc.perform(get(WX + "/authorize-url").param("scene","mp").param("redirect","//example.org"))
                .andExpect(status().isBadRequest());
        for (String scene : new String[]{"mp","open"}) {
            var call = mvc.perform(get(WX + "/authorize-url").param("scene",scene).param("redirect",redirect))
                    .andExpect(status().isOk());
            String url = body(call).get("url").asText();
            assertThat(url).contains(scene.equals("mp") ? "oauth2/authorize" : "qrconnect");
            String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
            Cookie cookie = call.andReturn().getResponse().getCookie("wx_browser");
            String key = "wechat:" + state + ":" + cookie.getValue();
            assertThat(redis.getExpire(key)).isBetween(295L, 300L);
            when(wechat.exchange(eq(scene+"Test"),anyString(),eq("code")))
                    .thenReturn(new WeChatClient.Identity(scene+"Id","sameUnion"));
            var callback = get(WX + "/callback").param("state",state).param("code","code");
            mvc.perform(callback).andExpect(status().isUnauthorized());
            mvc.perform(callback.cookie(cookie)).andExpect(status().isOk()).andExpect(jsonPath("$.redirect").value(redirect))
                    .andExpect(jsonPath("$.tokens.accessToken").isString());
            mvc.perform(callback).andExpect(status().isUnauthorized());
        }
        assertThat(db.queryForObject("SELECT COUNT(DISTINCT user_id) FROM app_user_identity WHERE union_id='sameUnion'",
                Integer.class)).isOne();
        verify(wechat, times(2)).exchange(anyString(), anyString(), anyString());
    }
}
