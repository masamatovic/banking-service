package banking.domain;

import banking.exception.InsufficientFundsException;

/**
 * An account entity holding a monetary balance.
 *
 * The balance is private and changes only through credit/debit; there is no
 * public setter, so callers cannot force an invalid state from outside.
 *
 * This is a pure domain object: credit/debit are NOT thread-safe on their own.
 * Serialization of operations on the same account is provided externally by the
 * service layer's LockManager (keyed by account id), which holds the relevant
 * lock around every balance mutation.
 */
public class Account {

    private final long id;

    private Money balance;

    public Account(long id, Money initialBalance) {
        this.id = id;
        this.balance = initialBalance;
    }

    public long getId() {
        return id;
    }

    /**
     * Money is immutable, so returning the reference cannot leak mutable state.
     */
    public Money getBalance() {
        return balance;
    }

    /** Must be called while holding the account's lock. */
    public Money credit(Money amount) {
        this.balance = this.balance.add(amount);
        return this.balance;
    }

    /**
     * Must be called while holding the account's lock.
     * @throws InsufficientFundsException if amount exceeds the current balance
     */
    public Money debit(Money amount) {
        if (amount.isGreaterThan(this.balance)) {
            // Overdraft protection: never let the balance go negative.
            throw new InsufficientFundsException(
                    id, balance.toBigDecimal(), amount.toBigDecimal());
        }
        this.balance = this.balance.subtract(amount);
        return this.balance;
    }
}
