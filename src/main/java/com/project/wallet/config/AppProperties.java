package com.project.wallet.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
    @Valid @NotNull Jwt jwt,
    @Valid @NotNull Otp otp,
    @Valid @NotNull Mail mail) {

    public record Jwt(
        @NotBlank @Size(min = 32) String secret,
        @NotBlank String issuer,
        @NotNull Duration accessTtl,
        @NotNull Duration refreshTtl) {}

    public record Otp(
        @NotBlank @Size(min = 16) String secret,
        @NotNull Duration ttl,
        @NotNull Duration resendCooldown,
        @Positive int maxAttempts) {}

    public record Mail(@NotBlank String from) {}
}
