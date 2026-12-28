package com.project.wallet.service.bank;

import com.project.wallet.service.bank.MockBankClient.BankOutcome;
import com.project.wallet.service.bank.MockBankClient.BankResult;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Polls UNKNOWN or stale PENDING external transfers and queries the bank for final status.
 */
@Service
@RequiredArgsConstructor
public class ExternalTransferReconciler {

    private record PendingExt(UUID id, long clientId, String fromAccountNumber, long amount) {}

    private final JdbcClient jdbc;
    private final MockBankClient bankClient;
    private final ExternalTransferService externalTransfers;

    @Scheduled(fixedDelay = 5000)
    public void reconcileUnknown() {
        List<PendingExt> candidates = jdbc.sql("""
                SELECT e.id, e.client_id, a.account_number AS from_number, e.amount
                FROM external_transfers e
                JOIN accounts a ON a.id = e.from_account_id
                WHERE e.status IN ('UNKNOWN', 'PENDING')
                  AND e.hold_transfer_id IS NOT NULL
                  AND e.updated_at < now() - interval '3 seconds'
                ORDER BY e.updated_at
                LIMIT 20
                """)
                .query((rs, n) -> new PendingExt(
                        rs.getObject("id", UUID.class),
                        rs.getLong("client_id"),
                        rs.getString("from_number"),
                        rs.getLong("amount")))
                .list();

        for (PendingExt item : candidates) {
            BankResult result = bankClient.queryStatus(item.id());
            if (result.outcome() != BankOutcome.TIMEOUT) {
                externalTransfers.applyBankOutcome(
                        item.id(), item.clientId(), item.fromAccountNumber(), item.amount(), result);
            }
        }
    }
}
