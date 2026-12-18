package com.project.wallet.service.auth;

import com.project.wallet.exception.ApiException;
import com.project.wallet.config.AppProperties;
import com.project.wallet.dto.auth.AuthDtos.TokenResponse;
import com.project.wallet.entity.auth.RefreshToken;
import com.project.wallet.entity.user.User;
import com.project.wallet.repository.auth.RefreshTokenRepository;
import com.project.wallet.repository.user.UserRepository;
import com.project.wallet.security.JwtService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phát hành và xoay vòng refresh token.
 * - Chỉ lưu bản băm SHA-256 của token (token là 32 byte ngẫu nhiên nên băm nhanh vẫn an toàn).
 * - Mỗi lần refresh đánh dấu token cũ đã dùng và cấp token mới cùng "họ" (family).
 * - Dùng lại token đã dùng nghĩa là có thể bị đánh cắp: thu hồi cả họ.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository refreshTokens;
    private final JwtService jwt;
    private final UserRepository users;
    private final AppProperties props;

    /** Đăng nhập mới: bắt đầu một họ refresh token mới. */
    @Transactional
    public TokenResponse issueNew(User user) {
        return issue(user, UUID.randomUUID());
    }

    /**
     * noRollbackFor: khi phát hiện dùng lại token ta thu hồi cả họ rồi mới ném lỗi,
     * nếu transaction bị rollback thì việc thu hồi cũng mất.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse rotate(String presented) {
        RefreshToken row = refreshTokens.findByTokenHashForUpdate(sha256Hex(presented))
            .orElseThrow(() -> ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Refresh token không hợp lệ"));

        Instant now = Instant.now();
        if (row.isUsedOrRevoked()) {
            refreshTokens.revokeFamily(row.getFamilyId(), now);
            log.warn("Phát hiện dùng lại refresh token: userId={}, family={}", row.getUserId(), row.getFamilyId());
            throw ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Refresh token không hợp lệ");
        }
        if (row.isExpired(now)) {
            throw ApiException.unauthorized("REFRESH_TOKEN_EXPIRED", "Phiên đăng nhập đã hết hạn");
        }
        User user = users.findById(row.getUserId()).filter(User::isActive).orElse(null);
        if (user == null) {
            refreshTokens.revokeFamily(row.getFamilyId(), now);
            throw ApiException.unauthorized("INVALID_REFRESH_TOKEN", "Refresh token không hợp lệ");
        }

        row.markUsed(now);
        refreshTokens.save(row);
        return issue(user, row.getFamilyId());
    }

    /** Đăng xuất: thu hồi cả họ của token này. Luôn thành công (không tiết lộ token có tồn tại hay không). */
    @Transactional
    public void revokeByToken(String presented) {
        refreshTokens.revokeFamilyByTokenHash(sha256Hex(presented), Instant.now());
    }

    /** Thu hồi toàn bộ token của user (dùng khi khóa tài khoản hoặc đổi mật khẩu). */
    @Transactional
    public void revokeAllForUser(long userId) {
        refreshTokens.revokeAllForUser(userId, Instant.now());
    }

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void purgeExpired() {
        refreshTokens.purgeExpiredBefore(Instant.now().minus(7, ChronoUnit.DAYS));
    }

    private TokenResponse issue(User user, UUID familyId) {
        String refresh = newRefreshToken();
        Instant expiresAt = Instant.now().plus(props.jwt().refreshTtl());
        refreshTokens.save(new RefreshToken(user.getId(), sha256Hex(refresh), familyId, expiresAt));
        JwtService.AccessToken access = jwt.issue(user.getId(), user.getRole().name());
        return new TokenResponse(access.value(), refresh, "Bearer", access.expiresInSeconds());
    }

    private static String newRefreshToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
