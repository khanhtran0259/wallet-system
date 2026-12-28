package com.project.wallet.controller.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** SecurityConfig restricts /api/v1/admin/** to ADMIN users. */
@RestController
@RequestMapping("/api/v1/admin/alerts")
@RequiredArgsConstructor
public class AdminAlertController {

    public record AlertView(
            long id,
            String ruleId,
            UUID transferId,
            String accountNumber,
            String severity,
            String details,
            Instant createdAt) {}

    private final JdbcClient jdbc;

    @GetMapping
    public List<AlertView> list(@RequestParam(defaultValue = "50") int limit) {
        int effectiveLimit = Math.max(1, Math.min(limit, 200));
        return jdbc.sql("""
                SELECT al.id, al.rule_id, al.transfer_id, a.account_number, al.severity,
                       al.details::text AS details, al.created_at
                FROM alerts al
                JOIN accounts a ON a.id = al.account_id
                ORDER BY al.id DESC
                LIMIT :limit
                """)
                .param("limit", effectiveLimit)
                .query((rs, n) -> new AlertView(
                        rs.getLong("id"),
                        rs.getString("rule_id"),
                        rs.getObject("transfer_id", UUID.class),
                        rs.getString("account_number"),
                        rs.getString("severity"),
                        rs.getString("details"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }
}
