package com.project.wallet.service.fraud;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.project.wallet.config.KafkaTopicConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;

/**
 * Asynchronous fraud detection consumer using Redis Sorted Sets for sliding windows.
 * Alerts are persisted idempotently via UNIQUE (rule_id, transfer_id).
 */
@Service
@RequiredArgsConstructor
public class FraudDetectionConsumer {

    private static final Logger log = LoggerFactory.getLogger(FraudDetectionConsumer.class);

    public static final String RULE_HIGH_FREQUENCY = "FRAUD_HIGH_FREQUENCY";
    public static final String RULE_HIGH_VOLUME = "FRAUD_HIGH_VOLUME";
    public static final String RULE_RAPID_DRAIN = "FRAUD_RAPID_DRAIN";

    private static final long FREQ_WINDOW_MS = 60_000L;
    private static final int FREQ_THRESHOLD = 5;

    private static final long VOLUME_WINDOW_MS = 600_000L;
    private static final long VOLUME_THRESHOLD_VND = 50_000_000L;

    private static final long DRAIN_WINDOW_MS = 120_000L;
    private static final int DRAIN_PERCENT_THRESHOLD = 90;

    private static final Duration KEY_TTL = Duration.ofMinutes(15);

    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redis;
    private final JdbcClient jdbc;

    @KafkaListener(topics = KafkaTopicConfig.TRANSFER_EVENTS_TOPIC, groupId = "wallet-fraud")
    public void onMessage(String message, Acknowledgment ack) {
        try {
            JsonNode root = objectMapper.readTree(message);
            String eventType = root.path("eventType").asText();
            long accountId = root.path("accountId").asLong();
            Instant createdAt = Instant.parse(root.path("createdAt").asText());
            JsonNode payload = root.path("payload");
            UUID transferId = UUID.fromString(payload.path("transferId").asText());
            long amount = Math.abs(payload.path("amount").asLong());

            if (!isSystemAccount(accountId)) {
                evaluate(eventType, accountId, transferId, amount, createdAt.toEpochMilli());
            }
            ack.acknowledge();
        } catch (Exception ex) {
            log.error("Failed to process fraud event: {}", message, ex);
            ack.acknowledge();
        }
    }

    private void evaluate(String eventType, long accountId, UUID transferId, long amount, long eventTs) {
        String member = transferId + ":" + amount;
        try {
            if ("TRANSFER_CREDITED".equals(eventType)) {
                String inKey = "fraud:in:" + accountId;
                redis.opsForZSet().add(inKey, member, eventTs);
                redis.opsForZSet().removeRangeByScore(inKey, Double.NEGATIVE_INFINITY, eventTs - DRAIN_WINDOW_MS);
                redis.expire(inKey, KEY_TTL);
                return;
            }

            if (!"TRANSFER_DEBITED".equals(eventType)) {
                return;
            }

            // Rule 1: > 5 outgoing transfers in 60 seconds
            String freqKey = "fraud:out:freq:" + accountId;
            redis.opsForZSet().add(freqKey, member, eventTs);
            redis.opsForZSet().removeRangeByScore(freqKey, Double.NEGATIVE_INFINITY, eventTs - FREQ_WINDOW_MS);
            redis.expire(freqKey, KEY_TTL);
            Long freqCount = redis.opsForZSet().zCard(freqKey);
            if (freqCount != null && freqCount > FREQ_THRESHOLD) {
                saveAlert(RULE_HIGH_FREQUENCY, transferId, accountId, "HIGH",
                        Map.of("count", freqCount, "windowSeconds", 60));
            }

            // Rule 2: Total outgoing amount > 50,000,000 VND in 10 minutes
            String volKey = "fraud:out:vol:" + accountId;
            redis.opsForZSet().add(volKey, member, eventTs);
            redis.opsForZSet().removeRangeByScore(volKey, Double.NEGATIVE_INFINITY, eventTs - VOLUME_WINDOW_MS);
            redis.expire(volKey, KEY_TTL);
            long totalOut10m = sumAmounts(volKey, eventTs - VOLUME_WINDOW_MS, eventTs);
            if (totalOut10m > VOLUME_THRESHOLD_VND) {
                saveAlert(RULE_HIGH_VOLUME, transferId, accountId, "HIGH",
                        Map.of("totalOutVnd", totalOut10m, "windowSeconds", 600));
            }

            // Rule 3: Received money and transferred out > 90% within 2 minutes
            String inKey = "fraud:in:" + accountId;
            long recentIn = sumAmounts(inKey, eventTs - DRAIN_WINDOW_MS, eventTs);
            if (recentIn > 0) {
                long recentOut = sumAmounts(volKey, eventTs - DRAIN_WINDOW_MS, eventTs);
                if (recentOut * 100 > recentIn * DRAIN_PERCENT_THRESHOLD) {
                    saveAlert(RULE_RAPID_DRAIN, transferId, accountId, "CRITICAL",
                            Map.of("recentInVnd", recentIn, "recentOutVnd", recentOut, "windowSeconds", 120));
                }
            }
        } catch (DataAccessException ex) {
            log.warn("Fraud detection skipped Redis window due to Redis error: {}", ex.getMessage());
        }
    }

    private long sumAmounts(String key, double minScore, double maxScore) {
        Set<String> members = redis.opsForZSet().rangeByScore(key, minScore, maxScore);
        if (members == null || members.isEmpty()) {
            return 0L;
        }
        long sum = 0L;
        for (String m : members) {
            int sep = m.lastIndexOf(':');
            if (sep > 0 && sep + 1 < m.length()) {
                sum += Long.parseLong(m.substring(sep + 1));
            }
        }
        return sum;
    }

    private boolean isSystemAccount(long accountId) {
        return jdbc.sql("SELECT count(*) FROM accounts WHERE id = :id AND type = 'SYSTEM'")
                .param("id", accountId)
                .query(Long.class)
                .single() > 0;
    }

    private void saveAlert(String ruleId, UUID transferId, long accountId, String severity, Map<String, Object> details) {
        try {
            String jsonDetails = objectMapper.writeValueAsString(details);
            jdbc.sql("""
                    INSERT INTO alerts (rule_id, transfer_id, account_id, severity, details)
                    VALUES (:rule, :transfer, :account, :severity, CAST(:details AS jsonb))
                    ON CONFLICT (rule_id, transfer_id) DO NOTHING
                    """)
                    .param("rule", ruleId)
                    .param("transfer", transferId)
                    .param("account", accountId)
                    .param("severity", severity)
                    .param("details", jsonDetails)
                    .update();
        } catch (Exception ex) {
            log.error("Failed to persist fraud alert rule={} transfer={}", ruleId, transferId, ex);
        }
    }
}
