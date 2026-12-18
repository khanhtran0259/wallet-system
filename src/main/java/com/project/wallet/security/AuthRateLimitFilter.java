package com.project.wallet.security;

import com.project.wallet.exception.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Không gắn @Component, vì Spring Boot sẽ đăng ký thêm lần nữa như một servlet filter và filter chạy hai lần.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> LIMITED = Set.of(
        "/api/v1/auth/login",
        "/api/v1/auth/register",
        "/api/v1/auth/verify-otp",
        "/api/v1/auth/resend-otp",
        "/api/v1/auth/refresh");
    private static final int MAX_PER_MINUTE = 30;
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>("""
        local n = redis.call('INCR', KEYS[1])
        if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
        return n
        """, Long.class);

    private final StringRedisTemplate redis;
    private final HandlerExceptionResolver resolver;

    public AuthRateLimitFilter(StringRedisTemplate redis, HandlerExceptionResolver resolver) {
        this.redis = redis;
        this.resolver = resolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !LIMITED.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        try {
            String key = "rl:" + req.getRequestURI() + ":" + req.getRemoteAddr();
            Long count = redis.execute(INCR_WITH_TTL, List.of(key), "60000");
            if (count != null && count > MAX_PER_MINUTE) {
                resolver.resolveException(req, res, null,
                    ApiException.tooManyRequests("RATE_LIMITED", "Quá nhiều yêu cầu, vui lòng thử lại sau"));
                return;
            }
        } catch (DataAccessException e) {
            logger.warn("Rate limiter bỏ qua vì Redis lỗi", e);
        }
        chain.doFilter(req, res);
    }
}
