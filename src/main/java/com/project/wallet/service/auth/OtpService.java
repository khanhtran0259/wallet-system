package com.project.wallet.service.auth;

import com.project.wallet.exception.ApiException;
import com.project.wallet.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * OTP lưu trong Redis (tự hết hạn). Redis chỉ giữ bản HMAC của mã, không giữ mã gốc.
 * Redis lỗi thì không phát hành được OTP (đóng kín, không cho qua).
 */
@Service
public class OtpService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>("""
        local n = redis.call('INCR', KEYS[1])
        if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
        return n
        """, Long.class);

    private final StringRedisTemplate redis;
    private final MailService mail;
    private final AppProperties props;

    public OtpService(StringRedisTemplate redis, MailService mail, AppProperties props) {
        this.redis = redis;
        this.mail = mail;
        this.props = props;
    }

    /** Tạo mã mới, ghi đè mã cũ, đặt lại bộ đếm nhập sai, rồi gửi email. */
    public void issueAndSend(long userId, String email) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        redis.opsForValue().set(codeKey(userId), hmac(userId, code), props.otp().ttl());
        redis.delete(attemptsKey(userId));
        redis.opsForValue().set(cooldownKey(userId), "1", props.otp().resendCooldown());
        mail.sendOtp(email, code, props.otp().ttl());
    }

    /** Gửi lại mã, giới hạn tần suất theo khoảng chờ. */
    public void resend(long userId, String email) {
        Boolean allowed = redis.opsForValue().setIfAbsent(cooldownKey(userId), "1", props.otp().resendCooldown());
        if (!Boolean.TRUE.equals(allowed)) {
            throw ApiException.tooManyRequests("OTP_COOLDOWN", "Vui lòng đợi một chút trước khi yêu cầu mã mới");
        }
        issueAndSend(userId, email);
    }

    /** Kiểm tra mã. Sai quá số lần cho phép thì khóa đến khi mã hết hạn hoặc được cấp mã mới. */
    public void verify(long userId, String code) {
        Long attempts = redis.execute(
            INCR_WITH_TTL,
            List.of(attemptsKey(userId)),
            String.valueOf(props.otp().ttl().toMillis()));
        if (attempts != null && attempts > props.otp().maxAttempts()) {
            throw ApiException.tooManyRequests("OTP_LOCKED", "Nhập sai quá nhiều lần, vui lòng yêu cầu mã mới");
        }
        String stored = redis.opsForValue().get(codeKey(userId));
        boolean ok = stored != null && MessageDigest.isEqual(
            stored.getBytes(StandardCharsets.UTF_8),
            hmac(userId, code).getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            throw ApiException.badRequest("INVALID_OTP", "Mã xác minh không đúng hoặc đã hết hạn");
        }
        redis.delete(List.of(codeKey(userId), attemptsKey(userId)));
    }

    private String hmac(long userId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(props.otp().secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((userId + ":" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String codeKey(long userId) {
        return "otp:verify:" + userId;
    }

    private static String attemptsKey(long userId) {
        return "otp:attempts:" + userId;
    }

    private static String cooldownKey(long userId) {
        return "otp:cooldown:" + userId;
    }
}
