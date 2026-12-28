package com.project.wallet.dto.bank;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class ExternalTransferDtos {

    private ExternalTransferDtos() {}

    public record ExternalTransferRequest(
            @NotNull @Pattern(regexp = "[0-9]{12}") String fromAccountNumber,
            @NotBlank @Size(max = 20) String bankCode,
            @NotBlank @Pattern(regexp = "[0-9]{6,20}") String bankAccountNumber,
            @NotNull @Digits(integer = 13, fraction = 0)
            @DecimalMin("1") @DecimalMax("1000000000000") BigDecimal amount) {}

    public record ExternalTransferResponse(
            UUID id,
            String fromAccountNumber,
            String bankCode,
            String bankAccountNumber,
            long amount,
            String status,
            String failureCode,
            String bankReference,
            Instant createdAt,
            Instant updatedAt) {}
}
