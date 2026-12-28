package com.project.wallet.dto.batch;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class BatchDtos {

    private BatchDtos() {}

    public record BatchItemRequest(
            @NotNull @Pattern(regexp = "[0-9]{12}") String toAccountNumber,
            @NotNull @Digits(integer = 13, fraction = 0)
            @DecimalMin("1") @DecimalMax("1000000000000") BigDecimal amount) {}

    public record CreateBatchRequest(
            @NotNull @Pattern(regexp = "[0-9]{12}") String fromAccountNumber,
            @NotEmpty @Size(max = 10000) List<@Valid BatchItemRequest> items) {}

    public record BatchItemView(
            int lineNo,
            String toAccountNumber,
            long amount,
            String status,
            UUID transferId,
            String failureCode) {}

    public record BatchResponse(
            UUID id,
            String fromAccountNumber,
            String status,
            int totalCount,
            long totalAmount,
            int successCount,
            int failedCount,
            Instant createdAt,
            Instant updatedAt) {}
}
