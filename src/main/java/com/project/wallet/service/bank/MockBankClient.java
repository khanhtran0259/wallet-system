package com.project.wallet.service.bank;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Service;

/**
 * Simulated external bank gateway:
 * - Idempotent by externalTransferId
 * - Deterministic test hooks:
 *   - bankAccountNumber ending with "9999" -> REJECTED
 *   - bankAccountNumber ending with "8888" -> times out on submit(), succeeds on queryStatus()
 * - Otherwise simulates 50-150ms latency, 5% random rejection, 3% random timeout.
 */
@Service
public class MockBankClient {

    public enum BankOutcome {
        SUCCESS,
        REJECTED,
        TIMEOUT
    }

    public record BankResult(BankOutcome outcome, String bankReference, String failureCode) {}

    private final Map<UUID, BankResult> ledger = new ConcurrentHashMap<>();

    public BankResult submit(UUID externalTransferId, String bankCode, String bankAccountNumber, long amount) {
        BankResult existing = ledger.get(externalTransferId);
        if (existing != null && existing.outcome() != BankOutcome.TIMEOUT) {
            return existing;
        }

        try {
            return CompletableFuture.supplyAsync(() -> simulateCall(externalTransferId, bankAccountNumber))
                    .get(3, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            ledger.putIfAbsent(externalTransferId,
                    new BankResult(BankOutcome.SUCCESS, "BANK-" + externalTransferId.toString().substring(0, 8), null));
            return new BankResult(BankOutcome.TIMEOUT, null, "BANK_TIMEOUT");
        } catch (Exception ex) {
            return new BankResult(BankOutcome.TIMEOUT, null, "BANK_ERROR");
        }
    }

    public BankResult queryStatus(UUID externalTransferId) {
        BankResult result = ledger.get(externalTransferId);
        if (result == null) {
            return new BankResult(BankOutcome.REJECTED, null, "BANK_NOT_FOUND");
        }
        return result;
    }

    private BankResult simulateCall(UUID externalTransferId, String bankAccountNumber) {
        String ref = "BANK-" + externalTransferId.toString().substring(0, 8);
        if (bankAccountNumber.endsWith("9999")) {
            sleepQuietly(60);
            BankResult rejected = new BankResult(BankOutcome.REJECTED, ref, "BANK_REJECTED");
            ledger.put(externalTransferId, rejected);
            return rejected;
        }
        if (bankAccountNumber.endsWith("8888")) {
            ledger.putIfAbsent(externalTransferId, new BankResult(BankOutcome.SUCCESS, ref, null));
            sleepQuietly(3500);
            return new BankResult(BankOutcome.SUCCESS, ref, null);
        }

        sleepQuietly(ThreadLocalRandom.current().nextInt(50, 150));
        int roll = ThreadLocalRandom.current().nextInt(100);
        if (roll < 5) {
            BankResult rejected = new BankResult(BankOutcome.REJECTED, ref, "BANK_REJECTED");
            ledger.put(externalTransferId, rejected);
            return rejected;
        }
        if (roll < 8) {
            ledger.putIfAbsent(externalTransferId, new BankResult(BankOutcome.SUCCESS, ref, null));
            return new BankResult(BankOutcome.TIMEOUT, null, "BANK_TIMEOUT");
        }
        BankResult ok = new BankResult(BankOutcome.SUCCESS, ref, null);
        ledger.put(externalTransferId, ok);
        return ok;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
