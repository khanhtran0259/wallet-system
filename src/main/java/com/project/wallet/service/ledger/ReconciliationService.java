package com.project.wallet.service.ledger;

import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies the double-entry ledger invariants:
 * 1. Sum of ledger entries per transfer is 0.
 * 2. Each account's balance equals the sum of its ledger entries.
 * 3. No non-system account has a negative balance.
 */
@Service
@RequiredArgsConstructor
public class ReconciliationService {

    public record BalanceMismatch(
            long accountId,
            String accountNumber,
            long recordedBalance,
            long ledgerSum) {}

    public record ReconciliationReport(
            boolean healthy,
            int unbalancedTransfers,
            int balanceMismatches,
            int negativeUserAccounts,
            int stalePendingTransfers,
            List<BalanceMismatch> mismatches,
            Instant checkedAt) {}

    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public ReconciliationReport reconcile() {
        int unbalancedTransfers = jdbc.sql("""
                SELECT count(*) FROM (
                    SELECT transfer_id
                    FROM ledger_entries
                    GROUP BY transfer_id
                    HAVING SUM(amount) <> 0
                ) t
                """)
                .query(Integer.class)
                .single();

        List<BalanceMismatch> mismatches = jdbc.sql("""
                SELECT a.id, a.account_number, a.balance, COALESCE(SUM(l.amount), 0) AS ledger_sum
                FROM accounts a
                LEFT JOIN ledger_entries l ON l.account_id = a.id
                GROUP BY a.id, a.account_number, a.balance
                HAVING a.balance <> COALESCE(SUM(l.amount), 0)
                """)
                .query((rs, n) -> new BalanceMismatch(
                        rs.getLong("id"),
                        rs.getString("account_number"),
                        rs.getLong("balance"),
                        rs.getLong("ledger_sum")))
                .list();

        int negativeUserAccounts = jdbc.sql("""
                SELECT count(*) FROM accounts WHERE allow_negative = FALSE AND balance < 0
                """)
                .query(Integer.class)
                .single();

        int stalePendingTransfers = jdbc.sql("""
                SELECT count(*) FROM transfers
                WHERE status = 'PENDING' AND created_at < now() - interval '1 minute'
                """)
                .query(Integer.class)
                .single();

        boolean healthy = unbalancedTransfers == 0
                && mismatches.isEmpty()
                && negativeUserAccounts == 0
                && stalePendingTransfers == 0;

        return new ReconciliationReport(
                healthy,
                unbalancedTransfers,
                mismatches.size(),
                negativeUserAccounts,
                stalePendingTransfers,
                mismatches,
                Instant.now());
    }
}
