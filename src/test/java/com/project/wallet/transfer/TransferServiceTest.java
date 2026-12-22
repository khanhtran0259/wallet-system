package com.project.wallet.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.project.wallet.dto.transfer.TransferDtos.TransferRequest;
import com.project.wallet.dto.transfer.TransferDtos.TransferResponse;
import com.project.wallet.exception.ApiException;
import com.project.wallet.service.transfer.TransferService;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;

/** Runs against a real PostgreSQL instance. Set -Dtest.db.url to use an existing database (must be an empty test database). */
class TransferServiceTest {

    static PostgreSQLContainer<?> postgres;
    static HikariDataSource ds;
    static JdbcClient jdbc;
    static TransferService service;

    record Wallet(long userId, long id, String number) {}

    @BeforeAll
    static void start() {
        ds = new HikariDataSource();
        String url = System.getProperty("test.db.url");
        if (url == null) {
            postgres = new PostgreSQLContainer<>("postgres:17");
            postgres.start();
            ds.setJdbcUrl(postgres.getJdbcUrl());
            ds.setUsername(postgres.getUsername());
            ds.setPassword(postgres.getPassword());
        } else {
            ds.setJdbcUrl(url);
            ds.setUsername(System.getProperty("test.db.user"));
            ds.setPassword(System.getProperty("test.db.password"));
        }
        ds.setMaximumPoolSize(20);
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = JdbcClient.create(ds);
        service = new TransferService(jdbc, new JdbcTransactionManager(ds));
    }

    @AfterAll
    static void stop() {
        ds.close();
        if (postgres != null) {
            postgres.stop();
        }
    }

    static long user() {
        long n = ThreadLocalRandom.current().nextLong(100_000_000L, 999_999_999L);
        return jdbc.sql("""
                INSERT INTO users (phone, email, full_name, password_hash)
                VALUES (:p, :e, 'Test', 'x') RETURNING id
                """)
                .param("p", "+84" + n).param("e", "u" + n + "@test.local")
                .query(Long.class).single();
    }

    static Wallet account(long userId, String type, long balance) {
        String number = String.format("%012d", ThreadLocalRandom.current().nextLong(1_000_000_000_000L));
        long id = jdbc.sql("""
                INSERT INTO accounts (account_number, owner_id, type, allow_negative, balance)
                VALUES (:n, :o, :t, :neg, :b) RETURNING id
                """)
                .param("n", number).param("o", userId).param("t", type)
                .param("neg", type.equals("SYSTEM")).param("b", balance)
                .query(Long.class).single();
        return new Wallet(userId, id, number);
    }

    /** Creates a funded wallet through the ledger to ensure that the balance always matches the ledger entries. */
    static Wallet funded(long amount) {
        Wallet system = account(user(), "SYSTEM", 0);
        Wallet wallet = account(user(), "WALLET", 0);
        jdbc.sql("""
                WITH t AS (
                    INSERT INTO transfers (id, client_id, idempotency_key, request_hash,
                                           from_id, to_id, amount, status)
                    VALUES (:id, :client, :key, repeat('0', 64), :from, :to, :amount, 'SUCCESS')
                    RETURNING id),
                a AS (
                    UPDATE accounts SET balance = CASE WHEN id = :to THEN :amount ELSE -:amount END
                    WHERE id IN (:from, :to))
                INSERT INTO ledger_entries (transfer_id, account_id, amount, balance_after)
                SELECT t.id, v.account_id, v.amount, v.amount FROM t,
                    (VALUES (CAST(:from AS bigint), -CAST(:amount AS bigint)),
                            (CAST(:to AS bigint), CAST(:amount AS bigint))) AS v(account_id, amount)
                """)
                .param("id", UUID.randomUUID()).param("client", system.userId())
                .param("key", "seed-" + wallet.id()).param("from", system.id())
                .param("to", wallet.id()).param("amount", amount)
                .update();
        return wallet;
    }

    static TransferResponse send(Wallet from, Wallet to, long amount, String key) {
        return service.transfer(from.userId(), key,
                new TransferRequest(from.number(), to.number(), BigDecimal.valueOf(amount)));
    }

    static long balance(Wallet w) {
        return jdbc.sql("SELECT balance FROM accounts WHERE id = :id")
                .param("id", w.id()).query(Long.class).single();
    }

    static <T> List<T> parallel(List<Callable<T>> tasks) throws Exception {
        try (var pool = Executors.newFixedThreadPool(32)) {
            List<T> results = new ArrayList<>();
            for (var future : pool.invokeAll(tasks)) {
                results.add(future.get());
            }
            return results;
        }
    }

    static void assertLedgerConsistent() {
        assertEquals(0L, jdbc.sql("""
                SELECT count(*) FROM accounts a WHERE a.balance <>
                    (SELECT COALESCE(SUM(amount), 0) FROM ledger_entries e WHERE e.account_id = a.id)
                """).query(Long.class).single());
    }

    @Test
    void successWritesBothSides() {
        Wallet a = funded(1000);
        Wallet b = funded(1);
        TransferResponse r = send(a, b, 400, "k1");
        assertEquals("SUCCESS", r.status());
        assertEquals(600, balance(a));
        assertEquals(401, balance(b));
        assertEquals(2L, jdbc.sql("SELECT count(*) FROM outbox WHERE payload->>'transferId' = :id")
                .param("id", r.id().toString()).query(Long.class).single());
        assertEquals(r.id(), service.get(b.userId(), r.id()).id());
        assertThrows(ApiException.class, () -> service.get(user(), r.id()));
        assertLedgerConsistent();
    }

    @Test
    void insufficientFundsIsStoredAndReplayed() {
        Wallet a = funded(100);
        Wallet b = funded(1);
        TransferResponse first = send(a, b, 500, "k1");
        assertEquals("INSUFFICIENT_FUNDS", first.failureCode());
        assertEquals(first.id(), send(a, b, 500, "k1").id());
        assertEquals(100, balance(a));
        assertThrows(ApiException.class, () -> service.get(b.userId(), first.id()));
    }

    @Test
    void cannotSpendSomeoneElsesWallet() {
        Wallet a = funded(100);
        Wallet b = funded(1);
        ApiException e = assertThrows(ApiException.class, () -> service.transfer(b.userId(), "k1",
                new TransferRequest(a.number(), b.number(), BigDecimal.TEN)));
        assertEquals("SOURCE_ACCOUNT_NOT_FOUND", e.getCode());
        assertEquals(100, balance(a));
    }

    @Test
    void sameKeyDifferentBodyIsRejected() {
        Wallet a = funded(100);
        Wallet b = funded(1);
        send(a, b, 10, "k1");
        ApiException e = assertThrows(ApiException.class, () -> send(a, b, 20, "k1"));
        assertEquals("IDEMPOTENCY_CONFLICT", e.getCode());
        assertEquals(90, balance(a));
    }

    @Test
    void hundredDuplicatesDebitOnce() throws Exception {
        Wallet a = funded(1000);
        Wallet b = funded(1);
        List<Callable<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(() -> send(a, b, 100, "dup").id());
        }
        assertEquals(1, parallel(tasks).stream().distinct().count());
        assertEquals(900, balance(a));
        assertLedgerConsistent();
    }

    @Test
    void thousandConcurrentTransfersKeepTotal() throws Exception {
        List<Wallet> wallets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            wallets.add(funded(500));
        }
        List<Callable<TransferResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            int from = ThreadLocalRandom.current().nextInt(10);
            int to = (from + 1 + ThreadLocalRandom.current().nextInt(9)) % 10;
            String key = "load-" + i;
            tasks.add(() -> send(wallets.get(from), wallets.get(to), 100, key));
        }
        parallel(tasks);
        assertEquals(5000, wallets.stream().mapToLong(TransferServiceTest::balance).sum());
        assertLedgerConsistent();
    }

    @Test
    void oppositeDirectionsDoNotDeadlock() throws Exception {
        Wallet a = funded(100_000);
        Wallet b = funded(100_000);
        List<Callable<TransferResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            boolean forward = i % 2 == 0;
            String key = "ab-" + i;
            tasks.add(() -> send(forward ? a : b, forward ? b : a, 1, key));
        }
        assertEquals(400, parallel(tasks).stream().filter(r -> r.status().equals("SUCCESS")).count());
        assertLedgerConsistent();
    }
}