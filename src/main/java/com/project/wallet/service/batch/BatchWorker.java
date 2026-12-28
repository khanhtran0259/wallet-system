package com.project.wallet.service.batch;

import com.project.wallet.dto.transfer.TransferDtos.TransferRequest;
import com.project.wallet.dto.transfer.TransferDtos.TransferResponse;
import com.project.wallet.exception.ApiException;
import com.project.wallet.service.transfer.TransferService;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Processes approved batches using a bounded thread pool (4 threads < 20 HikariCP pool)
 * and FOR UPDATE SKIP LOCKED for crash-safe resumption across multiple instances.
 */
@Service
public class BatchWorker {

    private static final Logger log = LoggerFactory.getLogger(BatchWorker.class);
    private static final int CHUNK_SIZE = 50;

    private record PendingItem(
            long itemId,
            UUID batchId,
            int lineNo,
            long creatorId,
            String fromAccountNumber,
            String toAccountNumber,
            long amount) {}

    private final JdbcClient jdbc;
    private final TransferService transfers;
    private final TransactionTemplate tx;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    public BatchWorker(JdbcClient jdbc, TransferService transfers, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.transfers = transfers;
        this.tx = new TransactionTemplate(txManager);
    }

    @PreDestroy
    void shutdown() {
        pool.shutdown();
    }

    @Scheduled(fixedDelay = 500)
    public void processPendingItems() {
        List<PendingItem> items = jdbc.sql("""
                SELECT i.id, i.batch_id, i.line_no, b.creator_id, a.account_number AS from_number,
                       i.to_account_number, i.amount
                FROM batch_items i
                JOIN batches b ON b.id = i.batch_id
                JOIN accounts a ON a.id = b.from_account_id
                WHERE b.status = 'PROCESSING' AND i.status = 'PENDING'
                ORDER BY i.id
                LIMIT :limit
                """)
                .param("limit", CHUNK_SIZE)
                .query((rs, n) -> new PendingItem(
                        rs.getLong("id"),
                        rs.getObject("batch_id", UUID.class),
                        rs.getInt("line_no"),
                        rs.getLong("creator_id"),
                        rs.getString("from_number"),
                        rs.getString("to_account_number"),
                        rs.getLong("amount")))
                .list();

        if (items.isEmpty()) {
            return;
        }

        List<CompletableFuture<Void>> futures = items.stream()
                .map(item -> CompletableFuture.runAsync(() -> processOne(item.itemId()), pool))
                .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
    }

    private void processOne(long itemId) {
        tx.executeWithoutResult(status -> {
            PendingItem locked = jdbc.sql("""
                    SELECT i.id, i.batch_id, i.line_no, b.creator_id, a.account_number AS from_number,
                           i.to_account_number, i.amount
                    FROM batch_items i
                    JOIN batches b ON b.id = i.batch_id
                    JOIN accounts a ON a.id = b.from_account_id
                    WHERE i.id = :id AND i.status = 'PENDING' AND b.status = 'PROCESSING'
                    FOR UPDATE OF i SKIP LOCKED
                    """)
                    .param("id", itemId)
                    .query((rs, n) -> new PendingItem(
                            rs.getLong("id"),
                            rs.getObject("batch_id", UUID.class),
                            rs.getInt("line_no"),
                            rs.getLong("creator_id"),
                            rs.getString("from_number"),
                            rs.getString("to_account_number"),
                            rs.getLong("amount")))
                    .optional()
                    .orElse(null);

            if (locked == null) {
                return;
            }

            String idemKey = "batch:" + locked.batchId() + ":" + locked.lineNo();
            String itemStatus;
            UUID transferId = null;
            String failureCode = null;

            try {
                TransferResponse response = transfers.transfer(
                        locked.creatorId(),
                        idemKey,
                        new TransferRequest(
                                locked.fromAccountNumber(),
                                locked.toAccountNumber(),
                                BigDecimal.valueOf(locked.amount())));
                transferId = response.id();
                if ("SUCCESS".equals(response.status())) {
                    itemStatus = "SUCCESS";
                } else {
                    itemStatus = "FAILED";
                    failureCode = response.failureCode();
                }
            } catch (ApiException ex) {
                itemStatus = "FAILED";
                failureCode = ex.getCode();
            } catch (Exception ex) {
                log.error("Unexpected error processing batch item id={}", locked.itemId(), ex);
                itemStatus = "FAILED";
                failureCode = "INTERNAL_ERROR";
            }

            jdbc.sql("""
                    UPDATE batch_items
                    SET status = :status, transfer_id = :transferId, failure_code = :failure, updated_at = now()
                    WHERE id = :id
                    """)
                    .param("status", itemStatus)
                    .param("transferId", transferId)
                    .param("failure", failureCode)
                    .param("id", locked.itemId())
                    .update();

            boolean isSuccess = "SUCCESS".equals(itemStatus);
            jdbc.sql("""
                    UPDATE batches
                    SET success_count = success_count + :succ,
                        failed_count  = failed_count + :fail,
                        status = CASE
                            WHEN success_count + failed_count + 1 >= total_count THEN
                                CASE WHEN failed_count + :fail > 0 THEN 'PARTIAL_FAILED' ELSE 'COMPLETED' END
                            ELSE status
                        END,
                        updated_at = now()
                    WHERE id = :batchId
                    """)
                    .param("succ", isSuccess ? 1 : 0)
                    .param("fail", isSuccess ? 0 : 1)
                    .param("batchId", locked.batchId())
                    .update();
        });
    }
}
