package com.project.wallet.security;

import com.project.wallet.exception.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Per-client Redis Lua token-bucket rate limiter for money-moving APIs.
 * Fails open with a warning log if Redis is unavailable.
 * Do not annotate with @Component so Spring Boot does not register it twice.
 */
public class ApiRateLimitFilter extends OncePerRequestFilter {

    private static final int CAPACITY = 100;
    private static final int REFILL_PER_SECOND = 50;

    private static final DefaultRedisScript<Long> TOKEN_BUCKET = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refill_rate = tonumber(ARGV[2])
            local now_ms = tonumber(ARGV[3])
            local requested = tonumber(ARGV[4])

            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local last_ts = tonumber(data[2])

            if tokens == nil then
                tokens = capacity
                last_ts = now_ms
            else
                local elapsed_sec = math.max(0, (now_ms - last_ts) / 1000.0)
                tokens = math.min(capacity, tokens + elapsed_sec * refill_rate)
                last_ts = now_ms
            end

            local allowed = 0
            if tokens >= requested then
                tokens = tokens - requested
                allowed = 1
            end

            redis.call('HMSET', key, 'tokens', tokens, 'ts', last_ts)
            redis.call('PEXPIRE', key, 60000)
            return allowed
            """, Long.class);

    private final StringRedisTemplate redis;
    private final HandlerExceptionResolver resolver;

    public ApiRateLimitFilter(StringRedisTemplate redis, HandlerExceptionResolver resolver) {
        this.redis = redis;
        this.resolver = resolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !(uri.startsWith("/api/v1/transfers")
                || uri.startsWith("/api/v1/external-transfers")
                || uri.startsWith("/api/v1/batches")
                || uri.startsWith("/api/v1/accounts"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            chain.doFilter(req, res);
            return;
        }

        try {
            String key = "rl:tb:" + auth.getName();
            Long allowed = redis.execute(
                    TOKEN_BUCKET,
                    List.of(key),
                    String.valueOf(CAPACITY),
                    String.valueOf(REFILL_PER_SECOND),
                    String.valueOf(System.currentTimeMillis()),
                    "1");
            if (allowed != null && allowed == 0L) {
                resolver.resolveException(req, res, null,
                        ApiException.tooManyRequests("RATE_LIMITED", "Too many requests, please retry later"));
                return;
            }
        } catch (DataAccessException e) {
            logger.warn("API rate limiter skipped due to Redis error", e);
        }
        chain.doFilter(req, res);
    }
}
