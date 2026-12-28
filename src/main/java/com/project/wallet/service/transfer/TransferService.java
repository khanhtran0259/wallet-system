package com.project.wallet.service.transfer;

import com.project.wallet.dto.transfer.TransferDtos.TopUpRequest;
import com.project.wallet.dto.transfer.TransferDtos.TransferRequest;
import com.project.wallet.dto.transfer.TransferDtos.TransferResponse;
import com.project.wallet.exception.ApiException;
import com.project.wallet.utils.Hashes;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Internal money transfer using pessimistic locking.
 * The entire operation runs within a single READ COMMITTED transaction.
 * FAILED transactions are returned normally (without throwing an exception)
 * so that the FAILED record can be committed.
 */
@Service
public class TransferService {

    private static final String TOPUP_SOURCE = "000000000000"; // Created in V3

    private static final int MAX_ATTEMPTS = 4; // 1 initial attempt + up to 3 retries

    private static final String SELECT_TRANSFER = """
        SELECT t.id, f.account_number AS from_number, r.account_number AS to_number,
               t.amount, t.status, t.failure_code, t.created_at, t.request_hash
        FROM transfers t
        JOIN accounts f ON f.id = t.from_id
        JOIN accounts r ON r.id = t.to_id
        """;

    private record Stored(TransferResponse response, String requestHash) {}

    private record Locked(long id, long balance, String status) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public TransferService(JdbcClient jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Admin-only operation: uses the system account as the source, which is allowed to have a negative balance. */
    public TransferResponse topUp(long adminId, String idempotencyKey, TopUpRequest request) {
        TransferRequest asTransfer =
                new TransferRequest(TOPUP_SOURCE, request.toAccountNumber(), request.amount());
        return submit(adminId, idempotencyKey, asTransfer, true, false);
    }

    /**
     * Internal ledger movement used by external-transfer orchestration (hold, settle, refund).
     * Allows SYSTEM accounts as source or destination without requiring user ownership of SYSTEM accounts.
     */
    public TransferResponse systemTransfer(
            long clientId,
            String idempotencyKey,
            String fromAccountNumber,
            String toAccountNumber,
            long amount) {
        TransferRequest request = new TransferRequest(
                fromAccountNumber, toAccountNumber, java.math.BigDecimal.valueOf(amount));
        return submit(clientId, idempotencyKey, request, false, true);
    }

    public TransferResponse transfer(long userId, String idempotencyKey, TransferRequest request) {
        return submit(userId, idempotencyKey, request, false, false);
    }

    private TransferResponse submit(
            long userId, String idempotencyKey, TransferRequest request, boolean isTopUp, boolean allowSystem) {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be between 1 and 128 characters");
        }
        if (request.fromAccountNumber().equals(request.toAccountNumber())) {
            throw ApiException.badRequest("SAME_ACCOUNT",
                    "Source and destination accounts must be different");
        }
        long amount = request.amount().longValueExact();
        String hash = Hashes.sha256Hex(
                request.fromAccountNumber() + "|" + request.toAccountNumber() + "|" + amount);
        return withRetry(() -> tx.execute(
                s -> execute(userId, idempotencyKey, hash, request, amount, isTopUp, allowSystem)));
    }

    /** The sender can view transactions in any status; the recipient can only view successful transactions. */
    public TransferResponse get(long userId, UUID id) {
        return jdbc.sql(SELECT_TRANSFER + """
                WHERE t.id = :id
                  AND (t.client_id = :user OR (r.owner_id = :user AND t.status = 'SUCCESS'))
                """)
                .param("id", id)
                .param("user", userId)
                .query(TransferService::mapRow)
                .optional()
                .map(Stored::response)
                .orElseThrow(() -> notFound("TRANSFER_NOT_FOUND", "Transfer not found"));
    }

    private TransferResponse execute(
            long userId, String key, String hash, TransferRequest request, long amount, boolean isTopUp, boolean allowSystem) {
        jdbc.sql("SET LOCAL lock_timeout = '2s'").update();
        if (!allowSystem) {
            requireActiveUser(userId);
        }

        // Only the wallet owner can initiate a transfer.
        // Do not distinguish between a non-existent account and an account that does not belong to the user.
        long fromId;
        long toId;
        if (allowSystem) {
            fromId = findAnyAccount(request.fromAccountNumber())
                    .orElseThrow(() -> notFound("SOURCE_ACCOUNT_NOT_FOUND", "Source account not found"));
            toId = findAnyAccount(request.toAccountNumber())
                    .orElseThrow(() -> notFound("DESTINATION_ACCOUNT_NOT_FOUND", "Destination account not found"));
        } else {
            fromId = (isTopUp ? findSystemAccount() : findWallet(request.fromAccountNumber(), userId))
                    .orElseThrow(() -> notFound("SOURCE_ACCOUNT_NOT_FOUND", "Source account not found"));
            toId = findWallet(request.toAccountNumber(), null)
                    .orElseThrow(() -> notFound("DESTINATION_ACCOUNT_NOT_FOUND", "Destination account not found"));
        }

        UUID id = UUID.randomUUID();
        // Duplicate requests currently in progress will wait here until the other transaction commits or rolls back.
        int inserted = jdbc.sql("""
                INSERT INTO transfers (id, client_id, idempotency_key, request_hash, from_id, to_id, amount)
                VALUES (:id, :client, :key, :hash, :from, :to, :amount)
                ON CONFLICT (client_id, idempotency_key) DO NOTHING
                """)
                .param("id", id)
                .param("client", userId)
                .param("key", key)
                .param("hash", hash)
                .param("from", fromId)
                .param("to", toId)
                .param("amount", amount)
                .update();
        if (inserted == 0) {
            return replay(userId, key, hash);
        }

        // Lock accounts in ID order to prevent deadlocks between A->B and B->A transfers.
        List<Locked> locked = jdbc.sql("""
                SELECT id, balance, status FROM accounts
                WHERE id IN (:a, :b) ORDER BY id FOR NO KEY UPDATE
                """)
                .param("a", fromId)
                .param("b", toId)
                .query((rs, n) -> new Locked(rs.getLong("id"), rs.getLong("balance"), rs.getString("status")))
                .list();
        Locked from = locked.stream().filter(a -> a.id() == fromId).findFirst().orElseThrow();
        Locked to = locked.stream().filter(a -> a.id() == toId).findFirst().orElseThrow();

        String failure = null;
        if (!"ACTIVE".equals(from.status())) {
            failure = "SOURCE_ACCOUNT_NOT_ACTIVE";
        } else if (!"ACTIVE".equals(to.status())) {
            failure = "DESTINATION_ACCOUNT_NOT_ACTIVE";
        } else if (!isTopUp && from.balance() < amount) {
            failure = "INSUFFICIENT_FUNDS";
        }

        if (failure != null) {
            finish(id, "FAILED", failure);
        } else {
            move(id, fromId, -amount, "TRANSFER_DEBITED");
            move(id, toId, amount, "TRANSFER_CREDITED");
            finish(id, "SUCCESS", null);
        }
        return findByKey(userId, key).response();
    }

    /** One side of a transfer: update the balance, write the ledger entry, and create an outbox event for the corresponding account. */
    private void move(UUID transferId, long accountId, long delta, String eventType) {
        long balanceAfter = jdbc.sql(
                        "UPDATE accounts SET balance = balance + :delta WHERE id = :id RETURNING balance")
                .param("delta", delta)
                .param("id", accountId)
                .query(Long.class)
                .single();
        jdbc.sql("""
                INSERT INTO ledger_entries (transfer_id, account_id, amount, balance_after)
                VALUES (:transfer, :account, :amount, :after)
                """)
                .param("transfer", transferId)
                .param("account", accountId)
                .param("amount", delta)
                .param("after", balanceAfter)
                .update();
        jdbc.sql("""
                INSERT INTO outbox (account_id, event_type, payload)
                VALUES (:account, :type, jsonb_build_object(
                    'transferId', CAST(:transfer AS text),
                    'accountId', CAST(:account AS bigint),
                    'amount', CAST(:amount AS bigint)))
                """)
                .param("account", accountId)
                .param("type", eventType)
                .param("transfer", transferId.toString())
                .param("amount", delta)
                .update();
    }

    private void finish(UUID id, String status, String failureCode) {
        jdbc.sql("""
                UPDATE transfers SET status = :status, failure_code = :failure, updated_at = now()
                WHERE id = :id
                """)
                .param("status", status)
                .param("failure", failureCode)
                .param("id", id)
                .update();
    }

    private TransferResponse replay(long userId, String key, String hash) {
        Stored stored = findByKey(userId, key);
        if (!stored.requestHash().equals(hash)) {
            throw new ApiException(HttpStatus.valueOf(422), "IDEMPOTENCY_CONFLICT",
                    "Idempotency-Key has already been used for a different request");
        }
        return stored.response();
    }

    private Stored findByKey(long userId, String key) {
        return jdbc.sql(SELECT_TRANSFER + " WHERE t.client_id = :client AND t.idempotency_key = :key")
                .param("client", userId)
                .param("key", key)
                .query(TransferService::mapRow)
                .single();
    }

    /** A valid access token does not allow money transfers if the user has been locked. */
    private void requireActiveUser(long userId) {
        boolean active = jdbc.sql("SELECT count(*) FROM users WHERE id = :id AND status = 'ACTIVE'")
                .param("id", userId)
                .query(Long.class)
                .single() == 1;
        if (!active) {
            throw ApiException.forbidden("ACCOUNT_LOCKED", "Account is locked");
        }
    }

    private Optional<Long> findWallet(String accountNumber, Long ownerId) {
        String sql = "SELECT id FROM accounts WHERE account_number = :number AND type = 'WALLET'";
        if (ownerId == null) {
            return jdbc.sql(sql).param("number", accountNumber).query(Long.class).optional();
        }
        return jdbc.sql(sql + " AND owner_id = :owner")
                .param("number", accountNumber)
                .param("owner", ownerId)
                .query(Long.class)
                .optional();
    }

    private Optional<Long> findSystemAccount() {
        return jdbc.sql("SELECT id FROM accounts WHERE account_number = :number AND type = 'SYSTEM'")
                .param("number", TOPUP_SOURCE)
                .query(Long.class)
                .optional();
    }

    private Optional<Long> findAnyAccount(String accountNumber) {
        return jdbc.sql("SELECT id FROM accounts WHERE account_number = :number")
                .param("number", accountNumber)
                .query(Long.class)
                .optional();
    }

    private <T> T withRetry(Supplier<T> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return action.get();
            } catch (CannotCreateTransactionException e) {
                throw busy();
            } catch (RuntimeException e) {
                String state = sqlState(e);
                if ("55P03".equals(state)) { // lock_timeout exceeded
                    throw busy();
                }
                if (!"40001".equals(state) && !"40P01".equals(state)) {
                    throw e;
                }
                if (attempt == MAX_ATTEMPTS) {
                    throw busy();
                }
                backoff(attempt);
            }
        }
    }

    private static String sqlState(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(5, 20L * attempt + 5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy();
        }
    }

    private static ApiException busy() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "BUSY",
                "The system is currently busy. Please retry using the same Idempotency-Key");
    }

    private static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message);
    }

    private static Stored mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new Stored(
                new TransferResponse(
                        rs.getObject("id", UUID.class),
                        rs.getString("from_number"),
                        rs.getString("to_number"),
                        rs.getLong("amount"),
                        rs.getString("status"),
                        rs.getString("failure_code"),
                        createdAt.toInstant()),
                rs.getString("request_hash"));
    }
}
