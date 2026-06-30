package banking.service;

import banking.domain.Money;
import banking.exception.InsufficientFundsException;
import banking.repository.InMemoryAccountRepository;
import banking.repository.InMemoryTransactionLog;
import banking.repository.TransactionLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency / stress tests for BankingService.
 *
 * Each test drives the service from many threads via an ExecutorService and asserts on the
 * exact final state, proving thread-safety properties: no lost updates, no deadlock,
 * conservation of money, and audit-log integrity.
 */
@DisplayName("BankingService — concurrency")
class BankingServiceConcurrencyTest {

    private BankingService bank;
    private TransactionLog transactionLog;

    @BeforeEach
    void setUp() {
        // Keep a reference to the log so the audit-integrity test can assert on it.
        transactionLog = new InMemoryTransactionLog();
        bank = new BankingService(new InMemoryAccountRepository(), transactionLog, new LockManager());
    }

    /**
     * Hammers a single account with many concurrent deposits and withdrawals. If the
     * per-account lock works, every operation is applied exactly once and the final
     * balance equals the deterministic expected value. A lost update (race condition)
     * would leave the balance off by one or more operations.
     */
    @Test
    @DisplayName("parallel deposits and withdrawals on one account never lose updates")
    void parallelDepositsAndWithdrawals() throws Exception {
        long id = bank.openAccount(Money.from("0.00"));

        int threads = 16;
        int opsPerThread = 1_000;
        Money depositAmount = Money.from("2.00");
        Money withdrawAmount = Money.from("1.00");

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            Future<?>[] futures = new Future<?>[threads];
            for (int t = 0; t < threads; t++) {
                futures[t] = pool.submit(() -> {
                    for (int i = 0; i < opsPerThread; i++) {
                        // Net +1.00 per iteration; total deposits and withdrawals are
                        // balanced in count so the math stays simple and deterministic.
                        bank.deposit(id, depositAmount);
                        bank.withdraw(id, withdrawAmount);
                    }
                });
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS); // propagates any assertion/exception
            }
        } finally {
            pool.shutdownNow();
        }

        // Each iteration nets +1.00; expected = threads * opsPerThread * 1.00.
        Money expected = Money.fromWholeUnits(threads * opsPerThread);
        assertThat(bank.getBalance(id)).isEqualTo(expected);
    }

    /**
     * Runs symmetric transfers between two accounts from many threads in BOTH
     * directions simultaneously. The opposing directions are exactly the scenario
     * that would deadlock without ordered locking. We assert it completes (no
     * deadlock/timeout) and that total money is conserved.
     */
    @Test
    @DisplayName("bidirectional concurrent transfers never deadlock and conserve money")
    void bidirectionalTransfersDoNotDeadlock() throws Exception {
        long a = bank.openAccount(Money.from("1000.00"));
        long b = bank.openAccount(Money.from("1000.00"));
        Money total = bank.getBalance(a).add(bank.getBalance(b));

        int threads = 8;
        int opsPerThread = 2_000;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            Future<?>[] futures = new Future<?>[threads];
            for (int t = 0; t < threads; t++) {
                final boolean aToB = (t % 2 == 0); // half go a->b, half go b->a
                futures[t] = pool.submit(() -> {
                    for (int i = 0; i < opsPerThread; i++) {
                        try {
                            if (aToB) {
                                bank.transfer(a, b, Money.from("1.00"));
                            } else {
                                bank.transfer(b, a, Money.from("1.00"));
                            }
                        } catch (InsufficientFundsException ignored) {
                            // Acceptable under contention; money is still conserved.
                        }
                    }
                });
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS); // a deadlock would surface as a timeout here
            }
        } finally {
            pool.shutdownNow();
        }

        // No money is created or destroyed regardless of interleaving.
        assertThat(bank.getBalance(a).add(bank.getBalance(b))).isEqualTo(total);
    }

    /**
     * Conservation of money: many threads fire random transfers among several accounts.
     * Whatever the interleaving, money can only move between accounts, never be created
     * or destroyed, so the sum of all balances must exactly equal the initial total.
     * We also assert no balance is left negative (overdraft protection held throughout).
     */
    @Test
    @DisplayName("conservation of money: concurrent random transfers preserve the total exactly")
    void conservationOfMoneyUnderConcurrentTransfers() throws Exception {
        int accountCount = 10;
        long[] ids = new long[accountCount];
        for (int i = 0; i < accountCount; i++) {
            ids[i] = bank.openAccount(Money.from("1000.00"));
        }
        Money initialTotal = Money.fromWholeUnits(accountCount * 1000L); // 10 * 1000.00

        int threads = 12;
        int opsPerThread = 2_000;
        CountDownLatch startGate = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            Future<?>[] futures = new Future<?>[threads];
            for (int t = 0; t < threads; t++) {
                futures[t] = pool.submit(() -> {
                    startGate.await(); // release all threads at once for maximum contention
                    ThreadLocalRandom rnd = ThreadLocalRandom.current();
                    for (int i = 0; i < opsPerThread; i++) {
                        int fromIdx = rnd.nextInt(accountCount);
                        int toIdx = rnd.nextInt(accountCount);
                        if (fromIdx == toIdx) {
                            continue; // skip same-account transfers
                        }
                        Money amount = Money.fromWholeUnits(1 + rnd.nextInt(50));
                        try {
                            bank.transfer(ids[fromIdx], ids[toIdx], amount);
                        } catch (InsufficientFundsException ignored) {
                            // Expected under contention; money is still conserved.
                        }
                    }
                    return null;
                });
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        Money total = Money.ZERO;
        for (long id : ids) {
            Money balance = bank.getBalance(id);
            assertThat(balance.isNegative()).as("balance of account %s", id).isFalse();
            total = total.add(balance);
        }
        assertThat(total).isEqualTo(initialTotal);
    }

    /**
     * Audit log integrity: under a concurrent mix of deposits, withdrawals and transfers,
     * exactly the successful operations must be logged. Failed operations (insufficient
     * funds) are not counted and must not appear, so the log size must equal the number
     * of successes counted by the threads.
     */
    @Test
    @DisplayName("audit log integrity: logged entries equal the number of successful operations")
    void auditLogMatchesSuccessfulOperationCount() throws Exception {
        int accountCount = 6;
        long[] ids = new long[accountCount];
        // Open empty (zero) accounts so opening itself logs nothing; this keeps the
        // assertion a clean "log size == successful run operations". Deposits during
        // the run fund the accounts so later withdrawals/transfers can succeed too.
        for (int i = 0; i < accountCount; i++) {
            ids[i] = bank.openAccount();
        }

        int threads = 10;
        int opsPerThread = 1_500;
        AtomicLong successes = new AtomicLong();
        CountDownLatch startGate = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            Future<?>[] futures = new Future<?>[threads];
            for (int t = 0; t < threads; t++) {
                futures[t] = pool.submit(() -> {
                    startGate.await();
                    ThreadLocalRandom rnd = ThreadLocalRandom.current();
                    for (int i = 0; i < opsPerThread; i++) {
                        Money amount = Money.fromWholeUnits(1 + rnd.nextInt(20));
                        try {
                            switch (rnd.nextInt(3)) {
                                case 0 -> {
                                    bank.deposit(ids[rnd.nextInt(accountCount)], amount);
                                    successes.incrementAndGet();
                                }
                                case 1 -> {
                                    bank.withdraw(ids[rnd.nextInt(accountCount)], amount);
                                    successes.incrementAndGet();
                                }
                                default -> {
                                    int fromIdx = rnd.nextInt(accountCount);
                                    int toIdx = rnd.nextInt(accountCount);
                                    if (fromIdx == toIdx) {
                                        continue; // not an attempted operation
                                    }
                                    bank.transfer(ids[fromIdx], ids[toIdx], amount);
                                    successes.incrementAndGet();
                                }
                            }
                        } catch (InsufficientFundsException ignored) {
                            // Failed operation: not counted and must not be logged.
                        }
                    }
                    return null;
                });
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(transactionLog.findAll()).hasSize((int) successes.get());
    }
}
