package com.xiaozhi.platform.auth;

public interface WeChatClient {
    record Identity(String openId, String unionId) {}
    Identity exchange(String appId, String secret, String code);
}
