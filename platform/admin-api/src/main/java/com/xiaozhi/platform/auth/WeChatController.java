package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/app/auth/wechat")
class WeChatController {
    private record Channel(String appId, String secret, String provider, String endpoint, String scope) {
        boolean configured() {
            return !appId.isBlank() && !secret.isBlank();
        }
    }
    record Options(boolean mp, boolean open) {}
    record Authorization(String url) {}
    record Callback(Sessions.Tokens tokens, String redirect) {}

    private final WeChatClient client;
    private final Channel mp;
    private final Channel open;
    private final String callback;
    private final StringRedisTemplate redis;
    private final Identities identities;
    private final RateLimiter limits;

    WeChatController(WeChatClient client, StringRedisTemplate redis, Identities identities, RateLimiter limits,
            @Value("${WECHAT_MP_APPID:}") String mpId, @Value("${WECHAT_MP_SECRET:}") String mpSecret,
            @Value("${WECHAT_OPEN_APPID:}") String openId, @Value("${WECHAT_OPEN_SECRET:}") String openSecret,
            @Value("${WECHAT_CALLBACK_URL:}") String callback) {
        this.client = client;
        this.redis = redis;
        this.identities = identities;
        this.limits = limits;
        this.mp = new Channel(mpId, mpSecret, "WECHAT_MP", "oauth2/authorize", "snsapi_base");
        this.open = new Channel(openId, openSecret, "WECHAT_OPEN", "qrconnect", "snsapi_login");
        this.callback = callback;
    }

    @GetMapping("/options")
    Options options() {
        return new Options(mp.configured() && callback.startsWith("https://"),
                open.configured() && callback.startsWith("https://"));
    }

    private Channel channel(String scene) {
        var channel = "mp".equals(scene) ? mp : open;
        if (!channel.configured() || !callback.startsWith("https://")) {
            throw new ApiException(503, "WECHAT_NOT_CONFIGURED", "尚未配置该微信登录方式或 HTTPS 回调地址");
        }
        return channel;
    }

    @GetMapping("/authorize-url")
    Authorization authorize(@RequestParam @Pattern(regexp="mp|open") String scene,
            @RequestParam(defaultValue="/") @Size(max=1024) String redirect,
            HttpServletRequest request, HttpServletResponse response) {
        limits.check("wechat-start", request.getRemoteAddr(), 30, Duration.ofMinutes(5));
        var channel = channel(scene);
        if (!redirect.matches("/(?!/)[a-zA-Z0-9/_-]*(\\?[^\\s#\\\\]*)?")) {
            throw new ApiException(400, "INVALID_REDIRECT", "只允许站内路径");
        }
        String state = UUID.randomUUID().toString().replace("-", "");
        String browser = UUID.randomUUID().toString();
        Duration ttl = Duration.ofMinutes(5);
        redis.opsForValue().set("wechat:" + state + ":" + browser, scene + ":" + redirect, ttl);
        response.addHeader("Set-Cookie", ResponseCookie.from("wx_browser", browser).secure(true).httpOnly(true)
                .sameSite("Lax").path("/api/app/auth/wechat").maxAge(ttl).build().toString());
        return new Authorization(UriComponentsBuilder.fromUriString("https://open.weixin.qq.com/connect/" + channel.endpoint())
                .queryParam("appid", "{id}").queryParam("redirect_uri", "{redirect}")
                .queryParam("response_type", "code").queryParam("scope", channel.scope()).queryParam("state", state)
                .fragment("wechat_redirect").encode().buildAndExpand(channel.appId(), callback).toUriString());
    }

    @GetMapping("/callback")
    Callback callback(@RequestParam @Pattern(regexp="[a-f0-9]{32}") String state,
            @RequestParam @Pattern(regexp="[A-Za-z0-9_-]{1,256}") String code,
            @CookieValue(name="wx_browser", defaultValue="") String browser, HttpServletRequest request) {
        limits.check("wechat-login", request.getRemoteAddr(), 30, Duration.ofMinutes(5));
        String pending = redis.opsForValue().getAndDelete("wechat:" + state + ":" + browser);
        if (pending == null) throw new ApiException(401, "INVALID_STATE", "授权已失效，请重新登录");
        String[] parts = pending.split(":", 2);
        var channel = channel(parts[0]);
        var identity = client.exchange(channel.appId(), channel.secret(), code);
        if (identity.openId() == null || identity.openId().isBlank() || identity.openId().length() > 254
                || (identity.unionId() != null && (identity.unionId().isBlank() || identity.unionId().length() > 128))) {
            throw new ApiException(502, "WECHAT_FAILED", "微信身份无效");
        }
        return new Callback(identities.login(channel.provider(), identity.openId(), identity.unionId()), parts[1]);
    }
}
