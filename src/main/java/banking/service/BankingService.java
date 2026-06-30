package banking.service;

import banking.exception.InsufficientFundsException;
import banking.domain.Account;
import banking.domain.Money;
import banking.domain.Transaction;
import banking.exception.AccountNotFoundException;
import banking.exception.InvalidAmountException;
import banking.exception.SameAccountTransferException;
import banking.repository.AccountRepository;
import banking.repository.TransactionLog;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Core banking operations: open account, deposit, withdraw, transfer, balance inquiry.
 *
 * Concurrency model
 * Concurrency control is delegated to the LockManager, which holds one lock per account id.
 * Single-account operations run under that account's lock; transfers run under both account
 * locks acquired in ascending id order (ordered locking, which makes deadlock impossible).
 * Because different accounts use different locks, unrelated operations proceed fully in
 * parallel — we only serialize where correctness demands it (the same account). The
 * LockManager's withAccountLock / withTwoAccountLocks methods always release in a finally
 * block, so locks are freed even if a business rule throws mid-operation.
 */
@Service
public class BankingService {

    private final AccountRepository accountRepository;
    private final TransactionLog transactionLog;
    private final LockManager lockManager;

    public BankingService(AccountRepository accountRepository,
                          TransactionLog transactionLog,
                          LockManager lockManager) {
        this.accountRepository = accountRepository;
        this.transactionLog = transactionLog;
        this.lockManager = lockManager;
    }

    // ---------------------------------------------------------------------
    // Account creation
    // ---------------------------------------------------------------------

    /**
     * Opens a new, empty account with a zero balance. Convenience for the common case
     * where the account is created first and funded later.
     *
     * @return the id of the newly created account
     */
    public long openAccount() {
        return openAccount(Money.ZERO);
    }

    /**
     * Opens a new account with an initial deposit.
     *
     * @param initialDeposit the opening balance; must be non-null and non-negative
     *                       (zero is allowed — a freshly opened empty account)
     * @return the id of the newly created account
     * @throws InvalidAmountException if the amount is null or negative
     */
    public long openAccount(Money initialDeposit) {
        requireNonNegative(initialDeposit);

        long id = accountRepository.nextId();
        Account account = new Account(id, initialDeposit);
        accountRepository.save(account);

        // A funded opening is itself money entering the account, so record it as a DEPOSIT.
        // A zero-balance opening moves no money and is not logged. The account is brand new
        // and not yet handed back to any caller, so no lock is needed here.
        if (initialDeposit.isPositive()) {
            transactionLog.record(Transaction.deposit(id, initialDeposit));
        }
        return id;
    }

    // ---------------------------------------------------------------------
    // Single-account operations
    // ---------------------------------------------------------------------

    /**
     * Deposits a strictly positive amount into an account.
     *
     * @return the balance after the deposit
     */
    public Money deposit(long accountId, Money amount) {
        requirePositive(amount);
        Account account = requireAccount(accountId);

        return lockManager.withAccountLock(accountId, () -> {
            Money newBalance = account.credit(amount);
            // Record AFTER the successful mutation, still under the lock, so the log entry
            // and the balance change stay consistent and ordered.
            transactionLog.record(Transaction.deposit(accountId, amount));
            return newBalance;
        });
    }

    /**
     * Withdraws a strictly positive amount. Overdrafts are rejected by
     * Account.debit(Money) before any state changes.
     *
     * @return the balance after the withdrawal
     */
    public Money withdraw(long accountId, Money amount) {
        requirePositive(amount);
        Account account = requireAccount(accountId);

        return lockManager.withAccountLock(accountId, () -> {
            // debit() throws InsufficientFundsException before mutating if funds are short.
            Money newBalance = account.debit(amount);
            // Recorded only on success and under the lock; a rejected overdraft throws
            // above and never reaches this line, so failures never appear in the log.
            transactionLog.record(Transaction.withdrawal(accountId, amount));
            return newBalance;
        });
    }

    /** @return the current balance of the account. */
    public Money getBalance(long accountId) {
        Account account = requireAccount(accountId);

        // Read under the lock to observe a balance that is consistent with any
        // in-flight writer (no torn/stale read).
        return lockManager.withAccountLock(accountId, account::getBalance);
    }

    // ---------------------------------------------------------------------
    // Audit log / transaction history
    // ---------------------------------------------------------------------

    /**
     * @return the full audit trail of money-movement operations, in the order they were
     * recorded. The list is an unmodifiable defensive copy.
     */
    public List<Transaction> getTransactionHistory() {
        return transactionLog.findAll();
    }

    /**
     * @return the audit trail entries involving the given account as source or
     * destination, in recorded order, as an unmodifiable defensive copy.
     * @throws AccountNotFoundException if the account does not exist
     */
    public List<Transaction> getTransactionHistory(long accountId) {
        requireAccount(accountId);
        return transactionLog.findByAccountId(accountId);
    }

    // ---------------------------------------------------------------------
    // Transfer (two accounts, atomic)
    // ---------------------------------------------------------------------

    /**
     * Atomically transfers a strictly positive amount from one account to another.
     * Either both the debit and credit happen, or neither does.
     *
     * Both account locks are held for the whole operation via
     * LockManager.withTwoAccountLocks, which acquires them in ascending id order to make
     * deadlock impossible (see that method for the ordered-locking / Coffman explanation).
     *
     * @throws SameAccountTransferException if source and destination are the same account
     * @throws AccountNotFoundException     if either account does not exist
     * @throws InvalidAmountException       if the amount is not strictly positive
     * @throws InsufficientFundsException
     *         if the source lacks sufficient funds (nothing is moved in that case)
     */
    public void transfer(long fromId, long toId, Money amount) {
        if (fromId == toId) {
            throw new SameAccountTransferException(fromId);
        }
        requirePositive(amount);

        Account from = requireAccount(fromId);
        Account to = requireAccount(toId);

        // The LockManager locks both accounts in id order (deadlock-free) and releases them
        // in a finally block; we just supply the work to run while both locks are held.
        lockManager.withTwoAccountLocks(fromId, toId, () -> {
            // Debit first; if it throws InsufficientFundsException the credit never runs, so
            // the transfer is all-or-nothing. Both mutations happen while we hold both locks,
            // so no other thread can observe a half-applied transfer.
            from.debit(amount);
            to.credit(amount);

            // A transfer is a single logical operation, so it is recorded as ONE entry
            // (source -> destination), written after success while both locks are held.
            transactionLog.record(Transaction.transfer(fromId, toId, amount));
        });
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private void requireNonNegative(Money amount) {
        if (amount == null) {
            throw new InvalidAmountException("Amount must not be null");
        }
        if (amount.isNegative()) {
            throw new InvalidAmountException("Amount must not be negative, but was: " + amount);
        }
    }

    /** Strictly positive == non-negative and non-zero, so it builds on requireNonNegative. */
    private void requirePositive(Money amount) {
        requireNonNegative(amount);
        if (amount.isZero()) {
            throw new InvalidAmountException("Amount must be strictly positive, but was: " + amount);
        }
    }

    private Account requireAccount(long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));
    }
}
