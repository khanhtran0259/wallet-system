package com.project.wallet.service.auth;

import com.project.wallet.exception.ApiException;
import com.project.wallet.utils.PhoneNumbers;
import com.project.wallet.dto.auth.AuthDtos.LoginRequest;
import com.project.wallet.dto.auth.AuthDtos.RegisterRequest;
import com.project.wallet.dto.auth.AuthDtos.RegisterResponse;
import com.project.wallet.dto.auth.AuthDtos.TokenResponse;
import com.project.wallet.dto.auth.AuthDtos.VerifyOtpRequest;
import com.project.wallet.entity.user.User;
import com.project.wallet.repository.user.UserRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Điều phối đăng ký, OTP, đăng nhập. Cố ý KHÔNG đặt @Transactional ở đây:
 * băm Argon2 (tốn CPU) và gửi email không được giữ một transaction mở.
 */
@Service
public class AuthService {

    private final PasswordEncoder encoder;
    private final UserRepository users;
    private final RegistrationService registration;
    private final OtpService otp;
    private final TokenService tokens;
    private final LoginAttemptLimiter limiter;

    /** Băm giả để thời gian trả lời không tiết lộ số điện thoại có tồn tại hay không. */
    private final String dummyHash;

    public AuthService(
            PasswordEncoder encoder,
            UserRepository users,
            RegistrationService registration,
            OtpService otp,
            TokenService tokens,
            LoginAttemptLimiter limiter) {
        this.encoder = encoder;
        this.users = users;
        this.registration = registration;
        this.otp = otp;
        this.tokens = tokens;
        this.limiter = limiter;
        this.dummyHash = encoder.encode("dummy-password-for-timing");
    }

    public RegisterResponse register(RegisterRequest request) {
        String phone = PhoneNumbers.normalize(request.phone());
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String fullName = request.fullName().trim().replaceAll("\\s+", " ");
        String hash = encoder.encode(request.password());

        RegistrationService.Registered registered = registration.register(phone, email, fullName, hash);
        otp.issueAndSend(registered.userId(), email);
        return new RegisterResponse(
            registered.userId(),
            registered.accountNumber(),
            "Đã gửi mã xác minh tới email của bạn");
    }

    public void verifyOtp(VerifyOtpRequest request) {
        User user = PhoneNumbers.tryNormalize(request.phone())
            .flatMap(users::findByPhone)
            .orElseThrow(() -> ApiException.badRequest("INVALID_OTP", "Mã xác minh không đúng hoặc đã hết hạn"));
        if (user.isVerified()) {
            return;
        }
        otp.verify(user.getId(), request.code());
        users.markVerified(user.getId(), Instant.now());
    }

    /** Luôn trả giống nhau: không lộ số đã đăng ký, kể cả qua lỗi cooldown. */
    public void resendOtp(String rawPhone) {
        Optional<User> user = PhoneNumbers.tryNormalize(rawPhone).flatMap(users::findByPhone);
        if (user.isPresent() && !user.get().isVerified()) {
            try {
                otp.resend(user.get().getId(), user.get().getEmail());
            } catch (ApiException e) {
                if (!"OTP_COOLDOWN".equals(e.getCode())) {
                    throw e;
                }
            }
        }
    }

    public TokenResponse login(LoginRequest request) {
        Optional<String> phone = PhoneNumbers.tryNormalize(request.phone());
        if (phone.isEmpty()) {
            throw invalidCredentials();
        }
        limiter.check(phone.get());

        Optional<User> user = users.findByPhone(phone.get());
        String hash = user.map(User::getPasswordHash).orElse(dummyHash);
        boolean passwordOk = encoder.matches(request.password(), hash);
        if (user.isEmpty() || !passwordOk) {
            limiter.recordFailure(phone.get());
            throw invalidCredentials();
        }
        if (!user.get().isActive()) {
            throw ApiException.forbidden("ACCOUNT_LOCKED", "Tài khoản đang bị khóa");
        }
        if (!user.get().isVerified()) {
            throw ApiException.forbidden("ACCOUNT_NOT_VERIFIED", "Vui lòng xác minh email trước khi đăng nhập");
        }
        limiter.reset(phone.get());
        return tokens.issueNew(user.get());
    }

    public TokenResponse refresh(String refreshToken) {
        return tokens.rotate(refreshToken);
    }

    public void logout(String refreshToken) {
        tokens.revokeByToken(refreshToken);
    }

    private static ApiException invalidCredentials() {
        return ApiException.unauthorized("INVALID_CREDENTIALS", "Số điện thoại hoặc mật khẩu không đúng");
    }
}
