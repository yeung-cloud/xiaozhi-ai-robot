package com.xiaozhi.platform.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhi.platform.ApiException;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

@Component
class HttpWeChatClient implements WeChatClient {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json;

    HttpWeChatClient(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public Identity exchange(String appId, String secret, String code) {
        var uri = UriComponentsBuilder.fromUriString("https://api.weixin.qq.com/sns/oauth2/access_token")
                .queryParam("appid", "{id}").queryParam("secret", "{secret}").queryParam("code", "{code}")
                .queryParam("grant_type", "authorization_code").encode().buildAndExpand(appId, secret, code).toUri();
        try {
            var response = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 200) {
                var data = json.readTree(response.body());
                if (data != null && data.path("openid").isTextual() && !data.has("errcode")) {
                    return new Identity(data.get("openid").asText(), data.path("unionid").asText(null));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // Transport exceptions may contain the request URI including app secrets.
        }
        throw new ApiException(502, "WECHAT_FAILED", "微信授权失败，请重新登录");
    }
}
