package com.project.wallet.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Các request và response của /api/v1/auth/*. */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
        @NotBlank @Size(max = 20) String phone,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(max = 100) String fullName,
        @NotBlank @Size(min = 8, max = 128) String password) {}

    public record LoginRequest(
        @NotBlank @Size(max = 20) String phone,
        @NotBlank @Size(max = 128) String password) {}

    public record VerifyOtpRequest(
        @NotBlank @Size(max = 20) String phone,
        @NotBlank @Pattern(regexp = "\\d{6}", message = "Mã gồm 6 chữ số") String code) {}

    public record PhoneRequest(@NotBlank @Size(max = 20) String phone) {}

    public record RefreshRequest(@NotBlank @Size(max = 200) String refreshToken) {}

    public record RegisterResponse(long userId, String accountNumber, String message) {}

    public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {}
}
