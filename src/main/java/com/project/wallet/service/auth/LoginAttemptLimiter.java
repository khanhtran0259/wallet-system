package com.project.wallet.service.auth;

import com.project.wallet.exception.ApiException;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class LoginAttemptLimiter {

    private static final int MAX_FAILURES = 5;
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>("""
        local n = redis.call('INCR', KEYS[1])
        if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
        return n
        """, Long.class);

    private final StringRedisTemplate redis;

    public void check(String phone) {
        String value = redis.opsForValue().get(key(phone));
        if (value != null && Long.parseLong(value) >= MAX_FAILURES) {
            throw ApiException.tooManyRequests("TOO_MANY_ATTEMPTS", "Đăng nhập sai quá nhiều lần, vui lòng thử lại sau");
        }
    }

    public void recordFailure(String phone) {
        redis.execute(INCR_WITH_TTL, List.of(key(phone)), String.valueOf(WINDOW.toMillis()));
    }

    public void reset(String phone) {
        redis.delete(key(phone));
    }

    private static String key(String phone) {
        return "login:fail:" + phone;
    }
}
