package com.project.wallet.service.outbox;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.project.wallet.config.KafkaTopicConfig;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls unpublished outbox rows using FOR UPDATE SKIP LOCKED and publishes them to Kafka.
 * Key = accountId to preserve per-account ordering.
 */
@Service
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH_SIZE = 100;
    private static final long SEND_TIMEOUT_SECONDS = 5L;

    private record OutboxRow(long id, long accountId, String eventType, String payload, Instant createdAt) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;

    public OutboxPublisher(
            JdbcClient jdbc,
            PlatformTransactionManager txManager,
            KafkaTemplate<String, String> kafka,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.kafka = kafka;
        this.objectMapper = objectMapper;
    }

    @Scheduled(fixedDelay = 250)
    public void publishBatch() {
        Integer processed;
        do {
            processed = tx.execute(status -> processOneBatch());
        } while (processed != null && processed == BATCH_SIZE);
    }

    private int processOneBatch() {
        List<OutboxRow> rows = jdbc.sql("""
                SELECT id, account_id, event_type, payload::text AS payload, created_at
                FROM outbox
                WHERE published_at IS NULL
                ORDER BY id
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
                """)
                .param("limit", BATCH_SIZE)
                .query((rs, n) -> new OutboxRow(
                        rs.getLong("id"),
                        rs.getLong("account_id"),
                        rs.getString("event_type"),
                        rs.getString("payload"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        if (rows.isEmpty()) {
            return 0;
        }

        List<Long> publishedIds = new ArrayList<>();
        List<Long> failedIds = new ArrayList<>();

        for (OutboxRow row : rows) {
            try {
                String message = buildEnvelope(row);
                kafka.send(
                        KafkaTopicConfig.TRANSFER_EVENTS_TOPIC,
                        String.valueOf(row.accountId()),
                        message)
                        .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                publishedIds.add(row.id());
            } catch (Exception ex) {
                log.warn("Failed to publish outbox event id={}: {}", row.id(), ex.getMessage());
                failedIds.add(row.id());
            }
        }

        if (!publishedIds.isEmpty()) {
            jdbc.sql("UPDATE outbox SET published_at = now() WHERE id IN (:ids)")
                    .param("ids", publishedIds)
                    .update();
        }
        if (!failedIds.isEmpty()) {
            jdbc.sql("UPDATE outbox SET attempts = attempts + 1 WHERE id IN (:ids)")
                    .param("ids", failedIds)
                    .update();
        }
        return rows.size();
    }

    private String buildEnvelope(OutboxRow row) throws Exception {
        JsonNode payloadNode = objectMapper.readTree(row.payload());
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("outboxId", row.id());
        envelope.put("eventType", row.eventType());
        envelope.put("accountId", row.accountId());
        envelope.put("createdAt", row.createdAt().toString());
        envelope.set("payload", payloadNode);
        return objectMapper.writeValueAsString(envelope);
    }
}
