package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;

@Service
public class RateLimiter {
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local count = redis.call('incr', KEYS[1])
            if count == 1 then redis.call('expire', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);
    private final StringRedisTemplate redis;

    RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void check(String operation, String subject, int limit, Duration period) {
        String key = "limit:" + operation + ":" + DigestUtils.md5DigestAsHex(subject.getBytes(StandardCharsets.UTF_8));
        Long count = redis.execute(INCREMENT, List.of(key), Long.toString(period.toSeconds()));
        if (count == null || count > limit) {
            throw new ApiException(429, "RATE_LIMITED", "请求过于频繁，请稍后再试");
        }
    }
}
