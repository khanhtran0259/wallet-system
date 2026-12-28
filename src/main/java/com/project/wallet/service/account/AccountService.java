package com.project.wallet.service.account;

import com.project.wallet.entity.account.Account;
import com.project.wallet.exception.ApiException;
import com.project.wallet.repository.account.AccountRepository;
import com.project.wallet.utils.AccountNumbers;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountService {

    private static final int MAX_NUMBER_ATTEMPTS = 10;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    public record AccountView(
            String accountNumber,
            String type,
            String currency,
            long balance,
            String status,
            Instant createdAt) {}

    public record LedgerEntryView(
            long id,
            UUID transferId,
            long amount,
            long balanceAfter,
            Instant createdAt) {}

    public record StatementPage(
            List<LedgerEntryView> entries,
            Long nextBefore,
            boolean hasMore) {}

    private final AccountRepository accounts;
    private final JdbcClient jdbc;

    @Transactional
    public AccountView openAccount(long userId) {
        requireActiveUser(userId);
        for (int i = 0; i < MAX_NUMBER_ATTEMPTS; i++) {
            String number = AccountNumbers.next();
            if (!accounts.existsByAccountNumber(number)) {
                try {
                    Account saved = accounts.saveAndFlush(Account.newWallet(userId, number));
                    return toView(saved);
                } catch (DataIntegrityViolationException ignored) {
                    // Retry if concurrent creation picked the same account number
                }
            }
        }
        throw new IllegalStateException("Could not generate a unique account number");
    }

    @Transactional(readOnly = true)
    public AccountView getAccount(long userId, String accountNumber) {
        return jdbc.sql("""
                SELECT account_number, type, currency, balance, status, created_at
                FROM accounts
                WHERE account_number = :number AND owner_id = :owner AND type = 'WALLET'
                """)
                .param("number", accountNumber)
                .param("owner", userId)
                .query((rs, n) -> new AccountView(
                        rs.getString("account_number"),
                        rs.getString("type"),
                        rs.getString("currency"),
                        rs.getLong("balance"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant()))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
    }

    @Transactional(readOnly = true)
    public StatementPage getEntries(long userId, String accountNumber, Long before, int limit) {
        Long accountId = jdbc.sql("""
                SELECT id FROM accounts
                WHERE account_number = :number AND owner_id = :owner AND type = 'WALLET'
                """)
                .param("number", accountNumber)
                .param("owner", userId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));

        int effectiveLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        List<LedgerEntryView> rows = jdbc.sql("""
                SELECT id, transfer_id, amount, balance_after, created_at
                FROM ledger_entries
                WHERE account_id = :accountId
                  AND (:before IS NULL OR id < :before)
                ORDER BY id DESC
                LIMIT :limit
                """)
                .param("accountId", accountId)
                .param("before", before)
                .param("limit", effectiveLimit + 1)
                .query((rs, n) -> new LedgerEntryView(
                        rs.getLong("id"),
                        rs.getObject("transfer_id", UUID.class),
                        rs.getLong("amount"),
                        rs.getLong("balance_after"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        boolean hasMore = rows.size() > effectiveLimit;
        List<LedgerEntryView> page = hasMore ? rows.subList(0, effectiveLimit) : rows;
        Long nextBefore = hasMore && !page.isEmpty() ? page.getLast().id() : null;
        return new StatementPage(page, nextBefore, hasMore);
    }

    private void requireActiveUser(long userId) {
        boolean active = jdbc.sql("SELECT count(*) FROM users WHERE id = :id AND status = 'ACTIVE'")
                .param("id", userId)
                .query(Long.class)
                .single() == 1;
        if (!active) {
            throw ApiException.forbidden("ACCOUNT_LOCKED", "Account is locked");
        }
    }

    private static AccountView toView(Account account) {
        return new AccountView(
                account.getAccountNumber(),
                account.getType().name(),
                account.getCurrency(),
                account.getBalance(),
                account.getStatus().name(),
                account.getCreatedAt());
    }
}
