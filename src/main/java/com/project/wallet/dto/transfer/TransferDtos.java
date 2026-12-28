package com.project.wallet.dto.transfer;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Request and response DTOs for /api/v1/transfers. */
public final class TransferDtos {

    private TransferDtos() {
    }

    /** Use BigDecimal for amount: Jackson truncates 1000.9 to 1000 by default when using long. */
    public record TransferRequest(
            @NotNull @Pattern(regexp = "[0-9]{12}") String fromAccountNumber,
            @NotNull @Pattern(regexp = "[0-9]{12}") String toAccountNumber,
            @NotNull @Digits(integer = 13, fraction = 0)
            @DecimalMin("1") @DecimalMax("1000000000000") BigDecimal amount) {}

    public record TopUpRequest(
            @NotNull @Pattern(regexp = "[0-9]{12}") String toAccountNumber,
            @NotNull @Digits(integer = 13, fraction = 0)
            @DecimalMin("1") @DecimalMax("1000000000000") BigDecimal amount) {}

    public record TransferResponse(
            UUID id,
            String fromAccountNumber,
            String toAccountNumber,
            long amount,
            String status,
            String failureCode,
            Instant createdAt) {}
}
