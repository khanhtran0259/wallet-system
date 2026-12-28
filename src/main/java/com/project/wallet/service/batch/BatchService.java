package com.project.wallet.service.batch;

import com.project.wallet.dto.batch.BatchDtos.BatchItemRequest;
import com.project.wallet.dto.batch.BatchDtos.BatchItemView;
import com.project.wallet.dto.batch.BatchDtos.BatchResponse;
import com.project.wallet.dto.batch.BatchDtos.CreateBatchRequest;
import com.project.wallet.exception.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BatchService {

    private final JdbcClient jdbc;

    @Transactional
    public BatchResponse create(long creatorId, String idempotencyKey, CreateBatchRequest request) {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be between 1 and 128 characters");
        }

        Long fromAccountId = jdbc.sql("""
                SELECT id FROM accounts
                WHERE account_number = :number AND owner_id = :owner AND type = 'WALLET'
                """)
                .param("number", request.fromAccountNumber())
                .param("owner", creatorId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "SOURCE_ACCOUNT_NOT_FOUND", "Source account not found"));

        long totalAmount = 0L;
        for (BatchItemRequest item : request.items()) {
            totalAmount = Math.addExact(totalAmount, item.amount().longValueExact());
        }

        UUID batchId = UUID.randomUUID();
        int inserted = jdbc.sql("""
                INSERT INTO batches (id, creator_id, from_account_id, idempotency_key, total_count, total_amount)
                VALUES (:id, :creator, :fromAccount, :key, :totalCount, :totalAmount)
                ON CONFLICT (creator_id, idempotency_key) DO NOTHING
                """)
                .param("id", batchId)
                .param("creator", creatorId)
                .param("fromAccount", fromAccountId)
                .param("key", idempotencyKey)
                .param("totalCount", request.items().size())
                .param("totalAmount", totalAmount)
                .update();

        if (inserted == 0) {
            return findByCreatorAndKey(creatorId, idempotencyKey);
        }

        int lineNo = 1;
        for (BatchItemRequest item : request.items()) {
            jdbc.sql("""
                    INSERT INTO batch_items (batch_id, line_no, to_account_number, amount)
                    VALUES (:batchId, :lineNo, :toNumber, :amount)
                    """)
                    .param("batchId", batchId)
                    .param("lineNo", lineNo++)
                    .param("toNumber", item.toAccountNumber())
                    .param("amount", item.amount().longValueExact())
                    .update();
        }

        return findById(batchId);
    }

    @Transactional
    public BatchResponse approve(long approverId, UUID batchId) {
        return transitionApproval(approverId, batchId, "PROCESSING");
    }

    @Transactional
    public BatchResponse reject(long approverId, UUID batchId) {
        return transitionApproval(approverId, batchId, "REJECTED");
    }

    private BatchResponse transitionApproval(long approverId, UUID batchId, String targetStatus) {
        var row = jdbc.sql("""
                SELECT creator_id, status FROM batches WHERE id = :id FOR UPDATE
                """)
                .param("id", batchId)
                .query((rs, n) -> new Object[]{rs.getLong("creator_id"), rs.getString("status")})
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "BATCH_NOT_FOUND", "Batch not found"));

        long creatorId = (Long) row[0];
        String currentStatus = (String) row[1];

        if (creatorId == approverId) {
            throw ApiException.forbidden("MAKER_CHECKER_VIOLATION",
                    "Batch creator cannot approve or reject their own batch");
        }
        if (!"PENDING_APPROVAL".equals(currentStatus)) {
            throw ApiException.conflict("INVALID_BATCH_STATUS",
                    "Batch is already in status " + currentStatus);
        }

        jdbc.sql("""
                UPDATE batches
                SET status = :status, approver_id = :approver, updated_at = now()
                WHERE id = :id
                """)
                .param("status", targetStatus)
                .param("approver", approverId)
                .param("id", batchId)
                .update();

        return findById(batchId);
    }

    @Transactional(readOnly = true)
    public BatchResponse get(long requesterId, boolean isAdmin, UUID batchId) {
        BatchResponse batch = jdbc.sql("""
                SELECT b.id, a.account_number AS from_number, b.status,
                       b.total_count, b.total_amount, b.success_count, b.failed_count,
                       b.created_at, b.updated_at, b.creator_id
                FROM batches b
                JOIN accounts a ON a.id = b.from_account_id
                WHERE b.id = :id
                """)
                .param("id", batchId)
                .query((rs, n) -> {
                    long creatorId = rs.getLong("creator_id");
                    if (!isAdmin && creatorId != requesterId) {
                        return null;
                    }
                    return new BatchResponse(
                            rs.getObject("id", UUID.class),
                            rs.getString("from_number"),
                            rs.getString("status"),
                            rs.getInt("total_count"),
                            rs.getLong("total_amount"),
                            rs.getInt("success_count"),
                            rs.getInt("failed_count"),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant());
                })
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "BATCH_NOT_FOUND", "Batch not found"));
        return batch;
    }

    @Transactional(readOnly = true)
    public List<BatchItemView> getItems(long requesterId, boolean isAdmin, UUID batchId, int limit, int offset) {
        get(requesterId, isAdmin, batchId);
        int effectiveLimit = Math.max(1, Math.min(limit, 200));
        int effectiveOffset = Math.max(0, offset);
        return jdbc.sql("""
                SELECT line_no, to_account_number, amount, status, transfer_id, failure_code
                FROM batch_items
                WHERE batch_id = :batchId
                ORDER BY line_no
                LIMIT :limit OFFSET :offset
                """)
                .param("batchId", batchId)
                .param("limit", effectiveLimit)
                .param("offset", effectiveOffset)
                .query((rs, n) -> new BatchItemView(
                        rs.getInt("line_no"),
                        rs.getString("to_account_number"),
                        rs.getLong("amount"),
                        rs.getString("status"),
                        rs.getObject("transfer_id", UUID.class),
                        rs.getString("failure_code")))
                .list();
    }

    private BatchResponse findByCreatorAndKey(long creatorId, String key) {
        return jdbc.sql("""
                SELECT b.id, a.account_number AS from_number, b.status,
                       b.total_count, b.total_amount, b.success_count, b.failed_count,
                       b.created_at, b.updated_at
                FROM batches b
                JOIN accounts a ON a.id = b.from_account_id
                WHERE b.creator_id = :creator AND b.idempotency_key = :key
                """)
                .param("creator", creatorId)
                .param("key", key)
                .query((rs, n) -> new BatchResponse(
                        rs.getObject("id", UUID.class),
                        rs.getString("from_number"),
                        rs.getString("status"),
                        rs.getInt("total_count"),
                        rs.getLong("total_amount"),
                        rs.getInt("success_count"),
                        rs.getInt("failed_count"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .single();
    }

    private BatchResponse findById(UUID batchId) {
        return jdbc.sql("""
                SELECT b.id, a.account_number AS from_number, b.status,
                       b.total_count, b.total_amount, b.success_count, b.failed_count,
                       b.created_at, b.updated_at
                FROM batches b
                JOIN accounts a ON a.id = b.from_account_id
                WHERE b.id = :id
                """)
                .param("id", batchId)
                .query((rs, n) -> new BatchResponse(
                        rs.getObject("id", UUID.class),
                        rs.getString("from_number"),
                        rs.getString("status"),
                        rs.getInt("total_count"),
                        rs.getLong("total_amount"),
                        rs.getInt("success_count"),
                        rs.getInt("failed_count"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .single();
    }
}
