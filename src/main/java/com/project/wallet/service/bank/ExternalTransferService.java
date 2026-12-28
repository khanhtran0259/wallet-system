package com.project.wallet.service.bank;

import com.project.wallet.dto.bank.ExternalTransferDtos.ExternalTransferRequest;
import com.project.wallet.dto.bank.ExternalTransferDtos.ExternalTransferResponse;
import com.project.wallet.dto.transfer.TransferDtos.TransferResponse;
import com.project.wallet.exception.ApiException;
import com.project.wallet.service.bank.MockBankClient.BankOutcome;
import com.project.wallet.service.bank.MockBankClient.BankResult;
import com.project.wallet.service.transfer.TransferService;
import com.project.wallet.utils.Hashes;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates external bank transfers in 2 phases so the DB transaction never waits on the bank:
 * 1. Hold funds in EXTERNAL_SUSPENSE (000000000001)
 * 2. Call MockBankClient outside DB transaction (3s timeout)
 * 3. Settle (000000000001 -> 000000000002), Refund (000000000001 -> user), or mark UNKNOWN.
 */
@Service
@RequiredArgsConstructor
public class ExternalTransferService {

    public static final String SUSPENSE_ACCOUNT = "000000000001";
    public static final String SETTLEMENT_ACCOUNT = "000000000002";

    private record Stored(ExternalTransferResponse response, String requestHash, long clientId) {}

    private final JdbcClient jdbc;
    private final TransferService transfers;
    private final MockBankClient bankClient;

    public ExternalTransferResponse submit(long userId, String idempotencyKey, ExternalTransferRequest request) {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be between 1 and 128 characters");
        }
        long amount = request.amount().longValueExact();
        String hash = Hashes.sha256Hex(
                request.fromAccountNumber() + "|" + request.bankCode() + "|" + request.bankAccountNumber() + "|" + amount);

        Long fromAccountId = jdbc.sql("""
                SELECT id FROM accounts
                WHERE account_number = :number AND owner_id = :owner AND type = 'WALLET'
                """)
                .param("number", request.fromAccountNumber())
                .param("owner", userId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "SOURCE_ACCOUNT_NOT_FOUND", "Source account not found"));

        UUID extId = UUID.randomUUID();
        int inserted = jdbc.sql("""
                INSERT INTO external_transfers
                    (id, client_id, idempotency_key, request_hash, from_account_id, bank_code, bank_account_number, amount)
                VALUES (:id, :client, :key, :hash, :fromId, :bankCode, :bankAcc, :amount)
                ON CONFLICT (client_id, idempotency_key) DO NOTHING
                """)
                .param("id", extId)
                .param("client", userId)
                .param("key", idempotencyKey)
                .param("hash", hash)
                .param("fromId", fromAccountId)
                .param("bankCode", request.bankCode())
                .param("bankAcc", request.bankAccountNumber())
                .param("amount", amount)
                .update();

        if (inserted == 0) {
            Stored existing = findByKey(userId, idempotencyKey);
            if (!existing.requestHash().equals(hash)) {
                throw new ApiException(HttpStatus.valueOf(422), "IDEMPOTENCY_CONFLICT",
                        "Idempotency-Key has already been used for a different request");
            }
            return existing.response();
        }

        // Phase 1: Hold funds in suspense account
        TransferResponse hold = transfers.systemTransfer(
                userId,
                "ext-hold:" + extId,
                request.fromAccountNumber(),
                SUSPENSE_ACCOUNT,
                amount);

        if (!"SUCCESS".equals(hold.status())) {
            jdbc.sql("""
                    UPDATE external_transfers
                    SET status = 'FAILED', failure_code = :failure, hold_transfer_id = :holdId, updated_at = now()
                    WHERE id = :id
                    """)
                    .param("failure", hold.failureCode())
                    .param("holdId", hold.id())
                    .param("id", extId)
                    .update();
            return findById(extId).response();
        }

        jdbc.sql("""
                UPDATE external_transfers SET hold_transfer_id = :holdId, updated_at = now()
                WHERE id = :id
                """)
                .param("holdId", hold.id())
                .param("id", extId)
                .update();

        // Phase 2: Call external bank outside transaction
        BankResult result = bankClient.submit(extId, request.bankCode(), request.bankAccountNumber(), amount);
        return applyBankOutcome(extId, userId, request.fromAccountNumber(), amount, result);
    }

    @Transactional(readOnly = true)
    public ExternalTransferResponse get(long userId, UUID id) {
        Stored stored = findById(id);
        if (stored.clientId() != userId) {
            throw new ApiException(HttpStatus.NOT_FOUND, "EXTERNAL_TRANSFER_NOT_FOUND", "External transfer not found");
        }
        return stored.response();
    }

    public ExternalTransferResponse applyBankOutcome(
            UUID extId, long clientId, String fromAccountNumber, long amount, BankResult result) {
        if (result.outcome() == BankOutcome.SUCCESS) {
            TransferResponse settle = transfers.systemTransfer(
                    clientId,
                    "ext-settle:" + extId,
                    SUSPENSE_ACCOUNT,
                    SETTLEMENT_ACCOUNT,
                    amount);
            jdbc.sql("""
                    UPDATE external_transfers
                    SET status = 'SUCCESS', settle_transfer_id = :settleId,
                        bank_reference = :ref, updated_at = now()
                    WHERE id = :id AND status IN ('PENDING', 'UNKNOWN')
                    """)
                    .param("settleId", settle.id())
                    .param("ref", result.bankReference())
                    .param("id", extId)
                    .update();
        } else if (result.outcome() == BankOutcome.REJECTED) {
            TransferResponse refund = transfers.systemTransfer(
                    clientId,
                    "ext-refund:" + extId,
                    SUSPENSE_ACCOUNT,
                    fromAccountNumber,
                    amount);
            jdbc.sql("""
                    UPDATE external_transfers
                    SET status = 'FAILED', failure_code = :failure, refund_transfer_id = :refundId,
                        bank_reference = :ref, updated_at = now()
                    WHERE id = :id AND status IN ('PENDING', 'UNKNOWN')
                    """)
                    .param("failure", result.failureCode())
                    .param("refundId", refund.id())
                    .param("ref", result.bankReference())
                    .param("id", extId)
                    .update();
        } else {
            jdbc.sql("""
                    UPDATE external_transfers
                    SET status = 'UNKNOWN', failure_code = :failure, updated_at = now()
                    WHERE id = :id AND status = 'PENDING'
                    """)
                    .param("failure", result.failureCode())
                    .param("id", extId)
                    .update();
        }
        return findById(extId).response();
    }

    private Stored findByKey(long clientId, String key) {
        return jdbc.sql("""
                SELECT e.id, e.client_id, a.account_number AS from_number, e.bank_code, e.bank_account_number,
                       e.amount, e.status, e.failure_code, e.bank_reference, e.request_hash,
                       e.created_at, e.updated_at
                FROM external_transfers e
                JOIN accounts a ON a.id = e.from_account_id
                WHERE e.client_id = :client AND e.idempotency_key = :key
                """)
                .param("client", clientId)
                .param("key", key)
                .query((rs, n) -> mapRow(rs))
                .single();
    }

    private Stored findById(UUID id) {
        return jdbc.sql("""
                SELECT e.id, e.client_id, a.account_number AS from_number, e.bank_code, e.bank_account_number,
                       e.amount, e.status, e.failure_code, e.bank_reference, e.request_hash,
                       e.created_at, e.updated_at
                FROM external_transfers e
                JOIN accounts a ON a.id = e.from_account_id
                WHERE e.id = :id
                """)
                .param("id", id)
                .query((rs, n) -> mapRow(rs))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "EXTERNAL_TRANSFER_NOT_FOUND", "External transfer not found"));
    }

    private static Stored mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        ExternalTransferResponse resp = new ExternalTransferResponse(
                rs.getObject("id", UUID.class),
                rs.getString("from_number"),
                rs.getString("bank_code"),
                rs.getString("bank_account_number"),
                rs.getLong("amount"),
                rs.getString("status"),
                rs.getString("failure_code"),
                rs.getString("bank_reference"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
        return new Stored(resp, rs.getString("request_hash"), rs.getLong("client_id"));
    }
}
